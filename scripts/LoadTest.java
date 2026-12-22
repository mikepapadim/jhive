///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** One virtual thread per moving player. Measure complete zlib frames over one shared time window. */
class LoadTest {
    static final String USAGE = "jbang scripts/LoadTest.java <http(s) base URL or ws(s) endpoint> [players=50] [seconds=20]";

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--help")) {
            System.out.println(USAGE);
            return;
        }
        if (args.length < 1 || args.length > 3) {
            throw new IllegalArgumentException(USAGE);
        }
        URI url = endpoint(URI.create(args[0]));
        int count = args.length > 1 ? Integer.parseInt(args[1]) : 50;
        int seconds = args.length > 2 ? Integer.parseInt(args[2]) : 20;
        if (count < 1 || seconds < 1) {
            throw new IllegalArgumentException("Players and seconds must be positive");
        }
        new LoadTest().run(url, count, seconds);
    }

    static URI endpoint(URI url) {
        if (url.getScheme() == null || url.getHost() == null || url.getFragment() != null || url.getUserInfo() != null) {
            throw new IllegalArgumentException(USAGE);
        }
        String protocol = url.getScheme().toLowerCase(Locale.ROOT);
        String scheme = switch (protocol) {
            case "http", "ws" -> "ws";
            case "https", "wss" -> "wss";
            default -> throw new IllegalArgumentException(USAGE);
        };
        String path = url.getRawPath();
        if (protocol.startsWith("http")) {
            path = path.replaceFirst("/$", "");
            if (!path.endsWith("/hive")) {
                path += "/hive";
            }
        } else if (path.isEmpty() || path.equals("/")) {
            path = "/hive";
        }
        return URI.create(scheme + "://" + url.getRawAuthority() + path + (url.getRawQuery() == null ? "" : "?" + url.getRawQuery()));
    }

    private final CompletableFuture<Void> failure = new CompletableFuture<>();
    private volatile Window window;

    record Window(long start, long duration) {
        boolean contains(long now) {
            long elapsed = now - start;
            return elapsed >= 0 && elapsed < duration;
        }
    }

    void run(URI url, int count, int seconds) throws Exception {
        var players = IntStream.range(0, count).mapToObj(i -> new Player(i)).toList();
        try (var http = HttpClient.newHttpClient(); var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                // Exclude the handshake and wait for every socket to deliver a valid frame.
                var ready = players.stream().map(p -> p.connect(http, url)).toArray(CompletableFuture[]::new);
                CompletableFuture.anyOf(failure, CompletableFuture.allOf(ready)).get(15, TimeUnit.SECONDS);

                System.out.printf("Measuring %d players for %d s%n", count, seconds);
                window = new Window(System.nanoTime(), TimeUnit.SECONDS.toNanos(seconds));
                var senders = players.stream().map(p -> CompletableFuture.runAsync(p::move, threads)).toArray(CompletableFuture[]::new);
                CompletableFuture.anyOf(failure, CompletableFuture.allOf(senders)).get(seconds + 5L, TimeUnit.SECONDS);
            } finally {
                players.forEach(Player::close);
            }
        }
        long[] frames = players.stream().mapToLong(p -> p.frames).sorted().toArray();
        long[] bytes = players.stream().mapToLong(p -> p.bytes).sorted().toArray();
        long gaps = players.stream().mapToLong(p -> p.gaps).sum();
        System.out.printf(Locale.ROOT, "Frames/s per client  min %.2f  median %.2f%n", frames[0] / (double) seconds, median(frames) / seconds);
        System.out.printf(Locale.ROOT, "Zlib bytes/s per client  min %.0f  median %.0f%n", bytes[0] / (double) seconds, median(bytes) / seconds);
        System.out.printf("Total frames %d  compressed bytes %d  gaps >100 ms %d%n", Arrays.stream(frames).sum(), Arrays.stream(bytes).sum(), gaps);
        if (frames[0] == 0) {
            throw new IOException("At least one client received no frames during the measurement");
        }
    }

    static double median(long[] sorted) {
        return (sorted[(sorted.length - 1) / 2] + sorted[sorted.length / 2]) / 2.0;
    }

    private final class Player implements WebSocket.Listener {
        final int index;
        final CompletableFuture<Void> firstFrame = new CompletableFuture<>();
        final Inflater zlib = new Inflater();
        final byte[] scratch = new byte[16384];
        WebSocket socket;
        boolean closed;
        long frames, bytes, gaps, lastFrame;

        Player(int index) {
            this.index = index;
        }

        CompletableFuture<Void> connect(HttpClient http, URI url) {
            return http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                    .buildAsync(url, this).thenCompose(ws -> firstFrame);
        }

        @Override
        public synchronized void onOpen(WebSocket ws) {
            if (closed) {
                ws.abort();
            } else {
                socket = ws;
                ws.request(1);
            }
        }

        void move() {
            // Stagger players along a figure eight in the 16:9 world.
            while (!failure.isDone() && window.contains(System.nanoTime())) {
                double angle = index * 2.4 + (System.nanoTime() - window.start()) * 1e-9;
                double x = 8.0 / 9 + 0.7 * Math.cos(angle), y = 0.5 + 0.4 * Math.sin(2 * angle);
                String move = "{\"t\":\"move\",\"down\":true,\"x\":" + x + ",\"y\":" + y + "}";
                socket.sendText(move, true).orTimeout(3, TimeUnit.SECONDS).join();
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
            }
        }

        @Override
        public synchronized CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
            if (closed) {
                return null;
            }
            try {
                // A single binary message may arrive in many WebSocket fragments.
                zlib.setInput(data);
                while (!zlib.needsInput() && !zlib.finished()) {
                    if (zlib.inflate(scratch) == 0 && zlib.needsDictionary()) {
                        throw new DataFormatException("Unexpected zlib dictionary");
                    }
                }
                if (zlib.getRemaining() > 0 || (last && (!zlib.finished() || zlib.getBytesWritten() == 0))) {
                    throw new DataFormatException("Invalid compressed frame");
                }
                if (last) {
                    long now = System.nanoTime();
                    if (window != null && window.contains(now)) {
                        if (frames > 0 && now - lastFrame > TimeUnit.MILLISECONDS.toNanos(100)) {
                            gaps++;
                        }
                        frames++;
                        bytes += zlib.getBytesRead();
                        lastFrame = now;
                    }
                    zlib.reset();
                    firstFrame.complete(null);
                }
                ws.request(1);
            } catch (DataFormatException e) {
                onError(ws, e);
            }
            return null;
        }

        @Override
        public synchronized void onError(WebSocket ws, Throwable cause) {
            if (!closed) {
                failure.completeExceptionally(new IOException("Player " + index + " failed", cause));
            }
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            onError(ws, new IOException("WebSocket closed with status " + status));
            return null;
        }

        synchronized void close() {
            closed = true;
            if (socket != null) {
                socket.abort();
            }
            zlib.close();
        }
    }
}

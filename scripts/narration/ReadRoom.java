///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+
//DEPS com.qxotic:jinfer-kokoro:0.4.1 com.qxotic:jinfer-langchain4j:0.4.1 com.qxotic:jam-native:0.4.1
//RUNTIME_OPTIONS --add-modules=jdk.incubator.vector --enable-native-access=ALL-UNNAMED
//FILES inside-jhive.html=../../docs/inside-jhive.html jhive-logo.svg=../../docs/jhive-logo.svg
//FILES sky.js=../../docs/variations/sky.js room.js=../../docs/variations/room.js
//FILES inside.css inside.js reader.js
//FILES langchain4j.png=../../src/main/resources/META-INF/resources/logos/langchain4j.png
//FILES jinfer.png=../../src/main/resources/META-INF/resources/logos/jinfer.png
//FILES jitnn.svg=../../src/main/resources/META-INF/resources/logos/jitnn.svg
//FILES quarkus.svg=../../src/main/resources/META-INF/resources/logos/quarkus.svg
//FILES tornadovm.png=../../src/main/resources/META-INF/resources/logos/tornadovm.png

import com.qxotic.jinfer.langchain4j.JinferSpeechModel;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Browser companion. One local voice per supplied GGUF. Only the page connects to jHive. */
class ReadRoom implements AutoCloseable {
    private static final String LOGOS = "/src/main/resources/META-INF/resources/logos/";
    private static final Set<String> FILES = Set.of(
            "/inside-jhive.html", "/jhive-logo.svg", "/variations/sky.js", "/variations/room.js",
            "/scripts/narration/inside.css", "/scripts/narration/reader.js", "/scripts/narration/inside.js",
            LOGOS + "langchain4j.png", LOGOS + "jinfer.png", LOGOS + "jitnn.svg", LOGOS + "quarkus.svg", LOGOS + "tornadovm.png");
    private static final Map<String, String> TYPES = Map.of("html", "text/html", "css", "text/css",
            "js", "text/javascript", "svg", "image/svg+xml", "png", "image/png");
    private static final int LIMIT = 512;

    record Voice(String name, Function<String, byte[]> read) {}

    private final List<Voice> voices;
    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final HttpServer server;

    ReadRoom(int port, List<Voice> voices) throws IOException {
        this.voices = List.copyOf(voices);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
        server.setExecutor(requests);
        server.createContext("/", this::handle);
        server.start();
    }

    String origin() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override public void close() {
        server.stop(0);
        requests.close();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getRequestHeaders();
            String origin = headers.getFirst("Origin");
            boolean post = exchange.getRequestMethod().equals("POST");
            if (!origin().equals("http://" + headers.getFirst("Host"))
                    || ((post || origin != null) && !origin().equals(origin))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            var response = exchange.getResponseHeaders();
            response.set("Cache-Control", "no-store");
            response.set("Content-Security-Policy", "default-src 'self'; connect-src 'self' ws://127.0.0.1:*; "
                    + "media-src blob:; frame-ancestors 'none'; base-uri 'none'");
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/")) path = "/inside-jhive.html";
            if (post && path.equals("/read")) {
                read(exchange);
            } else if (exchange.getRequestMethod().equals("GET") && path.equals("/voices")) {
                String list = voices.stream().map(Voice::name).collect(Collectors.joining("\n"));
                send(exchange, "text/plain; charset=utf-8", list.getBytes(StandardCharsets.UTF_8));
            } else if (exchange.getRequestMethod().equals("GET") && FILES.contains(path)) {
                String name = path.substring(path.lastIndexOf('/'));
                try (var stream = ReadRoom.class.getResourceAsStream(name)) {
                    if (stream == null) throw new IOException("Missing static asset " + name);
                    send(exchange, TYPES.get(name.substring(name.lastIndexOf('.') + 1)), stream.readAllBytes());
                }
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
        }
    }

    private void read(HttpExchange exchange) throws IOException {
        var headers = exchange.getRequestHeaders();
        if (!"text/plain".equals(headers.getFirst("Content-Type"))) {
            exchange.sendResponseHeaders(415, -1);
            return;
        }
        int index;
        try {
            index = Integer.parseInt(headers.getFirst("X-jHive-Voice"));
        } catch (NumberFormatException e) {
            exchange.sendResponseHeaders(400, -1);
            return;
        }
        String text = new String(exchange.getRequestBody().readNBytes(4 * LIMIT + 1), StandardCharsets.UTF_8);
        if (index < 0 || index >= voices.size() || text.isBlank() || text.length() > LIMIT || text.indexOf('\0') >= 0) {
            exchange.sendResponseHeaders(400, -1);
            return;
        }
        // Never queue a backlog of old commentary. Synthesis itself is synchronous.
        if (!busy.compareAndSet(false, true)) {
            exchange.sendResponseHeaders(429, -1);
            return;
        }
        byte[] wav;
        long start = System.nanoTime();
        try {
            wav = voices.get(index).read().apply(text);
        } catch (RuntimeException error) {
            System.err.println("Cannot read caption: " + error.getClass().getSimpleName());
            exchange.sendResponseHeaders(500, -1);
            return;
        } finally {
            busy.set(false);
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        exchange.getResponseHeaders().set("X-Synthesis-Ms", Long.toString(millis));
        send(exchange, "audio/wav", wav);
    }

    private static void send(HttpExchange exchange, String type, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static Path file(String arg) {
        var path = Path.of(arg);
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) throw new IllegalArgumentException("Expected a readable local file.");
        return path;
    }

    public static void main(String[] args) throws IOException {
        var models = new ArrayList<JinferSpeechModel>();
        try {
            if (args.length < 2) throw new IllegalArgumentException("Missing port or voice files.");
            int port = Integer.parseInt(args[0]);
            if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid port.");
            var voices = new ArrayList<Voice>();
            if (!(args.length == 2 && args[1].equals("--captions"))) {
                if (args.length < 3) throw new IllegalArgumentException("Supply at least one local voice.");
                Path model = file(args[1]);
                for (int i = 2; i < args.length; i++) {
                    Path companion = file(args[i]);
                    var speech = JinferSpeechModel.builder().modelPath(model).companionPath("voice", companion)
                            .maxInputChars(LIMIT).build();
                    models.add(speech);
                    String name = companion.getFileName().toString().replaceFirst("^kokoro-voice-", "")
                            .replaceFirst("\\.gguf$", "").replaceAll("[^A-Za-z0-9_-]", " ");
                    voices.add(new Voice(name, text -> speech.synthesize(text).audio().binaryData()));
                }
            }
            ReadRoom room = new ReadRoom(port, voices);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                room.close();
                models.forEach(JinferSpeechModel::close);
            }));
            System.out.printf("Ready at %s/ with %d local voices%n", room.origin(), voices.size());
        } catch (IOException | RuntimeException e) {
            models.forEach(JinferSpeechModel::close);
            System.err.println("Could not start the reader. Check the port, local model and voices, and espeak-ng on PATH.");
            System.err.println("jbang scripts/narration/ReadRoom.java PORT MODEL.gguf VOICE.gguf [VOICE.gguf ...]");
            System.err.println("jbang scripts/narration/ReadRoom.java PORT --captions");
            System.exit(2);
        }
    }
}

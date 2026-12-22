///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+
//SOURCES VoiceRoom.java

import com.qxotic.jinfer.media.Media;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.sound.sampled.AudioSystem;

/** Loopback only. No weights, model inference, audio device or running jHive required. */
class VoiceRoomTest {
    private static final String SCENE = """
            {"mood":"vortex","palette":"neon","text":""}
            """;
    private static final HttpResponse.BodyHandler<String> TEXT = HttpResponse.BodyHandlers.ofString();

    public static void main(String[] args) throws Exception {
        checkWave();
        try {
            VoiceRoom.weights("missing-" + UUID.randomUUID() + ".gguf");
            throw new AssertionError("accepted a missing file");
        } catch (IllegalArgumentException expected) {
            System.out.println("OK missing weights rejected");
        }
        try (var client = HttpClient.newHttpClient()) {
            try (var room = new VoiceRoom(0, null)) {
                for (String url : new String[] {"/", "/room.css", "/room.js", "/field.js", "/jhive.svg", "/status"}) {
                    var r = client.send(HttpRequest.newBuilder(URI.create(room.origin() + url)).build(), TEXT);
                    check(r.statusCode() == 200 && !r.body().isBlank(), url);
                    if (url.equals("/status")) check(r.body().contains("\"voice\":false"), "captions only");
                }
                check(client.send(request(room, "/speak", SCENE, UUID.randomUUID()), TEXT).statusCode() == 503, "off");
                System.out.println("OK resources and captions-only mode");
            }
            var started = new CountDownLatch(1);
            var first = UUID.randomUUID();
            var other = UUID.randomUUID();
            try (var room = new VoiceRoom(0, (scene, cancelled) -> {
                if (scene.mood().equals("vortex")) {
                    started.countDown();
                    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    while (!cancelled.getAsBoolean() && System.nanoTime() < end) LockSupport.parkNanos(1_000_000);
                    if (!cancelled.getAsBoolean()) throw new AssertionError("cancel did not reach generation");
                    return null;
                }
                return new VoiceRoom.Reply("Caption survives.", null, -1, 0);
            })) {
                for (String invalid : new String[] {"", "{", "null", "[]", "{}", SCENE + SCENE, SCENE.repeat(40),
                        SCENE.replace("neon", "green"), SCENE.replace("vortex", "bad"), SCENE.replace("\"\"", "null"),
                        SCENE.replace("\"\"", "\"1234567890123\""), SCENE.replace("\"\"", "\"<tag>\"")}) {
                    check(client.send(request(room, "/speak", invalid, first), TEXT).statusCode() == 400, "invalid scene");
                }
                var crossOrigin = HttpRequest.newBuilder(request(room, "/speak", SCENE, first), (key, value) -> true)
                        .header("Origin", "https://example.org").build();
                check(client.send(crossOrigin, TEXT).statusCode() == 403, "cross-origin request");
                var invalidId = HttpRequest.newBuilder(request(room, "/speak", SCENE, first), (key, value) -> true)
                        .setHeader("X-Request-Id", "missing-id").build();
                check(client.send(invalidId, TEXT).statusCode() == 400, "invalid request ID");
                var plain = HttpRequest.newBuilder(request(room, "/speak", SCENE, first), (key, value) -> true)
                        .setHeader("Content-Type", "text/plain").build();
                check(client.send(plain, TEXT).statusCode() == 415, "plain-text request");
                System.out.println("OK malformed and cross-origin requests rejected");

                var running = client.sendAsync(request(room, "/speak", SCENE, first), TEXT);
                check(started.await(5, TimeUnit.SECONDS), "start");
                check(client.send(request(room, "/cancel", "", other), TEXT).statusCode() == 204, "unrelated stop");
                check(client.send(request(room, "/speak", SCENE, other), TEXT).statusCode() == 409, "second concurrent reply");
                check(client.send(request(room, "/cancel", "", first), TEXT).statusCode() == 204, "stop");
                check(running.get(5, TimeUnit.SECONDS).statusCode() == 204, "returned a cancelled clip");
                var reply = client.send(request(room, "/speak", SCENE.replace("vortex", "calm"), other), TEXT);
                check(reply.statusCode() == 200 && reply.body().contains("Caption survives."), "new request after stop");
                System.out.println("OK busy, cancellation by ID, recovery and missing audio");
            }
            var entered = new CountDownLatch(1);
            var stopped = new CountDownLatch(1);
            try (var room = new VoiceRoom(0, (scene, cancelled) -> {
                entered.countDown();
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!cancelled.getAsBoolean() && System.nanoTime() < end) LockSupport.parkNanos(1_000_000);
                if (cancelled.getAsBoolean()) stopped.countDown();
                return null;
            })) {
                client.sendAsync(request(room, "/speak", SCENE, first), TEXT);
                check(entered.await(5, TimeUnit.SECONDS), "start before close");
            }
            check(stopped.getCount() == 0, "generation survived server shutdown");
            System.out.println("OK shutdown waits for cancellation");
        }
    }

    private static HttpRequest request(VoiceRoom room, String path, String json, UUID id) {
        return HttpRequest.newBuilder(URI.create(room.origin() + path)).timeout(Duration.ofSeconds(10))
                .header("X-Request-Id", id.toString()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
    }

    private static void checkWave() throws Exception {
        check(VoiceRoom.wav(new Media.Audio(new float[0], 24000, 1)) == null, "empty audio");
        check(VoiceRoom.wav(new Media.Audio(new float[10], 24000, 1)) == null, "silent audio");
        byte[] wav = VoiceRoom.wav(new Media.Audio(new float[] {-1f, 0, 0.25f, 1f}, 24000, 1));
        try (var stream = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wav))) {
            check(stream.getFrameLength() == 4 && stream.getFormat().getSampleRate() == 24000, "WAV length and rate");
            var pcm = ByteBuffer.wrap(stream.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
            for (int value : new int[] {-32768, 0, 8192, 32767}) check(pcm.getShort() == value, "PCM endpoints");
        }
        System.out.println("OK 24 kHz PCM, endpoints, empty and silent audio");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}

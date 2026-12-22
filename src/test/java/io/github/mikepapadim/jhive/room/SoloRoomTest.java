package io.github.mikepapadim.jhive.room;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mikepapadim.jhive.gpu.Swarm;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@QuarkusTest
class SoloRoomTest {

    @TestHTTPResource("/hive")
    URI endpoint;

    @Test
    @Timeout(45)
    void onePlayerCanMoveDrawAndRejoinWithBothModelsOff() throws Exception {
        URI uri = URI.create(endpoint.toString().replaceFirst("^http", "ws"));
        try (var http = HttpClient.newHttpClient()) {
            int id;
            try (var solo = new Browser(http, uri)) {
                id = solo.await("hello").path("id").asInt();
                assertEquals("off", solo.await("llm").path("state").asString());
                solo.onlyPlayer(id, p -> !p.path("active").asBoolean());
                assertFalse(isEqualsSign(solo.frame()), "expected the initial swarm");

                solo.send("{\"t\":\"move\",\"x\":0.5,\"y\":0.25,\"down\":true}");
                solo.onlyPlayer(id, p -> p.path("active").asBoolean() && p.path("down").asBoolean()
                        && p.path("x").asDouble() == 0.5 && p.path("y").asDouble() == 0.25);
                solo.send("{\"t\":\"move\",\"x\":1.5,\"y\":0.75,\"push\":true,\"down\":true}");
                solo.onlyPlayer(id, p -> p.path("down").asBoolean() && p.path("x").asDouble() == 1.5 && p.path("y").asDouble() == 0.75);
                solo.send("{\"t\":\"move\",\"active\":false}");

                solo.send("{\"t\":\"chat\",\"text\":\"spin like a galaxy\"}");
                assertEquals("spin like a galaxy", solo.await("chat").path("text").asString());
                solo.await("busy");
                solo.send("{\"t\":\"doodle\",\"strokes\":[[0.1,0.2,0.9,0.2],[0.1,0.8,0.9,0.8]]}");
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                while (!isEqualsSign(solo.frame())) {
                    assertTrue(System.nanoTime() < deadline, "the swarm never formed the drawing");
                }
            }

            try (var back = new Browser(http, uri)) {
                int next = back.await("hello").path("id").asInt();
                assertNotEquals(id, next);
                back.send("{\"t\":\"name\",\"name\":\"Returned\"}");
                back.onlyPlayer(next, p -> p.path("name").asString().equals("Returned"));
                back.frame();
            }
        }
    }

    // A tall equals sign fits to 62% of the field height. Both bars are outside
    // the initial word. Ignore speed (the second plane) and allow 12 px of drift.
    private static boolean isEqualsSign(byte[] frame) {
        int top = Math.round(Swarm.HEIGHT * 0.19f);
        return hasBar(frame, top) && hasBar(frame, Swarm.HEIGHT - top);
    }

    private static boolean hasBar(byte[] density, int row) {
        int litColumns = 0;
        for (int x = Swarm.WIDTH / 4; x < Swarm.WIDTH * 3 / 4; x++) {
            for (int y = row - 12; y <= row + 12; y++) {
                if (Byte.toUnsignedInt(density[y * Swarm.WIDTH + x]) >= 172) {
                    litColumns++;
                    break;
                }
            }
        }
        return litColumns > Swarm.WIDTH / 3;
    }

    private static final class Browser implements WebSocket.Listener, AutoCloseable {
        private static final JsonMapper JSON = JsonMapper.builder().build();
        private final WebSocket socket;
        private final StringBuilder text = new StringBuilder();
        private final ByteArrayOutputStream binary = new ByteArrayOutputStream();
        private final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        private final BlockingQueue<byte[]> frames = new LinkedBlockingQueue<>(2);
        private final CompletableFuture<Void> closed = new CompletableFuture<>();

        Browser(HttpClient http, URI uri) {
            socket = http.newWebSocketBuilder().buildAsync(uri, this).orTimeout(10, TimeUnit.SECONDS).join();
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence part, boolean last) {
            text.append(part);
            if (last) {
                messages.add(JSON.readTree(text.toString()));
                text.setLength(0);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer part, boolean last) {
            byte[] bytes = new byte[part.remaining()];
            part.get(bytes);
            binary.writeBytes(bytes);
            if (last) {
                frames.offer(binary.toByteArray());
                binary.reset();
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            closed.complete(null);
            return null;
        }

        void send(String json) {
            socket.sendText(json, true).orTimeout(5, TimeUnit.SECONDS).join();
        }

        JsonNode await(String type) throws InterruptedException {
            return await(type, m -> true);
        }

        void onlyPlayer(int id, Predicate<JsonNode> check) throws InterruptedException {
            await("tick", m -> {
                var players = m.path("players");
                return players.size() == 1 && players.get(0).path("id").asInt() == id && check.test(players.get(0));
            });
        }

        private JsonNode await(String type, Predicate<JsonNode> check) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                var message = messages.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (message != null && message.path("t").asString().equals(type) && check.test(message)) {
                    return message;
                }
            }
            throw new AssertionError("no matching " + type + " in the solo room");
        }

        byte[] frame() throws Exception {
            byte[] compressed = frames.poll(10, TimeUnit.SECONDS);
            assertNotNull(compressed, "no live frame");
            try (var input = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
                byte[] planes = input.readAllBytes();
                assertEquals(2 * Swarm.PIXELS, planes.length);
                return planes;
            }
        }

        @Override
        public void close() {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "leaving").thenCompose(ws -> closed)
                        .orTimeout(5, TimeUnit.SECONDS).join();
            } finally {
                socket.abort();
            }
        }
    }
}

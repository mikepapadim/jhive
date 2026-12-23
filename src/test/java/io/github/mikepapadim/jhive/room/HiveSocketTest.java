package io.github.mikepapadim.jhive.room;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mikepapadim.jhive.gpu.Swarm;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.websockets.next.WebSocketConnection;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class HiveSocketTest {

    @TestHTTPResource("/hive")
    URI endpoint;
    @Inject
    HiveSocket sockets;
    @Inject
    Hive hive;

    private final List<WebSocket> opened = new ArrayList<>();

    private static final class Browser implements WebSocket.Listener {
        final BlockingQueue<String> texts = new LinkedBlockingQueue<>();
        final BlockingQueue<byte[]> frames = new LinkedBlockingQueue<>();
        private final StringBuilder text = new StringBuilder();
        private final java.io.ByteArrayOutputStream binary = new java.io.ByteArrayOutputStream();

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                texts.add(text.toString());
                text.setLength(0);
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            byte[] part = new byte[data.remaining()];
            data.get(part);
            binary.writeBytes(part);
            if (last) {
                frames.add(binary.toByteArray());
                binary.reset();
            }
            socket.request(1);
            return null;
        }

        String await(Predicate<String> wanted) throws InterruptedException {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < end) {
                String next = texts.poll(1, TimeUnit.SECONDS);
                if (next != null && wanted.test(next)) {
                    return next;
                }
            }
            throw new AssertionError("no such message");
        }
    }

    private WebSocket connect(Browser browser) {
        var socket = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create(endpoint.toString().replaceFirst("^http", "ws")), browser).join();
        opened.add(socket);
        return socket;
    }

    /** Also after a failure, because other tests expect an empty room. */
    @AfterEach
    void disconnect() {
        opened.forEach(WebSocket::abort);
    }

    @Test
    void framesArriveAndPlayersSeeEachOther() throws Exception {
        var ada = new Browser();
        var duke = new Browser();
        var a = connect(ada);
        var d = connect(duke);
        a.sendText("{\"t\":\"name\",\"name\":\"Ada\"}", true).join();
        a.sendText("{\"t\":\"move\",\"x\":0.5,\"y\":0.25,\"down\":true}", true).join();
        String tick = duke.await(m -> m.contains("\"tick\"") && m.contains("\"Ada\"") && m.contains("0.25"));
        assertTrue(tick.contains("\"down\":true"), tick);
        byte[] frame = duke.frames.poll(10, TimeUnit.SECONDS);
        assertEquals(Swarm.PIXELS * 2, new InflaterInputStream(new ByteArrayInputStream(frame)).readAllBytes().length);
        a.sendText("{\"t\":\"chat\",\"text\":\"hello\"}", true).join();
        duke.await(m -> m.contains("\"chat\"") && m.contains("hello"));
        ada.await(m -> m.contains("\"busy\""));
    }

    @Test
    void aChangeWhileABrowserJoinsReachesIt() {
        hive.play(new Scene("calm", "ice", ""));
        var scenes = new ArrayList<String>();
        var connection = (WebSocketConnection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {WebSocketConnection.class}, (proxy, method, args) -> switch (method.getName()) {
            case "id" -> "joining";
            case "sendText" -> {
                if (args[0].toString().contains("\"t\":\"scene\"")) {
                    scenes.add(args[0].toString());
                    if (scenes.size() == 1) {
                        hive.play(new Scene("storm", "ember", ""));
                    }
                }
                yield Uni.createFrom().voidItem();
            }
            case "sendBinary" -> Uni.createFrom().voidItem();
            default -> throw new UnsupportedOperationException(method.getName());
        });
        sockets.open(connection);
        sockets.close(connection);
        assertTrue(scenes.getLast().contains("storm"), scenes.toString());
    }

    @Test
    void saysThatWritingNeedsAGpu() throws Exception {
        var browser = new Browser();
        var socket = connect(browser);
        socket.sendText("{\"t\":\"write\"}", true).join();
        assertTrue(browser.await(m -> m.contains("\"t\":\"writes\"")).contains("\"available\":false"));
    }

    @Test
    void nonsenseDoesNotCloseTheConnection() throws Exception {
        var browser = new Browser();
        var socket = connect(browser);
        for (String junk : new String[] {"", "{", "[]", "null", "42", "{\"t\":\"move\",\"x\":\"NaN\",\"y\":{}}", "{\"t\":\"move\",\"x\":1e99,\"y\":-5}",
            "{\"t\":\"doodle\",\"strokes\":[[1],[],[\"a\",null]]}", "{\"t\":\"doodle\",\"strokes\":7}", "{\"t\":\"teach\",\"label\":99}", "{\"t\":\"name\"}"}) {
            socket.sendText(junk, true).join();
        }
        socket.sendText("{\"t\":\"name\",\"name\":\"Still here\"}", true).join();
        browser.await(m -> m.contains("Still here"));
    }
}

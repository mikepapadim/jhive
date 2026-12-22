package io.github.mikepapadim.jhive.room;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.websockets.next.WebSocketConnection;
import io.smallrye.mutiny.Uni;
import io.vertx.core.buffer.Buffer;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class BroadcastTest {

    private final Broadcast room = new Broadcast(JsonMapper.builder().build());

    // Record sends only on subscription, just like the real WebSocket. Tests control
    // when a slow browser's writes finish without relying on timers or threads.
    private static final class Browser {
        final WebSocketConnection connection;
        final List<Integer> frames = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
        CompletableFuture<Void> write = CompletableFuture.completedFuture(null);

        CompletableFuture<Void> delayWrite() {
            write = new CompletableFuture<>();
            return write;
        }

        Browser(String id) {
            connection = (WebSocketConnection) Proxy.newProxyInstance(WebSocketConnection.class.getClassLoader(),
                    new Class<?>[] {WebSocketConnection.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "id" -> id;
                        case "sendBinary" -> Uni.createFrom().completionStage(() -> {
                            frames.add(((Buffer) args[0]).getInt(0));
                            return write;
                        });
                        case "sendText" -> Uni.createFrom().completionStage(() -> {
                            texts.add((String) args[0]);
                            return write;
                        });
                        default -> throw new AssertionError(method);
                    });
        }
    }

    private Browser join(String id) {
        var browser = new Browser(id);
        room.add(browser.connection);
        return browser;
    }

    private void frame(int number) {
        room.frame(Buffer.buffer().appendInt(number).getBytes());
    }

    // Swap roles so an early return in the broadcast loop fails regardless of map order.
    @ParameterizedTest
    @CsvSource({"a,b", "b,a"})
    void onlyTheSlowBrowserSkipsFramesAndOneCompletionFreesOneSlot(String slowId, String fastId) {
        var slow = join(slowId);
        var fast = join(fastId);
        var first = slow.delayWrite();
        frame(1);
        var second = slow.delayWrite();
        frame(2);
        frame(3);
        assertEquals(List.of(1, 2), slow.frames);
        assertEquals(List.of(1, 2, 3), fast.frames);

        second.complete(null);
        var fourth = slow.delayWrite();
        frame(4);
        frame(5);
        assertEquals(List.of(1, 2, 4), slow.frames);
        assertEquals(List.of(1, 2, 3, 4, 5), fast.frames);
        first.complete(null);
        fourth.complete(null);
    }

    @Test
    void failedWritesReleaseFrameSlotsAndDoNotInterruptOtherBrowsers() {
        var broken = join("broken");
        var healthy = join("healthy");
        broken.write = CompletableFuture.failedFuture(new IOException("closed"));
        room.send(Map.of("t", "tick"));
        frame(1);
        frame(2);
        broken.write = CompletableFuture.completedFuture(null);
        frame(3);

        assertEquals(List.of("{\"t\":\"tick\"}"), healthy.texts);
        assertEquals(healthy.texts, broken.texts);
        assertEquals(List.of(1, 2, 3), healthy.frames);
        assertEquals(healthy.frames, broken.frames);
    }

    @Test
    void removingABrowserStopsBothKindsOfBroadcastEvenWithAPendingWrite() {
        var leaving = join("leaving");
        var staying = join("staying");
        assertEquals(2, room.size());
        var pending = leaving.delayWrite();
        frame(1);
        room.remove(leaving.connection);
        pending.complete(null);
        assertEquals(1, room.size());

        frame(2);
        room.send(Map.of("t", "scene"));
        assertEquals(List.of(1), leaving.frames);
        assertEquals(List.of(), leaving.texts);
        assertEquals(List.of(1, 2), staying.frames);
        assertEquals(List.of("{\"t\":\"scene\"}"), staying.texts);
        room.remove(staying.connection);
        assertEquals(0, room.size());
    }

    @Test
    void aGreetingCanReachJustTheNewBrowserBeforeItJoins() {
        var existing = join("existing");
        var newcomer = new Browser("new");
        room.sendTo(newcomer.connection, Map.of("name", "a\"b"));

        assertEquals(List.of("{\"name\":\"a\\\"b\"}"), newcomer.texts);
        assertEquals(List.of(), existing.texts);
        assertEquals(1, room.size());
    }
}

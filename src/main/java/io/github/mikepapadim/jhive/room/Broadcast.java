package io.github.mikepapadim.jhive.room;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;
import io.quarkus.websockets.next.WebSocketConnection;
import io.vertx.core.buffer.Buffer;
import jakarta.inject.Singleton;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Sends to every open connection. A slow browser misses frames instead of delaying the others. */
@Singleton
public class Broadcast {

    private static final int FRAMES_IN_FLIGHT = 2;

    private record Client(WebSocketConnection connection, AtomicInteger inFlight) {
    }

    private final Counter skipped = Counter.builder("jhive.frames.skipped").description("Frames not sent to browsers that were still receiving").register(Metrics.globalRegistry);
    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    private final JsonMapper json;

    Broadcast(JsonMapper json) {
        this.json = json;
    }

    public void add(WebSocketConnection connection) {
        clients.put(connection.id(), new Client(connection, new AtomicInteger()));
    }

    public void remove(WebSocketConnection connection) {
        clients.remove(connection.id());
    }

    public int size() {
        return clients.size();
    }

    public void send(Object message) {
        if (!clients.isEmpty()) {
            String text = write(message);
            clients.values().forEach(c -> text(c.connection(), text));
        }
    }

    public void sendTo(WebSocketConnection connection, Object message) {
        text(connection, write(message));
    }

    public void frame(byte[] bytes) {
        Buffer buffer = Buffer.buffer(bytes);
        for (Client c : clients.values()) {
            if (c.inFlight().get() >= FRAMES_IN_FLIGHT) {
                skipped.increment();
                continue;
            }
            c.inFlight().incrementAndGet();
            c.connection().sendBinary(buffer).onTermination().invoke(() -> c.inFlight().decrementAndGet()).subscribe().with(ok -> {
            }, gone -> {
            });
        }
    }

    private static void text(WebSocketConnection connection, String text) {
        // A failure means the browser left; its close event cleans up.
        connection.sendText(text).subscribe().with(ok -> {
        }, gone -> {
        });
    }

    private String write(Object message) {
        try {
            return json.writeValueAsString(message);
        } catch (JacksonException e) {
            throw new IllegalArgumentException(e);
        }
    }
}

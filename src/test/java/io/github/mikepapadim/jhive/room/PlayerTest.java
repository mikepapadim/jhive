package io.github.mikepapadim.jhive.room;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PlayerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void sendsWhatThePageExpects() {
        var player = new Player(1, "Ada");
        player.cursor = new Player.Cursor(0.5f, 0.25f, true, true, true);
        assertEquals(JSON.readTree("{\"id\":1,\"hue\":137,\"name\":\"Ada\",\"x\":0.5,\"y\":0.25,\"down\":true,\"active\":true}"),
                JSON.readTree(JSON.writeValueAsString(player)));
    }

    @Test
    void neverMixesTwoMoves() throws InterruptedException {
        var player = new Player(1, "Ada");
        var stop = new AtomicBoolean();
        var hand = Thread.ofPlatform().start(() -> {
            for (int i = 0; !stop.get(); i ^= 1) {
                player.cursor = new Player.Cursor(i, i, i == 1, false, i == 1);
            }
        });
        try {
            for (int i = 0; i < 20_000; i++) {
                var sent = JSON.readTree(JSON.writeValueAsString(player));
                assertEquals(sent.path("x").asDouble() == 1, sent.path("down").asBoolean(), sent.toString());
                assertEquals(sent.path("x").asDouble() == 1, sent.path("active").asBoolean(), sent.toString());
            }
        } finally {
            stop.set(true);
            hand.join();
        }
    }
}

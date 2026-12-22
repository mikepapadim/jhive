package io.github.mikepapadim.jhive.room;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** One browser. The socket's thread writes the cursor; the swarm's thread reads it. */
public final class Player {

    @JsonProperty
    final int id;
    @JsonProperty
    final int hue;
    @JsonProperty
    volatile String name;
    @JsonProperty
    volatile float x;
    @JsonProperty
    volatile float y;
    @JsonProperty
    volatile boolean down;
    @JsonProperty
    volatile boolean active;
    volatile boolean push;
    /** The last doodle, kept so that the player can say what it was. */
    volatile List<float[]> doodle = List.of();

    Player(int id, String name) {
        this.id = id;
        this.name = name;
        // Golden-angle steps keep neighbours' colours apart.
        this.hue = (int) (id * 137.508 % 360);
    }
}

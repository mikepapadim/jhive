package io.github.mikepapadim.jhive.room;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** One browser. The socket's thread writes the cursor; the swarm's thread reads it. */
public final class Player {

    record Cursor(float x, float y, boolean down, @JsonIgnore boolean push, boolean active) {
    }

    @JsonProperty
    final int id;
    @JsonProperty
    final int hue;
    @JsonProperty
    volatile String name;
    /** Replaced as a whole, so that nobody sees a new position with an old button. */
    @JsonUnwrapped
    volatile Cursor cursor = new Cursor(0, 0, false, false, false);
    /** The last doodle, kept so that the player can say what it was. */
    volatile List<float[]> doodle = List.of();

    Player(int id, String name) {
        this.id = id;
        this.name = name;
        // Golden-angle steps keep neighbours' colours apart.
        this.hue = (int) (id * 137.508 % 360);
    }
}

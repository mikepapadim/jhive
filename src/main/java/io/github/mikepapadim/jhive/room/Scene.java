package io.github.mikepapadim.jhive.room;

import java.util.List;

/** What the swarm is doing: a mood, a palette and, briefly, a word to spell. */
public record Scene(String mood, String palette, String text) {

    public static final List<String> MOODS = List.of("calm", "storm", "vortex", "freeze", "scatter", "pulse", "gravity");
    public static final List<String> PALETTES = List.of("ember", "aurora", "ice", "neon", "gold");
    public static final int MAX_TEXT = 10;
    public static final Scene DEFAULT = new Scene("calm", "aurora", "");

    public Scene {
        mood = MOODS.contains(mood) ? mood : "calm";
        palette = PALETTES.contains(palette) ? palette : "aurora";
        text = text == null ? "" : text.strip();
        text = text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
    }
}

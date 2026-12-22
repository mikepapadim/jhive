package io.github.mikepapadim.jhive.room;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SceneTest {

    @Test
    void unknownMoodKeepsThePaletteAndWord() {
        var scene = new Scene("tornado", "gold", "JAVA");
        assertEquals("calm", scene.mood());
        assertEquals("gold", scene.palette());
        assertEquals("JAVA", scene.text());
    }

    @Test
    void unknownPaletteKeepsTheMoodAndWord() {
        var scene = new Scene("vortex", "violet", "JVM");
        assertEquals("vortex", scene.mood());
        assertEquals("aurora", scene.palette());
        assertEquals("JVM", scene.text());
    }

    @Test
    void nullTextMeansNoWord() {
        assertEquals("", new Scene("pulse", "ice", null).text());
    }

    @Test
    void stripsWhitespaceBeforeLimitingTheWordToTwelveCharacters() {
        assertEquals("JAVA ROCKS N", new Scene("storm", "ember", "  JAVA ROCKS NOW!  ").text());
        assertEquals("123456789012", new Scene("calm", "neon", "123456789012").text());
        assertEquals("AI", new Scene("freeze", "ice", "\u2003AI\n").text());
    }
}

package io.github.mikepapadim.jhive.gpu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class StrokeFontTest {

    private static final float EPSILON = 1e-6f;

    @Test
    void everyLetterDigitAndSupportedSymbolHasStrokes() {
        for (char c : "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!*".toCharArray()) {
            assertTrue(StrokeFont.write(String.valueOf(c)).size() > 0, "missing glyph " + c);
        }
    }

    @Test
    void lowercaseAHasTwoLegsAndASeparateCrossbar() {
        var lines = StrokeFont.write("a").lines();
        float centre = Swarm.ASPECT / 2;
        float unit = 0.34f / 6;

        assertEquals(3, lines.size());
        assertArrayEquals(new float[] {centre - 2 * unit, 0.67f, centre, 0.33f}, lines.get(0), EPSILON);
        assertArrayEquals(new float[] {centre, 0.33f, centre + 2 * unit, 0.67f}, lines.get(1), EPSILON);
        assertArrayEquals(new float[] {centre - unit, 0.5f + unit, centre + unit, 0.5f + unit}, lines.get(2), EPSILON);
    }

    @Test
    void exclamationMarkRetainsItsDot() {
        var lines = StrokeFont.write("!").lines();
        float centre = Swarm.ASPECT / 2;

        assertEquals(2, lines.size());
        assertTrue(lines.getFirst()[3] < lines.getLast()[1]);
        assertArrayEquals(new float[] {centre, 0.67f, centre, 0.67f}, lines.getLast(), EPSILON);
    }

    @Test
    void unknownCharacterAdvancesByOneGlyphWithoutDrawing() {
        var adjacent = StrokeFont.write("!!").lines();
        var spaced = StrokeFont.write("!?!").lines();

        assertEquals(4, spaced.size());
        float advance = adjacent.get(2)[0] - adjacent.get(0)[0];
        assertTrue(advance > 0);
        assertEquals(2 * advance, spaced.get(2)[0] - spaced.get(0)[0], EPSILON);
    }

    @Test
    void wideTextFitsTheCentralBandAndIgnoresCase() {
        var word = StrokeFont.write("jHive42");
        var upper = StrokeFont.write("JHIVE42");

        assertArrayEquals(upper.lines().toArray(), word.lines().toArray());
        float left = Float.POSITIVE_INFINITY, right = Float.NEGATIVE_INFINITY;
        for (float[] line : word.lines()) {
            left = Math.min(left, Math.min(line[0], line[2]));
            right = Math.max(right, Math.max(line[0], line[2]));
        }
        assertEquals(Swarm.ASPECT / 2, (left + right) / 2, EPSILON);
        assertEquals(Swarm.ASPECT * 0.54f, right - left, EPSILON);
    }
}

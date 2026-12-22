package io.github.mikepapadim.jhive.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class DoodleTest {

    @Test
    void emptyInputProducesABlankMnistImage() {
        assertArrayEquals(new float[28 * 28], Doodle.rasterise(List.of()));
        assertArrayEquals(new float[28 * 28], Doodle.rasterise(List.of(new float[0])));
    }

    @Test
    void singlePointIsCentredBetweenFourPixels() {
        var image = Doodle.rasterise(List.of(new float[] {3, -7}));

        assertTrue(pixel(image, 13, 13) > 0);
        assertEquals(pixel(image, 13, 13), pixel(image, 14, 14));
        assertEquals(pixel(image, 13, 13), pixel(image, 14, 13));
        assertEquals(pixel(image, 13, 13), pixel(image, 13, 14));
        assertEquals(0, pixel(image, 11, 13));
    }

    @Test
    void framesSeparateStrokesWithoutDrawingAcrossTheGap() {
        var strokes = List.of(new float[] {0, 0, 1, 0}, new float[] {0, 1, 1, 1});

        var image = Doodle.rasterise(strokes);

        // A 20-pixel square centred in 28 pixels has edges at 4 and 24.
        assertEquals(1, pixel(image, 14, 4));
        assertEquals(1, pixel(image, 14, 23));
        assertEquals(0, pixel(image, 14, 14));
        assertEquals(0, pixel(image, 14, 1));
        float edge = pixel(image, 14, 5);
        assertTrue(edge > 0 && edge < 1);
    }

    @Test
    void preservesTheAspectRatioAndOrientationOfAnL() {
        var image = Doodle.rasterise(List.of(new float[] {0, 0, 0, 1, 2, 1}));

        assertEquals(1, pixel(image, 4, 9));
        assertEquals(1, pixel(image, 14, 19));
        assertEquals(0, pixel(image, 4, 4));
        assertEquals(0, pixel(image, 14, 9));
    }

    @Test
    void retracingDoesNotDarkenAntialiasedEdges() {
        float[] stroke = {0, 0, 1, 2, 2, 0};
        assertArrayEquals(Doodle.rasterise(List.of(stroke)), Doodle.rasterise(List.of(stroke, stroke)));
    }

    @Test
    void jitterIsReproducibleWithASeedAndKeepsInkInRange() {
        var strokes = List.of(new float[] {0, 0, 1, 2, 2, 0});
        var image = Doodle.jitter(strokes, new Random(42));

        assertArrayEquals(image, Doodle.jitter(strokes, new Random(42)));
        assertFalse(Arrays.equals(image, Doodle.rasterise(strokes)));
        assertFalse(Arrays.equals(image, Doodle.jitter(strokes, new Random(43))));
        assertEquals(28 * 28, image.length);
        float ink = 0;
        for (float value : image) {
            assertTrue(value >= 0 && value <= 1);
            ink += value;
        }
        assertTrue(ink > 0);
    }

    private static float pixel(float[] image, int x, int y) {
        return image[y * Doodle.SIDE + x];
    }
}

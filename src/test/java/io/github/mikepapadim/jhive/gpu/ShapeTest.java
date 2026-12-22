package io.github.mikepapadim.jhive.gpu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShapeTest {

    @Test
    void longDoodlesAreThinnedToTheSegmentLimitButKeepTheirEnds() {
        var strokes = new ArrayList<float[]>();
        for (int s = 0; s < 40; s++) {
            float[] xy = new float[100];
            for (int i = 0; i < 50; i++) {
                xy[2 * i] = i;
                xy[2 * i + 1] = s;
            }
            strokes.add(xy);
        }
        var shape = Shape.ofStrokes(strokes);
        assertTrue(shape.size() <= Swarm.MAX_SEGMENTS, shape.size() + " segments");
        assertEquals(39, shape.lines().getLast()[3]);
        assertEquals(49, shape.lines().getLast()[2]);
    }

    @Test
    void drawingsThatFitKeepEveryPoint() {
        float[] zigzag = new float[2 * (Swarm.MAX_SEGMENTS + 1)];
        for (int i = 0; i <= Swarm.MAX_SEGMENTS; i++) {
            zigzag[2 * i] = i;
            zigzag[2 * i + 1] = i % 2;
        }
        var shape = Shape.ofStrokes(List.of(zigzag));
        assertEquals(Swarm.MAX_SEGMENTS, shape.size());
        assertTrue(shape.lines().stream().allMatch(l -> l[1] != l[3]));
    }

    @Test
    void asManyDotsAsThereAreSegments() {
        for (int dots : new int[] {511, 512, 513}) {
            assertEquals(Math.min(dots, Swarm.MAX_SEGMENTS), Shape.ofStrokes(java.util.Collections.nCopies(dots, new float[] {0.4f, 0.5f})).size());
        }
    }

    @Test
    void fitCentresAndKeepsProportions() {
        var line = Shape.ofStrokes(List.of(new float[] {0, 0, 2, 1})).fit(0.5f, 0.5f).lines().getFirst();
        assertEquals(0.5f, line[2] - line[0], 1e-5);
        assertEquals(0.25f, line[3] - line[1], 1e-5);
        assertEquals(Swarm.ASPECT / 2, (line[0] + line[2]) / 2, 1e-5);
    }

    @Test
    void aDotSurvives() {
        assertEquals(1, Shape.ofStrokes(List.of(new float[] {0.5f, 0.5f})).fit(1, 1).size());
    }

    @Test
    void fontWritesLettersAndIgnoresTheRest() {
        assertEquals(18, StrokeFont.write("jHive!").size());
        assertEquals(0, StrokeFont.write("???").size());
        assertEquals(0, StrokeFont.write("").size());
    }
}

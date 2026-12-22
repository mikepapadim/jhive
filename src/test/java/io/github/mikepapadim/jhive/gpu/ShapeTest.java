package io.github.mikepapadim.jhive.gpu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

class ShapeTest {

    @Test
    void joinsPointsWithinEachStrokeAndKeepsSinglePointsAsDots() {
        var shape = Shape.ofStrokes(List.of(
                new float[] {1, 2, 3, 4, 5, 6}, new float[0], new float[] {7, 8}));

        assertEquals(3, shape.size());
        assertArrayEquals(new float[] {1, 2, 3, 4}, shape.lines().get(0));
        assertArrayEquals(new float[] {3, 4, 5, 6}, shape.lines().get(1));
        assertArrayEquals(new float[] {7, 8, 7, 8}, shape.lines().get(2));
    }

    @Test
    void constructorTakesAnUnmodifiableSnapshotOfTheFirstSegments() {
        var lines = new ArrayList<float[]>();
        for (int i = 0; i <= Swarm.MAX_SEGMENTS; i++) {
            lines.add(new float[] {i, 0, i, 1});
        }
        var shape = new Shape(lines);
        lines.clear();

        assertEquals(Swarm.MAX_SEGMENTS, shape.size());
        assertEquals(0, shape.lines().getFirst()[0]);
        assertEquals(Swarm.MAX_SEGMENTS - 1, shape.lines().getLast()[0]);
        assertThrows(UnsupportedOperationException.class, () -> shape.lines().clear());
    }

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
    void fitUsesTheHeightLimitAndLeavesTheOriginalUntouched() {
        var shape = Shape.ofStrokes(List.of(new float[] {5, 3, 1, 1}));
        float centre = Swarm.ASPECT / 2;

        var fitted = shape.fit(1, 0.25f);

        assertArrayEquals(new float[] {centre + 0.25f, 0.625f, centre - 0.25f, 0.375f},
                fitted.lines().getFirst(), 1e-6f);
        assertArrayEquals(new float[] {5, 3, 1, 1}, shape.lines().getFirst());
    }

    @Test
    void fitLeavesEmptyShapesEmptyAndCentresADot() {
        assertEquals(0, Shape.ofStrokes(List.of()).fit(1, 1).size());
        var dot = Shape.ofStrokes(List.of(new float[] {-3, 7}));
        float centre = Swarm.ASPECT / 2;

        assertArrayEquals(new float[] {centre, 0.5f, centre, 0.5f}, dot.fit(1, 1).lines().getFirst());
    }

    @Test
    void writesOriginsDeltasAndCumulativeLengthWeightsIncludingDots() {
        var shape = new Shape(List.of(new float[] {3, 0, 0, 4}, new float[] {2, 2, 2, 2}, new float[] {0, 1, 0, 0}));
        var buffer = new FloatArray(shape.size() * SwarmKernels.SEGMENT_STRIDE);

        shape.writeTo(buffer);

        // Each length gets an extra 0.01 so even the dot has a share of the swarm.
        assertArrayEquals(new float[] {
            3, 0, -3, 4, 5.01f / 6.03f,
            2, 2, 0, 0, 5.02f / 6.03f,
            0, 1, 0, -1, 1
        }, buffer.toHeapArray(), 1e-6f);
    }

    @Test
    void fontWritesLettersAndIgnoresTheRest() {
        assertEquals(18, StrokeFont.write("jHive!").size());
        assertEquals(0, StrokeFont.write("???").size());
        assertEquals(0, StrokeFont.write("").size());
    }

    @Test
    void constellationPutsStarsAtTheCorners() {
        // An L drawn with many points.
        var points = new float[80];
        for (int i = 0; i < 40; i++) {
            points[2 * i] = i < 20 ? 0 : (i - 19) / 20f;
            points[2 * i + 1] = i < 20 ? i / 19f : 1;
        }
        var lines = Shape.constellation(List.of(points)).lines();

        assertArrayEquals(new float[] {0, 0, 0, 1}, lines.get(0));
        assertArrayEquals(new float[] {0, 1, 1, 1}, lines.get(1));
        var stars = lines.stream().skip(2).map(l -> l[0] + " " + l[1]).distinct().toList();
        assertEquals(List.of("0.0 0.0", "0.0 1.0", "1.0 1.0"), stars);
    }

    @Test
    void constellationTakesDotsEmptyStrokesAndScribbles() {
        assertEquals(0, Shape.constellation(List.of(new float[0])).size());
        assertArrayEquals(new float[] {3, 4, 3, 4}, Shape.constellation(List.of(new float[] {3, 4})).lines().getFirst());
        var random = new java.util.Random(1);
        var scribble = new float[2000];
        for (int i = 0; i < scribble.length; i++) {
            scribble[i] = random.nextFloat();
        }
        assertTrue(Shape.constellation(List.of(scribble)).size() <= Swarm.MAX_SEGMENTS);
    }

    @Test
    void imageKeepsItsBrightestPixelsAndTheirWeight() {
        var image = new float[28 * 28];
        java.util.Arrays.fill(image, 0.3f);
        image[14 * 28 + 14] = 1;
        var shape = Shape.ofImage(image, 28, 0.8f);

        assertEquals(Swarm.MAX_SEGMENTS, shape.size());
        assertEquals(1, shape.lines().getFirst()[4]);
        assertEquals(0, Shape.ofImage(new float[28 * 28], 28, 0.8f).size());
    }
}

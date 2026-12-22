package io.github.mikepapadim.jhive.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.random.RandomGeneratorFactory;
import org.junit.jupiter.api.Test;

class LearnTest {

    private static final List<float[]> BAR = List.of(new float[] {0.5f, 0.1f, 0.5f, 0.9f});
    private static final List<float[]> BOX = List.of(new float[] {0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f, 0.2f, 0.2f});

    @Test
    void doodlesAreCentredWhereverTheyWereDrawn() {
        float[] here = Doodle.rasterise(BOX);
        float[] there = Doodle.rasterise(List.of(new float[] {0, 0, 0.3f, 0, 0.3f, 0.3f, 0, 0.3f, 0, 0}));
        for (int i = 0; i < here.length; i++) {
            assertEquals(here[i], there[i], 1e-3);
        }
        assertEquals(0, here[0]);
        assertEquals(0, here[14 * Doodle.SIDE + 14], "a box is hollow");
    }

    @Test
    void aDotDoesNotBreakTheRasteriser() {
        float sum = 0;
        for (float v : Doodle.rasterise(List.of(new float[] {0.5f, 0.5f}))) {
            sum += v;
        }
        assertTrue(sum > 1 && Float.isFinite(sum));
    }

    @Test
    void theNetworkLearnsTwoDoodlesFromOneExampleEach() {
        var random = RandomGeneratorFactory.of("L64X128MixRandom").create(1);
        var brain = new Brain(3);
        float[] images = new float[Brain.BATCH * Doodle.PIXELS];
        int[] labels = new int[Brain.BATCH];
        for (int step = 0; step < 15; step++) {
            for (int i = 0; i < Brain.BATCH; i++) {
                labels[i] = 1 + i % 2;
                System.arraycopy(Doodle.jitter(labels[i] == 1 ? BAR : BOX, random), 0, images, i * Doodle.PIXELS, Doodle.PIXELS);
            }
            brain.train(images, labels);
        }
        assertTrue(brain.think(Doodle.rasterise(BAR)).probabilities()[1] > 0.8);
        assertTrue(brain.think(Doodle.rasterise(BOX)).probabilities()[2] > 0.8);
    }
}

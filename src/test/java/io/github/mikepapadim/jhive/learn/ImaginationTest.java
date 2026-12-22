package io.github.mikepapadim.jhive.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.random.RandomGeneratorFactory;
import org.junit.jupiter.api.Test;

class ImaginationTest {

    @Test
    void imaginesTheShapeItLearnedForEachClass() {
        var random = RandomGeneratorFactory.of("L64X128MixRandom").create(1);
        var shapes = List.of(
                Doodle.rasterise(List.of(new float[] {0, 0, 0, 1})),
                Doodle.rasterise(List.of(new float[] {0, 0, 1, 0})));
        var imagination = new Imagination(2);
        float[] images = new float[32 * Doodle.PIXELS];
        int[] labels = new int[32];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = i % 2;
            System.arraycopy(shapes.get(labels[i]), 0, images, i * Doodle.PIXELS, Doodle.PIXELS);
        }
        for (int step = 0; step < 150; step++) {
            imagination.train(images, labels, 1 - step / 150f, random);
        }

        for (int label = 0; label < 2; label++) {
            // Each picture starts from other noise, and now and then one goes wrong.
            int right = 0;
            for (int i = 0; i < 5; i++) {
                var frames = imagination.imagine(label, random);
                assertEquals(Imagination.FRAMES, frames.size());
                float[] result = frames.getLast();
                right += distance(result, shapes.get(label)) < 0.5 * distance(result, shapes.get(1 - label)) ? 1 : 0;
            }
            assertTrue(right >= 3, right + " of 5 pictures show class " + label);
        }
    }

    private static double distance(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += (a[i] - b[i]) * (a[i] - b[i]);
        }
        return Math.sqrt(sum);
    }
}

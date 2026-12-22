package io.github.mikepapadim.jhive.learn;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.Conv2d;
import ai.beestream.jitnn.nn.Flatten;
import ai.beestream.jitnn.nn.Linear;
import ai.beestream.jitnn.nn.MaxPool2d;
import ai.beestream.jitnn.nn.ReLU;
import ai.beestream.jitnn.nn.Sequential;
import ai.beestream.jitnn.nn.optim.Adam;

/** A small CNN over 28x28 doodles. Owned by one thread, as jitNN requires for training. */
public final class Brain {

    public static final int BATCH = 64;
    /** Feature maps of the first layer, each 14x14. */
    public static final int MAPS = 8;
    public static final int MAP_SIDE = 14;

    /** Class probabilities and the first layer's feature maps. */
    public record Thought(float[] probabilities, float[] maps) {
    }

    private final int classes;
    private final Sequential eye = new Sequential(new Conv2d(1, MAPS, 3, 1, 1, 1), new ReLU(), new MaxPool2d(2));
    private final Sequential mind;
    private final Adam eyeOptimiser;
    private final Adam mindOptimiser;

    public Brain(int classes) {
        this.classes = classes;
        mind = new Sequential(
                new Conv2d(MAPS, 24, 3, 1, 1, 2), new ReLU(), new MaxPool2d(2), new Flatten(),
                new Linear(24 * 7 * 7, 64, 3), new ReLU(), new Linear(64, classes, 4));
        eyeOptimiser = new Adam(eye.parameters(), 2e-3f);
        mindOptimiser = new Adam(mind.parameters(), 2e-3f);
    }

    /** One optimiser step on {@link #BATCH} images; returns the loss. */
    public float train(float[] images, int[] labels) {
        Tensor x = Tensor.of(images, BATCH, 1, Doodle.SIDE, Doodle.SIDE);
        Tensor loss = F.crossEntropy(mind.forward(eye.forward(x)), Tensor.of(labels, BATCH));
        loss.backward();
        eyeOptimiser.step();
        mindOptimiser.step();
        float value = loss.item();
        eyeOptimiser.zeroGrad();
        mindOptimiser.zeroGrad();
        return value;
    }

    public Thought think(float[] image) {
        Tensor maps = Grad.inference(() -> eye.forward(Tensor.of(image, 1, 1, Doodle.SIDE, Doodle.SIDE)));
        float[] features = maps.toFloatArray();
        Tensor logits = Grad.inference(() -> mind.forward(Tensor.of(features, 1, MAPS, MAP_SIDE, MAP_SIDE)));
        return new Thought(softmax(logits.toFloatArray(), 0), features);
    }

    /** Fraction of the images, a multiple of {@link #BATCH}, that are classified correctly. */
    public float accuracy(float[] images, int[] labels) {
        int correct = 0;
        for (int start = 0; start < labels.length; start += BATCH) {
            float[] x = java.util.Arrays.copyOfRange(images, start * Doodle.PIXELS, (start + BATCH) * Doodle.PIXELS);
            float[] logits = Grad.inference(() -> mind.forward(eye.forward(Tensor.of(x, BATCH, 1, Doodle.SIDE, Doodle.SIDE)))).toFloatArray();
            for (int i = 0; i < BATCH; i++) {
                int best = 0;
                for (int c = 1; c < classes; c++) {
                    if (logits[i * classes + c] > logits[i * classes + best]) {
                        best = c;
                    }
                }
                correct += best == labels[start + i] ? 1 : 0;
            }
        }
        return (float) correct / labels.length;
    }

    private float[] softmax(float[] logits, int from) {
        float max = Float.NEGATIVE_INFINITY;
        for (int c = 0; c < classes; c++) {
            max = Math.max(max, logits[from + c]);
        }
        float[] p = new float[classes];
        float sum = 0;
        for (int c = 0; c < classes; c++) {
            sum += p[c] = (float) Math.exp(logits[from + c] - max);
        }
        for (int c = 0; c < classes; c++) {
            p[c] /= sum;
        }
        return p;
    }
}

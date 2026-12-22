package io.github.mikepapadim.jhive.learn;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.JitnnRuntime;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.Linear;
import ai.beestream.jitnn.nn.ReLU;
import ai.beestream.jitnn.nn.Sequential;
import ai.beestream.jitnn.nn.optim.Adam;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * A small diffusion model over 28x28 doodles. It learns to see the picture in a noisy copy of it, so
 * it can start from pure noise and clean that up, step by step, into a picture nobody drew.
 * Owned by one thread, like {@link Brain}.
 */
public final class Imagination {

    /** Pictures in one imagined sequence, from almost pure noise to the result. */
    public static final int FRAMES = 24;
    private static final int WAVES = 8;
    private static final float RATE = 2e-3f;
    /** How much to exaggerate what the class adds to the picture. Higher is clearer, with less variety. */
    private static final float GUIDANCE = 3;
    /** Images trained without their class, so that the network also knows what a picture looks like in general. */
    private static final float UNNAMED = 0.1f;
    private static final int NOBODY = -1;

    private final int classes;
    private final int inputs;
    private final Sequential net;
    private final Adam optimiser;

    public Imagination(int classes) {
        this.classes = classes;
        inputs = Doodle.PIXELS + classes + 2 * WAVES;
        // Half the width on the CPU, where training shares the cores with the swarm.
        int width = JitnnRuntime.onCuda() || JitnnRuntime.onMetal() ? 512 : 256;
        net = new Sequential(new Linear(inputs, width, 5), new ReLU(), new Linear(width, width, 6), new ReLU(), new Linear(width, Doodle.PIXELS, 7));
        optimiser = new Adam(net.parameters(), RATE);
    }

    /**
     * One optimiser step: hides each image in a random amount of noise and asks for the image back.
     * {@code left} is the share of the training still to do; the steps get smaller towards the end.
     */
    public float train(float[] images, int[] labels, float left, RandomGenerator random) {
        optimiser.setLearningRate(RATE * (0.02f + 0.98f * (1 - (float) Math.cos(Math.PI * left)) / 2));
        int batch = labels.length;
        float[] noisy = new float[batch * inputs];
        float[] clean = new float[batch * Doodle.PIXELS];
        for (int i = 0; i < batch; i++) {
            float t = random.nextFloat();
            for (int p = 0; p < Doodle.PIXELS; p++) {
                float v = 2 * images[i * Doodle.PIXELS + p] - 1;
                clean[i * Doodle.PIXELS + p] = v;
                noisy[i * inputs + p] = t * v + (1 - t) * (float) random.nextGaussian();
            }
            describe(noisy, i * inputs + Doodle.PIXELS, random.nextFloat() < UNNAMED ? NOBODY : labels[i], t);
        }
        Tensor loss = F.mseLoss(net.forward(Tensor.of(noisy, batch, inputs)), Tensor.of(clean, batch, Doodle.PIXELS));
        loss.backward();
        optimiser.step();
        // jitNN is lazy: reading the loss runs this step now instead of queueing it.
        float value = loss.item();
        optimiser.zeroGrad();
        return value;
    }

    /** Starts from noise and walks towards what the network sees in it; one image, 0 to 1, for each step. */
    public List<float[]> imagine(int label, RandomGenerator random) {
        float[] x = new float[Doodle.PIXELS];
        for (int p = 0; p < x.length; p++) {
            x[p] = (float) random.nextGaussian();
        }
        var frames = new ArrayList<float[]>();
        for (int step = 0; step < FRAMES; step++) {
            // Twice the same picture, once with its class and once without.
            float[] input = new float[2 * inputs];
            System.arraycopy(x, 0, input, 0, x.length);
            System.arraycopy(x, 0, input, inputs, x.length);
            describe(input, Doodle.PIXELS, label, (float) step / FRAMES);
            describe(input, inputs + Doodle.PIXELS, NOBODY, (float) step / FRAMES);
            float[] seen = Grad.inference(() -> net.forward(Tensor.of(input, 2, inputs))).toFloatArray();
            float[] frame = new float[Doodle.PIXELS];
            for (int p = 0; p < x.length; p++) {
                float named = seen[p], unnamed = seen[Doodle.PIXELS + p];
                float target = Math.clamp(named + GUIDANCE * (named - unnamed), -1f, 1f);
                x[p] += (target - x[p]) / (FRAMES - step);
                frame[p] = Math.clamp((x[p] + 1) / 2, 0f, 1f);
            }
            frames.add(frame);
        }
        return frames;
    }

    /** Tells the network which class it is and how much of the noise is gone. */
    private void describe(float[] input, int at, int label, float t) {
        if (label != NOBODY) {
            input[at + label] = 1;
        }
        for (int w = 0; w < WAVES; w++) {
            double angle = t * Math.PI / 4 * (1 << w);
            input[at + classes + w] = (float) Math.sin(angle);
            input[at + classes + WAVES + w] = (float) Math.cos(angle);
        }
    }
}

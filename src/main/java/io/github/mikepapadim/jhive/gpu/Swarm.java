package io.github.mikepapadim.jhive.gpu;

import java.util.random.RandomGeneratorFactory;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** A particle system that renders itself into a small two-plane frame. Not thread-safe. */
public abstract sealed class Swarm implements AutoCloseable permits GpuSwarm, CpuSwarm {

    public static final int WIDTH = 480;
    public static final int HEIGHT = 270;
    public static final int PIXELS = WIDTH * HEIGHT;
    public static final float ASPECT = (float) WIDTH / HEIGHT;
    public static final int MAX_ATTRACTORS = 32;
    public static final int MAX_SEGMENTS = 512;
    /** The particle count is a multiple of this, so that it divides evenly into GPU work-groups. */
    public static final int GRANULARITY = 1024;

    private static final long SEED = 25;

    protected final int count;
    protected final FloatArray particles;
    protected final FloatArray segments = new FloatArray(MAX_SEGMENTS * SwarmKernels.SEGMENT_STRIDE);
    protected final FloatArray attractors = new FloatArray(MAX_ATTRACTORS * SwarmKernels.ATTRACTOR_STRIDE);
    protected final FloatArray params = new FloatArray(SwarmKernels.PARAMS);
    private int attractorCount;
    private int renewed;
    private int rounds;

    protected Swarm(int requested) {
        count = Math.max(1, Math.ceilDiv(requested, GRANULARITY)) * GRANULARITY;
        particles = new FloatArray(count * 4);
        var random = RandomGeneratorFactory.of("L64X128MixRandom").create(SEED);
        for (int i = 0; i < count; i++) {
            particles.set(i * 4, random.nextFloat() * ASPECT);
            particles.set(i * 4 + 1, random.nextFloat());
            particles.set(i * 4 + 2, 0);
            particles.set(i * 4 + 3, 0);
        }
        segments.init(0);
        attractors.init(0);
        params.init(0);
        // Keeps the picture equally bright whatever the particle count.
        params.set(SwarmKernels.P_EXPOSURE, 6.0f * PIXELS / count / SwarmKernels.SUBSTEPS);
    }

    public final int count() {
        return count;
    }

    /** Sets the coming frame: its length, the time it starts at, and the fraction of speed kept over it. Gravity is
     * the pull of the whole swarm at distance 1. */
    public final void physics(float dt, float time, float drag, float flow, float gravity) {
        params.set(SwarmKernels.P_GRAVITY, gravity);
        params.set(SwarmKernels.P_DT, dt / SwarmKernels.SUBSTEPS);
        params.set(SwarmKernels.P_TIME, time);
        params.set(SwarmKernels.P_DRAG, (float) Math.pow(drag, 1.0 / SwarmKernels.SUBSTEPS));
        params.set(SwarmKernels.P_FLOW, flow);
    }

    /** Starts the next {@code share} of the particles again, each at a random place. */
    public final void renew(float share) {
        int from = renewed;
        int to = Math.min(count, from + Math.round(count * share));
        params.set(SwarmKernels.P_RENEW, from);
        params.set(SwarmKernels.P_RENEW_END, to);
        params.set(SwarmKernels.P_RENEW_SEED, rounds);
        renewed = to % count;
        if (to == count) {
            rounds = (rounds + 1) & 0xFFFF;
        }
    }

    public final void clearAttractors() {
        attractorCount = 0;
        params.set(SwarmKernels.P_ATTRACTORS, 0);
    }

    public final void attract(float x, float y, float strength, float spin) {
        if (attractorCount == MAX_ATTRACTORS) {
            return;
        }
        int b = attractorCount++ * SwarmKernels.ATTRACTOR_STRIDE;
        attractors.set(b, x);
        attractors.set(b + 1, y);
        attractors.set(b + 2, strength);
        attractors.set(b + 3, spin);
        params.set(SwarmKernels.P_ATTRACTORS, attractorCount);
    }

    /** Pulls the swarm onto {@code shape}; an empty shape lets it go. */
    public final void form(Shape shape, float pull) {
        shape.writeTo(segments);
        params.set(SwarmKernels.P_SEGMENTS, shape.size());
        params.set(SwarmKernels.P_PULL, pull);
    }

    /** Advances one step and returns density bytes followed by speed bytes. */
    public abstract byte[] step();

    public abstract String device();

    public abstract boolean gpu();

    /** What solves for gravity. */
    public abstract String solver();

    /** The language TornadoVM compiled this swarm's kernels to. */
    public String language() {
        return "Java";
    }

    /** The source TornadoVM generated for this swarm's kernels, or nothing on the CPU. */
    public String generatedKernel() {
        return "";
    }

    @Override
    public abstract void close();
}

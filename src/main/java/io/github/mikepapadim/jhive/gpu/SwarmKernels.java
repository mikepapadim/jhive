package io.github.mikepapadim.jhive.gpu;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.ByteArray;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/**
 * GPU kernels of the swarm, all written against {@link KernelContext}.
 *
 * <p>World space is x in [0, aspect], y in [0, 1]. A particle is four floats: x, y, vx, vy.
 */
public final class SwarmKernels {

    /** Floats per attractor: x, y, strength, spin. */
    public static final int ATTRACTOR_STRIDE = 4;

    // Slots of the parameter buffer.
    public static final int P_DT = 0;
    public static final int P_DRAG = 1;
    public static final int P_ATTRACTORS = 2;
    public static final int P_HOME = 3;
    public static final int P_TIME = 4;
    public static final int P_FLOW = 5;
    public static final int P_EXPOSURE = 6;
    public static final int PARAMS = 8;

    private SwarmKernels() {
    }

    /** Zeroes the two accumulation planes: particle count and summed speed. */
    public static void clear(KernelContext ctx, IntArray accum) {
        accum.set(ctx.globalIdx, 0);
    }

    /** Integrates one particle and splats it into the accumulation planes. */
    public static void step(KernelContext ctx, FloatArray particles, FloatArray home, FloatArray attractors, FloatArray params, IntArray accum, int width, int height) {
        int i = ctx.globalIdx;
        int p = i * 4;
        float aspect = (float) width / height;
        float x = particles.get(p);
        float y = particles.get(p + 1);
        float vx = particles.get(p + 2);
        float vy = particles.get(p + 3);
        float dt = params.get(P_DT);
        float time = params.get(P_TIME);
        float flow = params.get(P_FLOW);

        // Slow, divergence-free background flow keeps the swarm alive when nobody touches it.
        float ax = flow * TornadoMath.sin(y * 9.0f + time * 0.31f) * TornadoMath.cos(x * 5.0f - time * 0.17f);
        float ay = -flow * TornadoMath.cos(y * 9.0f + time * 0.31f) * TornadoMath.sin(x * 5.0f - time * 0.17f);

        int count = (int) params.get(P_ATTRACTORS);
        for (int a = 0; a < count; a++) {
            int b = a * ATTRACTOR_STRIDE;
            float dx = attractors.get(b) - x;
            float dy = attractors.get(b + 1) - y;
            float inv = 1.0f / (dx * dx + dy * dy + 0.004f);
            float strength = attractors.get(b + 2) * inv;
            float spin = attractors.get(b + 3) * inv;
            ax += dx * strength - dy * spin;
            ay += dy * strength + dx * spin;
        }

        // Spring towards the shape the room is drawing.
        float pull = params.get(P_HOME);
        ax += (home.get(i * 2) - x) * pull;
        ay += (home.get(i * 2 + 1) - y) * pull;

        float drag = params.get(P_DRAG);
        vx = (vx + ax * dt) * drag;
        vy = (vy + ay * dt) * drag;
        x += vx * dt;
        y += vy * dt;

        if (x < 0.0f) {
            x = -x;
            vx = -vx;
        }
        if (x > aspect) {
            x = 2.0f * aspect - x;
            vx = -vx;
        }
        if (y < 0.0f) {
            y = -y;
            vy = -vy;
        }
        if (y > 1.0f) {
            y = 2.0f - y;
            vy = -vy;
        }
        // A very fast particle can still be outside after one reflection.
        x = TornadoMath.min(TornadoMath.max(x, 0.0f), aspect);
        y = TornadoMath.min(TornadoMath.max(y, 0.0f), 1.0f);

        particles.set(p, x);
        particles.set(p + 1, y);
        particles.set(p + 2, vx);
        particles.set(p + 3, vy);

        int px = TornadoMath.min((int) (x * height), width - 1);
        int py = TornadoMath.min((int) (y * height), height - 1);
        int cell = py * width + px;
        int speed = (int) (TornadoMath.min(TornadoMath.sqrt(vx * vx + vy * vy), 4.0f) * 64.0f);
        ctx.atomicAdd(accum, cell, 1);
        ctx.atomicAdd(accum, width * height + cell, speed);
    }

    /** Tone-maps the planes into two bytes per pixel: log density and mean speed. */
    public static void resolve(KernelContext ctx, IntArray accum, FloatArray params, ByteArray frame, int pixels) {
        int i = ctx.globalIdx;
        int n = accum.get(i);
        float density = 0.0f;
        float speed = 0.0f;
        if (n > 0) {
            density = TornadoMath.min(TornadoMath.log(1.0f + n * params.get(P_EXPOSURE)) * 52.0f, 255.0f);
            speed = TornadoMath.min((float) accum.get(pixels + i) / n, 255.0f);
        }
        frame.set(i, (byte) (int) density);
        frame.set(pixels + i, (byte) (int) speed);
    }
}

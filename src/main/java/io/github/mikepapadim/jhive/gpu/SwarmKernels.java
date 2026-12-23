package io.github.mikepapadim.jhive.gpu;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.ByteArray;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/**
 * The swarm's GPU kernels, written against {@link KernelContext}.
 *
 * <p>World space is x in [0, aspect], y in [0, 1], y pointing down. A particle is four floats:
 * x, y, vx, vy. The per-particle maths lives in {@link #integrate} so the CPU fallback runs the
 * same code.
 */
public final class SwarmKernels {

    /** Floats per attractor: x, y, strength, spin. */
    public static final int ATTRACTOR_STRIDE = 4;
    /** Floats per segment: x0, y0, dx, dy, and the end of its share of the total length, in (0, 1]. */
    public static final int SEGMENT_STRIDE = 5;

    // Slots of the parameter buffer.
    public static final int P_DT = 0;
    public static final int P_DRAG = 1;
    public static final int P_ATTRACTORS = 2;
    public static final int P_SEGMENTS = 3;
    public static final int P_TIME = 4;
    public static final int P_FLOW = 5;
    public static final int P_EXPOSURE = 6;
    public static final int P_PULL = 7;
    public static final int P_GRAVITY = 8;
    /** The particles from this one up to {@link #P_RENEW_END} start again this frame, at a place that {@link #P_RENEW_SEED} picks. */
    public static final int P_RENEW = 9;
    public static final int P_RENEW_END = 10;
    public static final int P_RENEW_SEED = 11;
    public static final int PARAMS = 12;

    /** Physics steps per frame. */
    public static final int SUBSTEPS = 4;

    /** Speeds are quantised to this many levels before they are summed per pixel. */
    static final int SPEED_LEVELS = 255;
    private static final int SPEED_SHIFT = 20;
    private static final int CELL_MASK = (1 << SPEED_SHIFT) - 1;

    private SwarmKernels() {
    }

    /** Zeroes the accumulation planes: particle count, then summed speed. */
    public static void clear(KernelContext ctx, IntArray accum) {
        accum.set(ctx.globalIdx, 0);
    }

    /** Moves one particle a frame ahead, adding it to every pixel it lands on: that is the motion blur. */
    public static void step(KernelContext ctx, FloatArray particles, FloatArray segments, FloatArray attractors, FloatArray params, FloatArray field,
            IntArray accum, IntArray mass, int width, int height) {
        for (int s = 0; s < SUBSTEPS; s++) {
            int hit = integrate(ctx.globalIdx, particles, segments, attractors, params, field, width, height);
            int cell = hit & CELL_MASK;
            ctx.atomicAdd(accum, cell, 1);
            ctx.atomicAdd(accum, width * height + cell, hit >>> SPEED_SHIFT);
        }
        int p = ctx.globalIdx * 4;
        ctx.atomicAdd(mass, Gravity.cell(particles.get(p), particles.get(p + 1)), 1);
    }

    /** Tone-maps the planes into two bytes per pixel: log density, then mean speed. */
    public static void resolve(KernelContext ctx, IntArray accum, FloatArray params, ByteArray frame, int pixels) {
        int i = ctx.globalIdx;
        int n = accum.get(i);
        frame.set(i, (byte) density(n, params.get(P_EXPOSURE)));
        frame.set(pixels + i, (byte) meanSpeed(accum.get(pixels + i), n));
    }

    static int density(int n, float exposure) {
        return (int) TornadoMath.min(TornadoMath.log(1.0f + n * exposure) * 40.0f, 255.0f);
    }

    static int meanSpeed(int sum, int n) {
        return n > 0 ? sum / n : 0;
    }

    static int cell(int hit) {
        return hit & CELL_MASK;
    }

    static int speed(int hit) {
        return hit >>> SPEED_SHIFT;
    }

    /** Advances particle {@code i}; returns its pixel in the low 20 bits and its speed above them. */
    static int integrate(int i, FloatArray particles, FloatArray segments, FloatArray attractors, FloatArray params, FloatArray field, int width, int height) {
        int p = i * 4;
        float aspect = (float) width / height;
        float x = particles.get(p);
        float y = particles.get(p + 1);
        float vx = particles.get(p + 2);
        float vy = particles.get(p + 3);
        float dt = params.get(P_DT);
        float time = params.get(P_TIME);
        float flow = params.get(P_FLOW);

        // Gravity and drag slowly gather everything on one point, and nothing pushes it apart. New starts refill the world.
        if (i >= (int) params.get(P_RENEW) && i < (int) params.get(P_RENEW_END)) {
            int born = (i + (int) params.get(P_RENEW_SEED) * 0x632BE5AB) * 0x9E3779B1;
            born = (born ^ (born >>> 15)) * 0x85EBCA6B;
            born = born ^ (born >>> 13);
            x = (born & 0xFFFF) / 65536.0f * aspect;
            y = (born >>> 16) / 65536.0f;
            vx = 0.0f;
            vy = 0.0f;
        }

        // Two octaves of a stream-function flow: no sources or sinks, so it does not clump the swarm by itself.
        float sx = x * 5.0f + time * 0.23f;
        float sy = y * 6.0f - time * 0.19f;
        float tx = x * 13.0f - time * 0.41f;
        float ty = y * 12.0f + time * 0.37f;
        float ax = flow * (TornadoMath.sin(sx) * TornadoMath.cos(sy) * 6.0f + TornadoMath.sin(tx) * TornadoMath.cos(ty) * 6.0f);
        float ay = -flow * (TornadoMath.cos(sx) * TornadoMath.sin(sy) * 5.0f + TornadoMath.cos(tx) * TornadoMath.sin(ty) * 6.5f);

        // The pull of all other particles: downhill on the potential they create together.
        float gravity = params.get(P_GRAVITY);
        if (gravity > 0.0f) {
            float h = 1.0f / Gravity.RESOLUTION;
            float slope = gravity * 0.5f * Gravity.RESOLUTION;
            ax -= (Gravity.potential(field, x + h, y) - Gravity.potential(field, x - h, y)) * slope;
            ay -= (Gravity.potential(field, x, y + h) - Gravity.potential(field, x, y - h)) * slope;
        }

        int attractorCount = (int) params.get(P_ATTRACTORS);
        for (int a = 0; a < attractorCount; a++) {
            int b = a * ATTRACTOR_STRIDE;
            float dx = attractors.get(b) - x;
            float dy = attractors.get(b + 1) - y;
            float inv = 1.0f / (dx * dx + dy * dy + 0.006f);
            float strength = attractors.get(b + 2) * inv;
            float spin = attractors.get(b + 3) * inv;
            ax += dx * strength - dy * spin;
            ay += dy * strength + dx * spin;
        }

        // Seven of every eight particles take a place on the shape, spread evenly along its length.
        int segmentCount = (int) params.get(P_SEGMENTS);
        int hash = i * 0x9E3779B1;
        hash = hash ^ (hash >>> 15);
        if (segmentCount > 0 && (hash & 7) != 0) {
            float u = ((hash >>> 8) & 0xFFFF) / 65536.0f;
            int lo = 0;
            int hi = segmentCount - 1;
            for (int k = 0; k < 10; k++) {
                int mid = (lo + hi) / 2;
                if (segments.get(mid * SEGMENT_STRIDE + 4) > u) {
                    hi = mid;
                } else {
                    lo = TornadoMath.min(mid + 1, hi);
                }
            }
            int s = lo * SEGMENT_STRIDE;
            int hash2 = hash * 0x85EBCA6B;
            hash2 = hash2 ^ (hash2 >>> 13);
            float along = (hash2 & 0xFFF) / 4096.0f;
            float angle = ((hash2 >>> 12) & 0x3FF) * 0.0061359f;
            float r = ((hash2 >>> 22) & 0x3FF) / 1024.0f;
            float spread = 0.011f * r * r;
            float hx = segments.get(s) + segments.get(s + 2) * along + TornadoMath.cos(angle) * spread;
            float hy = segments.get(s + 1) + segments.get(s + 3) * along + TornadoMath.sin(angle) * spread;
            float pull = params.get(P_PULL);
            ax += (hx - x) * pull;
            ay += (hy - y) * pull;
        }

        float drag = params.get(P_DRAG);
        vx = (vx + ax * dt) * drag;
        vy = (vy + ay * dt) * drag;
        x += vx * dt;
        y += vy * dt;

        if (x < 0.0f || x > aspect) {
            vx = -vx;
            x = x < 0.0f ? -x : 2.0f * aspect - x;
        }
        if (y < 0.0f || y > 1.0f) {
            vy = -vy;
            y = y < 0.0f ? -y : 2.0f - y;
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
        int speed = (int) TornadoMath.min(TornadoMath.sqrt(vx * vx + vy * vy) * 160.0f, (float) SPEED_LEVELS);
        return (speed << SPEED_SHIFT) | (py * width + px);
    }
}

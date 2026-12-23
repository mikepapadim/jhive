package io.github.mikepapadim.jhive.gpu;

import java.lang.foreign.MemorySegment;
import java.util.stream.IntStream;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** The same physics on the host, for machines without a GPU. Meant for far fewer particles. */
public final class CpuSwarm extends Swarm {

    private static final int CHUNK = 1024;
    private final int[] hits;
    private final float[] green = Gravity.greensFunction();
    private final FloatArray field = new FloatArray(2 * Gravity.CELLS);

    public CpuSwarm(int requested) {
        super(requested);
        hits = new int[count * SwarmKernels.SUBSTEPS];
        field.init(0);
        warmUp();
    }

    /**
     * Shows the JIT compiler every branch of the kernel before the first frame. Otherwise shapes, gravity, attractors
     * and bounces each invalidate the compiled code when they first appear. After too many recompilations HotSpot
     * leaves a trap that never asks for another, and every particle falls back to the interpreter (JDK-8374307).
     */
    private static void warmUp() {
        // JSON parsing loads the JDK's class for heap segments, which discards code compiled while only native ones existed.
        MemorySegment.ofArray(new char[1]);
        int n = 256;
        var particles = new FloatArray(n * 4);
        var segments = new FloatArray(MAX_SEGMENTS * SwarmKernels.SEGMENT_STRIDE);
        var attractors = new FloatArray(MAX_ATTRACTORS * SwarmKernels.ATTRACTOR_STRIDE);
        var params = new FloatArray(SwarmKernels.PARAMS);
        var field = new FloatArray(2 * Gravity.CELLS);
        segments.init(0);
        attractors.init(0);
        params.init(0);
        field.init(0);
        for (int s = 0; s < 4; s++) {
            segments.set(s * SwarmKernels.SEGMENT_STRIDE + 4, (s + 1) / 4f);
        }
        params.set(SwarmKernels.P_DT, 0.01f);
        params.set(SwarmKernels.P_DRAG, 1);
        for (int round = 0; round < 400; round++) {
            params.set(SwarmKernels.P_GRAVITY, round & 1);
            params.set(SwarmKernels.P_ATTRACTORS, (round >> 1 & 1) * 3);
            params.set(SwarmKernels.P_SEGMENTS, (round >> 2 & 1) * 4);
            params.set(SwarmKernels.P_RENEW_END, round >> 3 & 1);
            for (int i = 0; i < n; i++) {
                // Half of them start fast enough to leave the world on one of its four sides.
                float speed = (i & 1) * 200;
                particles.set(i * 4, ASPECT / 2);
                particles.set(i * 4 + 1, 0.5f);
                particles.set(i * 4 + 2, (i & 2) == 0 ? speed : -speed);
                particles.set(i * 4 + 3, (i & 4) == 0 ? speed : -speed);
                SwarmKernels.integrate(i, particles, segments, attractors, params, field, WIDTH, HEIGHT);
            }
        }
    }

    @Override
    public byte[] step() {
        gravitate();
        int[] accum = new int[PIXELS * 2];
        advance();
        for (int hit : hits) {
            accum[SwarmKernels.cell(hit)]++;
            accum[PIXELS + SwarmKernels.cell(hit)] += SwarmKernels.speed(hit);
        }
        byte[] frame = new byte[PIXELS * 2];
        float exposure = params.get(SwarmKernels.P_EXPOSURE);
        IntStream.range(0, HEIGHT).parallel().forEach(row -> {
            for (int i = row * WIDTH; i < (row + 1) * WIDTH; i++) {
                frame[i] = (byte) SwarmKernels.density(accum[i], exposure);
                frame[PIXELS + i] = (byte) SwarmKernels.meanSpeed(accum[PIXELS + i], accum[i]);
            }
        });
        return frame;
    }

    private void gravitate() {
        float[] cells = new float[2 * Gravity.CELLS];
        if (params.get(SwarmKernels.P_GRAVITY) > 0) {
            for (int i = 0; i < count; i++) {
                cells[2 * Gravity.cell(particles.get(i * 4), particles.get(i * 4 + 1))] += 1.0f / count;
            }
            Gravity.solve(cells, green);
            for (int i = 0; i < cells.length; i++) {
                field.set(i, cells[i]);
            }
        }
    }

    /** Takes all substeps of a particle at once: they depend on no other particle, as gravity changes once a frame. */
    private void advance() {
        IntStream.range(0, Math.ceilDiv(count, CHUNK)).parallel().forEach(chunk -> {
            int end = Math.min(count, (chunk + 1) * CHUNK);
            for (int i = chunk * CHUNK; i < end; i++) {
                for (int s = 0; s < SwarmKernels.SUBSTEPS; s++) {
                    hits[i * SwarmKernels.SUBSTEPS + s] = SwarmKernels.integrate(i, particles, segments, attractors, params, field, WIDTH, HEIGHT);
                }
            }
        });
    }

    @Override
    public String device() {
        return "CPU, " + Runtime.getRuntime().availableProcessors() + " threads";
    }

    @Override
    public boolean gpu() {
        return false;
    }

    @Override
    public String solver() {
        return "Java FFT";
    }

    @Override
    public void close() {
        // Nothing outside the heap to release.
    }
}

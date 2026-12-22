package io.github.mikepapadim.jhive.gpu;

import java.util.stream.IntStream;

/** The same physics on the host, for machines without a GPU. Meant for far fewer particles. */
public final class CpuSwarm extends Swarm {

    private static final int CHUNK = 4096;
    private final int[] hits;

    public CpuSwarm(int requested) {
        super(requested);
        hits = new int[count];
    }

    @Override
    public byte[] step() {
        int[] accum = new int[PIXELS * 2];
        for (int s = 0; s < SwarmKernels.SUBSTEPS; s++) {
            advance();
            for (int hit : hits) {
                accum[SwarmKernels.cell(hit)]++;
                accum[PIXELS + SwarmKernels.cell(hit)] += SwarmKernels.speed(hit);
            }
        }
        byte[] frame = new byte[PIXELS * 2];
        float exposure = params.get(SwarmKernels.P_EXPOSURE);
        for (int i = 0; i < PIXELS; i++) {
            frame[i] = (byte) SwarmKernels.density(accum[i], exposure);
            frame[PIXELS + i] = (byte) SwarmKernels.meanSpeed(accum[PIXELS + i], accum[i]);
        }
        return frame;
    }

    private void advance() {
        IntStream.range(0, Math.ceilDiv(count, CHUNK)).parallel().forEach(chunk -> {
            int end = Math.min(count, (chunk + 1) * CHUNK);
            for (int i = chunk * CHUNK; i < end; i++) {
                hits[i] = SwarmKernels.integrate(i, particles, segments, attractors, params, WIDTH, HEIGHT);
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
    public void close() {
        // Nothing outside the heap to release.
    }
}

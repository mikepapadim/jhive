package io.github.mikepapadim.jhive.gpu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class SwarmTest {

    @Test
    void countIsRoundedUpToWholeWorkGroups() {
        assertEquals(1024, new CpuSwarm(1).count());
        assertEquals(1024, new CpuSwarm(1024).count());
        assertEquals(1_000_448, new CpuSwarm(1_000_000).count());
    }

    @Test
    void particlesSettleOnTheShape() {
        var swarm = new CpuSwarm(16_384);
        swarm.form(new Shape(java.util.List.of(new float[] {0.4f, 0.5f, 1.4f, 0.5f})), 42f);
        for (int i = 0; i < 120; i++) {
            swarm.physics(1 / 30f, i / 30f, 0.86f, 0);
            swarm.step();
        }
        int near = 0;
        for (int i = 0; i < swarm.count(); i++) {
            near += Math.abs(swarm.particles.get(i * 4 + 1) - 0.5f) < 0.02f ? 1 : 0;
        }
        assertTrue(near > swarm.count() * 0.85, near + " of " + swarm.count());
    }

    @Test
    void violentForcesNeverPushParticlesOutOfTheWorld() {
        var swarm = new CpuSwarm(4096);
        for (int i = 0; i < 60; i++) {
            swarm.clearAttractors();
            for (int a = 0; a < Swarm.MAX_ATTRACTORS + 5; a++) {
                swarm.attract(a * 0.05f, 0.5f, a % 2 == 0 ? 50 : -50, 20);
            }
            swarm.physics(1 / 30f, i / 30f, 0.99f, 1);
            swarm.step();
        }
        for (int i = 0; i < swarm.count(); i++) {
            float x = swarm.particles.get(i * 4), y = swarm.particles.get(i * 4 + 1);
            assertTrue(x >= 0 && x <= Swarm.ASPECT && y >= 0 && y <= 1, x + ", " + y);
        }
    }

    /** Runs with -Dgroups=gpu: both engines share the maths, so their pictures must agree. */
    @Test
    @Tag("gpu")
    void gpuAndCpuDrawTheSamePicture() {
        try (var gpu = new GpuSwarm(65_536); var cpu = new CpuSwarm(65_536)) {
            byte[] g = null, c = null;
            for (int i = 0; i < 5; i++) {
                for (Swarm s : new Swarm[] {gpu, cpu}) {
                    s.clearAttractors();
                    s.attract(0.9f, 0.4f, 0.4f, 0.2f);
                    s.form(StrokeFont.write("GPU"), 42f);
                    s.physics(1 / 30f, i / 30f, 0.9f, 0.1f);
                }
                g = gpu.step();
                c = cpu.step();
            }
            // Rounding differs in the last bit, which moves a few particles to a neighbouring pixel.
            int different = 0;
            long sumG = 0, sumC = 0;
            for (int i = 0; i < Swarm.PIXELS; i++) {
                sumG += g[i] & 0xFF;
                sumC += c[i] & 0xFF;
                different += g[i] != c[i] ? 1 : 0;
            }
            assertTrue(sumC > 0);
            assertEquals(1.0, (double) sumG / sumC, 0.001);
            assertTrue(different < Swarm.PIXELS / 50, different + " pixels differ");
        }
    }
}

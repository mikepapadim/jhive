package io.github.mikepapadim.jhive.gpu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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
            swarm.physics(1 / 30f, i / 30f, 0.86f, 0, 0);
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
            swarm.physics(1 / 30f, i / 30f, 0.99f, 1, 5);
            swarm.step();
        }
        for (int i = 0; i < swarm.count(); i++) {
            float x = swarm.particles.get(i * 4), y = swarm.particles.get(i * 4 + 1);
            assertTrue(x >= 0 && x <= Swarm.ASPECT && y >= 0 && y <= 1, x + ", " + y);
        }
    }

    @Test
    void theFftSolvesForTheSamePotentialAsAddingUpPairs() {
        float[] field = new float[2 * Gravity.CELLS];
        field[2 * (40 * Gravity.COLS + 200)] = 0.75f;
        field[2 * (100 * Gravity.COLS + 20)] = 0.25f;
        Gravity.solve(field, Gravity.greensFunction());
        for (int[] at : new int[][] {{0, 0}, {60, 100}, {127, 227}, {40, 200}}) {
            double expected = 0.75 * pair(at[0] - 40, at[1] - 200) + 0.25 * pair(at[0] - 100, at[1] - 20);
            assertEquals(expected, field[2 * (at[0] * Gravity.COLS + at[1])], 1e-4);
        }
    }

    private static double pair(double rows, double cols) {
        return 0.5 * Math.log((rows * rows + cols * cols) / (128 * 128) + 0.02 * 0.02);
    }

    @Test
    void gravityPullsTheSwarmTogether() {
        var swarm = new CpuSwarm(8192);
        double before = spread(swarm);
        for (int i = 0; i < 40; i++) {
            swarm.physics(1 / 30f, 0, 0.98f, 0, 1);
            swarm.step();
        }
        assertTrue(spread(swarm) < before * 0.6, before + " to " + spread(swarm));
    }

    @Test
    void aSwarmGatheredOnOnePointSpreadsAgain() {
        var swarm = new CpuSwarm(8192);
        double before = spread(swarm);
        for (int life = 0; life < 2; life++) {
            for (int i = 0; i < swarm.count(); i++) {
                swarm.particles.set(i * 4, 0.3f);
                swarm.particles.set(i * 4 + 1, 0.3f);
            }
            swarm.physics(1 / 30f, 0, 1, 0, 0);
            swarm.renew(0);
            swarm.step();
            assertEquals(swarm.count(), at(swarm, 0.3f, 0.3f));
            for (int i = 0; i < 10; i++) {
                assertEquals(swarm.count() * (10 - i) / 10.0, at(swarm, 0.3f, 0.3f), 10);
                swarm.renew(0.1f);
                swarm.step();
            }
            // Rounding leaves a few for the next frame.
            swarm.renew(0.1f);
            swarm.step();
            assertEquals(0, at(swarm, 0.3f, 0.3f));
            assertEquals(before, spread(swarm), 0.02);
        }
    }

    private static int at(Swarm swarm, float x, float y) {
        int n = 0;
        for (int i = 0; i < swarm.count(); i++) {
            n += swarm.particles.get(i * 4) == x && swarm.particles.get(i * 4 + 1) == y ? 1 : 0;
        }
        return n;
    }

    private static double spread(Swarm swarm) {
        double sum = 0;
        for (int i = 0; i < swarm.count(); i++) {
            sum += Math.hypot(swarm.particles.get(i * 4) - Swarm.ASPECT / 2, swarm.particles.get(i * 4 + 1) - 0.5);
        }
        return sum / swarm.count();
    }

    /** Runs with -Dgroups=gpu: both engines share the maths, so their pictures must agree. */
    @ParameterizedTest
    @EnumSource(GpuSwarm.Solver.class)
    @Tag("gpu")
    void gpuAndCpuDrawTheSamePicture(GpuSwarm.Solver solver) {
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        assumeTrue(solver == GpuSwarm.Solver.KERNELS || !mac, "NVIDIA only");
        assumeTrue(solver != GpuSwarm.Solver.MATHDX_TILE || System.getProperty("tornado.cuda.mathdx.home") != null, "needs scripts/install-mathdx.sh");
        System.setProperty("tornado.enabled.backends", mac ? "metal" : "cuda");
        try (var gpu = new GpuSwarm(65_536, solver); var cpu = new CpuSwarm(65_536)) {
            byte[] g = null, c = null;
            for (int i = 0; i < 5; i++) {
                for (Swarm s : new Swarm[] {gpu, cpu}) {
                    s.clearAttractors();
                    s.attract(0.9f, 0.4f, 0.4f, 0.2f);
                    s.form(StrokeFont.write("GPU"), 42f);
                    s.physics(1 / 30f, i / 30f, 0.9f, 0.1f, 2);
                    s.renew(0.05f);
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

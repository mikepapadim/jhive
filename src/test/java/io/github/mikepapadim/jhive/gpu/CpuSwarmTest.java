package io.github.mikepapadim.jhive.gpu;

import static io.github.mikepapadim.jhive.gpu.Swarm.GRANULARITY;
import static io.github.mikepapadim.jhive.gpu.Swarm.HEIGHT;
import static io.github.mikepapadim.jhive.gpu.Swarm.PIXELS;
import static io.github.mikepapadim.jhive.gpu.Swarm.WIDTH;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CpuSwarmTest {

    @Test
    void zeroRequestedParticlesStillGiveOneStationaryCpuGroup() {
        try (var swarm = new CpuSwarm(0)) {
            assertFalse(swarm.gpu());
            assertTrue(swarm.device().contains("CPU"));
            assertEquals(GRANULARITY, swarm.count());

            swarm.physics(1 / 30f, 0, 1, 0, 0);
            var first = swarm.step();
            assertArrayEquals(first, swarm.step());
        }
    }

    @Test
    void rendersDensityThenMeanSpeedIncludingTheLastPartialChunk() {
        try (var swarm = new CpuSwarm(4 * GRANULARITY + 1)) {
            // All particles start at the origin except two at the opposite corner.
            swarm.particles.init(0);
            setParticle(swarm, swarm.count() - 2, Swarm.ASPECT, 1, 0, 0);
            setParticle(swarm, swarm.count() - 1, Swarm.ASPECT, 1, 2, 0);
            swarm.physics(0, 0, 1, 0, 0);

            byte[] frame = swarm.step();

            byte[] expected = new byte[2 * PIXELS];
            expected[0] = (byte) 255;
            double exposurePerFrame = 6.0 * PIXELS / swarm.count();
            expected[PIXELS - 1] = (byte) (40 * Math.log1p(2 * exposurePerFrame));
            expected[2 * PIXELS - 1] = 127; // Speeds are capped at 255 before averaging with zero.
            assertArrayEquals(expected, frame);
        }
    }

    @Test
    void recordsMotionAfterReflectionAndClearsTheTrailNextFrame() {
        try (var swarm = new CpuSwarm(1)) {
            swarm.particles.init(0);
            setParticle(swarm, 0, 0, 0.5f, -0.5f, 0);
            swarm.physics(1, 0, 1, 0, 0);

            var first = swarm.step();
            var second = swarm.step();

            for (int s = 1; s <= SwarmKernels.SUBSTEPS; s++) {
                int x = HEIGHT * s / (2 * SwarmKernels.SUBSTEPS);
                int pixel = (HEIGHT / 2) * WIDTH + x;
                assertTrue(Byte.toUnsignedInt(first[pixel]) > 0);
                assertEquals(80, first[PIXELS + pixel]);
                assertEquals(0, second[pixel]);
                assertEquals(0, second[PIXELS + pixel]);
            }
        }
    }

    @Test
    void dragRetainsTheRequestedFractionOfVelocityOverTheWholeFrame() {
        try (var swarm = new CpuSwarm(1)) {
            setParticle(swarm, 0, 0.5f, 0.5f, 0.75f, -0.5f);
            swarm.physics(0.1f, 0, 0.8f, 0, 0);

            swarm.step();

            assertEquals(0.6f, swarm.particles.get(2), 1e-6f);
            assertEquals(-0.4f, swarm.particles.get(3), 1e-6f);
        }
    }

    @Test
    void capsAttractorsAndLetsClearedSlotsBeReused() {
        try (var swarm = new CpuSwarm(1)) {
            swarm.particles.init(0);
            setParticle(swarm, 0, 0.25f, 0.5f, 0, 0);
            swarm.physics(0.1f, 0, 1, 0, 0);
            var still = swarm.step();
            for (int i = 0; i < Swarm.MAX_ATTRACTORS; i++) {
                swarm.attract(0, 0, 0, 0);
            }
            swarm.attract(0.75f, 0.5f, 1, 0.5f);
            assertArrayEquals(still, swarm.step());

            swarm.clearAttractors();
            swarm.attract(0.75f, 0.5f, 1, 0.5f);
            swarm.step();
            assertTrue(swarm.particles.get(0) > 0.25f, "pull moves the particle right");
            assertTrue(swarm.particles.get(1) > 0.5f, "spin moves the particle down");

            swarm.clearAttractors();
            swarm.particles.init(0);
            setParticle(swarm, 0, 0.25f, 0.5f, 0, 0);
            assertArrayEquals(still, swarm.step());
        }
    }

    @Test
    void formingADotPullsMostParticlesAndAnEmptyShapeReleasesThem() {
        try (var swarm = new CpuSwarm(1)) {
            swarm.particles.init(0);
            swarm.physics(0.1f, 0, 1, 0, 0);
            var still = swarm.step();

            swarm.form(Shape.ofStrokes(List.of(new float[] {0.75f, 0.5f})), 42);
            swarm.step();
            int moved = 0;
            for (int i = 0; i < swarm.count(); i++) {
                if (swarm.particles.get(4 * i) > 0 && swarm.particles.get(4 * i + 1) > 0) {
                    moved++;
                }
            }
            assertTrue(moved > swarm.count() / 2 && moved < swarm.count());

            swarm.form(Shape.NONE, 42);
            swarm.particles.init(0);
            assertArrayEquals(still, swarm.step());
        }
    }

    private static void setParticle(CpuSwarm swarm, int index, float x, float y, float vx, float vy) {
        int offset = 4 * index;
        swarm.particles.set(offset, x);
        swarm.particles.set(offset + 1, y);
        swarm.particles.set(offset + 2, vx);
        swarm.particles.set(offset + 3, vy);
    }
}

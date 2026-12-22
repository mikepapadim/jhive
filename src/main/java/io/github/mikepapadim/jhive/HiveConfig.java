package io.github.mikepapadim.jhive;

import io.github.mikepapadim.jhive.gpu.GpuSwarm;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.util.Optional;

@ConfigMapping(prefix = "jhive")
public interface HiveConfig {

    /** Particles simulated on the GPU. */
    @WithDefault("1048576")
    int particles();

    /** Particles simulated when there is no usable GPU. */
    @WithDefault("131072")
    int cpuParticles();

    /** False simulates on the CPU even when there is a GPU. */
    @WithDefault("true")
    boolean gpu();

    /** Allows only one way to compute gravity: mathdx-tile, cufft or kernels. By default the fastest that works. */
    Optional<GpuSwarm.Solver> solver();

    @WithDefault("30")
    int fps();

    Learn learn();

    Llm llm();

    interface Learn {
        @WithDefault("true")
        boolean enabled();

        /** Where MNIST is stored; downloaded on first use. */
        @WithDefault("${user.home}/.jhive/mnist")
        String data();

        @WithDefault("700")
        int pretrainSteps();

        /** Training steps for the network that imagines pictures. */
        @WithDefault("1500")
        int imagineSteps();
    }

    interface Llm {
        @WithDefault("true")
        boolean enabled();

        /** A Hugging Face GGUF reference: owner/repo:quant. */
        @WithDefault("LiquidAI/LFM2.5-1.2B-Instruct-GGUF:Q4_K_M")
        String model();
    }
}

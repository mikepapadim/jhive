package io.github.mikepapadim.jhive.web;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.JitnnRuntime;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.*;
import ai.beestream.jitnn.nn.optim.Adam;
import com.qxotic.jinfer.langchain4j.JinferChatModel;
import io.github.mikepapadim.jhive.gpu.SwarmKernels;
import jakarta.ws.rs.*;
import java.util.*;
import uk.ac.manchester.tornado.api.*;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.types.arrays.*;

@Path("/spike")
public class SpikeResource {
    @GET @Path("swarm")
    public String swarm(@QueryParam("n") @DefaultValue("1000000") int n) throws Exception {
        int w = 480, h = 270, px = w * h;
        var r = new Random(1);
        var parts = new FloatArray(n * 4); var home = new FloatArray(n * 2);
        for (int i = 0; i < n; i++) { parts.set(4*i, r.nextFloat()*1.777f); parts.set(4*i+1, r.nextFloat()); }
        var attr = new FloatArray(32 * 4); attr.set(0, .8f); attr.set(1, .5f); attr.set(2, .1f); attr.set(3, .05f);
        var params = new FloatArray(SwarmKernels.PARAMS);
        params.set(0, .016f); params.set(1, .98f); params.set(2, 1); params.set(5, .3f); params.set(6, .5f);
        var accum = new IntArray(px * 2); var frame = new ByteArray(px * 2);
        var ctx = new KernelContext();
        var grid = new GridScheduler();
        for (var e : Map.of("clear", px * 2, "step", n, "resolve", px).entrySet()) grid.addWorkerGrid("swarm." + e.getKey(), new WorkerGrid1D(e.getValue()));
        var tg = new TaskGraph("swarm")
            .transferToDevice(DataTransferMode.FIRST_EXECUTION, parts, home, accum, frame)
            .transferToDevice(DataTransferMode.EVERY_EXECUTION, attr, params)
            .task("clear", SwarmKernels::clear, ctx, accum)
            .task("step", SwarmKernels::step, ctx, parts, home, attr, params, accum, w, h)
            .task("resolve", SwarmKernels::resolve, ctx, accum, params, frame, px)
            .transferToHost(DataTransferMode.EVERY_EXECUTION, frame, accum);
        try (var plan = new TornadoExecutionPlan(tg.snapshot())) {
            plan.withGridScheduler(grid);
            var times = new ArrayList<Double>();
            for (int k = 0; k < 120; k++) { long t = System.nanoTime(); plan.execute(); times.add((System.nanoTime() - t) / 1e6); }
            long sum = 0; for (int i = 0; i < px; i++) sum += accum.get(i);
            double first = times.getFirst(); Collections.sort(times);
            return "first=%.1fms median=%.2fms p95=%.2fms particlesInFrame=%d/%d device=%s%n".formatted(first, times.get(60), times.get(114), sum, n, plan.getDevice(0).getPhysicalDevice().getDeviceName());
        }
    }
    @GET @Path("learn")
    public String learn() {
        var model = new Sequential(new Conv2d(1, 8, 3, 1, 1, 1), new ReLU(), new MaxPool2d(2), new Flatten(), new Linear(8*14*14, 10, 2));
        var opt = new Adam(model.parameters(), 3e-3f);
        var r = new Random(2); float[] x = new float[32*784]; int[] y = new int[32];
        for (int i = 0; i < 32; i++) { y[i] = i % 10; for (int j = 0; j < 784; j++) x[i*784+j] = r.nextFloat(); }
        var sb = new StringBuilder(JitnnRuntime.backend() + " "); 
        for (int s = 0; s < 60; s++) { long t = System.nanoTime(); Tensor l = F.crossEntropy(model.forward(Tensor.of(x, 32, 1, 28, 28)), Tensor.of(y, 32)); l.backward(); opt.step(); float v = l.item(); opt.zeroGrad(); if (s % 15 == 0 || s == 59) sb.append("[%d loss=%.4f %.1fms] ".formatted(s, v, (System.nanoTime()-t)/1e6)); }
        return sb.append('\n').toString();
    }
    @GET @Path("llm")
    public String llm(@QueryParam("q") @DefaultValue("Describe a swarm of glowing particles in one sentence.") String q) {
        long t = System.nanoTime();
        try (var m = JinferChatModel.builder().model("LiquidAI/LFM2.5-350M-GGUF:Q8_0").contextCapacity(2048).maxOutputTokens(60).build()) {
            long loaded = System.nanoTime(); String a = m.chat(q);
            return "load=%.0fms chat=%.0fms %s%n".formatted((loaded-t)/1e6, (System.nanoTime()-loaded)/1e6, a);
        }
    }
}

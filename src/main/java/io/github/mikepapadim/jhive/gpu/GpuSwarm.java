package io.github.mikepapadim.jhive.gpu;

import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.exceptions.TornadoExecutionPlanException;
import uk.ac.manchester.tornado.api.types.arrays.ByteArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** The swarm on TornadoVM: particles stay on the GPU, only the small frame comes back. */
public final class GpuSwarm extends Swarm {

    private final IntArray accum = new IntArray(PIXELS * 2);
    private final ByteArray frame = new ByteArray(PIXELS * 2);
    private final TornadoExecutionPlan plan;
    private final String device;

    public GpuSwarm(int requested) {
        super(requested);
        accum.init(0);
        var context = new KernelContext();
        var graph = new TaskGraph("swarm")
                .transferToDevice(DataTransferMode.FIRST_EXECUTION, particles, accum, frame)
                .transferToDevice(DataTransferMode.EVERY_EXECUTION, segments, attractors, params)
                .task("clear", SwarmKernels::clear, context, accum)
                .task("step", SwarmKernels::step, context, particles, segments, attractors, params, accum, WIDTH, HEIGHT)
                .task("resolve", SwarmKernels::resolve, context, accum, params, frame, PIXELS)
                .transferToHost(DataTransferMode.EVERY_EXECUTION, frame);
        var grids = new GridScheduler();
        grids.addWorkerGrid("swarm.clear", new WorkerGrid1D(PIXELS * 2));
        grids.addWorkerGrid("swarm.step", new WorkerGrid1D(count));
        grids.addWorkerGrid("swarm.resolve", new WorkerGrid1D(PIXELS));
        plan = new TornadoExecutionPlan(graph.snapshot());
        plan.withGridScheduler(grids);
        device = plan.getDevice(0).getPhysicalDevice().getDeviceName();
    }

    @Override
    public byte[] step() {
        plan.execute();
        return frame.toHeapArray();
    }

    @Override
    public String device() {
        return device;
    }

    @Override
    public boolean gpu() {
        return true;
    }

    @Override
    public void close() {
        try {
            plan.close();
        } catch (TornadoExecutionPlanException e) {
            throw new IllegalStateException("could not release the GPU", e);
        }
    }
}

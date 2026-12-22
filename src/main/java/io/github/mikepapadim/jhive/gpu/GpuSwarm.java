package io.github.mikepapadim.jhive.gpu;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.exceptions.TornadoExecutionPlanException;
import uk.ac.manchester.tornado.api.tile.TileContext;
import uk.ac.manchester.tornado.api.types.arrays.ByteArray;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;
import uk.ac.manchester.tornado.cufft.CuFft;

/**
 * The swarm on TornadoVM: one task graph per frame, whose only traffic is a few kilobytes of input and
 * the small finished picture.
 */
public final class GpuSwarm extends Swarm {

    /** How the FFTs of {@link Gravity} run. */
    public enum Solver {
        /** Tile kernels with cuFFTDx linked in: needs CUDA 13.5 and the MathDx Tile package. */
        MATHDX_TILE("cuFFTDx in CUDA Tile kernels"),
        /** Calls into the cuFFT library, which every CUDA toolkit has. */
        CUFFT("cuFFT"),
        /** An FFT written in Java as ordinary kernels: runs on every GPU that TornadoVM supports. */
        KERNELS("a Java FFT on the GPU");

        private final String label;

        Solver(String label) {
            this.label = label;
        }
    }

    /** The system property that sends TornadoVM's printed kernels to a file; read once, at its start-up. */
    public static final String PRINT_TO = "tornado.print.kernel.dir";

    private final IntArray accum = new IntArray(PIXELS * 2);
    private final IntArray mass = new IntArray(Gravity.CELLS);
    private final FloatArray field = new FloatArray(2 * Gravity.CELLS);
    private final FloatArray spectrum = new FloatArray(2 * Gravity.CELLS);
    private final FloatArray green = FloatArray.fromArray(Gravity.greensFunction());
    private final ByteArray frame = new ByteArray(PIXELS * 2);
    private final Solver solver;
    private final TornadoExecutionPlan plan;
    private final String device;
    private final String generated;

    public GpuSwarm(int requested, Solver solver) {
        super(requested);
        this.solver = solver;
        accum.init(0);
        mass.init(0);
        field.init(0);
        spectrum.init(0);
        var context = new KernelContext();
        var grids = new GridScheduler();
        var graph = new TaskGraph("swarm")
                .transferToDevice(DataTransferMode.FIRST_EXECUTION, particles, accum, frame, mass, field, spectrum, green)
                .transferToDevice(DataTransferMode.EVERY_EXECUTION, segments, attractors, params)
                .task("clear", SwarmKernels::clear, context, accum)
                .task("load", Gravity::load, context, mass, field, 1.0f / count);
        grids.addWorkerGrid("swarm.clear", new WorkerGrid1D(PIXELS * 2));
        grids.addWorkerGrid("swarm.load", new WorkerGrid1D(Gravity.CELLS));
        switch (solver) {
            case MATHDX_TILE -> {
                var tiles = new TileContext();
                graph.task("rowsForward", Gravity::rowsForward, tiles, field, spectrum)
                        .task("columns", Gravity::columns, tiles, spectrum, green)
                        .task("rowsInverse", Gravity::rowsInverse, tiles, spectrum, field);
                grids.addWorkerGrid("swarm.rowsForward", blocks(Gravity.ROW_BLOCKS));
                grids.addWorkerGrid("swarm.columns", blocks(Gravity.COL_BLOCKS));
                grids.addWorkerGrid("swarm.rowsInverse", blocks(Gravity.ROW_BLOCKS));
            }
            case CUFFT -> {
                graph.libraryTask("forward", CuFft::cufftForward2dC2C, field, spectrum, Gravity.ROWS, Gravity.COLS)
                        .task("convolve", Gravity::convolve, context, spectrum, green)
                        .libraryTask("inverse", CuFft::cufftInverse2dC2C, spectrum, field, Gravity.ROWS, Gravity.COLS);
                grids.addWorkerGrid("swarm.convolve", new WorkerGrid1D(Gravity.CELLS));
            }
            case KERNELS -> {
                graph.task("rowsForward", Gravity::localRowsForward, context, field, spectrum)
                        .task("columns", Gravity::localColumns, context, spectrum, green)
                        .task("rowsInverse", Gravity::localRowsInverse, context, spectrum, field);
                grids.addWorkerGrid("swarm.rowsForward", lines(Gravity.ROWS, Gravity.COLS));
                grids.addWorkerGrid("swarm.columns", lines(Gravity.COLS, Gravity.ROWS));
                grids.addWorkerGrid("swarm.rowsInverse", lines(Gravity.ROWS, Gravity.COLS));
            }
        }
        graph.task("step", SwarmKernels::step, context, particles, segments, attractors, params, field, accum, mass, WIDTH, HEIGHT)
                .task("resolve", SwarmKernels::resolve, context, accum, params, frame, PIXELS)
                .transferToHost(DataTransferMode.EVERY_EXECUTION, frame);
        grids.addWorkerGrid("swarm.step", new WorkerGrid1D(count));
        grids.addWorkerGrid("swarm.resolve", new WorkerGrid1D(PIXELS));
        plan = new TornadoExecutionPlan(graph.snapshot());
        plan.withGridScheduler(grids);
        try {
            generated = compile();
            device = plan.getDevice(0).getPhysicalDevice().getDeviceName();
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    /** A grid of tile blocks: the tile compiler decides how many threads stand behind each. */
    private static WorkerGrid blocks(int count) {
        var grid = new WorkerGrid1D(count);
        grid.setLocalWork(1, 1, 1);
        return grid;
    }

    /** One work-group for each line, with a thread for every two of its values. */
    private static WorkerGrid lines(int count, int length) {
        var grid = new WorkerGrid1D(count * length / 2);
        grid.setLocalWork(length / 2, 1, 1);
        return grid;
    }

    /** Takes the first step, during which TornadoVM compiles the kernels, and keeps the source it prints. */
    private String compile() {
        String file = System.getProperty(PRINT_TO);
        if (file == null) {
            step();
            return "";
        }
        try {
            Path source = Path.of(file);
            Files.createDirectories(source.getParent());
            Files.deleteIfExists(source);
            plan.withPrintKernel();
            step();
            plan.withoutPrintKernel();
            String text = Files.exists(source) ? Files.readString(source) : "";
            Files.deleteIfExists(source);
            return text;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String language() {
        return switch (plan.getDevice(0).getTornadoVMBackend()) {
            case METAL -> "Metal Shading Language";
            case CUDA -> "CUDA C";
            case HIP -> "HIP C++";
            default -> "OpenCL C";
        };
    }

    @Override
    public String generatedKernel() {
        return generated;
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
    public String solver() {
        return solver.label;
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

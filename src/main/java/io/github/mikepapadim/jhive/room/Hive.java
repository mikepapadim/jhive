package io.github.mikepapadim.jhive.room;

import io.github.mikepapadim.jhive.GpuTurn;
import io.github.mikepapadim.jhive.HiveConfig;
import io.github.mikepapadim.jhive.gpu.CpuSwarm;
import io.github.mikepapadim.jhive.gpu.GpuSwarm;
import io.github.mikepapadim.jhive.gpu.Shape;
import io.github.mikepapadim.jhive.gpu.StrokeFont;
import io.github.mikepapadim.jhive.gpu.Swarm;
import io.github.mikepapadim.jhive.learn.Learner;
import io.github.mikepapadim.jhive.llm.Narrator;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.LockSupport;
import java.util.zip.Deflater;

/** The shared world: players, the current scene, and the loop that steps and streams the swarm. */
@Singleton
public class Hive {

    /** How long a particle moves before it starts again somewhere else. Without this, a calm swarm shrinks to a point in three minutes. */
    private static final float LIFE_SECONDS = 30;
    private static final float PULL = 42f;
    private static final long SHAPE_NANOS = Duration.ofSeconds(9).toNanos();
    private static final long TURN_NANOS = Duration.ofSeconds(5).toNanos();
    private static final long SCENE_NANOS = Duration.ofSeconds(25).toNanos();

    private final HiveConfig config;
    private final GpuTurn gpu;
    private final Broadcast broadcast;
    private final Learner learner;
    private final Narrator narrator;
    private final Timer stepTimer;
    private final Map<String, Player> players = new ConcurrentHashMap<>();
    private volatile boolean running;
    private volatile Held held = new Held(List.of(Shape.NONE), 0, 1);
    private volatile Held spelled;
    private volatile Scene scene = Scene.DEFAULT;
    private volatile long sceneUntil = Long.MAX_VALUE;
    private volatile Map<String, Object> engine = Map.of("t", "engine", "state", "compiling");
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    private volatile String generatedKernel = "";
    private Thread thread;

    Hive(HiveConfig config, GpuTurn gpu, Broadcast broadcast, Learner learner, Narrator narrator, MeterRegistry metrics) {
        this.config = config;
        this.gpu = gpu;
        this.broadcast = broadcast;
        this.learner = learner;
        this.narrator = narrator;
        stepTimer = Timer.builder("jhive.swarm.step").description("Simulate and render one frame").publishPercentiles(0.5, 0.95).register(metrics);
        metrics.gaugeMapSize("jhive.players", List.of(), players);
    }

    void start(@Observes StartupEvent event) {
        inRange("jhive.particles", config.particles(), 1, Integer.MAX_VALUE / 8);
        inRange("jhive.cpu-particles", config.cpuParticles(), 1, Integer.MAX_VALUE / 8);
        inRange("jhive.fps", config.fps(), 1, 240);
        // TornadoVM caches compiled kernels under its home, which would otherwise be a shared SDK folder.
        Path home = Path.of(System.getProperty("user.home"), ".jhive", "tornado");
        System.getProperties().putIfAbsent("tornado.home", home.toString());
        System.getProperties().putIfAbsent("tornado.enabled.backends", MAC ? "metal" : "cuda");
        System.getProperties().putIfAbsent(GpuSwarm.PRINT_TO, home.resolve("swarm-" + ProcessHandle.current().pid() + ".cu").toString());
        running = true;
        thread = Thread.ofPlatform().name("jhive-swarm").daemon().start(this::run);
        narrator.start();
    }

    /** Refuses to start. Quarkus could validate the configuration, but that extension delays the first frame by 0.1 s. */
    static void inRange(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException("%s must be between %d and %d, but is %d".formatted(name, min, max, value));
        }
    }

    void stop(@Observes ShutdownEvent event) throws InterruptedException {
        running = false;
        learner.stop();
        narrator.stop();
        thread.join(Duration.ofSeconds(5));
    }

    public boolean live() {
        return "live".equals(engine.get("state"));
    }

    public boolean failed() {
        return "failed".equals(engine.get("state"));
    }

    public Map<String, Object> engine() {
        return engine;
    }

    public String generatedKernel() {
        return generatedKernel;
    }

    public Scene scene() {
        return scene;
    }

    public void join(String id, Player player) {
        players.put(id, player);
    }

    public Player player(String id) {
        return players.get(id);
    }

    public void leave(String id) {
        players.remove(id);
    }

    /** Makes the swarm settle on a shape for a few seconds. */
    public void form(Shape shape) {
        form(List.of(shape), TURN_NANOS);
    }

    /** The same, but settles on other shapes first, each for {@code nanos}. */
    public void form(List<Shape> shapes, long nanos) {
        held = new Held(shapes, System.nanoTime(), nanos);
    }

    /** Turns a drawing into its constellation after a while. */
    public void form(Shape drawing, Shape constellation) {
        form(List.of(drawing, constellation), TURN_NANOS);
    }

    /** Spells words one after the other, until somebody asks the swarm for something else. */
    public void spell(String word, boolean first) {
        if (first || held == spelled) {
            form(StrokeFont.write(word));
            spelled = held;
        }
    }

    public void play(Scene next) {
        scene = next;
        sceneUntil = System.nanoTime() + SCENE_NANOS;
        // A scene without a word lets go of whatever the swarm was showing.
        form(StrokeFont.write(next.text()));
        broadcast.send(Map.of("t", "scene", "scene", next));
    }

    private void run() {
        try (Swarm swarm = open()) {
            form(StrokeFont.write("jHive"));
            loop(swarm);
        } catch (RuntimeException | Error e) {
            Log.error("The swarm stopped", e);
            engine = Map.of("t", "engine", "state", "failed");
            broadcast.send(engine);
        }
    }

    private Swarm open() {
        if (config.gpu()) {
            try {
                return announce(gpu.take(this::openGpu));
            } catch (RuntimeException | Error e) {
                // TornadoVM reports some set-up problems as Errors.
                Log.warnf("No usable GPU (%s): simulating fewer particles on the CPU", e);
            }
        }
        return announce(new CpuSwarm(config.cpuParticles()));
    }

    /** Tries the ways to compute gravity that this machine may support, fastest first. */
    private Swarm openGpu() {
        var solvers = new ArrayList<GpuSwarm.Solver>();
        if (!MAC) {
            Path nvcc = toolkit("nvcc", "toolkit/bin/nvcc");
            Path mathDx = toolkit("mathdx.home", "mathdx-tile");
            if (nvcc != null && mathDx != null) {
                solvers.add(GpuSwarm.Solver.MATHDX_TILE);
            }
            solvers.add(GpuSwarm.Solver.CUFFT);
        }
        solvers.add(GpuSwarm.Solver.KERNELS);
        config.solver().ifPresent(only -> solvers.retainAll(List.of(only)));
        for (var solver : solvers.subList(0, Math.max(0, solvers.size() - 1))) {
            try {
                return new GpuSwarm(config.particles(), solver);
            } catch (RuntimeException | Error e) {
                Log.warnf("%s did not work here (%s): trying the next solver", solver, e);
            }
        }
        return new GpuSwarm(config.particles(), solvers.getLast());
    }

    /** Points a TornadoVM setting at a tool that scripts/install-mathdx.sh installed, unless it is set already. */
    private static Path toolkit(String setting, String path) {
        String property = "tornado.cuda." + setting;
        Path installed = Path.of(System.getProperty("user.home"), ".jhive", path);
        if (System.getProperty(property) == null && Files.exists(installed)) {
            System.setProperty(property, installed.toString());
        }
        String value = System.getProperty(property);
        return value == null ? null : Path.of(value);
    }

    private Swarm announce(Swarm swarm) {
        generatedKernel = swarm.generatedKernel();
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime();
        Log.infof("Swarm live: %,d particles on %s, gravity by %s, %d ms after JVM start", swarm.count(), swarm.device(), swarm.solver(), uptime);
        engine = Map.of("t", "engine", "state", "live", "device", swarm.device(), "language", swarm.language(), "gpu", swarm.gpu(), "solver", swarm.solver(), "particles", swarm.count(), "firstFrameMs", uptime);
        broadcast.send(engine);
        // Only now, so that compiling the network does not delay the first frame.
        learner.start();
        return swarm;
    }

    private void loop(Swarm swarm) {
        long period = 1_000_000_000L / config.fps();
        long start = System.nanoTime();
        long next = start;
        var deflater = new Deflater(Deflater.BEST_SPEED);
        for (long tick = 0; running; tick++) {
            long now = System.nanoTime();
            direct(swarm, now, (now - start) / 1e9f, 1f / config.fps());
            byte[] frame = gpu.take(swarm::step);
            long took = System.nanoTime() - now;
            stepTimer.record(Duration.ofNanos(took));
            if (broadcast.size() > 0) {
                broadcast.frame(compress(deflater, frame));
                broadcast.send(Map.of("t", "tick", "ms", took / 1e6, "players", players.values()));
            }
            next = Math.max(next + period, System.nanoTime() - period);
            LockSupport.parkNanos(next - System.nanoTime());
        }
        deflater.end();
    }

    private void direct(Swarm swarm, long now, float time, float dt) {
        if (now > sceneUntil) {
            sceneUntil = Long.MAX_VALUE;
            scene = new Scene("calm", scene.palette(), "");
            broadcast.send(Map.of("t", "scene", "scene", scene));
        }
        Shape shape = held.at(now);
        boolean shaped = shape.size() > 0;
        float cx = Swarm.ASPECT / 2;
        swarm.clearAttractors();
        float flow = 0.10f;
        float drag = 0.975f;
        float gravity = 0.10f;
        switch (scene.mood()) {
            case "storm" -> {
                flow = 0.9f;
                drag = 0.985f;
            }
            case "vortex" -> {
                swarm.attract(cx, 0.5f, 0.55f, 0.13f);
                // Two companions circling the centre pull the disc into spiral arms.
                float dx = 0.34f * (float) Math.cos(time * 1.5), dy = 0.34f * (float) Math.sin(time * 1.5);
                swarm.attract(cx + dx, 0.5f + dy, 0.09f, 0);
                swarm.attract(cx - dx, 0.5f - dy, 0.09f, 0);
                flow = 0.16f;
                gravity = 0;
            }
            case "freeze" -> {
                flow = 0;
                gravity = 0;
                drag = 0.80f;
            }
            case "gravity" -> {
                // Some spin, so that the swarm falls into orbits instead of onto one point.
                swarm.attract(cx, 0.5f, 0, 0.07f);
                gravity = 0.40f;
                drag = 0.994f;
                flow = 0.10f;
            }
            case "scatter" -> swarm.attract(cx, 0.5f, -0.35f, 0);
            case "pulse" -> swarm.attract(cx, 0.5f, 0.5f * (float) Math.sin(time * 6.0), 0.05f);
            default -> {
            }
        }
        if (shaped) {
            swarm.clearAttractors();
            gravity = 0;
            flow = Math.min(flow, 0.12f);
            drag = 0.86f;
        }
        for (Player p : players.values()) {
            var cursor = p.cursor;
            if (cursor.active()) {
                float strength = cursor.down() ? 0.55f : 0.05f;
                swarm.attract(cursor.x(), cursor.y(), cursor.push() ? -strength : strength, cursor.down() ? 0.25f : 0.02f);
            }
        }
        swarm.physics(dt, time, drag, flow, gravity);
        // A held shape and a frozen swarm keep every particle.
        swarm.renew(shaped || scene.mood().equals("freeze") ? 0 : dt / LIFE_SECONDS);
        swarm.form(shape, PULL);
    }

    /** Shapes the swarm settles on, each for {@code nanos}, except the last, which stays longer. */
    private record Held(List<Shape> shapes, long start, long nanos) {

        Shape at(long now) {
            int last = shapes.size() - 1;
            long turn = (now - start) / nanos;
            if (turn < last) {
                return shapes.get((int) Math.max(turn, 0));
            }
            return now - start < last * nanos + SHAPE_NANOS ? shapes.get(last) : Shape.NONE;
        }
    }

    private static byte[] compress(Deflater deflater, byte[] frame) {
        deflater.reset();
        deflater.setInput(frame);
        deflater.finish();
        var out = new ByteArrayOutputStream(frame.length / 2);
        byte[] chunk = new byte[1 << 16];
        while (!deflater.finished()) {
            out.write(chunk, 0, deflater.deflate(chunk));
        }
        return out.toByteArray();
    }
}

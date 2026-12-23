package io.github.mikepapadim.jhive.learn;

import ai.beestream.jitnn.JitnnRuntime;
import ai.beestream.jitnn.data.Mnist;
import io.github.mikepapadim.jhive.GpuTurn;
import io.github.mikepapadim.jhive.HiveConfig;
import io.github.mikepapadim.jhive.room.Broadcast;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.quarkus.logging.Log;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

/**
 * Trains the {@link Brain} on its own thread: on MNIST digits at start-up, then on whatever the
 * room draws and labels. The last classes start with no examples at all; only the room teaches them.
 */
@Singleton
public class Learner {

    public static final List<String> CLASSES = List.of("0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "heart", "star", "bolt", "smile");
    private static final String MNIST = "https://ossci-datasets.s3.amazonaws.com/mnist/";
    private static final int STEPS_PER_LESSON = 120;
    private static final int DREAMS_PER_LESSON = 200;
    /** When the writer shows what it can do, far enough apart for the swarm to spell a word each time. The last is the end of its training. */
    private static final List<Integer> SAMPLES = List.of(2, 120, 240, 360, 480, 640, 820, 1000);
    /** Slows the writer down to about 20 seconds, so that visitors see each stage. */
    private static final int WRITER_PAUSE_MILLIS = 10;
    /** The least time between two samples. */
    private static final long SAMPLE_NANOS = 2_600_000_000L;
    private static final int LESSONS_KEPT = 64;
    private static final int TEST_IMAGES = 1024;

    /** What the {@link Writer} wrote after a number of training steps. */
    public record Sample(int step, int of, String text, boolean done) {
    }

    private sealed interface Job {
    }

    private record Guess(List<float[]> strokes, Consumer<Brain.Thought> answer) implements Job {
    }

    private record Lesson(List<float[]> strokes, int label, BiConsumer<Brain.Thought, Brain.Thought> answer) implements Job {
    }

    /** A lesson's drawing, to be shown to the network again at {@code step}, after its practice. */
    private record Retry(int step, float[] image, Brain.Thought before, BiConsumer<Brain.Thought, Brain.Thought> answer) {
    }

    private record Start(Consumer<Sample> answer) implements Job {
    }

    private record Wish(int label, Consumer<List<float[]>> answer) implements Job {
    }

    private final HiveConfig config;
    private final GpuTurn gpu;
    private final Broadcast broadcast;
    private final Timer trainTimer;
    private final BlockingQueue<Job> jobs = new LinkedBlockingQueue<>(256);
    private final RandomGenerator random = RandomGenerator.of("L64X128MixRandom");
    private final List<Deque<List<float[]>>> lessons = new ArrayList<>();
    private final Deque<Retry> retries = new ArrayDeque<>();
    private volatile boolean running;
    private volatile Map<String, Object> status = Map.of("t", "brain", "state", "off");
    private Thread thread;
    private Brain brain;
    private Imagination imagination;
    private Mnist digits;
    private float[] testImages;
    private int[] testLabels;
    private int steps;
    private int pending;
    /** Training steps the imagination still has to do; it waits for the brain. */
    private int dreaming;
    private int dreams = 1;
    /** Taught classes that the imagination has practised. */
    private final Set<Integer> practised = new HashSet<>();
    private Writer writer;
    private Consumer<Sample> reader;
    private long lastSample;
    private final AtomicBoolean writing = new AtomicBoolean();
    private float loss;
    private float accuracy = -1;

    Learner(HiveConfig config, GpuTurn gpu, Broadcast broadcast, MeterRegistry metrics) {
        this.config = config;
        this.gpu = gpu;
        this.broadcast = broadcast;
        trainTimer = Timer.builder("jhive.learn.step").description("Train on one batch, including the wait for the GPU").register(metrics);
        CLASSES.forEach(c -> lessons.add(new ArrayDeque<>()));
    }

    public void start() {
        if (config.learn().enabled()) {
            running = true;
            status = Map.of("t", "brain", "state", "starting");
            thread = Thread.ofPlatform().name("jhive-learner").daemon().start(this::run);
        }
    }

    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(Duration.ofSeconds(3));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public Map<String, Object> status() {
        return status;
    }

    /** Classifies a doodle; the answer arrives on the learner's thread. False when it is too busy. */
    public boolean guess(List<float[]> strokes, Consumer<Brain.Thought> answer) {
        return running && jobs.offer(new Guess(strokes, answer));
    }

    public boolean teach(List<float[]> strokes, int label, BiConsumer<Brain.Thought, Brain.Thought> answer) {
        return running && jobs.offer(new Lesson(strokes, label, answer));
    }

    /** Imagines a picture of a class it knows; the frames arrive on the learner's thread. False when it cannot. */
    public boolean imagine(int label, Consumer<List<float[]>> answer) {
        return running && status.get("imagines") instanceof List<?> known && known.contains(label) && jobs.offer(new Wish(label, answer));
    }

    /** Trains a new {@link Writer}; its samples arrive on the learner's thread. False when it cannot, or is writing already. */
    public boolean write(Consumer<Sample> answer) {
        if (!running || !Writer.available() || !writing.compareAndSet(false, true)) {
            return false;
        }
        boolean accepted = jobs.offer(new Start(answer));
        writing.set(accepted);
        return accepted;
    }

    public boolean writing() {
        return writing.get();
    }

    private void run() {
        try {
            brain = new Brain(CLASSES.size());
            imagination = new Imagination(CLASSES.size());
            // Compiles the inference plan now, so that the first doodle does not stall the swarm.
            gpu.take(() -> brain.think(new float[Doodle.PIXELS]));
            loadDigits();
            pending = digits == null ? 0 : config.learn().pretrainSteps();
            dreaming = digits == null ? 0 : config.learn().imagineSteps();
            dreams = Math.max(1, dreaming);
            while (running) {
                Job job = pending + dreaming > 0 || writer != null ? jobs.poll() : jobs.poll(1, TimeUnit.SECONDS);
                switch (job) {
                    case Guess g -> g.answer().accept(gpu.take(() -> brain.think(Doodle.rasterise(g.strokes()))));
                    case Lesson l -> {
                        float[] image = Doodle.rasterise(l.strokes());
                        retries.add(new Retry(steps + STEPS_PER_LESSON, image, gpu.take(() -> brain.think(image)), l.answer()));
                        var kept = lessons.get(l.label());
                        kept.addLast(l.strokes());
                        if (kept.size() > LESSONS_KEPT) {
                            kept.removeFirst();
                        }
                        pending = Math.max(pending, STEPS_PER_LESSON);
                        if (dreaming < DREAMS_PER_LESSON) {
                            dreaming = dreams = DREAMS_PER_LESSON;
                        }
                    }
                    case Wish w -> w.answer().accept(gpu.take(() -> imagination.imagine(w.label(), random)));
                    case Start s -> {
                        writer = Writer.ofJhive(SAMPLES.getLast());
                        // Its first step compiles the plans, which takes seconds on a new machine. Without the turn, the swarm goes on.
                        writer.train(random);
                        writer.draft().write(random);
                        reader = s.answer();
                    }
                    case null -> {
                    }
                }
                if (pending > 0) {
                    trainStep();
                } else if (dreaming > 0) {
                    dreamStep();
                } else if (writer != null) {
                    writeStep();
                    Thread.sleep(WRITER_PAUSE_MILLIS);
                } else {
                    continue;
                }
                // Leaves the GPU to the swarm between steps.
                Thread.sleep(4);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception | Error e) {
            Log.error("The learner stopped", e);
            status = Map.of("t", "brain", "state", "failed");
            broadcast.send(status);
        } finally {
            running = false;
        }
    }

    private void trainStep() {
        float[] images = new float[Brain.BATCH * Doodle.PIXELS];
        int[] labels = new int[Brain.BATCH];
        fillBatch(images, labels);
        loss = trainTimer.record(() -> gpu.take(() -> brain.train(images, labels)));
        steps++;
        pending--;
        if (testImages != null && (steps % 100 == 0 || pending == 0)) {
            accuracy = gpu.take(() -> brain.accuracy(testImages, testLabels));
        }
        if (steps % 4 == 0 || pending == 0) {
            report();
        }
        while (!retries.isEmpty() && steps >= retries.peek().step()) {
            Retry r = retries.poll();
            r.answer().accept(r.before(), gpu.take(() -> brain.think(r.image())));
        }
    }

    private void dreamStep() {
        float[] images = new float[Brain.BATCH * Doodle.PIXELS];
        int[] labels = new int[Brain.BATCH];
        fillBatch(images, labels);
        gpu.take(() -> imagination.train(images, labels, (float) dreaming / dreams, random));
        dreaming--;
        if (dreaming == 0) {
            IntStream.range(0, CLASSES.size()).filter(c -> !lessons.get(c).isEmpty()).forEach(practised::add);
        }
        if (dreaming % 100 == 0) {
            report();
        }
    }

    private void writeStep() {
        // A fast GPU waits here, so that the swarm has the same time for each word.
        if (SAMPLES.contains(writer.step() + 1) && System.nanoTime() - lastSample < SAMPLE_NANOS) {
            return;
        }
        gpu.take(() -> writer.train(random));
        if (!SAMPLES.contains(writer.step())) {
            return;
        }
        var draft = writer.draft();
        while (!draft.full()) {
            // One turn for each character, so that the swarm never waits for the whole text.
            gpu.take(() -> {
                draft.write(random);
                return null;
            });
        }
        lastSample = System.nanoTime();
        reader.accept(new Sample(writer.step(), SAMPLES.getLast(), draft.toString(), writer.done()));
        if (writer.done()) {
            writer = null;
            reader = null;
            writing.set(false);
        }
    }

    private void report() {
        // Halfway through, its pictures are readable.
        boolean ready = steps > 0 && dreaming <= Math.max(DREAMS_PER_LESSON, config.learn().imagineSteps() / 2);
        var known = IntStream.range(0, CLASSES.size()).filter(c -> ready && (digits != null && c < 10 || practised.contains(c))).boxed().toList();
        status = Map.of("t", "brain", "state", pending > 0 ? "learning" : "ready", "loss", loss, "steps", steps, "accuracy", accuracy,
                "device", JitnnRuntime.device(), "taught", lessons.stream().map(Deque::size).toList(), "imagines", known, "writes", Writer.available());
        broadcast.send(status);
    }

    /** Up to half of each batch is the room's doodles, evenly over the classes it has taught. */
    private void fillBatch(float[] images, int[] labels) {
        var taught = new ArrayList<Integer>();
        for (int c = 0; c < lessons.size(); c++) {
            if (!lessons.get(c).isEmpty()) {
                taught.add(c);
            }
        }
        int fromRoom = taught.isEmpty() ? 0 : digits == null ? Brain.BATCH : Math.min(Brain.BATCH / 2, taught.size() * 8);
        for (int i = 0; i < Brain.BATCH; i++) {
            if (i < fromRoom) {
                int label = taught.get(i % taught.size());
                var kept = List.copyOf(lessons.get(label));
                System.arraycopy(Doodle.jitter(kept.get(random.nextInt(kept.size())), random), 0, images, i * Doodle.PIXELS, Doodle.PIXELS);
                labels[i] = label;
            } else {
                int k = random.nextInt(digits.count);
                System.arraycopy(digits.images, k * Doodle.PIXELS, images, i * Doodle.PIXELS, Doodle.PIXELS);
                labels[i] = digits.labels[k];
            }
        }
    }

    private void loadDigits() throws InterruptedException {
        Path dir = Path.of(config.learn().data());
        try {
            Files.createDirectories(dir);
            for (String name : List.of("train-images-idx3-ubyte", "train-labels-idx1-ubyte", "t10k-images-idx3-ubyte", "t10k-labels-idx1-ubyte")) {
                download(name + ".gz", dir);
            }
            digits = Mnist.load(dir, true, true);
            Mnist test = Mnist.load(dir, false, true);
            testImages = Arrays.copyOf(test.images, TEST_IMAGES * Doodle.PIXELS);
            testLabels = Arrays.copyOf(test.labels, TEST_IMAGES);
        } catch (IOException e) {
            Log.warnf("No MNIST (%s): the network starts blank and learns only from the room", e);
            digits = null;
        }
    }

    private static void download(String name, Path dir) throws IOException, InterruptedException {
        Path target = dir.resolve(name);
        if (Files.exists(target)) {
            return;
        }
        Path part = Files.createTempFile(dir, name, ".part");
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            var request = HttpRequest.newBuilder(URI.create(MNIST + name)).timeout(Duration.ofSeconds(60)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofFile(part));
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode() + " for " + MNIST + name);
            }
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

}

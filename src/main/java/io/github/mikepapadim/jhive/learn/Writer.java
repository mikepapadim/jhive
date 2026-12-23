package io.github.mikepapadim.jhive.learn;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.JitnnRuntime;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.models.GPT2;
import ai.beestream.jitnn.nn.optim.Adam;
import io.quarkus.runtime.util.ClassPathUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A very small GPT that learns to write from a text, one character at a time. In jHive that text is
 * jHive's own source, so it goes from noise to something that looks like Java. Owned by one thread, like {@link Brain}.
 */
public final class Writer {

    /** A line break and the 95 printable ASCII characters. */
    private static final int CHARACTERS = 96;
    private static final int BATCH = 32;
    private static final float RATE = 2e-3f;
    private static final int WARM_UP = 50;
    /** Below 1, unlikely characters become rarer still. */
    private static final double TEMPERATURE = 0.7;
    private static final Pattern INDENT = Pattern.compile("(?m)^ +");

    private final int[] text;
    private final int context;
    private final int steps;
    private final GPT2 net;
    private final Adam optimiser;
    private int step;

    /** Learns from {@code text} in {@code steps} steps, and sees {@code context} characters at a time. */
    public Writer(String text, int steps, int context, int width, int heads, int layers) {
        // One space for each level of indentation, so that more of the program fits into the context.
        this.text = text.replace("    ", " ").chars().filter(c -> c == '\n' || c >= ' ' && c <= '~').map(c -> c == '\n' ? 0 : c - ' ' + 1).toArray();
        this.steps = steps;
        this.context = context;
        net = new GPT2(CHARACTERS, context, width, heads, layers, 8);
        optimiser = Adam.adamW(net.parameters(), RATE, 0.01f);
    }

    public static Writer ofJhive(int steps) {
        return new Writer(source(), steps, 96, 128, 4, 3);
    }

    /** Training takes a GPU: on a CPU it would need minutes. */
    public static boolean available() {
        return JitnnRuntime.onCuda() || JitnnRuntime.onMetal();
    }

    /** jHive's source without package and import lines. The build copies it next to the classes. */
    static String source() {
        var all = new StringBuilder();
        try {
            ClassPathUtils.consumeAsPaths(Writer.class.getClassLoader(), Writer.class.getName().replace('.', '/') + ".java", file -> {
                try (var files = Files.walk(file.getParent().getParent())) {
                    for (Path source : files.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
                        all.append(Files.readString(source).lines().filter(l -> !l.startsWith("import ") && !l.startsWith("package "))
                                .collect(Collectors.joining("\n", "", "\n")));
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return all.toString();
    }

    public int step() {
        return step;
    }

    public boolean done() {
        return step >= steps;
    }

    /** One optimiser step: guesses the next character everywhere in a few random pieces of the text. Returns the loss. */
    public float train(RandomGenerator random) {
        int[] seen = new int[BATCH * context];
        int[] next = new int[BATCH * context];
        for (int b = 0; b < BATCH; b++) {
            int from = random.nextInt(text.length - context);
            System.arraycopy(text, from, seen, b * context, context);
            System.arraycopy(text, from + 1, next, b * context, context);
        }
        step++;
        double decay = Math.max(0.05, (1 + Math.cos(Math.PI * step / steps)) / 2);
        optimiser.setLearningRate(RATE * Math.min(1, (float) step / WARM_UP) * (float) decay);
        Tensor guesses = net.forward(Tensor.of(seen, BATCH, context)).reshape(BATCH * context, CHARACTERS);
        Tensor loss = F.crossEntropy(guesses, Tensor.of(next, BATCH * context));
        loss.backward();
        optimiser.step();
        // jitNN is lazy: reading the loss runs this step now instead of queueing it.
        float value = loss.item();
        optimiser.zeroGrad();
        return value;
    }

    /** The first of the longest words of at most {@code max} letters in a text; empty when it has no such word. */
    public static String word(String text, int max) {
        String longest = "";
        for (String word : text.split("[^A-Za-z]+")) {
            longest = word.length() <= max && word.length() > longest.length() ? word : longest;
        }
        return longest;
    }

    /** Starts a new text, which begins on a new line. */
    public Draft draft() {
        return new Draft();
    }

    /** A text that grows by one character at a time, until it fills the context. */
    public final class Draft {

        private final int[] characters = new int[context];
        private int length = 1;

        public boolean full() {
            return length == context;
        }

        public void write(RandomGenerator random) {
            float[] guesses = Grad.inference(() -> net.forward(Tensor.of(characters.clone(), 1, context))).toFloatArray();
            int at = (length - 1) * CHARACTERS;
            double best = Double.NEGATIVE_INFINITY;
            for (int c = 0; c < CHARACTERS; c++) {
                best = Math.max(best, guesses[at + c]);
            }
            double[] odds = new double[CHARACTERS];
            double sum = 0;
            for (int c = 0; c < CHARACTERS; c++) {
                sum += odds[c] = Math.exp((guesses[at + c] - best) / TEMPERATURE);
            }
            double pick = random.nextDouble() * sum;
            int c = 0;
            while (c < CHARACTERS - 1 && (pick -= odds[c]) > 0) {
                c++;
            }
            characters[length++] = c;
        }

        @Override
        public String toString() {
            var out = new StringBuilder();
            for (int i = 1; i < length; i++) {
                out.append(characters[i] == 0 ? '\n' : (char) (characters[i] - 1 + ' '));
            }
            return INDENT.matcher(out).replaceAll(spaces -> "    ".repeat(spaces.group().length()));
        }
    }
}

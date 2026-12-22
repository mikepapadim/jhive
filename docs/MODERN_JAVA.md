# The modern Java in jHive

A tour for Java developers: which recent feature is used where, why it fits there, and what it replaces.
jHive needs JDK 25. Excerpts are copied from the source; follow the links for the rest.

| Feature | JEP | Final in JDK | Look at |
|---|---|---|---|
| Records | [395](https://openjdk.org/jeps/395) | 16 | [Learner], [Scene] |
| Sealed classes | [409](https://openjdk.org/jeps/409) | 17 | [Learner], [Swarm] |
| Pattern matching for `switch` | [441](https://openjdk.org/jeps/441) | 21 | [Learner], [Launch] |
| Text blocks | [378](https://openjdk.org/jeps/378) | 15 | [SceneGrammar] |
| Virtual threads | [444](https://openjdk.org/jeps/444) | 21 | [HiveSocket], [JvmPulse] |
| Foreign Function & Memory API | [454](https://openjdk.org/jeps/454) | 22 | through TornadoVM, in [Swarm] |
| Vector API | [508](https://openjdk.org/jeps/508) | not final: tenth incubator in 25 | through jinfer, in [Narrator] |
| Flight Recorder event streaming | [349](https://openjdk.org/jeps/349) | 14 | [JvmPulse] |
| Ahead-of-time cache | [483](https://openjdk.org/jeps/483), [514](https://openjdk.org/jeps/514), [515](https://openjdk.org/jeps/515) | 24, 25, 25 | [Launch] |
| Compact object headers | [519](https://openjdk.org/jeps/519) | 25 | [Launch] |

## Records, sealed types and pattern matching

The neural network belongs to one thread. Everyone else sends it jobs through a queue, and there are exactly two kinds:

```java
    private sealed interface Job {
    }

    private record Guess(List<float[]> strokes, Consumer<Brain.Thought> answer) implements Job {
    }

    private record Lesson(List<float[]> strokes, int label) implements Job {
    }
```

The learner takes one apart with a `switch`, which begins:

```java
                switch (job) {
                    case Guess g -> g.answer().accept(gpu.take(() -> brain.think(Doodle.rasterise(g.strokes()))));
                    case Lesson l -> {
```

- **Why here:** `Job` is sealed, so the compiler knows every case and there is no `default`. Add a third job and this `switch`
  stops compiling until you handle it. `case null` covers an empty queue in the same place.
- **Replaces:** a visitor, or a chain of `instanceof` tests and casts, and hand-written value classes.

Records also guard the edges. The compact constructor of [Scene] swaps unknown moods and palettes for defaults and shortens
the text, so no invalid `Scene` can exist, wherever it came from.

## Virtual threads

Each message from a browser is handled on a virtual thread of its own:

```java
@WebSocket(path = "/hive")
@RunOnVirtualThread
public class HiveSocket {
```

- **Why here:** the code reads from top to bottom and may block, without holding up the server's few event-loop threads.
- **Replaces:** a tuned thread pool, or a chain of callbacks.

Not everything is virtual. The swarm, the learner and the narrator each run on one long-lived platform thread, because they
compute rather than wait. The page shows how many virtual threads have run.

## Foreign Function & Memory API

jHive never calls this API itself; TornadoVM does. Particles live in TornadoVM's `FloatArray`, which wraps a
`MemorySegment` outside the Java heap:

```java
    protected final FloatArray particles;
```

- **Why here:** the garbage collector never moves this memory, so it can be copied to and from the GPU directly.
  TornadoVM 8.3.1 also reaches native code through the API's `Linker`, and its jars contain no native libraries.
- **Replaces:** JNI glue code compiled per platform, and `sun.misc.Unsafe` or direct `ByteBuffer`s.
- **In practice:** `--enable-native-access=ALL-UNNAMED` on the command line permits the native calls.

## Vector API

The language model runs on the CPU, inside this JVM. jinfer writes its kernels with `jdk.incubator.vector`, which turns Java
loops into SIMD instructions.

- **Why here:** the model needs no second process and no native library for its arithmetic.
- **Replaces:** native SIMD code behind JNI, or hoping that the JIT compiler vectorises a loop.
- **In practice:** the API is still incubating, so jHive starts with `--add-modules jdk.incubator.vector`, and the JVM prints a
  warning about it.

## Flight Recorder streaming

The page shows garbage-collection pauses while they happen. [JvmPulse] subscribes to the JVM's own events:

```java
        try (var events = new RecordingStream()) {
            events.enable("jdk.GarbageCollection");
            events.enable("jdk.VirtualThreadStart").withoutStackTrace();
            events.onEvent("jdk.VirtualThreadStart", e -> virtualThreads.increment());
```

- **Why here:** the JVM already measures all this; the application only listens.
- **Replaces:** a recording file opened later in a separate tool, a Java agent, or polling management beans.

## Leyden's AOT cache

The first run records a cache of loaded and linked classes and of method profiles. Later runs start from it:

```java
            command.add((ready ? "-XX:AOTCache=" : "-XX:AOTCacheOutput=") + cache);
```

- **Why here:** a demo should appear quickly. In [startup.json](startup.json) the median time until HTTP answers fell from
  782 ms to 416 ms, and until the first frame from 2885 ms to 2459 ms. That file names the machine, whose GPU was busy.
- **Replaces:** class-data sharing archives, or giving up the JIT compiler and dynamic class loading for a native image.
- **In practice:** a cache fits only the JDK and the jars it was recorded with. That is why [Launch] records it on your machine
  and names it after both.

## Compact object headers

One flag, `-XX:+UseCompactObjectHeaders`, shrinks the header of every object from 12 bytes to 8 on 64-bit JVMs. The code does
not change.

- **Why here:** it costs one flag, and small objects, such as messages and records, gain the most from it.
- **Replaces:** nothing; it was experimental in JDK 24 ([JEP 450](https://openjdk.org/jeps/450)) and is off by default in 25.

## GPU kernels in Java

This part is TornadoVM, not the JDK. A kernel is a static Java method; TornadoVM compiles its bytecode to CUDA C at run time.
Press **X** in jHive to see both side by side. `KernelContext` tells the method which particle it is:

```java
        for (int s = 0; s < SUBSTEPS; s++) {
            int hit = integrate(ctx.globalIdx, particles, segments, attractors, params, field, width, height);
            int cell = hit & CELL_MASK;
            ctx.atomicAdd(accum, cell, 1);
```

`TileContext` works on whole blocks of an array instead. This one runs a Fourier transform over 16 rows at a time:

```java
    public static void rowsForward(TileContext tc, FloatArray field, FloatArray spectrum) {
        PartitionView in = tc.partition(tc.view(field, ROWS, COLS, 2), LINES, COLS, 2);
        PartitionView out = tc.partition(tc.view(spectrum, ROWS, COLS, 2), LINES, COLS, 2);
        out.store(tc.fft().fft(in.load(tc.bidX(), 0, 0), 1), tc.bidX(), 0, 0);
    }
```

- **Why here:** `integrate` in [SwarmKernels] is ordinary Java. [CpuSwarm] calls the same method when there is no GPU, and the
  tests compare the two pictures. The tile kernels are in [Gravity].
- **Replaces:** CUDA C++ in separate files, a second build, and a JNI layer between them.

## Text blocks, and an LLM that cannot answer wrongly

Chat such as "spin like a galaxy" has to become a `Scene`. [SceneGrammar] gives the model a grammar, written as a text block:

```java
        return """
                root ::= "{\\"text\\":\\"%s\\",\\"mood\\":\\"" mood "\\",\\"palette\\":\\"" palette "\\"}"
                mood ::= %s
                palette ::= %s
                """.formatted(text, oneOf(moods), oneOf(stated(PALETTES, rest, Scene.PALETTES)));
```

- **Why here:** at every step the model may only pick tokens that the grammar allows, so it can name only moods that exist. The
  lists come from [Scene], so the grammar and the game cannot drift apart. What a request states outright, such as a colour
  or the word to write, is fixed before the model starts. It can still misread the rest.
- **Replaces:** asking for JSON politely, then repairing it with regular expressions and retries.

[CpuSwarm]: ../src/main/java/io/github/mikepapadim/jhive/gpu/CpuSwarm.java
[Gravity]: ../src/main/java/io/github/mikepapadim/jhive/gpu/Gravity.java
[HiveSocket]: ../src/main/java/io/github/mikepapadim/jhive/room/HiveSocket.java
[JvmPulse]: ../src/main/java/io/github/mikepapadim/jhive/web/JvmPulse.java
[Launch]: ../scripts/Launch.java
[Learner]: ../src/main/java/io/github/mikepapadim/jhive/learn/Learner.java
[Narrator]: ../src/main/java/io/github/mikepapadim/jhive/llm/Narrator.java
[SceneGrammar]: ../src/main/java/io/github/mikepapadim/jhive/llm/SceneGrammar.java
[Scene]: ../src/main/java/io/github/mikepapadim/jhive/room/Scene.java
[Swarm]: ../src/main/java/io/github/mikepapadim/jhive/gpu/Swarm.java
[SwarmKernels]: ../src/main/java/io/github/mikepapadim/jhive/gpu/SwarmKernels.java

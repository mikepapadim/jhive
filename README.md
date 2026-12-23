<h1 align="center">jHive: Java for the AI-native stack</h1>

<p align="center"><strong>A million particles, a neural network and an LLM, shared live by everyone in the room.<br>One JVM. All Java. No Python, no cloud API.</strong></p>

<p align="center"><img src="docs/demo.gif" width="860" alt="Ada types a sentence and the swarm of glowing particles spells JAVA FOR AI. Three other players pull at it. Ada draws a heart, the network mistakes it for a digit, she teaches it, and it recognises her next heart. Chat turns the swarm into a galaxy and then a black hole. Last, the X-ray shows the running Java method beside the CUDA C that TornadoVM generated from it."></p>

<p align="center"><sub>Recorded from the running app by <a href="scripts/record.mjs">scripts/record.mjs</a>, with four browsers and 1,048,576 particles on an NVIDIA RTX 4090. Without a GPU, the CPU runs 131,072. <a href="docs/demo.mp4">Sharper video</a></sub></p>

## What is this?

A web page full of glowing dots, the *swarm*, that you and your friends play with together.

| You do this | This happens | What it shows |
|---|---|---|
| Hold the mouse button and move | The dots follow, on everyone's screen | Java moves a million dots on the GPU, 30 times a second |
| Draw a heart | The dots form a heart, then a constellation, and a small neural network guesses what you drew | Java runs a neural network on the same GPU |
| Click a number in the network's panel | A cloud of noise tightens into a digit that nobody drew | A small diffusion model, trained in the same JVM while you watch, imagines it. Teach it a heart, and it can imagine that too |
| Tell it "that was a heart" | It practises, and gets better at hearts | Java also *trains* the network, while you play |
| Click "Teach a tiny GPT to write" (needs a GPU) | Random letters turn into something like Java within half a minute, and the dots spell its words | A small language model learns from scratch, from the source code of the program you are looking at |
| Type "write JAVA in gold" | The dots turn gold and spell JAVA | Java runs a language model (LLM), which turns your words into instructions for the dots |
| Press X | You see the code that moves the dots | The GPU code is generated from ordinary Java |

<p align="center"><img src="docs/tiny-gpt.gif" width="720" alt="A golden galaxy of particles spells what a tiny GPT writes while it learns: QcwQnkW, ghoorre, itetese, Swarm, String, nuntime, longesor and private. A panel shows the text around each word."></p>

<p align="center"><sub>The tiny GPT learns to write from jHive's own source, and the dots spell one word from each sample. One run on an RTX 3070 with 1,048,576 particles, played about twice as fast.</sub></p>

**The point:** a simulation, a neural network, a language model and a live website usually take several programs in several languages. Here they are one Java program on one computer, and nothing you type or draw goes to a cloud service.

## Try it

You need [JBang](https://www.jbang.dev), a JDK 25 and, for the full swarm, an NVIDIA GPU with the CUDA toolkit.

```bash
jbang jhive@mikepapadim/jhive
```

Open <http://localhost:8080> and send your machine's address to a colleague on the same network. JBang asks once whether you trust this repository. The first start downloads the app (30 MB), a language model (about 730 MB) and MNIST. Add `--no-llm` to skip the model, or `--cpu` to run a smaller swarm without a GPU.

The process uses about 3 to 4 GB of memory during a day. In a four-hour test on an RTX 4090 it held 30 frames per second and grew from 2.9 GB after ten minutes to 3.6 GB, most of it in the first hour. After that it grows slowly with chat, because the language model remembers earlier wishes, up to a limit of 2 GB.

New here? Click **▶ Show me** and jHive plays itself for less than a minute; any click or key stops it.

Some things to try: choose **Push** to scatter the dots, teach the network a star, a bolt or a smile, or type "spin like a pink galaxy". Everything also works when you are alone in the room.

The language model comments on what happens in the room. To hear those remarks spoken, by a second Java program on the same computer, follow [the voice guide](docs/narration.md).

## How it works

<p align="center"><img src="docs/architecture.svg" width="860" alt="Browsers talk to one JVM over WebSockets. Inside it, Quarkus feeds the swarm on TornadoVM and the learner on jitNN, which share the GPU, and the narrator on jinfer, which uses the CPU."></p>

| Technology | What it does here | Code |
|---|---|---|
| [TornadoVM](https://github.com/beehive-lab/TornadoVM) | Physics and rendering of 1,048,576 particles, 4 steps per frame, as `KernelContext` kernels | [SwarmKernels](src/main/java/io/github/mikepapadim/jhive/gpu/SwarmKernels.java) |
| CUDA Tile and MathDx | Gravity between all particles: cuFFTDx inside Java `TileContext` kernels, or cuFFT without them | [Gravity](src/main/java/io/github/mikepapadim/jhive/gpu/Gravity.java) |
| [jitNN](https://github.com/beestream-ai/jitNN) | A CNN that learns the room's doodles and a diffusion model that imagines them, on the same GPU, between frames | [Brain](src/main/java/io/github/mikepapadim/jhive/learn/Brain.java), [Learner](src/main/java/io/github/mikepapadim/jhive/learn/Learner.java), [Imagination](src/main/java/io/github/mikepapadim/jhive/learn/Imagination.java) |
| [jinfer](https://github.com/qxoticai/qxotic), through [LangChain4j](https://docs.langchain4j.dev) | An LLM in the same process, on the CPU. It turns chat into a scene (a word, a movement and a colour) and comments on the room. A grammar keeps its answers valid | [Narrator](src/main/java/io/github/mikepapadim/jhive/llm/Narrator.java) |
| [Quarkus](https://quarkus.io) | WebSockets on virtual threads, health and metrics | [HiveSocket](src/main/java/io/github/mikepapadim/jhive/room/HiveSocket.java) |
| [Project Leyden](https://openjdk.org/projects/leyden/) | An ahead-of-time cache that JBang records on your first run | [Launch](scripts/Launch.java) |
| JDK Flight Recorder | Live garbage-collection pauses and virtual-thread counts on the page | [JvmPulse](src/main/java/io/github/mikepapadim/jhive/web/JvmPulse.java) |

The server sends every browser the same 480x270 density field 30 times a second, so bandwidth does not grow with the number of particles. WebGL adds the colour, trails and glow.

## Start-up with Leyden

<p align="center"><img src="docs/race.gif" width="720" alt="Time from JVM launch to first HTTP response: 782 ms on a plain JVM, 416 ms with the AOT cache"></p>

Median time from launch to the first HTTP response is **782 ms** on a plain JVM and **416 ms** with the AOT cache, over 7 runs each. The first frame comes later, once the kernels are ready. Another process was keeping this GPU busy during the runs, so treat those first-frame times as pessimistic. Raw data: [docs/startup.json](docs/startup.json), from [scripts/bench-startup.sh](scripts/bench-startup.sh).

## Build it yourself

```bash
mvn package        # includes the CPU tests
java --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector -XX:+UseCompactObjectHeaders -jar target/quarkus-app/quarkus-run.jar
```

With Docker and the NVIDIA container toolkit:

```bash
docker build -t jhive .
docker run --rm --gpus all -p 8080:8080 -v jhive-data:/home/jhive/.jhive -v jhive-cache:/home/jhive/.cache jhive
```

The two volumes keep the language model, the training data and the compiled GPU kernels for the next start.

**CUDA Tile gravity** needs CUDA 13.5 and NVIDIA's MathDx Tile. [scripts/install-mathdx.sh](scripts/install-mathdx.sh) puts both under `~/.jhive` and leaves your system's CUDA alone. The page says which solver is running.

**Settings** go on the command line, such as `-Djhive.particles=262144` on a small GPU. [HiveConfig](src/main/java/io/github/mikepapadim/jhive/HiveConfig.java) lists them all.

## Good to know

- [How we built it](https://www.tornadovm.org/blogs/jhive-a-million-particles-a-neural-network-and-an-llm-in-one-jvm): the GPU kernels, the gravity and two JVM surprises, on the TornadoVM blog.
- [The modern Java in jHive](docs/MODERN_JAVA.md) shows which recent Java feature is used where, and why.
- The LLM is small. Its scenes are always valid, but it can misread an unusual request: it got 50 of our 60 test commands right.
- For a smaller download (380 MB instead of 730 MB), add `-Djhive.llm.model=LiquidAI/LFM2.5-350M-GGUF:Q8_0`. That model got 47 of the 60 right.
- There are no accounts and no moderation. Run it on a network you trust.
- Linux with an NVIDIA GPU is tested most. Apple silicon runs through Metal in CI, on GitHub's virtual Macs, but nobody has tried it on a real Mac yet.
- "Model does not exist, or is gated" usually means an expired Hugging Face token. Start with `HF_TOKEN_PATH=/dev/null`.

## Credits

[Michalis Papadimitriou](https://github.com/mikepapadim), Astra 6.3 and Claude Opus 5.6 built jHive together. [AGENTS.md](AGENTS.md) describes how.

[Apache License 2.0](LICENSE)

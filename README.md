# jHive

**A multiplayer GPU playground in one JVM.** Everyone opens one URL and shares a glowing swarm of
a million particles. Cursors pull the swarm, drawings train a neural network live, and a local LLM
comments on it. No Python, no cloud API.

> **Status: early development.** The compatibility spike is in place; the playground itself is being built.

| Technology | Role |
|---|---|
| [TornadoVM](https://github.com/beehive-lab/TornadoVM) | Particle physics and rendering on the GPU, as Java `KernelContext` kernels |
| [jitNN](https://github.com/beestream-ai/jitNN) | A small CNN, trained live on the room's doodles |
| [jinfer](https://github.com/qxoticai/qxotic) | An LLM running inside the same JVM, on the CPU |
| [Quarkus](https://quarkus.io) | WebSockets, HTTP, health and metrics |
| [Project Leyden](https://openjdk.org/projects/leyden/) | An ahead-of-time cache for faster start-up |

## Build

Needs JDK 25, Maven, an NVIDIA GPU and the CUDA toolkit.

```bash
mvn package -DskipTests
java --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector -jar target/quarkus-app/quarkus-run.jar
```

## Credits

[Michalis Papadimitriou (@mikepapadim)](https://github.com/mikepapadim), Astra 6.3 and Claude Opus 5.6 built jHive together.

## License

[Apache License 2.0](LICENSE)

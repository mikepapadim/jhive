# Hear the swarm

Choose **Galaxy**, **Java** or **Freeze**, then **Speak scene**. A local language model
writes a short reaction and produces the audio in the same reply. To try it with your
own particles, connect to jHive and send “spin like a galaxy”.

[VoiceRoom](../scripts/voice-llm/VoiceRoom.java) runs as a separate Java process on the
CPU. It leaves the jHive application and its default language model unchanged.

## Try it without weights

From the repository root, use JDK 25 and [JBang](https://www.jbang.dev/).

```sh
jbang scripts/voice-llm/VoiceRoom.java --captions
```

Open <http://127.0.0.1:18211/> on the same machine. The three illustrations work
without a jHive server. A connected room also shows live frames, the current scene
and any text commentary. JBang resolves the Java libraries on first use. VoiceRoom
never downloads model files or requests a microphone.

## Enable the voice

Stop the captions process with Ctrl+C. Get these two files from the same
[LiquidAI LFM3-Omni-2B release](https://huggingface.co/LiquidAI/LFM3-Omni-2B-GGUF/tree/d508b88f08a5b4286f2d2805a6a8d69a0ff44c72)
and check the model licence there. Together the files take about 2.8 GB on disk.
The examples below use the ignored folder
`dist/voice-llm/weights`. You can give JBang any two local paths.

| File | SHA-256 of the tested file |
| --- | --- |
| `LFM3-Omni-2B-Q8_0.gguf` | `59118f661eaacb93d204723d76355b53347f0940b508c11412f6290fd49158d4` |
| `mmproj-LFM3-Omni-2B-F16.gguf` | `361bc95192c7d9156b566fcd4e48930363b78218e493fb1be607456bd51586e3` |

```sh
jbang scripts/voice-llm/VoiceRoom.java \
  dist/voice-llm/weights/LFM3-Omni-2B-Q8_0.gguf \
  dist/voice-llm/weights/mmproj-LFM3-Omni-2B-F16.gguf
```

Reload the page. Both commands accept a different port as their last argument.
Use the printed `127.0.0.1` address. The server checks the host and browser origin.

* **Speak scene** requests one reaction. It plays once when complete. If the browser
  blocks sound, press **Replay**. Replay reuses the clip, and **Save WAV** saves it locally.
* **Stop** halts playback or cancels an unfinished reply. A scene change or disconnect
  also discards the old audio. If the model is busy finishing a cancellation, retry shortly.
* A caption remains readable if audio is missing or playback fails. The caption comes
  from the model, so pronunciation and wording can differ. The chat model has one voice.
* **Pause motion** freezes the picture. The page starts paused with reduced motion enabled.

## Use a live room

Use a current browser with `DecompressionStream`. For a CPU room with learning
and the language model disabled, run this in another terminal from the repository root.

```sh
mvn package
java --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector \
  -XX:+UseCompactObjectHeaders -Dquarkus.http.host=127.0.0.1 -Dquarkus.http.port=18210 \
  -Djhive.gpu=false -Djhive.learn.enabled=false -Djitnn.backend=cpu \
  -Djhive.llm.enabled=false -jar target/quarkus-app/quarkus-run.jar
```

Enter `18210` in **Local port** and select **Connect to jHive**. This tab is one
player. The left panel now draws real density and speed frames from `/hive`.
The voice can react to the current scene even when chat is off.

For prompts, start jHive with `-Djhive.llm.enabled=true` instead. jHive may fetch
its own director model on first use. Wait for **Send** to become available, send
“spin like a galaxy”, then select **Speak scene** when the mood changes to `vortex`.
Prompts and scenes are shared with other players. The voice stays in this tab.

1. The [room director](../src/main/java/io/github/mikepapadim/jhive/llm/Narrator.java)
   uses LangChain4j and jinfer to turn the prompt into a scene. Streamed `say` messages
   appear separately as **Room commentary**.
2. On request the browser sends only the mood, palette and displayed word to the
   local voice process. It sends neither the chat history nor the particle frames.
3. [jinfer-lfm3](https://github.com/qxoticai/qxotic/tree/main/jinfer/jinfer-lfm3)
   and `jam-native` 0.4.1 run the voice model. `ChatEngine` requests `TEXT` and `AUDIO`
   together. The page draws the waveform from the returned 16-bit PCM samples.

**First audio** measures time from the model call to the first audio chunk.
**Total** includes the complete reply and WAV encoding. Playback waits for that
complete clip. The model load, network and playback time are outside these numbers.

On Linux with an Intel Core i9-14900, four CPU cores for VoiceRoom, OpenJDK
25.0.2 and JBang 0.135.1, the first live galaxy reply took 2.08 s to first
audio and 5.65 s to finish. The clip lasted 4.16 s. Repeating the scene with
the browser check below took 0.31 s and 3.34 s respectively. The voice JVM
peaked at 3.26 GiB of resident memory across these runs, measured with
`VmHWM` in `/proc/<pid>/status`. Allow additional memory for jHive and the
browser. These are individual runs with the files above.

## Verify

The [loopback checks](../scripts/voice-llm/VoiceRoomTest.java) use an in-memory
voice substitute. They need no weights, audio device or running server.

```sh
jbang scripts/voice-llm/VoiceRoomTest.java
```

For the optional [browser check](../scripts/voice-llm/check.mjs), start an empty
jHive on port 18210 and VoiceRoom on 18211. Use Node.js 20 or later and Chrome.
The arguments are the voice port, room port and Chrome executable. When speech
is enabled, enable the room director too. The test sends one prompt to the room.

```sh
npm install --no-save --no-package-lock playwright-core
node scripts/voice-llm/check.mjs 18211 18210 /usr/bin/google-chrome
```

The check follows the player count through connection, disconnect, rejoin and
browser close. In voice mode it also checks the scene, caption, WAV format, playback,
replay and cancellation. In captions mode it checks that no speech request was made.
Close the page and use Ctrl+C in each server terminal to finish.

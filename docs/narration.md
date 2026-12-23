# Inside a prompt

Open [inside-jhive.html](inside-jhive.html) from a local checkout. Run **Spin like a galaxy**
or **Write JAVA in gold**. These are browser illustrations. They open no connection,
need no weights and show no invented measurements. Pause the sky or use the arrow keys
to turn it. **Try a sample caption** works without a room.

For the optional voice, [ReadRoom](../scripts/narration/ReadRoom.java) runs a second
Java process on the same machine. The room writes a caption and Kokoro reads those
words. To hear an audio language model compose its own response, try
[the separate LFM3-Omni experiment](voice-llm.md).

## Follow a real prompt

From the repository root, use JDK 25 and Maven. Start with the room model off to try
the live swarm without fetching any model weights.

```sh
mvn package
java --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector \
  -XX:+UseCompactObjectHeaders \
  -Dquarkus.http.host=127.0.0.1 -Dquarkus.http.port=18219 \
  -Djhive.gpu=false -Djhive.learn.enabled=false -Djitnn.backend=cpu \
  -Djhive.llm.enabled=false -jar target/quarkus-app/quarkus-run.jar
```

1. **Join room** on port `18219`. Hold the pointer down to pull particles, or focus
   the sky and use the arrow keys. This tab is one player. Pause freezes the view
   while the server keeps running. **Latest frame** updates a paused view.
2. To use the director and narrator, restart jHive with `-Djhive.llm.enabled=true`
   and rejoin. The room can download its own language model on first use. Wait for
   **Ready**, then **Send to room**. Prompts are shared with other players.
3. [Narrator](../src/main/java/io/github/mikepapadim/jhive/llm/Narrator.java)
   builds a LangChain4j `ChatRequest`. jinfer runs it on the CPU with a grammar for
   mood, palette and text. The tour shows your last request, the room’s latest
   `directed` reply and its server timing. Another player can change the scene.
4. The canvas draws density and speed from `/hive`. The solver and JVM readings come
   from the room. The browser counts decoded frames per second. The jitNN drawing
   classifier has its own status and is off with these flags.
5. Choose **Introduce me** to share a display name with the room. This requests
   commentary about a visitor joining. jHive leaves the name out of the model prompt.
   The narrator waits at least 14 seconds between lines.

## Hear it locally

Use [JBang](https://www.jbang.dev/) with JDK 25. For captions alone, either keep
the file open or serve the same page with `jbang scripts/narration/ReadRoom.java 18220 --captions`.
JBang resolves Java libraries on first use. ReadRoom has no model downloader or microphone input.

For speech, put [eSpeak NG](https://github.com/espeak-ng/espeak-ng) on `PATH` as
`espeak-ng`. It supplies phonemes. Get one model and one or more matching English
voices from the [tested GGUF revision](https://huggingface.co/simonfxr/kokoro.cpp-GGUF/tree/c64650d0950e0b718b6eeb2f18620e25daf5c90b).
See the [Kokoro-82M model card](https://huggingface.co/hexgrad/Kokoro-82M) for the
original model. The files below total about 136 MiB. Keep them outside Git.

| File under `dist/narration/weights/` | SHA-256 |
| --- | --- |
| `kokoro-82m-q8_0.gguf` | `61cc0186b3a761bdc31ba5d83b9228e4a72bf974cc5b94c281a5f450e683d2cc` |
| `voices/kokoro-voice-af_heart.gguf` | `c2f44076dfb8f9c098a85d634f6d6b46b038f80e3afdf695ff3b90f6d9ef473f` |
| `voices/kokoro-voice-am_michael.gguf` | `a2b71b49dd6320a2e235f8dfd176b197a2f76d5b32c1e3222efb08f117e78335` |

Stop the captions server if running. In another terminal, launch the reader.

```sh
jbang scripts/narration/ReadRoom.java 18220 \
  dist/narration/weights/kokoro-82m-q8_0.gguf \
  dist/narration/weights/voices/kokoro-voice-af_heart.gguf \
  dist/narration/weights/voices/kokoro-voice-am_michael.gguf
```

Open <http://127.0.0.1:18220/>. Select a voice and **Turn voice on**. Try the sample
before joining, or join the room and choose **Introduce me**. If the browser blocks
playback, press **Play clip**. **Mute now**, changing voices or leaving clears queued
audio and stops playback. A synthesis already running in Java can finish in the
background. Its result is discarded. Leaving switches voice off. Stop both processes
with Ctrl+C.

### What gets spoken

* The browser shows `say` fragments as they arrive. The first `done: true` for
  that ID closes the line. The final [character count](https://github.com/mikepapadim/jhive/pull/74)
  must match the text received in this tab. A visitor joining halfway sees the
  remaining words and hears the next complete line. Older rooms without `chars`
  support live captions only. The local sample still works.
* Repeated endings, abandoned IDs, a 12-second gap or switching voice mid-line
  cannot start speech. The voice must be on for the entire remark.
* The tab sends the completed text and selected voice index to the loopback reader.
  It accepts up to 512 UTF-16 code units and runs one synthesis at a time.
  `JinferSpeechModel` with [jinfer-kokoro 0.4.1](https://repo.maven.apache.org/maven2/com/qxotic/jinfer-kokoro/0.4.1/)
  returns a mono 24 kHz PCM WAV. The waveform shows peaks from that clip. Synthesis
  time covers the Java call, excluding model setup, transfer and playback.
* If speech fails, the caption stays visible. Check the local files and run
  `espeak-ng --version`. After cancelling, allow a busy reader to finish before
  requesting another line.

## Check the tour

[ReadRoomTest](../scripts/narration/ReadRoomTest.java) uses test voices. Its simulated
failure prints an expected `IllegalStateException` message. The [browser checks](../scripts/narration/check.mjs)
use Node.js 20 or later, Playwright Core and Chrome with audio muted.

```sh
jbang scripts/narration/ReadRoomTest.java
npm install --no-save --no-package-lock playwright-core
node scripts/narration/check.mjs file offline /usr/bin/google-chrome
node scripts/narration/check.mjs 18220 18219 /usr/bin/google-chrome
```

The first browser check needs no server. The second takes the reader port, the
empty jHive room’s port and the browser executable. It sends a prompt and an
introduction when the room model is ready. Run it with the model off to check
manual control, or with `--captions` on the reader to check text alone.

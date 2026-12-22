# Four ways to play with jHive

Open [index.html](index.html) from a local checkout in a recent browser. No build, server or download is needed for the four illustrations. The page makes no network requests until you choose **Connect to jHive** and join a local room.

**Start with Galaxy.** One button turns a sky into your name. Then you can ask the real language model to do the same thing and see exactly what it understood.

## A 30-second tour

1. **Galaxy** — Choose **Form word**, then **Release stars**. Drag to turn the galaxy.
2. **Constellation** — Press **Light it up** on the fox. Draw your own shape to replace it.
3. **Prompt** — Run **Spin like a pink galaxy**. Follow the three steps from the request to the scene and the particles.
4. **Shared orbits** — Start an orbit. Switch from **Pull** to **Push**, or drag your own path.

With focus on the sky, use the arrows to turn, draw or move. In Constellation, Space starts and ends a stroke and Enter lights it up. Escape releases the cursor. The pause button and the system reduced-motion setting give you stills, a single orbit step and a **Latest frame** button in a live room.

## Which works best?

| Experiment | First action | Browser response | What the live version shows |
|---|---|---:|---|
| Galaxy | Form JAVA | 37 ms | **Share word in room** asks the director to write the word in gold. It can misread the request. |
| Constellation | Light the fox | 30 ms | **Share drawing in room** sends the strokes. The swarm draws the lines and then gathers at the corners. The effect works with the learner off. |
| Prompt | Run the galaxy example | 45 ms | The clearest view of the AI. LangChain4j sends the request to jinfer. The room returns a mood, colour, optional word and model time. |
| Shared orbits | Step through orbit | 33 ms | One real cursor steers the swarm. A second player sees it too. Only the physics engine is needed. |

Times are medians of five runs of [check.mjs](check.mjs) on an Intel Core i9-14900, Linux, Chrome 151 at 1366 × 850, GPU disabled. With reduced motion on, the script clicks the first action and waits two animation frames to allow the browser to paint. This measures the local response once the experiment is open. It excludes reading, animation settling, model inference and server startup.

All four illustrations use Canvas 2D in the browser. The example answers are scripted. In a room, **Prompt** and **Shared orbits** colour the actual density and speed frames from jHive. The footer reports the server's solver, particle count and JVM readings, plus the rate of frames decoded here. Galaxy and Constellation stay local until you share. The live effects use jHive's own font and [constellation algorithm](../../src/main/java/io/github/mikepapadim/jhive/gpu/Shape.java), so they look different.

## Connect a local room

Use JDK 25 and Maven at the project root. For a CPU room with both models off, run

```sh
mvn package
java --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector \
  -XX:+UseCompactObjectHeaders -Dquarkus.http.host=127.0.0.1 -Dquarkus.http.port=18215 \
  -Djhive.gpu=false -Djhive.learn.enabled=false -Djitnn.backend=cpu \
  -Djhive.llm.enabled=false -jar target/quarkus-app/quarkus-run.jar
```

Join port `18215`. Try sharing the fox and wait about five seconds for its corners to become stars. For live prompts, restart with `-Djhive.llm.enabled=true`. The first run may download the [default model](../../README.md#try-it). A GPU is optional.

One page uses one connection to `ws://127.0.0.1:<port>/hive` across all four views. Other players in that room can see your shared prompts, resulting shapes and live cursor. The displayed time comes from the last `directed` message for the whole room. There is no request ID, so another player's result can appear. A scene expiring on its own produces no model timing. **Leave room** returns to the illustrations.

## Repeat the checks

Use Node 20 or newer, Chrome and `playwright-core`. Run the live check against an otherwise empty test room. It shares a fox and, if the director is available, a short prompt.

```sh
npm install --no-save --no-package-lock playwright-core@1.62.1
node docs/variations/check.mjs
node docs/variations/check.mjs 18215 /usr/bin/google-chrome
```

Replace the Chrome path as needed. Use `offline` instead of the port for just the local checks. The script checks network silence, keyboard use, responsive layouts, real frame delivery, explicit sharing, cursor release and player counts through a disconnect and rejoin.

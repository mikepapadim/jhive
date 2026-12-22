# Teach it, then try again

Open [teach.html](teach.html) from a local checkout. You can draw offline. To get real scores, start a **disposable, empty local jHive**. A lesson updates that room’s model. Leaving the room clears the page’s results, and restarting the server starts a new model.

From the project root with Maven and JDK 25, run

```sh
mvn package
java --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector \
  -XX:+UseCompactObjectHeaders -Dquarkus.http.host=127.0.0.1 -Dquarkus.http.port=18217 \
  -Djhive.gpu=false -Djitnn.backend=cpu -Djhive.learn.enabled=true \
  -Djhive.llm.enabled=false -jar target/quarkus-app/quarkus-run.jar
```

The learner uses MNIST and may fetch it at first startup. No LLM is needed.

1. Choose **Join room** on port `18217`. Draw a heart or use the example. With the canvas focused, use Space to put the pen down or lift it, and the arrows to move. The first stroke replaces the example.
2. Once training is ready, press **Ask for a guess**. The swarm follows the drawing whatever the network guessed. Look at **First layer** to see how its eight filters responded.
3. Pick the true label. **Teach and replay** gives the classifier one example, waits for it to practise and sends the exact same strokes once. Each column shows the top guess. The bars compare the score of the *same chosen label* on both attempts. The score can also fall.
4. Choose **Show changes** to see where filter responses weakened or strengthened. The paired maps use a shared scale. The change view uses the largest absolute difference across all filters. These activations show how the first layer responded. They cannot explain the final decision on their own.
5. **Try a fresh drawing** checks a different example without teaching again. Success on the original drawing alone tells you very little about recognition of new drawings.

The swarm view can be paused. With reduced motion enabled, it opens as a snapshot. All drawings and results stay in memory in the page and the local room.

## Messages the page needs

One WebSocket to `ws://127.0.0.1:<port>/hive` uses the existing [room protocol](../../src/main/java/io/github/mikepapadim/jhive/room/HiveSocket.java).

| Message | Use |
|---|---|
| `hello`, `engine`, `tick` | Read the player ID, labels, map sizes, solver and occupants. Leave if another player is present. |
| `brain` | Wait for a ready classifier. Save the classifier step count when sending the label. |
| `doodle` → `guess` | Keep the exact outgoing JSON. Accept the active player’s probabilities and feature maps while waiting for one answer. |
| `teach` → `taught` | Send a class index once, only on the visitor’s button press. Match the room’s acknowledgment by player name and index. |
| `brain` → `doodle` → `guess` | After both the acknowledgment and a ready state with a higher step count, replay once. Background updates from Imagine can repeat the same step. |
| Binary frames | Display the density plane from the room with local colouring. Scores come from `guess` alone. |

There is no drawing or lesson ID on the wire. The page allows one unanswered drawing per connection and closes on timeout. A server may finish an accepted lesson after disconnect. A shared-room version would need a way to attribute the completed lesson to the right drawing.

## Reproduce the check

With Node 20 or newer, Chrome and the local room running, use

```sh
npm install --no-save --no-package-lock playwright-core@1.62.1
node docs/variations/teach-check.mjs 18217 /usr/bin/google-chrome target/lesson
```

The last argument optionally saves screenshots and `lesson.json` under the ignored build directory. The script checks real replies, exact replay bytes, a fresh keyboard sketch, one lesson, two viewport sizes, reduced motion and player counts through a reconnect. The guesses vary between runs. It checks the values the page shows against the server instead of assuming a particular answer.

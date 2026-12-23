package io.github.mikepapadim.jhive.room;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.github.mikepapadim.jhive.gpu.Shape;
import io.github.mikepapadim.jhive.gpu.Swarm;
import io.github.mikepapadim.jhive.learn.Brain;
import io.github.mikepapadim.jhive.learn.Doodle;
import io.github.mikepapadim.jhive.learn.Learner;
import io.github.mikepapadim.jhive.learn.Writer;
import io.github.mikepapadim.jhive.llm.Narrator;
import io.quarkus.logging.Log;
import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnError;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import io.smallrye.common.annotation.RunOnVirtualThread;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** The browser's side of the room. Everything a client sends is bounded and validated here. */
@WebSocket(path = "/hive")
@RunOnVirtualThread
public class HiveSocket {

    private static final int MAX_POINTS = 2000;
    /** How long the swarm shows each step from noise to picture. */
    private static final long IMAGINE_NANOS = 180_000_000;
    private static final int MAX_STROKES = 40;
    /** In letters; the swarm can show this many clearly. */
    private static final int LONGEST_WORD = 8;
    private static final AtomicInteger IDS = new AtomicInteger();

    private final Hive hive;
    private final Broadcast broadcast;
    private final Learner learner;
    private final Narrator narrator;
    private final JsonMapper json;

    HiveSocket(Hive hive, Broadcast broadcast, Learner learner, Narrator narrator, JsonMapper json) {
        this.hive = hive;
        this.broadcast = broadcast;
        this.learner = learner;
        this.narrator = narrator;
        this.json = json;
    }

    @OnOpen
    void open(WebSocketConnection connection) {
        int id = IDS.incrementAndGet();
        hive.join(connection.id(), new Player(id, "guest " + id));
        broadcast.sendTo(connection, Map.of("t", "hello", "id", id, "width", Swarm.WIDTH, "height", Swarm.HEIGHT,
                "classes", Learner.CLASSES, "maps", Brain.MAPS, "mapSide", Brain.MAP_SIDE));
        List<Supplier<Object>> states = List.of(hive::engine, learner::status, narrator::status, () -> Map.of("t", "scene", "scene", hive.scene()));
        var sent = states.stream().map(Supplier::get).toList();
        sent.forEach(state -> broadcast.sendTo(connection, state));
        broadcast.add(connection);
        // What changed before the browser was added was not broadcast to it.
        for (int i = 0; i < states.size(); i++) {
            Object now = states.get(i).get();
            if (!now.equals(sent.get(i))) {
                broadcast.sendTo(connection, now);
            }
        }
    }

    @OnClose
    void close(WebSocketConnection connection) {
        broadcast.remove(connection);
        hive.leave(connection.id());
    }

    /** A lost connection is no fault of the server; {@link #close} cleans up. Other errors are still logged. */
    @OnError
    void lost(IOException e) {
        Log.debug("A browser's connection was lost", e);
    }

    @OnTextMessage
    void message(String text, WebSocketConnection connection) {
        Player player = hive.player(connection.id());
        JsonNode message;
        try {
            message = json.readTree(text);
        } catch (JacksonException e) {
            return;
        }
        if (player == null || message == null) {
            return;
        }
        switch (message.path("t").asString("")) {
            case "name" -> {
                String name = clean(message.path("name").asString(""), 16);
                if (!name.isEmpty()) {
                    player.name = name;
                    narrator.comment(name + " joined the room");
                }
            }
            case "move" -> {
                player.x = bounded(message.path("x"), Swarm.ASPECT);
                player.y = bounded(message.path("y"), 1);
                player.down = message.path("down").asBoolean(false);
                player.push = message.path("push").asBoolean(false);
                player.active = message.path("active").asBoolean(true);
            }
            case "doodle" -> doodle(player, strokes(message.path("strokes")));
            case "teach" -> teach(player, message.path("label").asInt(-1));
            case "imagine" -> imagine(player, message.path("label").asInt(-1));
            case "write" -> write(connection);
            case "chat" -> chat(player, clean(message.path("text").asString(""), 120), connection);
            default -> {
            }
        }
    }

    private void doodle(Player player, List<float[]> strokes) {
        if (strokes.isEmpty()) {
            return;
        }
        player.doodle = strokes;
        float width = Swarm.ASPECT * 0.5f, height = 0.62f;
        hive.form(Shape.ofStrokes(strokes).fit(width, height), Shape.constellation(strokes).fit(width, height));
        learner.guess(strokes, thought -> broadcast.send(Map.of("t", "guess", "player", player.id, "name", player.name,
                "probabilities", thought.probabilities(), "maps", thought.maps())));
    }

    private void teach(Player player, int label) {
        var doodle = player.doodle;
        if (label < 0 || label >= Learner.CLASSES.size() || doodle.isEmpty() || !learner.teach(doodle, label, (before, after) -> broadcast.send(Map.of("t", "again", "player", player.id,
                "label", label, "before", before.probabilities(), "probabilities", after.probabilities(), "maps", after.maps())))) {
            return;
        }
        player.doodle = List.of();
        String what = Learner.CLASSES.get(label);
        broadcast.send(Map.of("t", "taught", "name", player.name, "label", label));
        narrator.comment(player.name + " taught the neural network to recognise a drawing of: " + what);
    }

    private void imagine(Player player, int label) {
        learner.imagine(label, frames -> {
            hive.form(frames.stream().map(f -> Shape.ofImage(f, Doodle.SIDE, 0.8f)).toList(), IMAGINE_NANOS);
            broadcast.send(Map.of("t", "imagined", "name", player.name, "label", label));
        });
    }

    /** Everyone sees the samples, and the swarm spells a word from each. Only the one who asked hears that this server cannot do it. */
    private void write(WebSocketConnection connection) {
        var first = new AtomicBoolean(true);
        boolean started = learner.write(s -> {
            String word = Writer.word(s.text(), LONGEST_WORD);
            hive.spell(word, first.getAndSet(false));
            broadcast.send(Map.of("t", "writes", "step", s.step(), "of", s.of(), "text", s.text(), "word", word, "done", s.done()));
        });
        if (!started && !learner.writing()) {
            broadcast.sendTo(connection, Map.of("t", "writes", "available", false));
        }
    }

    private void chat(Player player, String text, WebSocketConnection connection) {
        if (text.isEmpty()) {
            return;
        }
        broadcast.send(Map.of("t", "chat", "name", player.name, "hue", player.hue, "text", text));
        boolean asked = narrator.direct(text, (scene, millis) -> {
            hive.play(scene);
            broadcast.send(Map.of("t", "directed", "scene", scene, "ms", millis));
        });
        if (!asked) {
            broadcast.sendTo(connection, Map.of("t", "busy"));
        }
    }

    private static List<float[]> strokes(JsonNode node) {
        var strokes = new ArrayList<float[]>();
        int points = 0;
        for (JsonNode s : node) {
            int n = s.size() / 2;
            points += n;
            if (n == 0 || points > MAX_POINTS || strokes.size() == MAX_STROKES) {
                break;
            }
            float[] xy = new float[n * 2];
            for (int i = 0; i < n; i++) {
                xy[2 * i] = bounded(s.get(2 * i), Swarm.ASPECT);
                xy[2 * i + 1] = bounded(s.get(2 * i + 1), 1);
            }
            strokes.add(xy);
        }
        return strokes;
    }

    private static float bounded(JsonNode node, float max) {
        float value = (float) node.asDouble(0);
        return Float.isFinite(value) ? Math.clamp(value, 0f, max) : 0f;
    }

    private static String clean(String text, int max) {
        String line = text.replaceAll("\\p{Cntrl}", " ").strip();
        return line.length() > max ? line.substring(0, max) : line;
    }
}

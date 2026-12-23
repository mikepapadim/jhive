package io.github.mikepapadim.jhive.llm;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.qxotic.jinfer.langchain4j.JinferChatModel;
import com.qxotic.jinfer.langchain4j.JinferChatRequestParameters;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import io.github.mikepapadim.jhive.HiveConfig;
import io.github.mikepapadim.jhive.room.Broadcast;
import io.github.mikepapadim.jhive.room.Scene;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.quarkus.logging.Log;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.ObjLongConsumer;
import java.util.stream.Stream;

/**
 * The LLM, running in this JVM on the CPU. It turns chat into a {@link Scene}, with a grammar that
 * makes invalid answers impossible, and comments on what the room does.
 */
@Singleton
public class Narrator {

    private static final long QUIET_NANOS = TimeUnit.SECONDS.toNanos(14);
    private static final int RETRY_SECONDS = 10;
    /** A download that ran this long before it broke off had got somewhere: the next try goes on from there. */
    private static final long PROGRESS_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final int MAX_QUICK_FAILURES = 12;
    private static final String DIRECTOR = """
            You direct a swarm of glowing particles. Turn the request into JSON.
            text: the word to show, in capitals, when asked to write, spell or say one; otherwise empty.
            mood: calm (slow, relax), storm (wild, fast), vortex (spin, galaxy, tornado), freeze (stop, still), scatter (explode, spread), pulse (heartbeat, beat), gravity (collapse, black hole, stars forming).
            palette: ember (red, fire), aurora (green), ice (blue, cold), neon (pink, purple), gold (yellow, sun).""";
    private static final List<ChatMessage> EXAMPLES = Stream.of(
            new String[] {"spin like a galaxy", "", "vortex", "neon"},
            new String[] {"write hello in blue", "HELLO", "calm", "ice"},
            new String[] {"set everything on fire", "", "storm", "ember"},
            new String[] {"spell java", "JAVA", "calm", "gold"},
            new String[] {"collapse into a star", "", "gravity", "gold"},
            new String[] {"write moon", "MOON", "calm", "ice"},
            new String[] {"form planets with gravity", "", "gravity", "ember"},
            new String[] {"stop moving", "", "freeze", "ice"},
            new String[] {"blow up", "", "scatter", "ember"},
            new String[] {"say robot in pink", "ROBOT", "calm", "neon"},
            new String[] {"beat like a drum", "", "pulse", "ember"},
            new String[] {"relax, slow down", "", "calm", "aurora"},
            new String[] {"write tea in green", "TEA", "calm", "aurora"})
            .flatMap(e -> Stream.of(UserMessage.from(e[0]),
                    AiMessage.from("{\"text\":\"%s\",\"mood\":\"%s\",\"palette\":\"%s\"}".formatted(e[1], e[2], e[3]))))
            .toList();
    private static final String COMMENTATOR = "You are the witty narrator of a shared canvas of glowing particles. "
            + "React to the event in one short, playful sentence. No hashtags, no quotes.";

    private final HiveConfig config;
    private final Broadcast broadcast;
    private final JsonMapper json;
    private final Timer sceneTimer;
    private final ThreadPoolExecutor thread = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(6),
            Thread.ofPlatform().name("jhive-narrator").daemon().factory(), new ThreadPoolExecutor.AbortPolicy());
    private volatile Map<String, Object> status = Map.of("t", "llm", "state", "off");
    private volatile JinferChatModel model;
    private long lastSpoke = System.nanoTime() - QUIET_NANOS;
    private long sentences;

    Narrator(HiveConfig config, Broadcast broadcast, JsonMapper json, MeterRegistry metrics) {
        this.config = config;
        this.broadcast = broadcast;
        this.json = json;
        sceneTimer = Timer.builder("jhive.llm.scene").description("Turn a chat message into a scene").register(metrics);
    }

    public void start() {
        if (config.llm().enabled()) {
            status("loading", config.llm().model());
            thread.execute(this::load);
        }
    }

    public void stop() {
        thread.shutdownNow();
        try {
            if (thread.awaitTermination(3, TimeUnit.SECONDS) && model != null) {
                model.close();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public Map<String, Object> status() {
        return status;
    }

    /** Asks for a new scene; {@code apply} gets it and the milliseconds it took, on the narrator's thread. False when unavailable or busy. */
    public boolean direct(String request, ObjLongConsumer<Scene> apply) {
        return submit(() -> {
            var messages = new java.util.ArrayList<ChatMessage>();
            messages.add(SystemMessage.from(DIRECTOR));
            messages.addAll(EXAMPLES);
            messages.add(UserMessage.from(request));
            long asked = System.nanoTime();
            var response = sceneTimer.record(() -> model.chat(ChatRequest.builder().messages(messages)
                    .parameters(JinferChatRequestParameters.builder().grammar(SceneGrammar.of(request)).temperature(0.0).maxOutputTokens(64).build()).build()));
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked);
            try {
                JsonNode scene = json.readTree(response.aiMessage().text());
                Log.debugf("Scene %s", scene);
                apply.accept(new Scene(scene.path("mood").asString(""), scene.path("palette").asString(""), scene.path("text").asString("")), millis);
            } catch (tools.jackson.core.JacksonException e) {
                Log.warnf("Unusable scene: %s", response.aiMessage().text());
            }
        });
    }

    /** Streams a remark about {@code event} to the room, unless it spoke a moment ago. The last message carries its length, so who joined midway can tell. Leave names out: the model guesses a gender from them. */
    public void comment(String event) {
        submit(() -> {
            if (System.nanoTime() - lastSpoke < QUIET_NANOS) {
                return;
            }
            long id = ++sentences;
            var done = new CompletableFuture<Void>();
            var request = ChatRequest.builder().messages(SystemMessage.from(COMMENTATOR), UserMessage.from("Event: " + event))
                    .parameters(JinferChatRequestParameters.builder().temperature(0.7).maxOutputTokens(48).build()).build();
            model.streaming().chat(request, new StreamingChatResponseHandler() {
                private int chars;

                @Override
                public void onPartialResponse(String text) {
                    chars += text.length();
                    broadcast.send(Map.of("t", "say", "id", id, "text", text));
                }

                @Override
                public void onCompleteResponse(ChatResponse response) {
                    broadcast.send(Map.of("t", "say", "id", id, "text", "", "done", true, "chars", chars));
                    done.complete(null);
                }

                @Override
                public void onError(Throwable error) {
                    done.completeExceptionally(error);
                }
            });
            done.join();
            lastSpoke = System.nanoTime();
        });
    }

    private boolean submit(Runnable work) {
        if (model == null) {
            return false;
        }
        try {
            thread.execute(() -> {
                try {
                    work.run();
                } catch (RuntimeException e) {
                    Log.warn("The narrator lost its words", e);
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            return false;
        }
    }

    private void load() {
        int quickFailures = 0;
        while (true) {
            long began = System.nanoTime();
            try {
                model = JinferChatModel.builder().model(config.llm().model()).contextCapacity(2048).build();
                status("ready", config.llm().model());
                return;
            } catch (Exception | LinkageError e) {
                quickFailures = System.nanoTime() - began > PROGRESS_NANOS ? 1 : quickFailures + 1;
                if (!connectionLost(e) || quickFailures == MAX_QUICK_FAILURES) {
                    boolean refused = e.getCause() != null && String.valueOf(e.getCause().getMessage()).contains("HTTP 401");
                    Log.errorf("No LLM: %s%s", e.getMessage(), refused ? ". If your Hugging Face token has expired, start with HF_TOKEN_PATH=/dev/null" : "");
                    status("failed", config.llm().model());
                    return;
                }
                Log.warnf("The download of the LLM broke off and goes on in %d s: %s", RETRY_SECONDS, e.getMessage());
            }
            try {
                TimeUnit.SECONDS.sleep(RETRY_SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Whether trying again can help: not when the server answered with an error, or when this server is stopping. */
    static boolean connectionLost(Throwable e) {
        if (Thread.currentThread().isInterrupted()) {
            return false;
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = String.valueOf(t.getMessage());
            if (message.contains("HTTP 4") || message.contains("interrupted")) {
                return false;
            }
            if (t instanceof IOException) {
                return true;
            }
        }
        return false;
    }

    private void status(String state, String name) {
        status = Map.of("t", "llm", "state", state, "model", name);
        broadcast.send(status);
    }
}

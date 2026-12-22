///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+
//DEPS com.qxotic:jinfer-lfm3:0.4.1 com.qxotic:jam-native:0.4.1
//DEPS tools.jackson.core:jackson-databind:3.1.9
//RUNTIME_OPTIONS --add-modules=jdk.incubator.vector --enable-native-access=ALL-UNNAMED
//SOURCES ../../src/main/java/io/github/mikepapadim/jhive/room/Scene.java
//FILES index.html room.js room.css field.js
//FILES jhive.svg=../../docs/jhive-logo.svg

import com.qxotic.jinfer.cache.PromptCache;
import com.qxotic.jinfer.chat.ChatEngine;
import com.qxotic.jinfer.chat.Message;
import com.qxotic.jinfer.chat.Modality;
import com.qxotic.jinfer.llm.Generator;
import com.qxotic.jinfer.llm.SpeechOutput;
import com.qxotic.jinfer.media.Media;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.mikepapadim.jhive.room.Scene;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** A loopback-only voice experiment. The page owns the single jHive WebSocket. */
class VoiceRoom implements AutoCloseable {
    private static final String USAGE = "jbang scripts/voice-llm/VoiceRoom.java MODEL.gguf PROJECTOR.gguf [port]\n"
            + "       jbang scripts/voice-llm/VoiceRoom.java --captions [port]";
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Map<String, String> ASSETS = Map.of(
            "/index.html", "text/html", "/room.css", "text/css", "/room.js", "text/javascript",
            "/field.js", "text/javascript", "/jhive.svg", "image/svg+xml");

    record Reply(String caption, byte[] wav, long firstAudioMs, long totalMs) {}

    interface Voice {
        Reply react(Scene scene, BooleanSupplier cancelled) throws IOException;
    }

    private final HttpServer server;
    private final Voice voice;
    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean closing;
    private record Job(UUID id, AtomicBoolean cancelled) {}
    private final AtomicReference<Job> active = new AtomicReference<>();

    VoiceRoom(int port, Voice voice) throws IOException {
        this.voice = voice;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
        server.setExecutor(requests);
        server.createContext("/", this::handle);
        server.start();
    }

    String origin() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        closing = true;
        server.stop(0);
        requests.close();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getRequestHeaders();
            String caller = headers.getFirst("Origin");
            if (!origin().equals("http://" + headers.getFirst("Host")) || (caller != null && !origin().equals(caller))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/")) path = "/index.html";
            var response = exchange.getResponseHeaders();
            response.set("Cache-Control", "no-store");
            response.set("Content-Security-Policy", "default-src 'self'; connect-src 'self' ws://127.0.0.1:*; "
                    + "media-src blob:; frame-ancestors 'none'; base-uri 'none'");
            if (exchange.getRequestMethod().equals("GET")) {
                if (path.equals("/status")) {
                    json(exchange, 200, Map.of("voice", voice != null));
                } else if (ASSETS.containsKey(path)) {
                    try (var stream = VoiceRoom.class.getResourceAsStream(path)) {
                        if (stream == null) throw new IOException("missing resource " + path);
                        send(exchange, 200, ASSETS.get(path) + "; charset=utf-8", stream.readAllBytes());
                    }
                } else {
                    exchange.sendResponseHeaders(404, -1);
                }
                return;
            }
            if (!exchange.getRequestMethod().equals("POST") || !(path.equals("/speak") || path.equals("/cancel"))) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!"application/json".equals(headers.getFirst("Content-Type"))) {
                exchange.sendResponseHeaders(415, -1);
                return;
            }
            UUID id;
            Scene scene;
            try {
                String requestId = headers.getFirst("X-Request-Id");
                id = UUID.fromString(requestId == null ? "" : requestId);
                if (path.equals("/cancel")) {
                    var current = active.get();
                    if (current != null && current.id.equals(id)) current.cancelled.set(true);
                    exchange.sendResponseHeaders(204, -1);
                    return;
                }
                scene = parse(exchange.getRequestBody().readNBytes(1025));
            } catch (IllegalArgumentException | JacksonException bad) {
                json(exchange, 400, Map.of("error", "Expected a request ID and a jHive scene."));
                return;
            }
            var job = new Job(id, new AtomicBoolean());
            if (voice == null) {
                json(exchange, 503, Map.of("error", "Voice is off. Start with a model and projector for speech."));
            } else if (!active.compareAndSet(null, job)) {
                json(exchange, 409, Map.of("error", "The model is busy. Try again shortly."));
            } else {
                try {
                    var reply = voice.react(scene, () -> closing || job.cancelled.get() || Thread.currentThread().isInterrupted());
                    if (closing) return;
                    if (reply == null || job.cancelled.get()) {
                        exchange.sendResponseHeaders(204, -1);
                    } else {
                        json(exchange, 200, reply);
                    }
                } catch (RuntimeException error) {
                    System.err.println("Speech failed: " + error.getClass().getSimpleName());
                    json(exchange, 500, Map.of("error", "No complete reply. Try another scene."));
                } finally {
                    active.compareAndSet(job, null);
                }
            }
        }
    }

    static Scene parse(byte[] bytes) {
        if (bytes.length > 1024) throw new IllegalArgumentException("oversize scene");
        var node = JSON.readTree(bytes);
        if (node == null || !node.isObject() || node.size() != 3 || !node.path("text").isString()
                || !Scene.MOODS.contains(node.path("mood").asString(""))
                || !Scene.PALETTES.contains(node.path("palette").asString(""))) {
            throw new IllegalArgumentException("invalid scene");
        }
        var word = node.path("text").asString();
        if (word.length() > Scene.MAX_TEXT || !word.matches("[A-Z0-9 !]*")) throw new IllegalArgumentException("invalid word");
        return new Scene(node.get("mood").asString(), node.get("palette").asString(), word);
    }

    private static void json(HttpExchange exchange, int status, Object body) throws IOException {
        send(exchange, status, "application/json", JSON.writeValueAsBytes(body));
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] data) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, data.length);
        exchange.getResponseBody().write(data);
    }

    static Reply generate(ChatEngine model, Scene scene, BooleanSupplier cancelled) throws IOException {
        String action = switch (scene.mood()) {
            case "vortex" -> "spin into a galaxy";
            case "pulse" -> "beat like a heart";
            case "freeze" -> "freeze in place";
            case "scatter" -> "burst apart";
            case "gravity" -> "collapse into a star";
            case "storm" -> "race through a storm";
            default -> "drift slowly";
        };
        String description = "The " + scene.palette() + " particles " + action
                + (scene.text().isEmpty() ? "." : " and spell " + scene.text() + ".");
        var messages = List.of(Message.system("Respond with interleaved text and audio."),
                Message.user("You narrate a particle swarm. " + description
                        + " React in one playful sentence of at most ten words. Start with Look. No emoji."));
        var request = ChatEngine.Request.builder(messages,
                        model.loaded().samplingDefaults().resolve().override(0f, null, null, null, 42L))
                .output(Modality.TEXT, Modality.AUDIO).maxOutputTokens(256).timeout(Duration.ofSeconds(60)).build();
        long start = System.nanoTime();
        class Speech implements ChatEngine.ReplySink {
            long first = -1;
            @Override public boolean cancelled() { return cancelled.getAsBoolean(); }
            @Override public void onMedia(Media part) {
                if (first < 0 && part instanceof Media.Audio audio && audio.pcm().length > 0) first = elapsed(start);
            }
        }
        var sink = new Speech();
        var result = model.complete(request, sink);
        if (result.cancelled() || cancelled.getAsBoolean()) return null;
        if (result.result().finishReason() != Generator.FinishReason.STOP || result.reply().text().isBlank()) {
            throw new IllegalStateException("incomplete reply");
        }
        var audio = result.reply().speech();
        var wav = audio.isPresent() ? wav(audio.get()) : null;
        long total = elapsed(start);
        System.out.printf("reply firstAudioMs=%d totalMs=%d wavBytes=%d%n", sink.first, total, wav == null ? 0 : wav.length);
        return new Reply(result.reply().text().strip(), wav, sink.first, total);
    }

    static byte[] wav(Media.Audio audio) throws IOException {
        if (audio.pcm().length == 0) return null;
        var samples = ByteBuffer.allocate(audio.pcm().length * 2).order(ByteOrder.LITTLE_ENDIAN);
        boolean audible = false;
        for (float sample : audio.pcm()) {
            short value = (short) Math.clamp(Math.round(sample * 32768f), -32768, 32767);
            audible |= value != 0;
            samples.putShort(value);
        }
        if (!audible) return null;
        var format = new AudioFormat(audio.sampleRate(), 16, audio.channels(), true, false);
        try (var stream = new AudioInputStream(new ByteArrayInputStream(samples.array()), format, audio.pcm().length / audio.channels())) {
            var out = new ByteArrayOutputStream();
            AudioSystem.write(stream, AudioFileFormat.Type.WAVE, out);
            return out.toByteArray();
        }
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    static Path weights(String filename) {
        var path = Path.of(filename);
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) throw new IllegalArgumentException("Expected a readable local GGUF file.");
        return path;
    }

    public static void main(String[] args) throws IOException {
        try {
            run(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.println(USAGE);
            System.exit(2);
        }
    }

    private static void run(String[] args) throws IOException {
        boolean captions = args.length > 0 && args[0].equals("--captions");
        int count = captions ? 1 : 2;
        if (args.length < count || args.length > count + 1) {
            throw new IllegalArgumentException("Supply both local weights or use --captions.");
        }
        int port = args.length == count ? 18211 : Integer.parseInt(args[count]);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid port");
        long start = System.nanoTime();
        ChatEngine model = captions ? null : new ChatEngine(weights(args[0]), Map.of("media", weights(args[1])), PromptCache.Options.DEFAULTS);
        VoiceRoom room;
        try {
            if (model != null && (!(model.loaded().model() instanceof SpeechOutput<?> output) || !output.speaks())) {
                throw new IllegalArgumentException("Expected a voice model with its audio projector. Use --captions for text only.");
            }
            room = new VoiceRoom(port, captions ? null : (scene, cancelled) -> generate(model, scene, cancelled));
        } catch (IOException | RuntimeException e) {
            if (model != null) model.close();
            throw e;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            room.close();
            if (model != null) model.close();
        }));
        System.out.printf("%s ready in %d ms at %s/%n", captions ? "Captions" : "Voice model", elapsed(start), room.origin());
    }
}

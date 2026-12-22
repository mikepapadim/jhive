///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipInputStream;

/**
 * Downloads a jHive release and runs it with a Project Leyden AOT cache. A cache only fits the exact
 * JDK it was made with, so the first run records one on this machine and later runs start from it.
 */
class Launch {

    static final String VERSION = "0.2.2";
    static final String RELEASE = "https://github.com/mikepapadim/jhive/releases/download/v" + VERSION + "/";

    static final String HELP = """
            jhive [options] [-Dproperty=value ...]
              --port <n>     HTTP port (default 8080)
              --app <dir>    run a local build, such as target/quarkus-app, instead of the release
              --no-aot       neither record nor use an AOT cache
              --no-llm       do not download or run the language model
              --cpu          simulate on the CPU
            """;

    record Options(Path app, boolean aot, List<String> vmArgs) {
    }

    static Options parse(String... args) {
        String port = null;
        Path app = null;
        boolean aot = true;
        List<String> options = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port" -> {
                    port = value(args, ++i);
                    if (!port.matches("[0-9]{1,5}") || Integer.parseInt(port) > 65535) {
                        throw new IllegalArgumentException("--port must be between 0 and 65535");
                    }
                }
                case "--app" -> app = Path.of(value(args, ++i));
                case "--no-aot" -> aot = false;
                case "--no-llm" -> options.add("-Djhive.llm.enabled=false");
                case "--cpu" -> options.add("-Djhive.gpu=false");
                case String s when s.startsWith("-D") || s.startsWith("-X") -> options.add(s);
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        if (port != null) {
            options.add("-Dquarkus.http.port=" + port);
        }
        return new Options(app, aot, List.copyOf(options));
    }

    public static void main(String[] args) throws Exception {
        if (List.of(args).contains("--help")) {
            System.out.print(HELP);
            return;
        }
        Options options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.print(HELP);
            System.exit(2);
            return;
        }
        Path app = options.app();
        if (app == null) {
            app = install(Path.of(System.getProperty("user.home"), ".jhive", "app-" + VERSION));
        }
        app = app.toRealPath();

        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-XX:+UseCompactObjectHeaders"));
        List<String> modules = modules(options.vmArgs(), Launch::hasGpu);
        command.addAll(modules);
        if (options.aot()) {
            Path cache = cache(app, modules);
            boolean ready = Files.exists(cache);
            System.out.println(ready ? "Starting from the AOT cache." : "First run: recording an AOT cache, written when you stop jHive with Ctrl+C.");
            command.add((ready ? "-XX:AOTCache=" : "-XX:AOTCacheOutput=") + cache);
        }
        command.addAll(options.vmArgs());
        // Relative, because an AOT cache is tied to the class path it was recorded with.
        command.addAll(List.of("-jar", "quarkus-run.jar"));
        Process process = new ProcessBuilder(command).directory(app.toFile()).inheritIO().start();
        // Ctrl+C reaches both processes: wait here while the child writes its cache.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            process.destroy();
            try {
                process.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        System.exit(process.waitFor());
    }

    static String value(String[] args, int i) {
        if (i >= args.length || args[i].isBlank() || args[i].startsWith("-")) {
            throw new IllegalArgumentException("Missing value for " + args[i - 1]);
        }
        return args[i];
    }

    /**
     * With an incubator module the JVM can use less of its AOT cache. The language model needs the Vector API, and so does
     * the neural network without a GPU, so it is left out only when neither will run on the CPU.
     */
    static List<String> modules(List<String> vmArgs, BooleanSupplier hasGpu) {
        boolean cpu = !vmArgs.contains("-Djhive.llm.enabled=false") || vmArgs.contains("-Djhive.gpu=false")
                || vmArgs.stream().anyMatch(a -> a.startsWith("-Djitnn.backend=")) || !hasGpu.getAsBoolean();
        return cpu ? List.of("--add-modules", "jdk.incubator.vector") : List.of();
    }

    /** Whether the NVIDIA driver answers and lists a GPU. False when in doubt, which only costs start-up time. */
    static boolean hasGpu() {
        if (System.getenv("CUDA_VISIBLE_DEVICES") != null) {
            return false; // It may hide the GPU, and nvidia-smi ignores it.
        }
        try {
            Process smi = new ProcessBuilder("nvidia-smi", "-L").redirectErrorStream(true).start();
            if (!smi.waitFor(1, TimeUnit.SECONDS)) {
                smi.destroyForcibly();
                return false;
            }
            return smi.exitValue() == 0 && new String(smi.getInputStream().readAllBytes()).startsWith("GPU ");
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Named after the JDK, the build and the modules, so that changing any of them records a new cache. */
    static Path cache(Path app, List<String> modules) throws Exception {
        String identity = System.getProperty("java.vm.version") + System.getProperty("java.home")
                + Files.getLastModifiedTime(app.resolve("quarkus-run.jar")) + modules;
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(identity.getBytes());
        return app.resolve("jhive-" + HexFormat.of().formatHex(hash, 0, 6) + ".aot");
    }

    static Path install(Path target) throws Exception {
        if (Files.isRegularFile(target.resolve("quarkus-run.jar"))) {
            return target;
        }
        String name = "jhive-" + VERSION + ".zip";
        String release = System.getProperty("jhive.release.url", RELEASE);
        URI base = URI.create(release.endsWith("/") ? release : release + "/");
        System.out.println("Downloading " + base.resolve(name));
        Files.createDirectories(target.getParent());
        Path work = Files.createTempDirectory(target.getParent(), "download-");
        try (var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build()) {
            Path zip = fetch(client, base, name, work);
            String expected = Files.readString(fetch(client, base, name + ".sha256", work)).strip().split("\\s+")[0];
            var digest = MessageDigest.getInstance("SHA-256");
            Path unpacked = work.resolve("app");
            try (var raw = new DigestInputStream(Files.newInputStream(zip), digest)) {
                raw.transferTo(java.io.OutputStream.nullOutputStream());
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(expected)) {
                throw new IOException("The download is damaged: its SHA-256 does not match. Please try again.");
            }
            try (var in = new ZipInputStream(Files.newInputStream(zip))) {
                for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                    Path file = unpacked.resolve(entry.getName()).normalize();
                    if (!file.startsWith(unpacked)) {
                        throw new IOException("Unexpected path in the archive: " + entry.getName());
                    }
                    if (entry.isDirectory()) {
                        Files.createDirectories(file);
                    } else {
                        Files.createDirectories(file.getParent());
                        Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
                        // The AOT cache checks that jars keep their timestamps.
                        Files.setLastModifiedTime(file, entry.getLastModifiedTime());
                    }
                }
            }
            if (!Files.isRegularFile(unpacked.resolve("quarkus-run.jar"))) {
                throw new IOException("The release is missing quarkus-run.jar");
            }
            Files.move(unpacked, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            try (var files = Files.walk(work)) {
                for (Path p : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
        return target;
    }

    static Path fetch(HttpClient client, URI base, String name, Path dir) throws IOException, InterruptedException {
        var response = client.send(HttpRequest.newBuilder(base.resolve(name)).build(), HttpResponse.BodyHandlers.ofFile(dir.resolve(name)));
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + " for " + response.uri());
        }
        return response.body();
    }
}

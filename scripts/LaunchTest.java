///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+
//SOURCES Launch.java

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Run with jbang scripts/LaunchTest.java. All downloads come from this process on loopback. */
class LaunchTest {
    static final String ZIP = "jhive-" + Launch.VERSION + ".zip";

    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory("jhive-launch-test-");
        System.setProperty("user.home", home.toString());
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            byte[] good = archive("quarkus-run.jar", "lib/dependency.jar");
            byte[] escape = archive("quarkus-run.jar", "../../escaped.txt");
            byte[] incomplete = archive("lib/dependency.jar");
            serve(server, "/ok/", good, sha256(good));
            serve(server, "/bad/", good, "0".repeat(64));
            serve(server, "/escape/", escape, sha256(escape));
            serve(server, "/incomplete/", incomplete, sha256(incomplete));
            server.createContext("/cut/" + ZIP, exchange -> {
                // A download that stops part way through its advertised Content-Length.
                try (exchange) {
                    exchange.sendResponseHeaders(200, good.length);
                    exchange.getResponseBody().write(good, 0, good.length / 2);
                }
            });
            server.start();

            String local = "http://127.0.0.1:" + server.getAddress().getPort();
            Path target = home.resolve(".jhive/app-" + Launch.VERSION);
            reject(target, local + "/bad", "SHA-256");
            reject(target, local + "/escape/", "Unexpected path");
            reject(target, local + "/cut/", null);
            reject(target, local + "/incomplete/", "quarkus-run.jar");

            System.setProperty("jhive.release.url", local + "/ok");
            check(Launch.install(target).equals(target), "wrong destination");
            check(Files.readString(target.resolve("quarkus-run.jar")).equals("quarkus-run.jar"), "wrong launcher");
            check(Files.isRegularFile(target.resolve("lib/dependency.jar")), "missing library");
            System.setProperty("jhive.release.url", local + "/does-not-exist/");
            check(Launch.install(target).equals(target), "cached installation was not reused");
            System.out.println("PASS retry and reuse");

            options();
            System.out.println("PASS launcher options");
        } finally {
            server.stop(0);
            try (var paths = Files.walk(home)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    static void options() {
        var defaults = Launch.parse();
        check(defaults.aot() && defaults.app() == null && defaults.vmArgs().isEmpty(), "defaults changed");
        var parsed = Launch.parse("--app", "local build", "--no-aot", "--cpu", "--no-llm",
                "-Dexample=value", "-Xmx512m", "--port", "18200");
        check(parsed.app().equals(Path.of("local build")) && !parsed.aot(), "local build or AOT flag");
        check(parsed.vmArgs().equals(List.of("-Djhive.gpu=false", "-Djhive.llm.enabled=false",
                "-Dexample=value", "-Xmx512m", "-Dquarkus.http.port=18200")), "VM arguments");
        check(vector(true), "the language model needs the Vector API");
        check(!vector(true, "--no-llm"), "nothing needs the Vector API with a GPU and no language model");
        check(vector(true, "--no-llm", "--cpu"), "the neural network needs the Vector API with --cpu");
        check(vector(false, "--no-llm"), "the neural network needs the Vector API without a usable GPU");
        check(vector(true, "--no-llm", "-Djitnn.backend=cpu"), "the neural network needs the Vector API on its CPU backend");
        for (String[] bad : new String[][] {{"--unknown"}, {"--app"}, {"--port"}, {"--port", "--cpu"},
                {"--app", "--no-llm"}, {"--port", "abc"}, {"--port", "65536"}, {"--port", "-1"}}) {
            try {
                Launch.parse(bad);
                throw new AssertionError("Accepted invalid options " + String.join(" ", bad));
            } catch (IllegalArgumentException expected) {
                // Rejected before attempting a download or starting the JVM.
            }
        }
    }

    static boolean vector(boolean gpu, String... args) {
        return Launch.modules(Launch.parse(args).vmArgs(), () -> gpu).contains("jdk.incubator.vector");
    }

    static void reject(Path target, String url, String reason) throws Exception {
        System.setProperty("jhive.release.url", url);
        try {
            Launch.install(target);
            throw new AssertionError("Installed a broken release from " + url);
        } catch (IOException expected) {
            if (reason != null && !expected.getMessage().contains(reason)) {
                throw expected;
            }
        }
        try (var files = Files.list(target.getParent())) {
            check(files.findAny().isEmpty(), "failed download left an installation, escaped file or staging directory");
        }
        System.out.println("PASS rejected " + url);
    }

    static byte[] archive(String... names) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(name.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    static void serve(HttpServer server, String path, byte[] zip, String checksum) {
        byte[] manifest = (checksum + "  " + ZIP + "\n").getBytes(StandardCharsets.UTF_8);
        server.createContext(path + ZIP, exchange -> {
            try (exchange) {
                byte[] body = exchange.getRequestURI().getPath().endsWith(".sha256") ? manifest : zip;
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}

///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25+
//SOURCES ReadRoom.java

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercises the HTTP boundary without loading voices or connecting to a room. */
class ReadRoomTest {
    private static void check(boolean value, String what) {
        if (!value) throw new AssertionError(what);
    }

    private static HttpRequest post(String base, String origin, String voice, String text) {
        return HttpRequest.newBuilder(URI.create(base + "/read")).header("Origin", origin)
                .header("Content-Type", "text/plain").header("X-jHive-Voice", voice)
                .POST(HttpRequest.BodyPublishers.ofString(text)).build();
    }

    public static void main(String[] args) throws Exception {
        var calls = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var voices = List.of(new ReadRoom.Voice("a", text -> {
            calls.incrementAndGet();
            entered.countDown();
            try {
                check(release.await(6, TimeUnit.SECONDS), "release timeout");
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            return text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }), new ReadRoom.Voice("b", text -> { throw new IllegalStateException("test failure"); }));
        var body = HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8);
        try (var client = HttpClient.newHttpClient(); var server = new ReadRoom(0, voices)) {
            String base = server.origin();
            var get = HttpRequest.newBuilder(URI.create(base + "/voices")).build();
            check(client.send(get, body).body().equals("a\nb"), "voice list");
            check(client.send(post(base, "http://example.invalid", "0", "hello"), body).statusCode() == 403, "origin");
            check(client.send(post(base, base, "2", "hello"), body).statusCode() == 400, "unknown voice");
            check(client.send(post(base, base, "0", "  "), body).statusCode() == 400, "blank");
            check(client.send(post(base, base, "0", "x".repeat(513)), body).statusCode() == 400, "length");
            check(calls.get() == 0, "invalid requests reached synthesis");
            check(client.send(post(base, base, "1", "hello"), body).statusCode() == 500, "failed synthesis");
            String caption = "Let’s watch the stars!";
            var first = client.sendAsync(post(base, base, "0", caption), body);
            try {
                check(entered.await(5, TimeUnit.SECONDS), "first request");
                check(client.send(post(base, base, "0", caption), body).statusCode() == 429, "busy");
                check(calls.get() == 1, "overlap");
            } finally {
                release.countDown();
            }
            var response = first.get(5, TimeUnit.SECONDS);
            check(response.statusCode() == 200 && response.body().equals(caption), "exact caption");
        }
        try (var client = HttpClient.newHttpClient(); var server = new ReadRoom(0, List.of())) {
            String base = server.origin();
            check(client.send(HttpRequest.newBuilder(URI.create(base + "/voices")).build(), body).body().isEmpty(), "captions only");
            check(client.send(post(base, base, "0", "hello"), body).statusCode() == 400, "no voice");
        }
        System.out.println("PASS local origin, voice choice, size, failure, busy, exact caption, no voice, shutdown");
    }
}

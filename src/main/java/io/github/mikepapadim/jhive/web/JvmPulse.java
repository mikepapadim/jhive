package io.github.mikepapadim.jhive.web;

import com.sun.management.HotSpotDiagnosticMXBean;
import io.github.mikepapadim.jhive.room.Broadcast;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import jdk.jfr.consumer.RecordingStream;

/** Watches this JVM through JDK Flight Recorder and tells the room, once a second, how it is doing. */
@Singleton
public class JvmPulse {

    private final Broadcast broadcast;
    private final LongAdder virtualThreads = new LongAdder();
    private final LongAdder collections = new LongAdder();
    private volatile long worstPauseNanos;
    private volatile boolean running = true;
    private Thread thread;

    JvmPulse(Broadcast broadcast) {
        this.broadcast = broadcast;
    }

    void start(@Observes StartupEvent event) {
        thread = Thread.ofVirtual().name("jhive-pulse").start(this::run);
    }

    void stop(@Observes ShutdownEvent event) {
        running = false;
        thread.interrupt();
    }

    private void run() {
        boolean compactHeaders = "true".equals(option("UseCompactObjectHeaders"));
        boolean aotCache = !option("AOTCache").isEmpty();
        String java = Runtime.version().toString();
        try (var events = new RecordingStream()) {
            events.enable("jdk.GarbageCollection");
            events.enable("jdk.VirtualThreadStart").withoutStackTrace();
            events.onEvent("jdk.VirtualThreadStart", e -> virtualThreads.increment());
            events.onEvent("jdk.GarbageCollection", e -> {
                collections.increment();
                worstPauseNanos = Math.max(worstPauseNanos, e.getDuration("longestPause").toNanos());
            });
            // Nothing is kept on disk beyond what the callbacks need.
            events.setMaxAge(Duration.ofSeconds(5));
            events.startAsync();
            while (running) {
                Thread.sleep(1000);
                var runtime = Runtime.getRuntime();
                broadcast.send(Map.of("t", "jvm", "java", java, "aot", aotCache, "compactHeaders", compactHeaders,
                        "heapMb", (runtime.totalMemory() - runtime.freeMemory()) >> 20, "collections", collections.sum(),
                        "worstPauseMs", worstPauseNanos / 1e6, "virtualThreads", virtualThreads.sum()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            Log.warn("Flight Recorder is not available", e);
        }
    }

    /** The value of a HotSpot flag, or nothing on a JVM without it. */
    private static String option(String name) {
        try {
            String value = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class).getVMOption(name).getValue();
            return value == null ? "" : value;
        } catch (IllegalArgumentException | NullPointerException e) {
            return "";
        }
    }
}

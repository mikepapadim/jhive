package io.github.mikepapadim.jhive.web;

import io.github.mikepapadim.jhive.gpu.SwarmKernels;
import io.github.mikepapadim.jhive.room.Hive;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The running kernel twice: the Java we wrote and the CUDA C that TornadoVM compiled it to. */
@Path("/api/xray")
public class XRayResource {

    public record XRay(String java, String generated) {
    }

    private final Hive hive;

    XRayResource(Hive hive) {
        this.hive = hive;
    }

    @GET
    public XRay xray() throws IOException {
        // The build copies the source next to the class.
        try (var source = SwarmKernels.class.getResourceAsStream("SwarmKernels.java")) {
            return new XRay(source == null ? "" : new String(source.readAllBytes(), StandardCharsets.UTF_8), hive.generatedKernel());
        }
    }
}

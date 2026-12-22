package io.github.mikepapadim.jhive.web;

import io.github.mikepapadim.jhive.room.Hive;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/** Ready once the kernels are compiled and the swarm is moving. */
@Readiness
@Singleton
public class SwarmReady implements HealthCheck {

    private final Hive hive;

    SwarmReady(Hive hive) {
        this.hive = hive;
    }

    @Override
    public HealthCheckResponse call() {
        return HealthCheckResponse.named("swarm").status(hive.live()).build();
    }
}

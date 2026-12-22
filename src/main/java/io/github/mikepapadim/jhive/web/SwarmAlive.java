package io.github.mikepapadim.jhive.web;

import io.github.mikepapadim.jhive.room.Hive;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Liveness;

/** Alive until the simulation stops for good, which only a restart can repair. */
@Liveness
@Singleton
public class SwarmAlive implements HealthCheck {

    private final Hive hive;

    SwarmAlive(Hive hive) {
        this.hive = hive;
    }

    @Override
    public HealthCheckResponse call() {
        return HealthCheckResponse.named("simulation").status(!hive.failed()).build();
    }
}

package io.github.mikepapadim.jhive.web;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ObservabilityTest {

    @Test
    void livenessWatchesTheSimulation() {
        given().get("/q/health/live").then().statusCode(200).body("checks.name", hasItem("simulation"));
    }

    @Test
    void metricsCoverTheSwarmTheLearnerTheNarratorAndTheNetwork() {
        given().get("/q/metrics").then().statusCode(200)
                .body(containsString("jhive_swarm_step_seconds"))
                .body(containsString("jhive_learn_step_seconds"))
                .body(containsString("jhive_llm_scene_seconds"))
                .body(containsString("jhive_frames_skipped_total"));
    }
}

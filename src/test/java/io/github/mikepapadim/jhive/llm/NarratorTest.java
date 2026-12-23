package io.github.mikepapadim.jhive.llm;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import org.junit.jupiter.api.Test;

class NarratorTest {

    @Test
    void onlyALostConnectionIsWorthAnotherTry() {
        assertTrue(Narrator.connectionLost(failed(new IOException("closed"))));
        assertTrue(Narrator.connectionLost(failed(new java.net.ConnectException())));

        assertFalse(Narrator.connectionLost(failed(new IOException("HTTP 404 for https://huggingface.co/x"))));
        assertFalse(Narrator.connectionLost(failed(new IOException("interrupted while downloading"))));
        assertFalse(Narrator.connectionLost(new IllegalArgumentException("not a model")));
    }

    private static RuntimeException failed(IOException cause) {
        return new RuntimeException("could not resolve hf.co/x: " + cause.getMessage(), cause);
    }
}

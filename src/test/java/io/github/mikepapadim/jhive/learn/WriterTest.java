package io.github.mikepapadim.jhive.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.random.RandomGeneratorFactory;
import org.junit.jupiter.api.Test;

class WriterTest {

    @Test
    void learnsToWriteTheTextItReads() {
        var random = RandomGeneratorFactory.of("L64X128MixRandom").create(1);
        String line = "go(1);\n";
        var writer = new Writer(line.repeat(40), 200, 16, 64, 2, 1);
        while (!writer.done()) {
            writer.train(random);
        }

        assertEquals(200, writer.step());
        // Now and then it picks an unlikely character, so not every draft has to be right.
        int right = 0;
        for (int i = 0; i < 5; i++) {
            var draft = writer.draft();
            while (!draft.full()) {
                draft.write(random);
            }
            right += line.repeat(4).contains(draft.toString()) ? 1 : 0;
        }
        assertTrue(right >= 3, right + " of 5 drafts repeat the text");
    }

    @Test
    void picksTheFirstOfTheLongestWordsThatFit() {
        assertEquals("return", Writer.word("return SwarmKernels.of(random);", 8));
        assertEquals("brain", Writer.word("brain(\"scene\")", 8));
        assertEquals("", Writer.word("1 + 2;\n", 8));
    }

    @Test
    void readsJhivesOwnSource() {
        String source = Writer.source();
        assertTrue(source.contains("public final class SwarmKernels"));
        assertTrue(source.contains("public class HiveSocket"));
        assertFalse(source.contains("\nimport "));
        assertFalse(source.contains("\npackage "));
    }
}

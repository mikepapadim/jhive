package io.github.mikepapadim.jhive.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SceneGrammarTest {

    @ParameterizedTest
    @CsvSource({"write JAVA in gold,JAVA", "say hi,HI", "spell the word duke with fire,DUKE", 
            "write JAVA FOR AI in gold,JAVA FOR AI", "write hello world again,HELLO WORLD", "write supercalifragilistic,SUPERCALIFRA", "say 42!,42!", "spin like a galaxy,''", "stop,''"})
    void findsTheWordToWrite(String request, String word) {
        assertEquals(word, SceneGrammar.word(request));
    }

    @Test
    void whatIsStatedLeavesNoChoice() {
        String grammar = SceneGrammar.of("write fire in blue");
        assertTrue(grammar.contains("palette ::= \"ice\"\n"), grammar);
        assertTrue(grammar.contains("mood ::= \"calm\"\n"), grammar);
        assertTrue(SceneGrammar.of("a red storm").contains("mood ::= \"storm\"\npalette ::= \"ember\"\n"));
    }

    @Test
    void theModelDecidesTheRest() {
        assertTrue(SceneGrammar.of("something like a jungle").contains("\"calm\" | \"storm\" | \"vortex\""));
        assertTrue(SceneGrammar.of("red and green").contains("\"ember\" | \"aurora\" | \"ice\""));
    }
}

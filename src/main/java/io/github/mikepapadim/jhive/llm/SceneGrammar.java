package io.github.mikepapadim.jhive.llm;

import io.github.mikepapadim.jhive.room.Scene;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The grammar for one answer. What a request states outright, such as a colour or the word to write, is
 * fixed in the grammar, so that a small model cannot get it wrong. The model decides everything else.
 */
final class SceneGrammar {

    private static final Pattern WRITE = Pattern.compile(
            "\\b(?:write|spell|say|print|show)\\s+(?:me\\s+|the\\s+(?:word|name|number)\\s+)*[\"'“]?([a-z0-9!][a-z0-9 !]*?)[\"'”]?(?=\\s+(?:in|with|using|on)\\b|[.,?]|\\s*$)");
    private static final Map<String, Pattern> MOODS = Map.of(
            "storm", words("storm\\w*"), "vortex", words("vortex|tornado|galaxy|whirlpool|spin\\w*|swirl\\w*"),
            "freeze", words("freeze|frozen|still|stop"), "scatter", words("scatter|explode|explosion"),
            "pulse", words("pulse|heartbeat"), "gravity", words("gravity|collapse|implode|black hole"), "calm", words("calm"));
    private static final Map<String, Pattern> PALETTES = Map.of(
            "ember", words("ember|red|orange|fire|lava"), "aurora", words("aurora|green"), "ice", words("ice|icy|blue|cyan"),
            "neon", words("neon|pink|purple|violet|magenta"), "gold", words("gold|golden|yellow"));

    private SceneGrammar() {
    }

    static String of(String request) {
        String asked = request.toLowerCase(Locale.ROOT).strip();
        String text = word(asked);
        // The word itself says nothing about mood or colour: "write fire in blue" is blue.
        String rest = text.isEmpty() ? asked : WRITE.matcher(asked).replaceFirst("");
        List<String> moods = stated(MOODS, rest, Scene.MOODS);
        if (!text.isEmpty() && moods.size() > 1) {
            // Letters are legible only in a calm swarm.
            moods = List.of("calm");
        }
        return """
                root ::= "{\\"text\\":\\"%s\\",\\"mood\\":\\"" mood "\\",\\"palette\\":\\"" palette "\\"}"
                mood ::= %s
                palette ::= %s
                """.formatted(text, oneOf(moods), oneOf(stated(PALETTES, rest, Scene.PALETTES)));
    }

    /** The word to write, in capitals and cut to whole words where possible, or nothing. */
    static String word(String asked) {
        var match = WRITE.matcher(asked.toLowerCase(Locale.ROOT));
        if (!match.find()) {
            return "";
        }
        String text = match.group(1).strip().toUpperCase(Locale.ROOT);
        if (text.length() > Scene.MAX_TEXT) {
            int space = text.lastIndexOf(' ', Scene.MAX_TEXT);
            text = text.substring(0, space > 0 ? space : Scene.MAX_TEXT);
        }
        return text;
    }

    /** The one choice that the request names, or all of them when it names none or several. */
    private static List<String> stated(Map<String, Pattern> cues, String request, List<String> all) {
        var named = all.stream().filter(choice -> cues.get(choice).matcher(request).find()).toList();
        return named.size() == 1 ? named : all;
    }

    private static Pattern words(String alternatives) {
        return Pattern.compile("\\b(?:" + alternatives + ")\\b");
    }

    private static String oneOf(List<String> choices) {
        return choices.stream().map(c -> "\"" + c + "\"").collect(Collectors.joining(" | "));
    }
}

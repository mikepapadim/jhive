package io.github.mikepapadim.jhive.gpu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A single-line font on a 4x6 grid. Strokes are split by '|', points are "xy" digit pairs. */
public final class StrokeFont {

    private static final String O = "10 30 41 45 36 16 05 01 10";
    private static final String P = "06 00 30 41 42 33 03";
    private static final Map<Character, String> GLYPHS = Map.ofEntries(
            Map.entry('A', "06 20 46|14 34"),
            Map.entry('B', "00 06 36 45 44 33 03|00 30 41 42 33"),
            Map.entry('C', "41 30 10 01 05 16 36 45"),
            Map.entry('D', "00 06 26 45 41 20 00"),
            Map.entry('E', "40 00 06 46|03 33"),
            Map.entry('F', "40 00 06|03 33"),
            Map.entry('G', "41 30 10 01 05 16 36 45 43 23"),
            Map.entry('H', "00 06|40 46|03 43"),
            Map.entry('I', "10 30|20 26|16 36"),
            Map.entry('J', "40 45 36 16 05"),
            Map.entry('K', "00 06|40 03 46"),
            Map.entry('L', "00 06 46"),
            Map.entry('M', "06 00 23 40 46"),
            Map.entry('N', "06 00 46 40"),
            Map.entry('O', O),
            Map.entry('P', P),
            Map.entry('Q', O + "|24 46"),
            Map.entry('R', P + "|23 46"),
            Map.entry('S', "41 30 10 01 02 13 33 44 45 36 16 05"),
            Map.entry('T', "00 40|20 26"),
            Map.entry('U', "00 05 16 36 45 40"),
            Map.entry('V', "00 26 40"),
            Map.entry('W', "00 16 23 36 40"),
            Map.entry('X', "00 46|40 06"),
            Map.entry('Y', "00 23 40|23 26"),
            Map.entry('Z', "00 40 06 46"),
            Map.entry('0', O + "|41 05"),
            Map.entry('1', "11 20 26|16 36"),
            Map.entry('2', "01 10 30 41 42 06 46"),
            Map.entry('3', "01 10 30 41 42 33 13|33 44 45 36 16 05"),
            Map.entry('4', "36 30 04 44"),
            Map.entry('5', "40 00 03 33 44 45 36 16 05"),
            Map.entry('6', "41 30 10 01 05 16 36 45 44 33 03"),
            Map.entry('7', "00 40 16"),
            Map.entry('8', "10 30 41 42 33 13 02 01 10|13 04 05 16 36 45 44 33"),
            Map.entry('9', "43 13 02 01 10 30 41 45 36 16 05"),
            Map.entry('!', "20 24|26"),
            Map.entry('*', "26 03 01 10 21 30 41 43 26"));

    private StrokeFont() {
    }

    /** The text as one shape filling the middle of the world; unknown characters leave a gap. */
    public static Shape write(String text) {
        List<float[]> strokes = new ArrayList<>();
        int left = 0;
        for (char c : text.toUpperCase(Locale.ROOT).toCharArray()) {
            String glyph = GLYPHS.get(c);
            if (glyph != null) {
                for (String stroke : glyph.split("\\|")) {
                    String[] points = stroke.split(" ");
                    float[] xy = new float[points.length * 2];
                    for (int i = 0; i < points.length; i++) {
                        xy[2 * i] = left + points[i].charAt(0) - '0';
                        xy[2 * i + 1] = points[i].charAt(1) - '0';
                    }
                    strokes.add(xy);
                }
            }
            left += 6;
        }
        // Half the width, which clears the panels on a page 1280 pixels wide.
        return strokes.isEmpty() ? Shape.NONE : Shape.ofStrokes(strokes).fit(Swarm.ASPECT * 0.5f, 0.34f);
    }
}

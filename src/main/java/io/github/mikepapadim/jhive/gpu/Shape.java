package io.github.mikepapadim.jhive.gpu;

import java.util.ArrayList;
import java.util.List;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** Line segments the swarm can settle on, in world space. Each row is x0, y0, x1, y1. */
public record Shape(List<float[]> lines) {

    public static final Shape NONE = new Shape(List.of());

    public Shape {
        lines = List.copyOf(lines.size() > Swarm.MAX_SEGMENTS ? lines.subList(0, Swarm.MAX_SEGMENTS) : lines);
    }

    public int size() {
        return lines.size();
    }

    /** Joins the points of each stroke (x, y, x, y, ...); a single point becomes a dot. */
    public static Shape ofStrokes(List<float[]> strokes) {
        // Full detail when it fits, otherwise the smallest stride that does.
        int every = 1;
        while (segments(strokes, every) > Math.max(Swarm.MAX_SEGMENTS, strokes.size())) {
            every++;
        }
        var lines = new ArrayList<float[]>();
        for (float[] s : strokes) {
            int n = s.length / 2;
            if (n == 1) {
                lines.add(new float[] {s[0], s[1], s[0], s[1]});
            }
            for (int i = 0; i < n - 1; i += every) {
                int j = Math.min(i + every, n - 1);
                lines.add(new float[] {s[2 * i], s[2 * i + 1], s[2 * j], s[2 * j + 1]});
            }
        }
        return new Shape(lines);
    }

    /** Segments needed when joining every {@code every}-th point; a dot needs one too. */
    private static int segments(List<float[]> strokes, int every) {
        return strokes.stream().filter(s -> s.length > 0).mapToInt(s -> Math.max(1, Math.ceilDiv(s.length / 2 - 1, every))).sum();
    }

    /** Scales and centres the shape inside a box of the given size around the middle of the world. */
    public Shape fit(float boxWidth, float boxHeight) {
        if (lines.isEmpty()) {
            return this;
        }
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (float[] l : lines) {
            minX = Math.min(minX, Math.min(l[0], l[2]));
            maxX = Math.max(maxX, Math.max(l[0], l[2]));
            minY = Math.min(minY, Math.min(l[1], l[3]));
            maxY = Math.max(maxY, Math.max(l[1], l[3]));
        }
        float scale = Math.min(boxWidth / Math.max(maxX - minX, 1e-3f), boxHeight / Math.max(maxY - minY, 1e-3f));
        float cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
        var out = new ArrayList<float[]>(lines.size());
        for (float[] l : lines) {
            out.add(new float[] {
                Swarm.ASPECT / 2 + (l[0] - cx) * scale, 0.5f + (l[1] - cy) * scale,
                Swarm.ASPECT / 2 + (l[2] - cx) * scale, 0.5f + (l[3] - cy) * scale});
        }
        return new Shape(out);
    }

    void writeTo(FloatArray out) {
        double total = 0;
        for (float[] l : lines) {
            total += length(l);
        }
        double sum = 0;
        for (int i = 0; i < lines.size(); i++) {
            float[] l = lines.get(i);
            sum += length(l);
            int s = i * SwarmKernels.SEGMENT_STRIDE;
            out.set(s, l[0]);
            out.set(s + 1, l[1]);
            out.set(s + 2, l[2] - l[0]);
            out.set(s + 3, l[3] - l[1]);
            out.set(s + 4, i == lines.size() - 1 ? 1.0f : (float) (sum / total));
        }
    }

    /** Never zero, so that dots get particles too. */
    private static double length(float[] l) {
        return Math.hypot(l[2] - l[0], l[3] - l[1]) + 0.01;
    }
}

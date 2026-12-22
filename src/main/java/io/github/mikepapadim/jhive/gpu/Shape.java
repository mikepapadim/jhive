package io.github.mikepapadim.jhive.gpu;

import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.List;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** Line segments the swarm can settle on, in world space. Each row is x0, y0, x1, y1 and, optionally, its share of the particles. */
public record Shape(List<float[]> lines) {

    public static final Shape NONE = new Shape(List.of());
    private static final int MAX_STARS = 24;
    private static final int STAR_DOTS = 440;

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

    /** A square image, 0 to 1, in the middle of the world: a short line for each of its brightest pixels, along the stroke there. */
    public static Shape ofImage(float[] image, int side, float height) {
        float cell = height / side;
        var lines = new ArrayList<float[]>();
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                float light = image[y * side + x];
                if (light < 0.15f) {
                    continue;
                }
                float dx = at(image, side, x + 1, y) - at(image, side, x - 1, y), dy = at(image, side, x, y + 1) - at(image, side, x, y - 1);
                float half = 0.7f * cell / Math.max((float) Math.hypot(dx, dy), 1e-3f);
                float cx = Swarm.ASPECT / 2 + (x + 0.5f - side / 2f) * cell, cy = 0.5f + (y + 0.5f - side / 2f) * cell;
                lines.add(new float[] {cx + dy * half, cy - dx * half, cx - dy * half, cy + dx * half, light * light});
            }
        }
        lines.sort((a, b) -> Float.compare(b[4], a[4]));
        return new Shape(lines);
    }

    private static float at(float[] image, int side, int x, int y) {
        return x < 0 || y < 0 || x >= side || y >= side ? 0 : image[y * side + x];
    }

    /** Turns a drawing into a few bright stars at its corners, joined by faint lines. */
    public static Shape constellation(List<float[]> strokes) {
        float size = 0;
        for (float[] s : strokes) {
            for (int i = 2; i < s.length; i++) {
                size = Math.max(size, Math.abs(s[i] - s[i % 2]));
            }
        }
        var lines = new ArrayList<float[]>();
        var stars = new ArrayList<float[]>();
        for (float detail = 0.06f; detail < 1; detail *= 1.5f) {
            lines.clear();
            stars.clear();
            for (float[] s : strokes) {
                if (s.length >= 2) {
                    stars.add(new float[] {s[0], s[1], s[0], s[1]});
                    corners(s, 0, s.length / 2 - 1, detail * size, lines, stars);
                }
            }
            if (stars.size() <= MAX_STARS) {
                break;
            }
        }
        // Segments get particles by length, and a dot counts as a short one: repeating it makes the star brighter.
        int repeats = stars.isEmpty() ? 0 : Math.max(1, STAR_DOTS / stars.size());
        for (int i = 0; i < repeats; i++) {
            lines.addAll(stars);
        }
        return new Shape(lines);
    }

    /** Douglas-Peucker: splits at the point farthest from the line until all are within {@code tolerance}. */
    private static void corners(float[] s, int from, int to, float tolerance, List<float[]> lines, List<float[]> stars) {
        float x0 = s[2 * from], y0 = s[2 * from + 1], x1 = s[2 * to], y1 = s[2 * to + 1];
        int farthest = from;
        double most = tolerance;
        for (int i = from + 1; i < to; i++) {
            double d = Line2D.ptSegDist(x0, y0, x1, y1, s[2 * i], s[2 * i + 1]);
            if (d > most) {
                most = d;
                farthest = i;
            }
        }
        if (farthest > from) {
            corners(s, from, farthest, tolerance, lines, stars);
            corners(s, farthest, to, tolerance, lines, stars);
        } else if (to > from) {
            lines.add(new float[] {x0, y0, x1, y1});
            stars.add(new float[] {x1, y1, x1, y1});
        }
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
            total += weight(l);
        }
        double sum = 0;
        for (int i = 0; i < lines.size(); i++) {
            float[] l = lines.get(i);
            sum += weight(l);
            int s = i * SwarmKernels.SEGMENT_STRIDE;
            out.set(s, l[0]);
            out.set(s + 1, l[1]);
            out.set(s + 2, l[2] - l[0]);
            out.set(s + 3, l[3] - l[1]);
            out.set(s + 4, i == lines.size() - 1 ? 1.0f : (float) (sum / total));
        }
    }

    /** Never zero, so that dots get particles too. */
    private static double weight(float[] l) {
        return l.length > 4 ? l[4] : Math.hypot(l[2] - l[0], l[3] - l[1]) + 0.01;
    }
}

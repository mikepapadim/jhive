package io.github.mikepapadim.jhive.learn;

import java.util.List;
import java.util.random.RandomGenerator;

/** Turns pen strokes into 28x28 images framed the way MNIST frames its digits. */
public final class Doodle {

    public static final int SIDE = 28;
    public static final int PIXELS = SIDE * SIDE;
    private static final float BOX = 20;
    private static final float PEN = 1.15f;

    private Doodle() {
    }

    public static float[] rasterise(List<float[]> strokes) {
        return rasterise(strokes, 0, 1, 1, 0, 0);
    }

    /** A slightly rotated, stretched and shifted copy, so that a few examples go a long way. */
    public static float[] jitter(List<float[]> strokes, RandomGenerator random) {
        return rasterise(strokes, random.nextFloat(-0.22f, 0.22f), random.nextFloat(0.82f, 1.1f), random.nextFloat(0.82f, 1.1f),
                random.nextFloat(-1.5f, 1.5f), random.nextFloat(-1.5f, 1.5f));
    }

    private static float[] rasterise(List<float[]> strokes, float angle, float stretchX, float stretchY, float shiftX, float shiftY) {
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (float[] s : strokes) {
            for (int i = 0; i < s.length; i += 2) {
                minX = Math.min(minX, s[i]);
                maxX = Math.max(maxX, s[i]);
                minY = Math.min(minY, s[i + 1]);
                maxY = Math.max(maxY, s[i + 1]);
            }
        }
        float scale = BOX / Math.max(Math.max(maxX - minX, maxY - minY), 1e-3f);
        float cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
        float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
        float[] image = new float[PIXELS];
        for (float[] s : strokes) {
            float px = 0, py = 0;
            for (int i = 0; i < s.length; i += 2) {
                float ux = (s[i] - cx) * scale * stretchX, uy = (s[i + 1] - cy) * scale * stretchY;
                float x = SIDE / 2f + ux * cos - uy * sin + shiftX, y = SIDE / 2f + ux * sin + uy * cos + shiftY;
                line(image, i == 0 ? x : px, i == 0 ? y : py, x, y);
                px = x;
                py = y;
            }
        }
        return image;
    }

    private static void line(float[] image, float x0, float y0, float x1, float y1) {
        int left = Math.max(0, (int) (Math.min(x0, x1) - 2)), right = Math.min(SIDE - 1, (int) (Math.max(x0, x1) + 2));
        int top = Math.max(0, (int) (Math.min(y0, y1) - 2)), bottom = Math.min(SIDE - 1, (int) (Math.max(y0, y1) + 2));
        float dx = x1 - x0, dy = y1 - y0, length2 = dx * dx + dy * dy;
        for (int y = top; y <= bottom; y++) {
            for (int x = left; x <= right; x++) {
                float t = length2 == 0 ? 0 : Math.clamp(((x + 0.5f - x0) * dx + (y + 0.5f - y0) * dy) / length2, 0f, 1f);
                float distance = (float) Math.hypot(x + 0.5f - x0 - t * dx, y + 0.5f - y0 - t * dy);
                image[y * SIDE + x] = Math.max(image[y * SIDE + x], Math.clamp(PEN + 0.5f - distance, 0f, 1f));
            }
        }
    }
}

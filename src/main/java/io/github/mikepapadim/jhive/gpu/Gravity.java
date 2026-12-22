package io.github.mikepapadim.jhive.gpu;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.tile.PartitionView;
import uk.ac.manchester.tornado.api.tile.Tile;
import uk.ac.manchester.tornado.api.tile.TileContext;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/**
 * Makes every particle attract every other one, with the particle-mesh method: count the particles in
 * the cells of a mesh, convolve that mass with the potential of a single particle, and let particles
 * roll down the result. By FFT the convolution costs N log N, where summing over pairs would take 10^12
 * terms for a million particles.
 *
 * <p>The mesh is twice the size of the world, so that the FFT's wrap-around never reaches a particle.
 * Complex values are pairs of floats.
 */
public final class Gravity {

    public static final int ROWS = 256;
    public static final int COLS = 512;
    public static final int CELLS = ROWS * COLS;
    /** Mesh cells per unit of world space: the world is 128 cells high. */
    public static final float RESOLUTION = 128;
    private static final float SOFTENING = 0.02f;

    // Tile shapes: whole rows, then whole columns, sixteen at a time.
    private static final int LINES = 16;
    static final int ROW_BLOCKS = ROWS / LINES;
    static final int COL_BLOCKS = COLS / LINES;

    private Gravity() {
    }

    /** Turns particle counts into complex mass, and clears the counts for the coming frame. */
    public static void load(KernelContext ctx, IntArray mass, FloatArray field, float particleMass) {
        int i = ctx.globalIdx;
        field.set(2 * i, mass.get(i) * particleMass);
        field.set(2 * i + 1, 0.0f);
        mass.set(i, 0);
    }

    // CUDA Tile kernels: each block works on a tile of 16 lines, and cuFFTDx is linked into the kernel.

    public static void rowsForward(TileContext tc, FloatArray field, FloatArray spectrum) {
        PartitionView in = tc.partition(tc.view(field, ROWS, COLS, 2), LINES, COLS, 2);
        PartitionView out = tc.partition(tc.view(spectrum, ROWS, COLS, 2), LINES, COLS, 2);
        out.store(tc.fft().fft(in.load(tc.bidX(), 0, 0), 1), tc.bidX(), 0, 0);
    }

    /** The heart of the solver: forward FFT, Green's function and inverse FFT without leaving the tile. */
    public static void columns(TileContext tc, FloatArray spectrum, FloatArray green) {
        PartitionView s = tc.partition(tc.view(spectrum, ROWS, COLS, 2), ROWS, LINES, 2);
        PartitionView g = tc.partition(tc.view(green, ROWS, COLS, 2), ROWS, LINES, 2);
        Tile frequencies = tc.fft().fft(s.load(0, tc.bidX(), 0), 0);
        Tile potential = tc.fft().complexMul(frequencies, g.load(0, tc.bidX(), 0));
        s.store(tc.fft().ifft(potential, 0), 0, tc.bidX(), 0);
    }

    public static void rowsInverse(TileContext tc, FloatArray spectrum, FloatArray field) {
        PartitionView in = tc.partition(tc.view(spectrum, ROWS, COLS, 2), LINES, COLS, 2);
        PartitionView out = tc.partition(tc.view(field, ROWS, COLS, 2), LINES, COLS, 2);
        out.store(tc.fft().ifft(in.load(tc.bidX(), 0, 0), 1), tc.bidX(), 0, 0);
    }

    /** The same product as an ordinary kernel, between two cuFFT library calls, for older CUDA toolkits. */
    public static void convolve(KernelContext ctx, FloatArray spectrum, FloatArray green) {
        int i = 2 * ctx.globalIdx;
        float re = spectrum.get(i);
        float im = spectrum.get(i + 1);
        float gre = green.get(i);
        float gim = green.get(i + 1);
        spectrum.set(i, re * gre - im * gim);
        spectrum.set(i + 1, re * gim + im * gre);
    }

    /** The potential at a point, interpolated between the four nearest cell centres. */
    static float potential(FloatArray field, float x, float y) {
        float mx = TornadoMath.max(x * RESOLUTION - 0.5f, 0.0f);
        float my = TornadoMath.max(y * RESOLUTION - 0.5f, 0.0f);
        int cx = (int) mx;
        int cy = (int) my;
        float fx = mx - cx;
        float fy = my - cy;
        int at = 2 * (cy * COLS + cx);
        float top = field.get(at) * (1.0f - fx) + field.get(at + 2) * fx;
        float bottom = field.get(at + 2 * COLS) * (1.0f - fx) + field.get(at + 2 * COLS + 2) * fx;
        return top * (1.0f - fy) + bottom * fy;
    }

    static int cell(float x, float y) {
        return (int) (y * RESOLUTION) * COLS + (int) (x * RESOLUTION);
    }

    /**
     * The transformed potential of a unit mass, scaled so that forward and inverse FFT cancel out. In
     * two dimensions that potential is a logarithm, which gives the 1/r pull the cursors have too.
     */
    static float[] greensFunction() {
        float[] g = new float[2 * CELLS];
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                double dx = Math.min(c, COLS - c) / RESOLUTION, dy = Math.min(r, ROWS - r) / RESOLUTION;
                g[2 * (r * COLS + c)] = (float) (0.5 * Math.log(dx * dx + dy * dy + SOFTENING * SOFTENING) / CELLS);
            }
        }
        fft2d(g, false);
        return g;
    }

    /** Host version of the whole solve: {@code field} goes in as mass and comes out as potential. */
    static void solve(float[] field, float[] green) {
        fft2d(field, false);
        for (int i = 0; i < field.length; i += 2) {
            float re = field[i] * green[i] - field[i + 1] * green[i + 1];
            field[i + 1] = field[i] * green[i + 1] + field[i + 1] * green[i];
            field[i] = re;
        }
        fft2d(field, true);
    }

    private static void fft2d(float[] a, boolean inverse) {
        java.util.stream.IntStream.range(0, ROWS).parallel().forEach(r -> fft(a, r * COLS, 1, COLS, inverse));
        java.util.stream.IntStream.range(0, COLS).parallel().forEach(c -> fft(a, c, COLS, ROWS, inverse));
    }

    /** Radix-2 FFT of {@code n} complex values, {@code stride} apart; unnormalised, as cuFFT's are. */
    private static void fft(float[] a, int offset, int stride, int n, boolean inverse) {
        double[] re = new double[n], im = new double[n];
        int shift = Integer.numberOfLeadingZeros(n) + 1;
        for (int i = 0; i < n; i++) {
            int from = 2 * (offset + (Integer.reverse(i) >>> shift) * stride);
            re[i] = a[from];
            im[i] = a[from + 1];
        }
        for (int half = 1; half < n; half *= 2) {
            double step = (inverse ? Math.PI : -Math.PI) / half;
            for (int k = 0; k < half; k++) {
                double cos = Math.cos(k * step), sin = Math.sin(k * step);
                for (int i = k; i < n; i += 2 * half) {
                    int j = i + half;
                    double tr = re[j] * cos - im[j] * sin, ti = re[j] * sin + im[j] * cos;
                    re[j] = re[i] - tr;
                    im[j] = im[i] - ti;
                    re[i] += tr;
                    im[i] += ti;
                }
            }
        }
        for (int i = 0; i < n; i++) {
            a[2 * (offset + i * stride)] = (float) re[i];
            a[2 * (offset + i * stride) + 1] = (float) im[i];
        }
    }
}

package com.muoniumplayer.core.ncm.music.cover;

import com.muoniumplayer.core.rendering.GaussianKernel;

import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.DataBufferInt;
import java.awt.image.Kernel;
import java.util.Arrays;
import java.util.Random;

/** Only for the private, contiguous TYPE_INT_ARGB copy made by blurCover. */
final class CoverBlur {
    private static final int SIDE = 41;
    private static final int RADIUS = SIDE / 2;
    private static final int BITS = 23;
    private static final int UNIT = 1 << BITS;
    private static final int[] EXACT = new int[SIDE * SIDE];
    private static final double[] AXIS = new double[SIDE];
    private static final double ERROR;
    private static final double AXIS_SUM;
    private static final int TOTAL;
    private static final boolean COMPATIBLE;

    static {
        // ConvolveOp rounding is platform dependent. Model the observed fixed-point kernel,
        // then check against the local implementation before using this path.
        float[] kernel = GaussianKernel.generate(SIDE);
        int total = 0;
        for (int i = 0; i < kernel.length; i++) {
            EXACT[i] = Math.round(kernel[i] * UNIT);
            total += EXACT[i];
        }
        TOTAL = total;
        // The outer product of the 1-D Gaussian approximates the quantized kernel.
        // Normalize both to the same mass. Bound the remaining error for any 8-bit input.
        double sum = 0;
        for (int i = 0; i < SIDE; i++) {
            double d = (i - RADIUS) / (SIDE / 3.0);
            sum += AXIS[i] = Math.exp(-.5 * d * d);
        }
        AXIS_SUM = Math.sqrt((double) TOTAL / UNIT);
        for (int i = 0; i < SIDE; i++) AXIS[i] *= AXIS_SUM / sum;
        double positive = 0, negative = 0;
        for (int i = 0; i < kernel.length; i++) {
            double delta = (double) EXACT[i] / UNIT - AXIS[i / SIDE] * AXIS[i % SIDE];
            if (delta > 0) positive += delta;
            else negative -= delta;
        }
        ERROR = 255 * Math.max(positive, negative) + 1e-8;
        COMPATIBLE = total > 0 && total <= Integer.MAX_VALUE / 255 && matchesRuntime(kernel);
    }

    private CoverBlur() {}

    static boolean available() {
        return COMPATIBLE;
    }

    private static boolean matchesRuntime(float[] kernel) {
        BufferedImage sample = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        Random random = new Random(42);
        int[] input = pixels(sample);
        for (int i = 0; i < input.length; i++) input[i] = random.nextInt();
        BufferedImage reference = new ConvolveOp(new Kernel(SIDE, SIDE, kernel),
                ConvolveOp.EDGE_NO_OP, null).filter(sample, null);
        return reference.getRaster().getDataBuffer() instanceof DataBufferInt
                && Arrays.equals(pixels(reference), pixels(filter(sample)));
    }

    private static int[] pixels(BufferedImage image) {
        return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
    }

    static BufferedImage filter(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] input = pixels(image), result = pixels(output);
        System.arraycopy(input, 0, result, 0, input.length); // EDGE_NO_OP
        int varying = 0;
        for (int pixel : input) varying |= pixel ^ input[0];
        int count = width - 2 * RADIUS;
        if (count <= 0 || height < SIDE) return output;
        // Scratch is bounded by width, reused across all four channels.
        double[][] rows = new double[SIDE][count];
        double[] sums = new double[count];
        int[] flatRows = new int[count];
        for (int shift = 0; shift < 32; shift += 8) {
            // Most covers are opaque. Preserve the exact fixed-point result even for alpha.
            if (((varying >>> shift) & 255) == 0) {
                int value = (((input[0] >>> shift) & 255) * TOTAL) >>> BITS;
                for (int y = RADIUS; y < height - RADIUS; y++) {
                    int start = y * width + RADIUS;
                    for (int pos = start; pos < start + count; pos++) {
                        result[pos] = (result[pos] & ~(255 << shift)) | (value << shift);
                    }
                }
                continue;
            }
            Arrays.fill(flatRows, 0);
            for (int y = 0; y < height; y++) {
                int base = y * width;
                double[] row = rows[y % SIDE];
                int same = 0, previous = -1;
                for (int x = 0; x < width; x++) {
                    int value = (input[base + x] >>> shift) & 255;
                    same = value == previous ? same + 1 : 1;
                    previous = value;
                    int left = x - SIDE + 1;
                    if (left < 0) continue;
                    if (same >= SIDE) {
                        boolean continues = y > 0 && ((input[base + x - width] >>> shift) & 255) == value;
                        flatRows[left] = continues ? flatRows[left] + 1 : 1;
                        row[left] = AXIS_SUM * value;
                        continue;
                    }
                    flatRows[left] = 0;
                    double h = AXIS[RADIUS] * ((input[base + left + RADIUS] >>> shift) & 255);
                    for (int k = 0; k < RADIUS; k++) {
                        h += AXIS[k] * (((input[base + left + k] >>> shift) & 255)
                                + ((input[base + x - k] >>> shift) & 255));
                    }
                    row[left] = h;
                }
                if (y < SIDE - 1) continue;
                Arrays.fill(sums, 0);
                for (int k = 0; k < SIDE; k++) {
                    double[] horizontal = rows[(y + 1 + k) % SIDE];
                    double weight = AXIS[k];
                    for (int i = 0; i < count; i++) sums[i] += horizontal[i] * weight;
                }
                for (int i = 0; i < count; i++) {
                    int pos = (y - RADIUS) * width + i + RADIUS;
                    double v = sums[i];
                    int channel = (int) v;
                    if (flatRows[i] >= SIDE) {
                        channel = (((input[pos] >>> shift) & 255) * TOTAL) >>> BITS;
                    } else if (v - channel <= ERROR || channel + 1 - v <= ERROR) {
                        // Only pixels near a truncation boundary need the full 2-D dot product.
                        int acc = 0, index = 0;
                        for (int j = y - SIDE + 1; j <= y; j++) {
                            int start = j * width + i;
                            for (int k = 0; k < SIDE; k++) {
                                acc += ((input[start + k] >>> shift) & 255) * EXACT[index++];
                            }
                        }
                        channel = acc >>> BITS;
                    }
                    result[pos] = (result[pos] & ~(255 << shift)) | (channel << shift);
                }
            }
        }
        return output;
    }
}

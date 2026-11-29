package com.muoniumplayer.core.audio;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Offline band-limited sinc resampler for IRs and small embedded assets.
 *
 * <p>This is intentionally not used on the audio callback. Full songs are
 * converted once by FFmpeg/libswresample during preparation; this helper only
 * prepares convolution kernels and short effect resources before publication.
 * Each source/target pair is reduced by its GCD so every distinct fractional
 * phase gets one cached windowed-sinc row that is shared by all channels.</p>
 */
public final class AudioResampler {
    /** Half-width of the Blackman-windowed sinc kernel, in source samples. */
    private static final int RADIUS = 32;
    private static final int TAPS = 2 * RADIUS;
    private static final double PI = Math.PI;
    private static final Map<Long, PolyphaseTable> TABLES = new ConcurrentHashMap<>();

    public record Result(float[] samples, int frames) {
    }

    /** One row per output phase; row p covers source offsets {@code [-RADIUS+1, RADIUS]}. */
    private record PolyphaseTable(double[] rows, int phases, int sourceStep, double cutoff) {
        double tap(int phase, int offset) {
            int index = offset + RADIUS - 1;
            if (index < 0 || index >= TAPS) return 0.0;
            return rows[phase * TAPS + index];
        }
    }

    private AudioResampler() {
    }

    public static Result resampleInterleaved(float[] input, int frames, int channels,
                                             int sourceRate, int targetRate) {
        if (input == null || frames <= 0 || channels <= 0 || channels > 4
                || sourceRate <= 0 || targetRate <= 0) {
            throw new IllegalArgumentException("Invalid PCM resampling request");
        }
        long required = (long) frames * channels;
        if (required > input.length) {
            throw new IllegalArgumentException("PCM buffer is shorter than its declared frames");
        }
        if (sourceRate == targetRate) {
            float[] same = new float[(int) required];
            System.arraycopy(input, 0, same, 0, same.length);
            return new Result(same, frames);
        }

        long outputFramesLong = ((long) frames * targetRate + sourceRate - 1L) / sourceRate;
        if (outputFramesLong <= 0L || outputFramesLong > Integer.MAX_VALUE / channels) {
            throw new IllegalArgumentException("Resampled PCM buffer is too large");
        }
        int outputFrames = (int) outputFramesLong;
        float[] output = new float[outputFrames * channels];

        // Downsampling lowers the cutoff below the source Nyquist so content above the
        // destination Nyquist is rejected instead of aliased back into the passband.
        PolyphaseTable table = tableFor(sourceRate, targetRate);

        for (int outFrame = 0; outFrame < outputFrames; outFrame++) {
            long scaled = (long) outFrame * table.sourceStep;
            int base = (int) (scaled / table.phases);
            int phase = (int) (scaled % table.phases);
            int first = Math.max(0, base - RADIUS + 1);
            int last = Math.min(frames - 1, base + RADIUS);

            double weightSum = 0.0;
            for (int sourceFrame = first; sourceFrame <= last; sourceFrame++) {
                weightSum += table.tap(phase, sourceFrame - base);
            }
            if (Math.abs(weightSum) < 1.0e-9) {
                continue;
            }
            double normalization = 1.0 / weightSum;
            int outputIndex = outFrame * channels;
            for (int sourceFrame = first; sourceFrame <= last; sourceFrame++) {
                float weight = (float) (table.tap(phase, sourceFrame - base) * normalization);
                int sourceIndex = sourceFrame * channels;
                for (int channel = 0; channel < channels; channel++) {
                    output[outputIndex + channel] += input[sourceIndex + channel] * weight;
                }
            }
        }
        return new Result(output, outputFrames);
    }

    private static PolyphaseTable tableFor(int sourceRate, int targetRate) {
        int gcd = gcd(sourceRate, targetRate);
        int phases = targetRate / gcd;
        int sourceStep = sourceRate / gcd;
        double cutoff = Math.min(1.0, (double) targetRate / sourceRate);
        long key = ((long) sourceRate << 32) | targetRate;
        return TABLES.computeIfAbsent(key, ignored -> {
            double[] rows = new double[phases * TAPS];
            for (int phase = 0; phase < phases; phase++) {
                double fraction = (double) phase / phases;
                for (int offset = -RADIUS + 1; offset <= RADIUS; offset++) {
                    rows[phase * TAPS + offset + RADIUS - 1] = kernel(offset - fraction, cutoff);
                }
            }
            return new PolyphaseTable(rows, phases, sourceStep, cutoff);
        });
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int remainder = a % b;
            a = b;
            b = remainder;
        }
        return a;
    }

    private static double kernel(double distance, double cutoff) {
        if (Math.abs(distance) >= RADIUS) {
            return 0.0;
        }
        double x = distance / RADIUS;
        double window = 0.42 + 0.5 * Math.cos(PI * x) + 0.08 * Math.cos(2.0 * PI * x);
        double phase = distance * cutoff;
        double sinc = Math.abs(phase) < 1.0e-12 ? 1.0 : Math.sin(PI * phase) / (PI * phase);
        return sinc * window * cutoff;
    }
}

package repackage.com.jsyn.engine;

import java.util.Arrays;

/** Optional JSyn master-bus meter. One audio writer, snapshots on the UI thread only. */
public final class AudioDiagnostics {
    private static final int WINDOW = 2048;
    private static volatile AudioDiagnostics active;
    private final int[] total = new int[WINDOW];
    private final int[] viper = new int[WINDOW];
    private final int[] room = new int[WINDOW];
    private volatile long blocks;
    private volatile long convolutionPeakNs;
    private volatile long over, invalid, slow;
    private volatile double peak;
    private volatile int rate;

    private AudioDiagnostics() {}

    public static AudioDiagnostics current() { return active; }

    public static void setEnabled(boolean enabled) {
        active = enabled ? new AudioDiagnostics() : null;
    }

    public void recordConvolution(long nanos) {
        if (nanos > convolutionPeakNs) convolutionPeakNs = nanos;
    }

    public double convolutionPeakMs() { return convolutionPeakNs / 1_000_000.0; }

    /** Times are elapsed nanoseconds. Count samples above full scale, not proven device clipping. */
    public void record(double[] samples, int channels, int sampleRate,
                       long viperNs, long roomNs, long totalNs) {
        if (channels <= 0 || sampleRate <= 0 || samples.length == 0) return;
        double max = peak;
        int excess = 0, bad = 0;
        for (double sample : samples) {
            if (!Double.isFinite(sample)) {
                bad++;
                continue;
            }
            double abs = Math.abs(sample);
            if (abs > 1.0) excess++;
            if (abs > max) max = abs;
        }
        int index = (int) blocks & (WINDOW - 1);
        total[index] = nanos(totalNs);
        viper[index] = nanos(viperNs);
        room[index] = nanos(roomNs);
        if (totalNs > 1_000_000_000L * (samples.length / channels) / sampleRate) slow++;
        rate = sampleRate;
        over += excess;
        invalid += bad;
        peak = max;
        blocks++;
    }

    private static int nanos(long value) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, value));
    }

    public record Snapshot(long blocks, int rate, double peak, long over, long invalid, long slow,
                           double totalMs, double viperMs, double roomMs) {}

    /** Rolling percentiles are approximate while the producer wraps. Never block that producer. */
    public Snapshot snapshot() {
        long count = blocks;
        int length = (int) Math.min(count, WINDOW);
        return new Snapshot(count, rate, peak, over, invalid, slow,
                p99(total, length), p99(viper, length), p99(room, length));
    }

    private static double p99(int[] window, int length) {
        if (length == 0) return 0;
        int[] sorted = Arrays.copyOf(window, length);
        Arrays.sort(sorted);
        return sorted[length - 1 - length / 100] / 1_000_000.0;
    }
}

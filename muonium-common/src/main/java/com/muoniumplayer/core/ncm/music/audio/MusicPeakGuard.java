package com.muoniumplayer.core.ncm.music.audio;

/**
 * Last safety stage for the music device only. Preserve float headroom in decoders and DSP.
 * Ramp down within the available write block, recover slowly across writes, link both ears.
 * This bounds sample peaks, not reconstructed inter-sample peaks.
 */
final class MusicPeakGuard {
    private final double release;
    private double gain = 1;

    MusicPeakGuard(int rate) {
        release = -Math.expm1(-1.0 / (rate * .080));
    }

    void reset() { gain = 1; }

    void process(float[] pcm, int frames, int channels) {
        int count = frames * channels;
        double peak = 0;
        for (int i = 0; i < count; i++) {
            if (!Float.isFinite(pcm[i])) pcm[i] = 0;
            peak = Math.max(peak, Math.abs(pcm[i]));
        }
        if (peak <= 1 && gain == 1) return;
        double ceiling = peak > 1 ? 1 / peak : 1;
        // Find the least steep linear attack satisfying every peak in this block.
        double slope = 0;
        if (ceiling < gain) {
            for (int i = 0; i < count; i++) {
                double value = Math.abs(pcm[i]);
                if (value * gain > 1) {
                    slope = Math.max(slope, (gain - 1 / value) / (1 + i / channels));
                }
            }
        }
        for (int i = 0; i < count; i += channels) {
            if (slope > 0) gain = Math.max(ceiling, gain - slope);
            else gain = Math.min(ceiling, gain + (1 - gain) * release);
            for (int c = 0; c < channels; c++) pcm[i + c] *= gain;
        }
        if (gain > 1 - 1e-8) gain = 1;
    }
}

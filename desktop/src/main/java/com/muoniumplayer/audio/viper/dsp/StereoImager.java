// 基于 ViPERDSP/viper/effects/StereoImager.cpp 与 StereoImager.h（逆向重建的 ViPER4Android DSP；本仓库按用户「个人使用、非商用」前提移植）
package com.muoniumplayer.audio.viper.dsp;

public final class StereoImager {
    private static final int VIPER_DEFAULT_SAMPLING_RATE = 44100;
    static final int K_NUM_BANDS = 3;
    static final int K_NUM_CROSSOVERS = 2;

    private boolean enable_;

    private int sampling_rate_;

    private final float[] band_widths_ = new float[K_NUM_BANDS];
    private final float[] crossover_freqs_ = new float[K_NUM_CROSSOVERS];

    private final double[] coefficient = new double[K_NUM_CROSSOVERS];
    private final double[] memory = new double[K_NUM_CROSSOVERS];

    public StereoImager() {
        enable_ = false;
        sampling_rate_ = VIPER_DEFAULT_SAMPLING_RATE;

        band_widths_[0] = 1.0f;
        band_widths_[1] = 1.0f;
        band_widths_[2] = 1.0f;

        crossover_freqs_[0] = 200.0f;
        crossover_freqs_[1] = 4000.0f;

        configureCrossovers();
    }

    // 仅分解侧声道。两个互补分频点分别形成低、中、高段，相加严格还原输入。
    private double lowPass(int index, double value) {
        double v = coefficient[index] * (value - memory[index]);
        double out = memory[index] + v;
        memory[index] = out + v;
        return out;
    }

    public void process(float[] samples, int frames) {
        if (!enable_) return;
        double low = band_widths_[0], mid = band_widths_[1], high = band_widths_[2];
        if (low == 1 && mid == 1 && high == 1) return;
        for (int i = 0; i < frames * 2; i += 2) {
            double side = .5 * ((double) samples[i] - samples[i + 1]);
            double change = (high - 1) * side
                    + (mid - high) * lowPass(1, side)
                    + (low - mid) * lowPass(0, side);
            samples[i] += change;
            samples[i + 1] -= change;
        }
    }

    public void reset() {
        java.util.Arrays.fill(memory, 0);
    }

    public void setEnable(boolean enable) {
        if (enable_ != enable) {
            if (enable) reset();
            enable_ = enable;
        }
    }

    public void setLowWidth(float value) {
        band_widths_[0] = value / 100.0f;
    }

    public void setMidWidth(float value) {
        band_widths_[1] = value / 100.0f;
    }

    public void setHighWidth(float value) {
        band_widths_[2] = value / 100.0f;
    }

    public void setLowCrossover(float value) {
        if (crossover_freqs_[0] != value) {
            crossover_freqs_[0] = value;
            configureCrossovers();
        }
    }

    public void setHighCrossover(float value) {
        if (crossover_freqs_[1] != value) {
            crossover_freqs_[1] = value;
            configureCrossovers();
        }
    }

    public void setSampleRate(int sampling_rate) {
        if (sampling_rate_ != sampling_rate) {
            sampling_rate_ = sampling_rate;
            configureCrossovers();
        }
    }

    private void configureCrossovers() {
        for (int i = 0; i < K_NUM_CROSSOVERS; i++) {
            double frequency = Math.min(sampling_rate_ * .49, Math.max(1, crossover_freqs_[i]));
            double g = Math.tan(Math.PI * frequency / sampling_rate_);
            coefficient[i] = g / (1 + g);
        }
        reset();
    }
}

// 基于 ViPERDSP/viper/effects/DiffSurround.cpp 与 DiffSurround.h（逆向重建的 ViPER4Android DSP；本仓库按用户「个人使用、非商用」前提移植）
package com.muoniumplayer.audio.viper.dsp;

public final class DiffSurround {
    private static final int VIPER_DEFAULT_SAMPLING_RATE = 44100;

    private boolean enable_;
    private boolean reverse_;

    private int sampling_rate_;

    private float delay_time_;
    private float wet_dry_mix_;
    private float lp_cutoff_;

    // 只需缓存被延迟的一侧。整段读写同一环，不受宿主回调长度影响。
    private float[] delayLine = new float[0x1000];
    private int delayFrames;
    private int cursor;
    private final MultiBiquad lp_filter_ = new MultiBiquad();

    public DiffSurround() {
        enable_ = false;
        reverse_ = false;
        sampling_rate_ = VIPER_DEFAULT_SAMPLING_RATE;
        delay_time_ = 0.0f;
        wet_dry_mix_ = 1.0f;
        lp_cutoff_ = 0.0f;
        reset();
    }

    public void process(float[] samples, int frames) {
        if (!enable_) return;

        final int channel = reverse_ ? 0 : 1;
        for (int i = channel; i < frames * 2; i += 2) {
            float dry = samples[i];
            float wet = dry;
            if (delayFrames > 0) {
                wet = delayLine[cursor];
                delayLine[cursor] = dry;
                if (++cursor == delayFrames) cursor = 0;
            }
            if (lp_cutoff_ > 0) wet = lp_filter_.processSample(wet);
            samples[i] = dry * (1f - wet_dry_mix_) + wet * wet_dry_mix_;
        }
    }

    public void reset() {
        delayFrames = Math.round(delay_time_ * sampling_rate_ / 1000f);
        if (delayFrames > delayLine.length) delayLine = new float[delayFrames];
        else java.util.Arrays.fill(delayLine, 0f);
        cursor = 0;
        lp_filter_.reset();
        if (lp_cutoff_ > 0.0f) {
            lp_filter_.refreshFilter(
                    MultiBiquad.FilterType.LOW_PASS,
                    0.0f,
                    lp_cutoff_,
                    sampling_rate_,
                    0.7071f,
                    false
            );
        }
    }

    public void setEnable(boolean enable) {
        if (enable_ != enable) {
            if (!enable_) {
                reset();
            }
            enable_ = enable;
        }
    }

    public void setDelayTime(float value) {
        value = Math.max(0f, Math.min(100f, value));
        if (delay_time_ != value) {
            delay_time_ = value;
            reset();
        }
    }

    public void setReverse(boolean value) {
        if (reverse_ != value) {
            reverse_ = value;
            reset();
        }
    }

    public void setWetDryMix(float value) {
        if (value < 0.0f) value = 0.0f;
        if (value > 1.0f) value = 1.0f;
        wet_dry_mix_ = value;
    }

    public void setLPCutoff(float value) {
        if (value < 0.0f) value = 0.0f;
        if (value > 20000.0f) value = 20000.0f;
        if (lp_cutoff_ != value) {
            lp_cutoff_ = value;
            if (value > 0.0f) {
                lp_filter_.refreshFilter(
                        MultiBiquad.FilterType.LOW_PASS,
                        0.0f,
                        value,
                        sampling_rate_,
                        0.7071f,
                        false
                );
            }
        }
    }

    public void setSampleRate(int sampling_rate) {
        if (sampling_rate_ != sampling_rate) {
            sampling_rate_ = sampling_rate;
            reset();
        }
    }
}

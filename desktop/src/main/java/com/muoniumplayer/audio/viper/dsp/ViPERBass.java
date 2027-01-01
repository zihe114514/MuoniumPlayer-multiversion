// 基于 ViPERDSP/viper/effects/ViPERBass（逆向重建的 ViPER4Android DSP；本仓库按用户「个人使用、非商用」前提移植）
package com.muoniumplayer.audio.viper.dsp;

public final class ViPERBass {
    public enum ProcessMode {
        NATURAL_BASS,
        PURE_BASS_PLUS,
        SUBWOOFER,
    }

    private static final int VIPER_DEFAULT_SAMPLING_RATE = 44100;

    private boolean enable_;

    private ProcessMode process_mode_;

    private int sampling_rate_;
    private int frequency_;

    private float sampling_rate_period_;
    private float anti_pop_;
    private float bass_factor_;
    private float bass_factor_smoothed_;
    private float smoothing_coeff_;

    private final boolean mono;
    private boolean antiPopEnabled;
    private final Biquad[] biquad_ = new Biquad[2];
    private final Subwoofer subwoofer_;
    private final float[] sub_buf_ = new float[2];

    public ViPERBass() {
        this(false);
    }

    ViPERBass(boolean mono) {
        this.mono = mono;
        process_mode_ = ProcessMode.NATURAL_BASS;
        sampling_rate_ = VIPER_DEFAULT_SAMPLING_RATE;
        frequency_ = 60;
        biquad_[0] = new Biquad();
        biquad_[1] = new Biquad();
        subwoofer_ = new Subwoofer();
        reset();
    }

    public void process(float[] samples, int frames) {
        if (!enable_) return;
        if (frames == 0) return;

        final float KNEE = 0.5f;

        switch (process_mode_) {
            case PURE_BASS_PLUS:
            case NATURAL_BASS: {
                for (int i = 0; i < frames * 2; i += 2) {
                    bass_factor_smoothed_ +=
                            (bass_factor_ - bass_factor_smoothed_) * smoothing_coeff_;
                    float bass_l, bass_r;
                    if (mono) {
                        float center = (samples[i] + samples[i + 1]) * .5f;
                        bass_l = bass_r = biquad_[0].processSample(center) * bass_factor_smoothed_;
                    } else {
                        bass_l = biquad_[0].processSample(samples[i]) * bass_factor_smoothed_;
                        bass_r = biquad_[1].processSample(samples[i + 1]) * bass_factor_smoothed_;
                    }
                    if (anti_pop_ < 1.0f) {
                        bass_l *= anti_pop_;
                        bass_r *= anti_pop_;
                        float x = anti_pop_ + sampling_rate_period_;
                        if (x > 1.0f) x = 1.0f;
                        anti_pop_ = x;
                    }
                    float mixed_l = samples[i] + bass_l;
                    float mixed_r = samples[i + 1] + bass_r;
                    // sat_mix
                    {
                        final float a_l = Math.abs(mixed_l);
                        final float a_r = Math.abs(mixed_r);
                        final float drive = a_l > a_r ? a_l : a_r;
                        if (drive > KNEE) {
                            final float over = drive - KNEE;
                            final float shaped = KNEE + over / (float) Math.sqrt(1.0f + over * over);
                            final float scale = shaped / drive;
                            mixed_l *= scale;
                            mixed_r *= scale;
                        }
                    }
                    samples[i] = mixed_l;
                    samples[i + 1] = mixed_r;
                }
                break;
            }
            case SUBWOOFER: {
                if (anti_pop_ < 1.0f) {
                    for (int i = 0; i < frames * 2; i += 2) {
                        final float dry_l = samples[i];
                        final float dry_r = samples[i + 1];
                        sub_buf_[0] = dry_l;
                        sub_buf_[1] = dry_r;
                        subwoofer_.process(sub_buf_, 1);
                        samples[i] = dry_l + anti_pop_ * (sub_buf_[0] - dry_l);
                        samples[i + 1] = dry_r + anti_pop_ * (sub_buf_[1] - dry_r);
                        float x = anti_pop_ + sampling_rate_period_;
                        if (x > 1.0f) x = 1.0f;
                        anti_pop_ = x;
                    }
                } else {
                    subwoofer_.process(samples, frames);
                }
                break;
            }
        }
    }

    private void configureFilters() {
        for (Biquad filter : biquad_) {
            if (process_mode_ == ProcessMode.PURE_BASS_PLUS) {
                // 一阶低通加回干声形成低架，避免用分频核替换整段原声和引入分块延迟。
                double g = Math.tan(Math.PI * frequency_ / sampling_rate_);
                filter.setCoeffs(1 + g, g - 1, 0, g, g, 0);
            } else {
                filter.setLowPassParameter(frequency_, sampling_rate_, 0.53f);
            }
        }
    }

    public void reset() {
        for (Biquad filter : biquad_) filter.reset();
        configureFilters();
        subwoofer_.setBassGain(sampling_rate_, bass_factor_ * 2.5f);
        sampling_rate_period_ = 1.0f / (float) sampling_rate_;
        anti_pop_ = antiPopEnabled ? 0f : 1f;
        smoothing_coeff_ =
                1.0f - (float) Math.exp(-1.0f / (0.030f * (float) sampling_rate_));
        bass_factor_smoothed_ = bass_factor_;
    }

    public void setEnable(boolean enable) {
        if (enable_ != enable) {
            if (enable) reset();
            enable_ = enable;
        }
    }

    public void setProcessMode(ProcessMode mode) {
        if (process_mode_ != mode) {
            process_mode_ = mode;
            reset();
        }
    }

    public void setBassFactor(float value) {
        if (bass_factor_ != value) {
            bass_factor_ = value;
            subwoofer_.setBassGain(sampling_rate_, bass_factor_ * 2.5f);
        }
    }

    public void setFrequency(int value) {
        if (frequency_ != value) {
            frequency_ = value;
            configureFilters();
        }
    }

    public void setAntiPop(boolean enable) {
        if (antiPopEnabled != enable) {
            antiPopEnabled = enable;
            anti_pop_ = enable ? 0f : 1f;
        }
    }

    public void setSampleRate(int sampling_rate) {
        if (sampling_rate_ != sampling_rate) {
            sampling_rate_ = sampling_rate;
            reset();
        }
    }
}

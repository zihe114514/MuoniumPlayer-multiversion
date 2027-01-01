// 基于 ViPERDSP/viper/effects/FETCompressor（逆向重建的 ViPER4Android DSP；本仓库按用户「个人使用、非商用」前提移植）
package com.muoniumplayer.audio.viper.dsp;

// 单段与多段使用同一预设域。阈值、增益和拐点为自然对数幅度，时间为秒。
public final class FETCompressor {
    private static final int DEFAULT_SAMPLING_RATE = 44100;
    private static final float K_NATURAL_LOG_TO_DB = 8.685889638F;

    private boolean enable_;
    private boolean autoKnee_;
    private boolean autoGain_;
    private boolean autoAttack_;
    private boolean autoRelease_;
    private boolean noClip_;

    private int samplingRate_;

    private float attackRaw_;
    private float releaseRaw_;
    private float crestRaw_;
    private float adaptRaw_;

    private float smoothingCoeff_;
    private float releaseSmoothGr_;
    private float attackSmoothGr_;
    private float adaptiveGainState_;
    private float smoothedThreshold_;
    private float threshold_;
    private float knee_;
    private float smoothedGain_;
    private float gain_;
    private float ratio_;
    private float runningPeak_;
    private float runningRms_;
    private float attack2_;
    private float release2_;
    private float kneeMulti_;
    private float maxAttack_;
    private float maxRelease_;
    private float crest2_;
    private float adapt2_;

    public FETCompressor() {
        enable_ = true;
        autoKnee_ = true;
        autoGain_ = true;
        autoAttack_ = true;
        autoRelease_ = true;
        noClip_ = true;
        samplingRate_ = DEFAULT_SAMPLING_RATE;
        attackRaw_ = .020f;
        releaseRaw_ = .050f;
        crestRaw_ = .100f;
        adaptRaw_ = 2f;

        setThreshold(0.0f);
        setRatio(0.0f);
        setKnee(0.0f);
        setGain(0.0f);
        setAttack(attackRaw_);
        setRelease(releaseRaw_);
        setKneeMulti(0.5f);
        setMaxAttack(.08f);
        setMaxRelease(.1f);
        setCrest(crestRaw_);
        setAdapt(adaptRaw_);
        reset();
    }

    public void process(float[] samples, int frames) {
        if (!enable_ || frames == 0) return;

        for (int i = 0; i < frames * 2; i += 2) {
            final double inL = Math.abs(samples[i]);
            final double inR = Math.abs(samples[i + 1]);
            final double in = Math.max(inL, inR);

            final double out = processSidechain(in);
            samples[i] *= (float) out;
            samples[i + 1] *= (float) out;

            smoothedThreshold_ = smoothedThreshold_ + (threshold_ - smoothedThreshold_) * smoothingCoeff_;
            smoothedGain_ = smoothedGain_ + smoothingCoeff_ * (gain_ - smoothedGain_);
        }
    }

    public void reset() {
        smoothingCoeff_ = coefficient(samplingRate_, 0.05f);
        smoothedThreshold_ = threshold_;
        smoothedGain_ = gain_;
        runningPeak_ = 0.000001f;
        runningRms_ = 0.000001f;
        releaseSmoothGr_ = 0.0f;
        attackSmoothGr_ = 0.0f;
        adaptiveGainState_ = 0.0f;
    }

    public void setEnable(boolean enable) {
        enable_ = enable;
    }

    public void setThreshold(float value) {
        threshold_ = Math.min(0f, value);
    }

    public void setRatio(float value) {
        // 旧配置的控制值为 0 到 -2。0 不压缩，-1 对应 2:1，-2 对应 3:1。
        float amount = Math.max(0f, Math.min(2f, -value));
        ratio_ = amount / (1f + amount);
    }

    public void setKnee(float value) {
        knee_ = Math.max(0f, value);
    }

    public void setKneeAuto(boolean enable) {
        autoKnee_ = enable;
    }

    public void setGain(float value) {
        gain_ = value;
    }

    public void setGainAuto(boolean enable) {
        autoGain_ = enable;
    }

    public void setAttack(float value) {
        attackRaw_ = value;
        attack2_ = coefficient(samplingRate_, value);
    }

    public void setAttackAuto(boolean enable) {
        autoAttack_ = enable;
    }

    public void setRelease(float value) {
        releaseRaw_ = value;
        release2_ = coefficient(samplingRate_, value);
    }

    public void setReleaseAuto(boolean enable) {
        autoRelease_ = enable;
    }

    public void setKneeMulti(float value) {
        kneeMulti_ = value;
    }

    public void setMaxAttack(float value) {
        maxAttack_ = value;
    }

    public void setMaxRelease(float value) {
        maxRelease_ = value;
    }

    public void setCrest(float value) {
        crestRaw_ = value;
        crest2_ = coefficient(samplingRate_, value);
    }

    public void setAdapt(float value) {
        adaptRaw_ = value;
        adapt2_ = coefficient(samplingRate_, value);
    }

    public void setNoClip(boolean enable) {
        noClip_ = enable;
    }

    public void setSampleRate(int samplingRate) {
        samplingRate_ = samplingRate;
        setAttack(attackRaw_);
        setRelease(releaseRaw_);
        setCrest(crestRaw_);
        setAdapt(adaptRaw_);
        reset();
    }

    public float getGainReductionDb() {
        return enable_ ? (float) Math.max(0.0, attackSmoothGr_ * K_NATURAL_LOG_TO_DB) : 0.0F;
    }

    private double processSidechain(final double in) {
        float in2 = (float) (in * in);
        if (in2 < 0.000001f) {
            in2 = 0.000001f;
        }

        float attackCoeff = attack2_;
        float releaseCoeff = release2_;

        final float runningPeak = runningPeak_ + crest2_ * (in2 - runningPeak_);
        final float runningRms = runningRms_ + crest2_ * (in2 - runningRms_);

        if (in2 < runningPeak) {
            in2 = runningPeak;
        }

        runningRms_ = runningRms;
        runningPeak_ = in2;

        final float crestRatio = in2 / runningRms;

        // 瞬态越强，起音越快。自动模式仍以配置的最大时间为上限。
        if (autoAttack_) attackCoeff = coefficient(samplingRate_, maxAttack_ / Math.max(1f, crestRatio));
        if (autoRelease_) releaseCoeff = coefficient(samplingRate_, maxRelease_ / Math.max(1f, (float) Math.sqrt(crestRatio)));

        final float logInput = (float) Math.log(in >= 0.000001f ? (float) in : 0.000001f);

        final float diff = logInput - smoothedThreshold_;
        // 自动拐点只改变膝宽，不能覆盖压缩量。
        final float kneeWidth = autoKnee_
                ? Math.max(0f, -smoothedThreshold_ * .5f - adaptiveGainState_) * kneeMulti_ : knee_;
        final float halfKnee = kneeWidth * .5f;
        float gainReduction;
        if (diff >= halfKnee) {
            gainReduction = diff;
        } else if (diff <= -(kneeWidth * 0.5f)) {
            gainReduction = 0.0f;
        } else {
            final float doubled = kneeWidth * 2.0f;
            final float shifted = diff + halfKnee;
            gainReduction = shifted * shifted / doubled;
        }

        gainReduction *= ratio_;

        final float relSmoothed = releaseSmoothGr_ + (gainReduction - releaseSmoothGr_) * releaseCoeff;
        if (gainReduction <= relSmoothed) {
            gainReduction = relSmoothed;
        }

        final float atkDiff = gainReduction - attackSmoothGr_;
        releaseSmoothGr_ = gainReduction;
        final float smoothedGr = attackSmoothGr_ + atkDiff * attackCoeff;

        attackSmoothGr_ = smoothedGr;

        // 由实际衰减缓慢补偿，避免刚启动就按阈值给安静段加十几 dB。
        adaptiveGainState_ += (smoothedGr - adaptiveGainState_) * adapt2_;
        float makeup = autoGain_ ? Math.min(6f / K_NATURAL_LOG_TO_DB, adaptiveGainState_) : smoothedGain_;
        if (autoGain_ && noClip_ && logInput + makeup - smoothedGr > 0f) {
            makeup = smoothedGr - logInput;
            adaptiveGainState_ = Math.max(0f, makeup);
        }
        return Math.exp(makeup - smoothedGr);
    }

    private static float coefficient(int rate, float seconds) {
        return seconds > 0 ? (float) -Math.expm1(-1.0 / (rate * seconds)) : 1f;
    }
}

package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.Arrays;

/** 真反射抽头的双耳渲染。整组交接时固定两耳读点，转头也只淡化两组的输出。 */
final class EarlyReflections {

    private static final int CAPACITY = 192;
    private static final double ITD_SEC = 0.00065;
    // 短于移动采样周期，给单组渲染留出时间。
    private static final double FADE_SEC = 0.12;
    private static final double HF_SHELF_HZ = 8000.0;
    private final StereoDelayLine ring = new StereoDelayLine();
    private TapSet active = new TapSet();
    private TapSet incoming = new TapSet();
    private RoomPlan accepted;
    private int rate;
    private int fadeFrame;
    private int fadeFrames;

    void rebuild(int sampleRate) {
        rate = sampleRate;
        fadeFrames = Math.max(1, (int) Math.round(rate * FADE_SEC));
        ring.rebuild((int) (sampleRate * (0.24 + DirectPath.MAX_EAR_DELAY_SEC)) + 8);
        flush();
    }

    boolean hasOutput() {
        return active.count > 0 || incoming.count > 0;
    }

    void update(RoomPlan plan) {
        // 调用方每块传入最新计划。交接中不改端点，完成后从下一块接最新值。
        if (fadeFrame < fadeFrames || accepted == plan) return;
        if (accepted != null && samePaths(accepted, plan)) {
            accepted = plan;
            return;
        }
        if (active.count == 0) {
            if (accepted != null) ring.flush();
            active.build(plan, rate);
        } else {
            incoming.build(plan, rate);
            fadeFrame = 0;
        }
        accepted = plan;
    }

    private static boolean samePaths(RoomPlan a, RoomPlan b) {
        return a.directDistanceMeters == b.directDistanceMeters
                && Arrays.equals(a.tapDelaySec, b.tapDelaySec)
                && Arrays.equals(a.tapGainL, b.tapGainL)
                && Arrays.equals(a.tapGainR, b.tapGainR)
                && Arrays.equals(a.lateral, b.lateral)
                && Arrays.equals(a.tapHighRatio, b.tapHighRatio);
    }

    void process(float left, float right, float[] out) {
        ring.write(left, right);
        active.process(ring, out);
        if (fadeFrame >= fadeFrames) {
            return;
        }
        final float aL = out[0];
        final float aR = out[1];
        incoming.process(ring, out);
        final float t = (float) ++fadeFrame / fadeFrames;
        final float fade = t * t * (3f - 2f * t);
        out[0] = aL * (1f - fade) + out[0] * fade;
        out[1] = aR * (1f - fade) + out[1] * fade;
        if (fadeFrame == fadeFrames) {
            final TapSet old = active;
            active = incoming;
            incoming = old;
            incoming.count = 0;
        }
    }

    void flush() {
        ring.flush();
        active.count = incoming.count = 0;
        accepted = null;
        fadeFrame = fadeFrames;
    }

    private static final class TapSet {
        private final int[] delayL = new int[CAPACITY];
        private final int[] delayR = new int[CAPACITY];
        private final float[] fractionL = new float[CAPACITY];
        private final float[] fractionR = new float[CAPACITY];
        private final float[] gainL = new float[CAPACITY];
        private final float[] gainR = new float[CAPACITY];
        private final float[] highRatio = new float[CAPACITY];
        private final float[] airAlpha = new float[CAPACITY];
        private final float[] materialAlpha = new float[CAPACITY];
        private final float[] airLowL = new float[CAPACITY];
        private final float[] airLowR = new float[CAPACITY];
        private final float[] materialLowL = new float[CAPACITY];
        private final float[] materialLowR = new float[CAPACITY];
        private final float[] shadowLow = new float[RoomPlan.DIRECTIONAL_TAPS];
        private float[] lateral;
        private float shadowAlpha;
        private int count;

        void build(RoomPlan plan, int rate) {
            count = plan.tapCount;
            lateral = plan.lateral;
            shadowAlpha = (float) (1 - Math.exp(-2 * Math.PI * 1600 / rate));
            Arrays.fill(shadowLow, 0f);
            for (int i = 0; i < count; i++) {
                airLowL[i] = airLowR[i] = materialLowL[i] = materialLowR[i] = 0f;
                final int delay = sampleDelay(plan, i, rate);
                final double itd = rate * (i < lateral.length ? DirectPath.earDelaySeconds(lateral[i])
                        : DirectPath.panFromGains(plan.tapGainL[i], plan.tapGainR[i]) * ITD_SEC);
                final double left = delay + Math.max(0.0, itd);
                final double right = delay + Math.max(0.0, -itd);
                delayL[i] = (int) left;
                delayR[i] = (int) right;
                fractionL[i] = (float) (left - delayL[i]);
                fractionR[i] = (float) (right - delayR[i]);
                gainL[i] = plan.tapGainL[i];
                gainR[i] = plan.tapGainR[i];
                final double path = plan.tapDelaySec[i] * 343.0 + plan.directDistanceMeters;
                final double airFc = DirectPath.airAbsorptionFc(path);
                final double airRatio = airFc >= DirectPath.FC_OPEN ? 1.0
                        : Math.max(0.05, Math.min(1.0, airFc / HF_SHELF_HZ));
                final double materialRatio = plan.tapHighRatio.length > i
                        ? Math.max(0.02, Math.min(1.0, plan.tapHighRatio[i])) : 1.0;
                highRatio[i] = (float) (airRatio * materialRatio);
                airAlpha[i] = airFc >= DirectPath.FC_OPEN ? 1f
                        : (float) (1.0 - Math.exp(-2.0 * Math.PI
                                * Math.min(airFc, rate * 0.45) / rate));
                final double ratio = Math.max(0.02, highRatio[i]);
                final double shelfFc = HF_SHELF_HZ * Math.sqrt(ratio / Math.max(0.02, 1.0 - ratio));
                materialAlpha[i] = (float) (1.0 - Math.exp(-2.0 * Math.PI
                        * Math.min(shelfFc, rate * 0.45) / rate));
            }
        }

        void process(StereoDelayLine ring, float[] out) {
            float l = 0f;
            float r = 0f;
            for (int i = 0; i < count; i++) {
                float sampleL = ring.left(delayL[i], fractionL[i]);
                float sampleR = ring.right(delayR[i], fractionR[i]);
                if (i < lateral.length) {
                    float pan = lateral[i];
                    float far = pan > 0 ? sampleL : sampleR;
                    shadowLow[i] += shadowAlpha * (far - shadowLow[i]);
                    float loss = .44f * Math.abs(pan) * (far - shadowLow[i]);
                    if (pan > 0) sampleL -= loss;
                    else sampleR -= loss;
                }
                if (airAlpha[i] == 1f && highRatio[i] == 1f) {
                    l += sampleL * gainL[i];
                    r += sampleR * gainR[i];
                    continue;
                }
                airLowL[i] += (sampleL - airLowL[i]) * airAlpha[i];
                airLowR[i] += (sampleR - airLowR[i]) * airAlpha[i];
                materialLowL[i] += (airLowL[i] - materialLowL[i]) * materialAlpha[i];
                materialLowR[i] += (airLowR[i] - materialLowR[i]) * materialAlpha[i];
                final float shelfL = airLowL[i] - (1f - highRatio[i])
                        * (airLowL[i] - materialLowL[i]);
                final float shelfR = airLowR[i] - (1f - highRatio[i])
                        * (airLowR[i] - materialLowR[i]);
                l += shelfL * gainL[i];
                r += shelfR * gainR[i];
            }
            out[0] = l;
            out[1] = r;
        }

        private static int sampleDelay(RoomPlan plan, int i, int rate) {
            return Math.max(1, Math.min((int) (rate * 0.24),
                    Math.round(plan.tapDelaySec[i] * rate)));
        }
    }
}

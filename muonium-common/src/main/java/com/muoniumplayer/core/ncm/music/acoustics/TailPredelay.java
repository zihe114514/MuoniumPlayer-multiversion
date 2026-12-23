package com.muoniumplayer.core.ncm.music.acoustics;

/** 本室和邻室共用输入历史。每个到达时间只在两个固定读点之间交接。 */
final class TailPredelay {
    private static final double FADE_SEC = .080;
    private static final double JITTER_SEC = .00025;
    private final StereoDelayLine line = new StereoDelayLine();
    private final ReadHead local = new ReadHead();
    private final ReadHead adjacent = new ReadHead();
    private int rate, fadeFrames;
    private float mix, target, step, lowStep, lowL, lowR;
    float left, right;

    void rebuild(int sampleRate) {
        rate = sampleRate;
        fadeFrames = Math.max(1, (int) Math.round(rate * FADE_SEC));
        step = (float) (1 - Math.exp(-1 / (.080 * rate)));
        lowStep = (float) (1 - Math.exp(-2 * Math.PI * 3400 / rate));
        line.rebuild((int) (rate * (.060 + 48.0 / 343)) + 8);
        flush();
    }

    void update(RoomPlan plan) {
        if (plan.wet <= 0) return;
        local.update(plan.predelaySec);
        RoomOpenings.Flow flow = plan.openings;
        // extraMeters 是按总射线数归一的能量加权深度，除以回传权重还原平均越界距离。
        target = flow.coupled() > .0001f ? Math.min(.24f, .6f * (float) Math.sqrt(flow.coupled())) : 0;
        if (target > 0) {
            double depth = Math.min(24, flow.extraMeters() / flow.coupled());
            adjacent.update(plan.predelaySec + 2 * depth / 343);
        }
    }

    void process(float inL, float inR) {
        line.write(inL, inR);
        local.read();
        left = local.l;
        right = local.r;
        if (target == 0 && mix == 0) return;
        mix += step * (target - mix);
        adjacent.read();
        lowL += lowStep * (adjacent.l - lowL);
        lowR += lowStep * (adjacent.r - lowR);
        // 从本室发送量中分出一部分，避免与已计入直方图的能量重复相加。
        left += mix * (lowL - left);
        right += mix * (lowR - right);
        if (target == 0 && mix < .0001f) {
            mix = lowL = lowR = 0;
            adjacent.reset();
        }
    }

    void flush() {
        line.flush();
        local.reset();
        adjacent.reset();
        left = right = mix = target = lowL = lowR = 0;
    }

    private final class ReadHead {
        private int elapsed;
        private double previous, current;
        private float l, r;

        void update(double seconds) {
            if (elapsed < fadeFrames) return;
            double next = seconds * rate;
            if (current < 0) {
                current = next;
            } else if (Math.abs(next - current) >= JITTER_SEC * rate) {
                previous = current;
                current = next;
                elapsed = 0;
            }
        }

        void read() {
            l = line.left(current);
            r = line.right(current);
            if (elapsed < fadeFrames) {
                float t = (float) ++elapsed / fadeFrames;
                float fade = t * t * (3f - 2f * t);
                float oldL = line.left(previous);
                float oldR = line.right(previous);
                l = oldL + (l - oldL) * fade;
                r = oldR + (r - oldR) * fade;
            }
        }

        void reset() {
            elapsed = fadeFrames;
            current = -1;
        }
    }
}

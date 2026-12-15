package com.muoniumplayer.core.ncm.music.acoustics;

/** 扩散尾的立体声预延迟。只改变两条固定路径的权重，避免移动读头改变音高。 */
final class TailPredelay {
    private static final double FADE_SEC = 0.080;
    private static final double JITTER_SEC = 0.00025;
    private final StereoDelayLine line = new StereoDelayLine();
    private int rate;
    private int fadeFrames;
    private int elapsed;
    private double previous;
    private double current;
    float left;
    float right;

    void rebuild(int sampleRate) {
        rate = sampleRate;
        fadeFrames = Math.max(1, (int) Math.round(rate * FADE_SEC));
        line.rebuild((int) (rate * 0.060) + 8);
        flush();
    }

    // 每块重读最新目标。淡化途中锁住两个端点，静息时让旧尾音按原时序退出。
    void update(RoomPlan plan) {
        if (plan.wet <= 0 || elapsed < fadeFrames) return;
        final double next = (double) plan.predelaySec * rate;
        if (current < 0) {
            current = next;
        } else if (Math.abs(next - current) >= JITTER_SEC * rate) {
            previous = current;
            current = next;
            elapsed = 0;
        }
    }

    void process(float inL, float inR) {
        line.write(inL, inR);
        left = line.left(current);
        right = line.right(current);
        if (elapsed < fadeFrames) {
            final float t = (float) ++elapsed / fadeFrames;
            final float blend = t * t * (3f - 2f * t);
            final float oldL = line.left(previous);
            final float oldR = line.right(previous);
            left = oldL + (left - oldL) * blend;
            right = oldR + (right - oldR) * blend;
        }
    }

    void flush() {
        line.flush();
        elapsed = fadeFrames;
        current = -1;
        left = right = 0;
    }
}

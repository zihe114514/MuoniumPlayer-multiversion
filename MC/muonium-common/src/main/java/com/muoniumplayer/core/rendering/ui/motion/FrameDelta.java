package com.muoniumplayer.core.rendering.ui.motion;

/** 单个时钟的相邻采样差。外部提供单调纳秒，首帧和长帧的处理由调用方决定。 */
public final class FrameDelta {
    private boolean sampled;
    private long lastNanos;

    public double sample(long nowNanos, double firstMillis) {
        double millis = sampled ? Math.max(0, (nowNanos - lastNanos) / 1_000_000.0) : firstMillis;
        lastNanos = nowNanos;
        sampled = true;
        return millis;
    }

    /** 丢弃乱序采样，下一帧继续从已接受的时间起算。 */
    public double sampleForward(long nowNanos) {
        if (sampled && nowNanos - lastNanos < 0) return 0;
        return sample(nowNanos, 0);
    }

    public long lastNanos() {
        return lastNanos;
    }

    public void reset() {
        sampled = false;
    }
}

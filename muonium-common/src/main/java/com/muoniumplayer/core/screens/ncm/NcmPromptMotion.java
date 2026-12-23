package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.ExponentialFollow;

/** 小幅状态补间使用真时间；稳定后不再分配或启动新的动画。 */
public final class NcmPromptMotion {
    private final ExponentialFollow motion;

    public NcmPromptMotion(double initial) {
        motion = new ExponentialFollow(initial, .001);
    }

    public double update(double target, double halfLifeMillis, long nowNanos) {
        return motion.update(target, halfLifeMillis, nowNanos);
    }

    public double value() {
        return motion.value();
    }

    public static double reveal(long started, long now, double durationMillis) {
        double t = Math.max(0, Math.min(1, (now - started) / Math.max(1, durationMillis * 1_000_000.0)));
        return t * t * (3 - 2 * t);
    }
}

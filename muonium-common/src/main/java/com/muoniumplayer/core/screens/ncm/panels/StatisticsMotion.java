package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.CubicBezier;

/** Start on the first painted snapshot, never on a five-second data refresh. */
final class StatisticsMotion {
    private boolean started;
    private long startNanos;
    private double elapsedMs;

    void sample(long nowNanos, boolean ready) {
        if (!started && ready) {
            started = true;
            startNanos = nowNanos;
        }
        if (started) elapsedMs = (nowNanos - startNanos) / 1_000_000.0;
    }

    double enter(int delayMs, int durationMs) {
        return CubicBezier.STANDARD.at((elapsedMs - delayMs) / durationMs);
    }
}

package com.muoniumplayer.core.screens.ncm;

/** Playback-relative focus, independent of scroll position, wrapping and viewport size. */
public final class LyricPlaybackFocus {
    private LyricPlaybackFocus() {}

    public static double blur(int upcomingOrder, double untilStartMs, double inspection) {
        if (upcomingOrder <= 0 || !Double.isFinite(untilStartMs) || untilStartMs <= 0) return 0.0;
        double depth = .30 + .70 * smooth((upcomingOrder - 1) / 4.0);
        return depth * smooth(untilStartMs / 1800.0) * (1 - Math.max(0.0, Math.min(1.0, inspection)));
    }

    private static double smooth(double value) {
        double t = Math.max(0.0, Math.min(1.0, value));
        return t * t * (3 - 2 * t);
    }
}

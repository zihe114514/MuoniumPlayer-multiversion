package com.muoniumplayer.ui.player;

/** The native window is already at its final size. Only fade its first composed frames. */
public final class WindowEntrance {
    private static long last;
    private static double elapsed, duration, delta;

    private WindowEntrance() {}

    static void start(float speed) {
        duration = Math.min(340, Math.max(145, 220 / Math.max(.3, speed)));
        last = 0;
        elapsed = delta = 0;
    }

    static void tick(long now) {
        delta = last == 0 ? 0 : Math.max(0, Math.min(64, (now - last) / 1_000_000.0));
        last = now;
        elapsed = Math.min(duration, elapsed + delta);
    }

    public static boolean isRunning() { return elapsed < duration; }
    public static boolean needsFrameBudget() { return isRunning(); }
    public static double lastFrameMillis() { return delta; }
    static void finish() { elapsed = duration; }

    public static float opacity() {
        return ease(duration <= 0 ? 1.0 : elapsed / duration);
    }

    static float ease(double fraction) {
        double t = 1.0 - Math.min(1.0, Math.max(0.0, fraction));
        return (float) (1.0 - t * t * t);
    }
}

package com.muoniumplayer.render.skija;

import java.util.function.LongSupplier;

/** Render-thread scheduling. The media clock stays with its playback owner. */
public final class HudFrameClock {
    private static final ThreadLocal<HudFrameClock> DRAWING = new ThreadLocal<>();
    private final Cadence base = new Cadence();
    private final Cadence island = new Cadence();
    private long now, islandDraw, position;
    private boolean forced, sampled;

    /** Absolute deadlines retain rounding error. A stall never schedules catch-up draws. */
    static final class Cadence {
        private boolean ready;
        private long previous, period, deadline;

        boolean due(long time, long interval, boolean force) {
            if (!ready || force || interval <= 0 || time < previous) {
                ready = true;
                deadline = time + interval;
            } else {
                if (interval != period) {
                    deadline = previous + interval;
                    period = interval;
                }
                if (time < deadline) return false;
                deadline = time - deadline >= interval ? time + interval : deadline + interval;
            }
            previous = time;
            period = interval;
            return true;
        }
    }

    boolean baseDue(long time, long interval, boolean force) {
        now = time;
        forced = force;
        sampled = false;
        return base.due(now, interval, forced);
    }

    boolean islandDue(boolean refresh) {
        int cap = SkijaHudCache.fpsCap();
        return island.due(now, cap > 0 ? 1_000_000_000L / cap : 0, forced || refresh);
    }

    long time() { return now; }

    double islandDelta(double fallback) {
        long nanos = now - islandDraw;
        double dt = islandDraw == 0 || nanos <= 0 || nanos > 200_000_000L ? fallback : nanos / 10_000_000.0;
        islandDraw = now;
        return dt;
    }

    void enter() {
        HudTextRuns.sweep(now);
        DRAWING.set(this);
    }
    void leave() { DRAWING.remove(); }

    public static boolean active() { return DRAWING.get() != null; }

    // The native Vulkan HUD already rotates retained surfaces. Keep text replay
    // separate from that path. Portable Windows recordings have their own device.
    static boolean reuseText() {
        return active() && (!SkijaImages.usesRasterTextures() || SkijaImages.recordingPortable());
    }

    public static long nanoTime() {
        HudFrameClock clock = DRAWING.get();
        return clock == null ? System.nanoTime() : clock.now;
    }

    /** One unmodified playback reading for this draw, including the card and word highlights. */
    public static long positionMillis(LongSupplier source) {
        HudFrameClock clock = DRAWING.get();
        if (clock == null) return source.getAsLong();
        if (!clock.sampled) {
            clock.position = source.getAsLong();
            clock.sampled = true;
        }
        return clock.position;
    }

    void reset() {
        base.ready = island.ready = false;
        islandDraw = 0;
        sampled = false;
    }
}

package com.muoniumplayer.core.ncm.music;

/** Client-thread lifecycle. Only completed samples enter the process-local timing windows. */
public final class StartupPerformance {
    private static final StartupPerformance PLAYER = new StartupPerformance();
    private long started, route;
    private boolean active, visible, ready, cold;

    public static StartupPerformance player() { return PLAYER; }

    public void open(long now, boolean first) {
        started = now;
        route = 0;
        cold = first;
        active = true;
        visible = ready = false;
    }

    public void surface(long now) {
        if (!active || visible) return;
        visible = true;
        (cold ? PlaybackPerformance.Metric.OPEN : PlaybackPerformance.Metric.REOPEN).add(now - started);
    }

    public void interactive(long now) {
        if (!active || !visible || ready) return;
        ready = true;
        PlaybackPerformance.Metric.INTERACTIVE.add(now - started);
    }

    public void navigate(long now) { if (active && ready) route = now; }

    public void settled(long now) {
        if (route != 0) PlaybackPerformance.Metric.PAGE.add(now - route);
        route = 0;
    }

    public void close() { active = false; route = 0; }
}

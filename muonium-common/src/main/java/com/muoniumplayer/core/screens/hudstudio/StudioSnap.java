package com.muoniumplayer.core.screens.hudstudio;

/** 单轴对齐。比较实际边线和中心线，记录的参考线是目标坐标，不是拖动框的左上角。 */
final class StudioSnap {
    private static final double CAPTURE = 2.25;
    private static final double RELEASE = 5.5;
    private double guide = Double.NaN;
    private boolean locked;
    private double anchor;
    private double raw, span, limit, distance, nextGuide, nextAnchor;
    private boolean retained;

    void clear() {
        guide = Double.NaN;
        locked = false;
    }

    boolean locked() { return locked; }
    double guide() { return guide; }

    void begin(double position, double size, double screen) {
        raw = position;
        span = size;
        limit = screen - size;
        distance = StudioDrag.SNAP_THRESHOLD;
        nextGuide = Double.NaN;
        retained = false;
        offer(screen * .5, .5);
        offer(0, 0);
        offer(screen, 1);
    }

    void align(double start, double length) {
        offer(start + length * .5, .5);
        offer(start, 0);
        offer(start + length, 1);
        offer(start, 1);
        offer(start + length, 0);
    }

    private void offer(double target, double factor) {
        if (retained) return;
        double delta = target - span * factor;
        if (delta < -.001 || delta > limit + .001) return;
        double gap = Math.abs(delta - raw);
        boolean keep = locked && anchor == factor && Math.abs(guide - target) < .01 && gap <= RELEASE;
        if (!keep && gap >= distance) return;
        nextGuide = target;
        nextAnchor = factor;
        distance = gap;
        retained = keep;
    }

    double resolve() {
        guide = nextGuide;
        anchor = nextAnchor;
        locked = retained || distance <= CAPTURE;
        if (Double.isNaN(guide)) return raw;
        double target = guide - span * anchor;
        return locked ? target : raw + (target - raw) * .35;
    }
}

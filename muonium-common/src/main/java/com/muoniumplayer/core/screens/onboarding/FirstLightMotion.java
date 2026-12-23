package com.muoniumplayer.core.screens.onboarding;

/** One reversible timeline. Shared elements and input always use the same layout. */
final class FirstLightMotion {
    static final int STUDIO = 3;

    // HUD rendering can be suspended for the entire lifetime of this screen.
    static final class Entrance {
        private boolean started;
        private long start;

        float opacity(long now) {
            if (!started) {
                started = true;
                start = now;
            }
            return (float) (.24 + .76 * smooth((now - start) / 240_000_000.0));
        }
    }
    private double position;
    private int target;
    private long last = -1;

    FirstLightMotion(boolean seen) {
        position = target = seen ? 1 : 0;
    }

    int target() { return target; }
    boolean settled() { return position == target; }

    void forward() {
        if (settled() && target < STUDIO) target++;
    }

    void back() {
        if (target > 0 && target < STUDIO) target = Math.max(0, (int) Math.ceil(position) - 1);
    }

    double advance(long now, double speed) {
        double dt = last < 0 ? 0 : Math.min(.065, Math.max(0, (now - last) * 1e-9));
        last = now;
        double travel = dt * Math.max(.3, Math.min(3, speed)) / .62;
        position += Math.copySign(Math.min(travel, Math.abs(target - position)), target - position);
        return dt;
    }

    double value() {
        int page = (int) position;
        return page + smooth(position - page);
    }

    static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    record Layout(double width, double height) {
        double scale() { return Math.max(.001, Math.min(width / 760, height / 540)); }
        double x(double mouse) { return (mouse - width / 2) / scale(); }
        double y(double mouse) { return (mouse - height / 2) / scale(); }
    }

    record Box(double x, double y, double w, double h) {
        boolean hit(double mx, double my) {
            return Math.abs(mx - x) <= w / 2 && Math.abs(my - y) <= h / 2;
        }
        Box to(Box b, double t) {
            return new Box(x + (b.x - x) * t, y + (b.y - y) * t,
                    w + (b.w - w) * t, h + (b.h - h) * t);
        }
    }

    static Box source(int i) {
        return new Box((i % 4 - 1.5) * 142, -62 + (i / 4) * 104, 130, 92);
    }
}

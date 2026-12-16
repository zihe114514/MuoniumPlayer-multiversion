package com.muoniumplayer.core.rendering.ui.motion;

/** 一个控件的一条定时补间。宿主传入同一帧采样的单调纳秒，曲线与时长不受页面倍率影响。 */
public final class Tween {
    private final double millis;
    private final MotionCurve curve;
    private double from, value, target;
    private long startedNanos;
    private boolean running;

    public Tween(double initial, double millis, MotionCurve curve) {
        this.millis = Math.max(1, millis);
        this.curve = curve;
        jump(initial);
    }

    public double value() {
        return value;
    }

    public void jump(double next) {
        from = value = target = next;
        running = false;
    }

    /** 改向从最后一次展示的值接续。零及负时间戳均可用作起点。 */
    public double update(double next, long nowNanos) {
        if (next != target) {
            from = value;
            target = next;
            startedNanos = nowNanos;
            running = from != target;
        }
        if (!running) return value;

        double t = (nowNanos - startedNanos) / 1_000_000.0 / millis;
        if (t >= 1) {
            jump(target);
        } else {
            value = from + (target - from) * curve.at(Math.max(0, t));
        }
        return value;
    }
}

package com.muoniumplayer.core.rendering.ui.motion;

/** 控件独占的半衰期跟随通道。每过一个半衰期，剩余距离减半。 */
public final class ExponentialFollow {
    private static final double MAX_STEP_MILLIS = 100;
    private final FrameDelta elapsed = new FrameDelta();
    private final double tolerance;
    private double value;

    public ExponentialFollow(double initial) {
        this(initial, .0001);
    }

    public ExponentialFollow(double initial, double tolerance) {
        this.value = initial;
        this.tolerance = tolerance;
    }

    public double value() {
        return value;
    }

    public void jump(double next) {
        value = next;
        elapsed.reset();
    }

    /** 首帧只登记时间。稳定时也要采样，避免改向时把静止期算入新动画。 */
    public double update(double target, double halfLifeMillis, long nowNanos) {
        double millis = Math.min(MAX_STEP_MILLIS, elapsed.sample(nowNanos, 0));
        if (millis == 0 || value == target) return value;
        double step = 1 - Math.pow(.5, millis / Math.max(1, halfLifeMillis));
        value += (target - value) * step;
        if (Math.abs(target - value) < tolerance) value = target;
        return value;
    }
}

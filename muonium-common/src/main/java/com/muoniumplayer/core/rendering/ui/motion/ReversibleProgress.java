package com.muoniumplayer.core.rendering.ui.motion;

/**
 * 在 0 与 1 之间匀速往返。改向只改变推进方向，宿主在读取时应用自己的曲线。
 * 每个实例只属于一个控件，使用宿主传入的帧时间，首帧不推进。
 */
public final class ReversibleProgress {
    private final FrameDelta clock = new FrameDelta();
    private final double enterMillis;
    private final double exitMillis;
    private final double maxFrameMillis;
    private double value;

    public ReversibleProgress(double enterMillis, double exitMillis, double maxFrameMillis) {
        if (!(enterMillis > 0 && exitMillis > 0 && maxFrameMillis > 0)) {
            throw new IllegalArgumentException("Motion durations must be positive");
        }
        this.enterMillis = enterMillis;
        this.exitMillis = exitMillis;
        this.maxFrameMillis = maxFrameMillis;
    }

    public void jump(boolean active) {
        value = active ? 1 : 0;
        clock.reset();
    }

    public double value() {
        return value;
    }

    public double update(boolean active, long frameNanos, double speed) {
        if (!(speed > 0) || !Double.isFinite(speed)) throw new IllegalArgumentException("Invalid speed");
        double elapsed = Math.min(maxFrameMillis, clock.sampleForward(frameNanos));
        double duration = Math.max(1, (active ? enterMillis : exitMillis) / speed);
        value = active ? Math.min(1, value + elapsed / duration) : Math.max(0, value - elapsed / duration);
        return value;
    }
}

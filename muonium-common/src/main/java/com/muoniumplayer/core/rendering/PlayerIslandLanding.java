package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.rendering.ui.motion.FrameDelta;

/** 播放器和搜索胶囊交回真实岛时使用。只让可见的 HUD 帧推进，读取锚点不改变进度。 */
final class PlayerIslandLanding {
    private static final long DURATION_MS = 260;
    private static final double MAX_STEP_MS = 1000.0 / 30.0;
    private final FrameDelta clock = new FrameDelta();
    private long lastNanos;
    private double elapsed = DURATION_MS;
    private double startWidth, startHeight;
    private double wave;

    void start(long now, double width, double height) {
        clock.reset();
        lastNanos = now;
        startWidth = width;
        startHeight = height;
        elapsed = wave = 0;
    }

    boolean active() {
        return elapsed < DURATION_MS;
    }

    void cancel() {
        elapsed = DURATION_MS;
        wave = 0;
    }

    void expire(long now) {
        // 旧宿主长时间不可见时丢弃整次交接，避免进世界后补播。
        if (active() && now - lastNanos >= DURATION_MS * 1_000_000L) cancel();
    }

    void advance(long now) {
        expire(now);
        if (!active() || now - lastNanos < 0) return;
        lastNanos = now;
        elapsed = Math.min(DURATION_MS, elapsed + Math.min(MAX_STEP_MS, clock.sampleForward(now)));
        // 压缩峰值约 .59，和旧脉冲接近，首尾速度均为零。
        double t = elapsed / DURATION_MS;
        double u = 1 - t;
        wave = 27 * t * t * u * u * u * u;
    }

    double wave() {
        return wave;
    }

    double width(double compact) {
        return join(startWidth, compact);
    }

    double height(double compact) {
        return join(startHeight, compact);
    }

    private double join(double initial, double compact) {
        // 前半段以实际落点作为展开起点。音乐行或通知改变时，后半段还回普通紧凑尺寸。
        double t = Math.max(0, 2 * elapsed / DURATION_MS - 1);
        return initial + (compact - initial) * (t * t * (3 - 2 * t));
    }
}

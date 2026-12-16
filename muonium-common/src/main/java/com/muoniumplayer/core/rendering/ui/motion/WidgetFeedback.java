package com.muoniumplayer.core.rendering.ui.motion;

/** 渲染线程每帧采样一次。未进入播放器帧时使用独立控件的固定步长。 */
public final class WidgetFeedback {
    private static final float DEFAULT_STEP = .28f;
    private static float step = DEFAULT_STEP;

    private WidgetFeedback() {}

    public static void beginFrame(double elapsedMillis) {
        // 悬停与按下约 140 ms 后进入 .004 的落值区间。
        step = (float) -Math.expm1(-5.53 * elapsedMillis / 140.0);
    }

    public static void endFrame() {
        step = DEFAULT_STEP;
    }

    public static float approach(float value, float target) {
        if (value == target) return target;
        float next = value + (target - value) * step;
        return Math.abs(next - target) < .004f ? target : next;
    }
}

package com.muoniumplayer.core.rendering.ui.motion;

/** 渲染线程每帧采样一次。未进入播放器帧时使用独立控件的固定步长。 */
public final class WidgetFeedback {
    private static final float DEFAULT_STEP = .28f;
    private static float step = DEFAULT_STEP;

    private WidgetFeedback() {}

    public static void beginFrame(double elapsedMillis) {
        // 悬停与按下约 140 ms 后进入 .004 的落值区间。
        // A delayed frame predating a new pointer event must not consume the whole animation.
        double visible = Math.max(0, Math.min(1000.0 / 30.0, elapsedMillis));
        step = (float) -Math.expm1(-5.53 * visible / 140.0);
    }

    public static void endFrame() {
        step = DEFAULT_STEP;
    }

    public static float approach(float value, float target) {
        if (value == target) return target;
        float next = value + (target - value) * step;
        return Math.abs(next - target) < .004f ? target : next;
    }

    /** 点击只收到按下事件时，先升到可见峰值再自动回落。每个可复用控件独占一份状态。 */
    public static final class Pulse {
        private float hover;
        private float press;
        private boolean rising;

        public void click() {
            rising = true;
        }

        public void update(boolean hovered) {
            update(hovered, false);
        }

        public void update(boolean hovered, boolean held) {
            hover = approach(hover, hovered ? 1 : 0);
            press = approach(press, held || rising ? 1 : 0);
            if (press >= .7f) rising = false;
        }

        public float hover() {
            return hover;
        }

        public float press() {
            return press;
        }

        public void reset() {
            hover = press = 0;
            rising = false;
        }
    }
}

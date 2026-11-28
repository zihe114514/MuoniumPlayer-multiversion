package com.muoniumplayer.core.screens.hudstudio;

/**
 * 工作室界面层的补间：按墙上的毫秒走，帧率无关。曲线与时长逐项取自 SPlayer 的 {@code uno.config.ts}，
 * 与设置弹层的 {@code SPlayerSettingsMotion} 同值。
 *
 * <h2>为什么不直接用那一套</h2>
 * 那一组连同它依赖的 {@code TransitionCurveCache.CachedBezier} 构造器都是 {@code ncm} 包私有的。
 * 工作室在另一个包，不为这几条曲线放宽它们的可见性，所以这里自带一份按 x 反解的 cubic-bezier。
 *
 * <h2>为什么不用 {@code SPlayerStyle.approach}</h2>
 * 那是帧差指数逼近，手感随帧率变 —— 144Hz 上瞬间到位、30fps 上拖泥带水。
 */
final class StudioTween {

    // ──────────────── 曲线（cubic-bezier 的四个控制量） ────────────────

    /** {@code cubic-bezier(0.16, 1, 0.3, 1)}：下拉弹出、箭头旋转（前 20% 时间走完大半行程）。 */
    static final Curve EXPO = new Curve(.16, 1, .3, 1);
    /** {@code cubic-bezier(0.25, 0.46, 0.45, 0.94)}：条目滑入。 */
    static final Curve SLIDE_ITEM = new Curve(.25, .46, .45, .94);
    /** {@code cubic-bezier(0.4, 0, 0.2, 1)}：开关滑块。 */
    static final Curve SWITCH = new Curve(.4, 0, .2, 1);
    /** {@code cubic-bezier(0.42, 0, 1, 1)}：退场 / 收起，关闭要比打开果断。 */
    static final Curve EASE_IN = new Curve(.42, 0, 1, 1);
    /** {@code cubic-bezier(0, 0, 0.58, 1)}：淡入、悬停过渡、聚焦光环。 */
    static final Curve EASE_OUT = new Curve(0, 0, .58, 1);

    // ──────────────── 时长（毫秒） ────────────────

    static final double DIALOG_IN_MS = 200, DIALOG_OUT_MS = 150;
    static final double FADE_IN_MS = 150;
    static final double ITEM_IN_MS = 250, ITEM_STAGGER_MS = 30;
    static final int ITEM_STAGGER_LIMIT = 15;
    /** 下拉 / 取色器弹出与收起；箭头旋转；按钮与控件的悬停；开关轨道与滑块。 */
    static final double SELECT_IN_MS = 150, SELECT_OUT_MS = 100, CHEVRON_MS = 200;
    static final double HOVER_MS = 250, CARD_MS = 300, SWITCH_MS = 300;
    /** 输入框的边框 / 底色 / 光环过渡。 */
    static final double FIELD_MS = 250;

    private StudioTween() {
    }

    /** 一条 cubic-bezier 曲线。求值按 x 反解参数：牛顿迭代几步，不收敛时退二分。 */
    static final class Curve {
        private final double x1, y1, x2, y2;

        Curve(double x1, double y1, double x2, double y2) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }

        /** {@code time} 夹在 0..1 之后对应的进度。 */
        double at(double time) {
            double x = time <= 0 ? 0 : time >= 1 ? 1 : time;
            if (x <= 0 || x >= 1) return x;
            double t = x;
            for (int i = 0; i < 8; i++) {
                double error = axis(x1, x2, t) - x;
                if (Math.abs(error) < 1e-6) return axis(y1, y2, t);
                double slope = 3 * (1 - t) * (1 - t) * x1 + 6 * (1 - t) * t * (x2 - x1) + 3 * t * t * (1 - x2);
                if (Math.abs(slope) < 1e-6) break;
                t -= error / slope;
            }
            double lo = 0, hi = 1;
            t = x;
            for (int i = 0; i < 24; i++) {
                double value = axis(x1, x2, t);
                if (value < x) lo = t;
                else hi = t;
                t = (lo + hi) * .5;
            }
            return axis(y1, y2, t);
        }

        /** 三次贝塞尔两个控制量下的一维取值（端点 0 与 1）。 */
        private static double axis(double a, double b, double t) {
            double u = 1 - t;
            return 3 * u * u * t * a + 3 * u * t * t * b + t * t * t;
        }
    }

    /** 单条通道的补间：目标变了就从当前值出发重新计时，而不是跳变。 */
    static final class Tween {
        private final double millis;
        private final Curve curve;
        private double from, value, target;
        /** 本段补间的起点时刻（纳秒）；{@code < 0} 表示已停在目标上。 */
        private long started = -1;

        Tween(double initial, double millis, Curve curve) {
            this.from = this.value = this.target = initial;
            this.millis = Math.max(1, millis);
            this.curve = curve;
        }

        double value() {
            return value;
        }

        double target() {
            return target;
        }

        double update(double next, long nowNanos) {
            if (next != target) {
                from = value;
                target = next;
                started = nowNanos;
            }
            if (started < 0 || value == target) return value;
            double t = (nowNanos - started) / 1_000_000.0 / millis;
            value = t >= 1 ? target : from + (target - from) * curve.at(t);
            if (t >= 1) started = -1;
            return value;
        }

        /** 不播动画，直接落到目标（界面层进出场、换页时用）。 */
        void jump(double next) {
            from = value = target = next;
            started = -1;
        }
    }

    /** 一次性入场的进度（0..1）：每项晚 30ms 起步，超过 {@link #ITEM_STAGGER_LIMIT} 的并到最后一档。 */
    static double enter(long startedNanos, long nowNanos, int index, double durationMs, Curve curve) {
        double delay = Math.min(index, ITEM_STAGGER_LIMIT) * ITEM_STAGGER_MS;
        double t = ((nowNanos - startedNanos) / 1_000_000.0 - delay) / Math.max(1, durationMs);
        return curve.at(Math.max(0, Math.min(1, t)));
    }

    // ──────────────── 时钟 ────────────────

    private static java.util.function.LongSupplier clock = System::nanoTime;

    /** 测试用：换掉时钟源，才能逐毫秒采样动画曲线。生产代码不要调用。 */
    static void clock(java.util.function.LongSupplier source) {
        clock = source == null ? System::nanoTime : source;
    }

    static long now() {
        return clock.getAsLong();
    }
}

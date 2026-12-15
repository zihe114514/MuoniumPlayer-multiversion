package com.muoniumplayer.core.screens.ncm;

/**
 * SPlayer 设置弹层用的动效工具：真毫秒时钟 + SPlayer 自己那几条曲线，帧率无关。
 *
 * <p>曲线、时长都取自 SPlayer 的 {@code uno.config.ts}：</p>
 * <ul>
 *   <li>{@link #EXPO} = {@code cubic-bezier(0.16, 1, 0.3, 1)}：对话框进出、下拉弹出；</li>
 *   <li>{@link #SLIDE_ITEM} = {@code cubic-bezier(0.25, 0.46, 0.45, 0.94)}：条目卡滑入；</li>
 *   <li>{@link #SWITCH} = {@code cubic-bezier(0.4, 0, 0.2, 1)}：开关滑块。</li>
 * </ul>
 *
 * <p>不用 {@code SPlayerStyle.approach}：那是帧差指数逼近，手感随帧率变——144Hz 上瞬间到位、
 * 30fps 上拖泥带水。这里的 {@link Tween} 按墙上的毫秒走，任何帧率下都是同一段时长。</p>
 */
final class SPlayerSettingsMotion {

    /** {@code cubic-bezier(0.16, 1, 0.3, 1)}：前 20% 时间走完大半行程，尾巴长而轻。 */
    static final TransitionCurveCache.CachedBezier EXPO = new TransitionCurveCache.CachedBezier(.16, 1, .3, 1);
    /** 条目卡 {@code slide-in-item} 的曲线。 */
    static final TransitionCurveCache.CachedBezier SLIDE_ITEM =
            new TransitionCurveCache.CachedBezier(.25, .46, .45, .94);
    /** 开关滑块 {@code ease-[cubic-bezier(0.4,0,0.2,1)]}。 */
    static final TransitionCurveCache.CachedBezier SWITCH =
            new TransitionCurveCache.CachedBezier(.4, 0, .2, 1);
    /** 退场统一 {@code ease-in}：关闭要比打开果断。 */
    static final TransitionCurveCache.CachedBezier EASE_IN =
            new TransitionCurveCache.CachedBezier(.42, 0, 1, 1);
    /** {@code fade-in} 用 {@code ease-out}。 */
    static final TransitionCurveCache.CachedBezier EASE_OUT =
            new TransitionCurveCache.CachedBezier(0, 0, .58, 1);
    /**
     * CSS 的默认缓动 {@code ease}：{@code cubic-bezier(0.25, 0.1, 0.25, 1)}。UnoCSS 里只写了
     * {@code duration-250} 而没写 {@code ease-*} 的那些过渡（SMenu 行、SInput 边框）用的就是它。
     */
    static final TransitionCurveCache.CachedBezier CSS_EASE =
            new TransitionCurveCache.CachedBezier(.25, .1, .25, 1);

    /** 对话框进 / 出。 */
    static final double DIALOG_IN_MS = 200, DIALOG_OUT_MS = 150;
    /** 遮罩进 / 出（{@code overlay-in} / {@code overlay-out}）。 */
    static final double OVERLAY_IN_MS = 200, OVERLAY_OUT_MS = 150;
    /** 右栏内容切分类时的整块淡入。 */
    static final double FADE_IN_MS = 150;
    /** 分区标题与条目卡的滑入，每项错开这么多。 */
    static final double ITEM_IN_MS = 210, ITEM_STAGGER_MS = 18;
    /** 超过这个序号的项并到最后一档一起到场，长列表不能永远排在窗口外。 */
    static final int ITEM_STAGGER_LIMIT = 5;
    /** 下拉弹出 / 收起；箭头旋转；菜单行与卡片的悬停过渡；开关轨道与滑块。 */
    static final double SELECT_IN_MS = 150, SELECT_OUT_MS = 100, CHEVRON_MS = 200;
    static final double HOVER_MS = 145, CARD_MS = 155, SWITCH_MS = 210;
    /** {@code SInput} 的边框/底色/光环过渡，以及菜单行的底色与文字色过渡。 */
    static final double FIELD_MS = 250;
    /** 搜索结果浮层：进 200ms ease-out（上移 4px + 淡入），出 150ms ease-in。 */
    static final double POPOVER_IN_MS = 200, POPOVER_OUT_MS = 150;

    private SPlayerSettingsMotion() {
    }

    /** 单条通道的补间：目标变了就从当前值出发重新计时，而不是跳变。 */
    static final class Tween {
        private final double millis;
        private final TransitionCurveCache.CachedBezier curve;
        private double from, value;
        private double target;
        private long started = -1;

        Tween(double initial, double millis, TransitionCurveCache.CachedBezier curve) {
            this.from = this.value = this.target = initial;
            this.millis = millis;
            this.curve = curve;
        }

        double value() {
            return value;
        }

        double update(double next, long nowNanos) {
            if (next != target) {
                from = value;
                target = next;
                started = nowNanos;
            }
            if (started < 0 || value == target) return value;
            double t = (nowNanos - started) / 1_000_000.0 / Math.max(1, millis);
            value = from + (target - from) * curve.at(t);
            if (t >= 1) {
                value = target;
                started = -1;
            }
            return value;
        }
    }

    /**
     * 一次性入场的进度（0..1）。{@code index} 决定错峰：每项晚 18ms 起步，
     * 超过 {@link #ITEM_STAGGER_LIMIT} 的并到最后一档。
     */
    static double enter(long startedNanos, long nowNanos, int index, double durationMs,
                        TransitionCurveCache.CachedBezier curve) {
        double delay = Math.min(index, ITEM_STAGGER_LIMIT) * ITEM_STAGGER_MS;
        double t = ((nowNanos - startedNanos) / 1_000_000.0 - delay) / Math.max(1, durationMs);
        return curve.at(Math.max(0, Math.min(1, t)));
    }

    /** 所有补间共用的单调时钟（纳秒）。 */
    private static volatile java.util.function.LongSupplier clock = SPlayerStyle::frameNanos;

    /** 测试用：换掉时钟源，才能逐毫秒采样动画曲线。生产代码不要调用。 */
    static void clock(java.util.function.LongSupplier source) {
        clock = source == null ? SPlayerStyle::frameNanos : source;
    }

    static double locatePulse(long remainingNanos) {
        double left = remainingNanos / 1_000_000.0;
        double elapsed = 2500.0 - left;
        double edge = Math.max(0, Math.min(1, Math.min(elapsed / 160, left / 420)));
        return edge * edge * (3 - 2 * edge) * (.75 + .25 * Math.cos((elapsed - 160) * Math.PI / 800));
    }

    static long now() {
        return clock.getAsLong();
    }
}

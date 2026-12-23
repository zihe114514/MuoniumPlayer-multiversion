package com.muoniumplayer.core.rendering.ui.motion;

/** 设置弹层和 HUD 工作室共用的固定毫秒预设。页面自行管理控件身份和补间的生命周期。 */
public final class SettingsMotion {
    public static final CubicBezier EXPO = CubicBezier.EXPO;
    public static final CubicBezier SLIDE_ITEM = new CubicBezier(.25, .46, .45, .94);
    public static final CubicBezier SWITCH = CubicBezier.STANDARD;
    /** 设置退场的首个控制点为 .42，播放器转场另用 .4。 */
    public static final CubicBezier EASE_IN = new CubicBezier(.42, 0, 1, 1);
    public static final CubicBezier EASE_OUT = new CubicBezier(0, 0, .58, 1);
    public static final CubicBezier CSS_EASE = new CubicBezier(.25, .1, .25, 1);

    /** 对话框进 / 出。 */
    public static final double DIALOG_IN_MS = 200, DIALOG_OUT_MS = 150;
    /** 遮罩进 / 出（{@code overlay-in} / {@code overlay-out}）。 */
    public static final double OVERLAY_IN_MS = 200, OVERLAY_OUT_MS = 150;
    /** 右栏内容切分类时的整块淡入。 */
    public static final double FADE_IN_MS = 150;
    /** 分区标题与条目卡的滑入，每项错开这么多。 */
    public static final double ITEM_IN_MS = 210, ITEM_STAGGER_MS = 18;
    /** 超过这个序号的项并到最后一档一起到场，长列表不能永远排在窗口外。 */
    public static final int ITEM_STAGGER_LIMIT = 5;
    /** 箭头旋转；菜单行与卡片的悬停过渡；开关轨道与滑块。 */
    public static final double CHEVRON_MS = 200;
    public static final double HOVER_MS = 145, CARD_MS = 155, SWITCH_MS = 210;
    /** {@code SInput} 的边框/底色/光环过渡，以及菜单行的底色与文字色过渡。 */
    public static final double FIELD_MS = 250;
    /** 搜索结果浮层：进 200ms ease-out（上移 4px + 淡入），出 150ms ease-in。 */
    public static final double POPOVER_IN_MS = 200, POPOVER_OUT_MS = 150;

    private SettingsMotion() {
    }

    public static Tween switchKnob(boolean on) {
        return new Tween(on ? 1 : 0, SWITCH_MS, SWITCH);
    }

    public static Tween switchTrack(boolean on) {
        return new Tween(on ? 1 : 0, SWITCH_MS, EASE_OUT);
    }

    public static double itemEnter(long startedNanos, long nowNanos, int index) {
        return enter(startedNanos, nowNanos, index, ITEM_IN_MS, SLIDE_ITEM);
    }

    /** 复用条目错峰规则，允许搜索结果使用自己的时长与曲线。 */
    public static double enter(long startedNanos, long nowNanos, int index, double durationMs,
                               MotionCurve curve) {
        double delay = Math.min(index, ITEM_STAGGER_LIMIT) * ITEM_STAGGER_MS;
        double t = ((nowNanos - startedNanos) / 1_000_000.0 - delay) / Math.max(1, durationMs);
        return curve.at(Math.max(0, Math.min(1, t)));
    }
}

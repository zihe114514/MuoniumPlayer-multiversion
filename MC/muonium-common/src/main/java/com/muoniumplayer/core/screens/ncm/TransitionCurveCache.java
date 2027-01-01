package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.CubicBezier;
import com.muoniumplayer.core.rendering.ui.motion.MotionCurve;
/** 播放器转场预设和封面策略。保留调用方使用的 CachedBezier 类型。 */
public final class TransitionCurveCache {

    /** Material 3 emphasized。承担绝大多数位移与不透明度通道。 */
    public static final CachedBezier MOTION = new CachedBezier(0.2, 0.0, 0.0, 1.0);

    /** 接力封面要留出清晰的加速段，反向收回时也沿同一条路径。 */
    static final CachedBezier COVER = new CachedBezier(0.32, 0.0, 0.24, 1.0);

    // 在曲线最陡处限制单帧实际位移。丢弃卡顿多出来的时间，反向仍从同一曲线位置起步。
    static double advanceCover(double t, double deltaMs, double durationMs, boolean opening) {
        double step = Math.min(40.0, Math.max(0.0, deltaMs)) / durationMs;
        double next = Math.max(0.0, Math.min(1.0, t + (opening ? step : -step)));
        double from = COVER.at(t);
        if (Math.abs(COVER.at(next) - from) <= .14) return next;
        double allowed = t;
        for (int i = 0; i < 10; i++) {
            double mid = (allowed + next) * .5;
            if (Math.abs(COVER.at(mid) - from) <= .14) allowed = mid;
            else next = mid;
        }
        return allowed;
    }

    // 慢速档沿用原时长。超过 1x 后保留一段跟随时间，避免长距离位移被压到几帧。
    static double flightMillis(double baseMs, double trackingMs, double speed) {
        if (speed <= 1.0) return baseMs / Math.max(.30, speed);
        return trackingMs + (baseMs - trackingMs) / speed;
    }

    static double playlistMillis(double speed) {
        return flightMillis(780.0, 90.0, speed);
    }

    /** ColorOS media-card layout curve: quick lift with a long, quiet settle. */
    public static final CachedBezier MUSIC_CARD = new CachedBezier(0.26, 0.26, 0.0, 1.0);

    /** Material 2 standard。只承担水平轴的滞后通道。 */
    public static final CachedBezier MOTION_LAGGING = new CachedBezier(CubicBezier.STANDARD);

    /**
     * CSS 的 {@code ease-in}：{@code cubic-bezier(0.4, 0, 1, 1)}（UnoCSS 主题里 {@code ease-in} 的原文）。
     * 只承担「退场」——SPlayer 的浮层、下拉菜单收起时都是 {@code animate-popover-out} 配 {@code ease-in}：
     * 起步不突兀、越走越快地离开。
     */
    public static final CachedBezier EASE_IN = new CachedBezier(0.4, 0.0, 1.0, 1.0);

    /**
     * 带过冲的落位（back-out）。侧栏高亮条的前缘走它：30% 时长走完 90% 行程，
     * 在 60% 时长处越过目标 <b>9.7%</b>，然后收回来 —— 「弹过去钉住」而不是「漂过去停下」。
     *
     * <p>纵轴控制点取在 1 以外是安全的：{@link CachedBezier#at(double)} 只把<b>入参</b>钳在
     * 0..1，表里存的是贝塞尔纵轴的原始值，所以中段本就可以大于 1，而 {@code t = 1} 那一格
     * 恒等于 1.0 —— 终点仍然精确落位，不会停在过冲上。</p>
     */
    public static final CachedBezier SPRING_LAND = new CachedBezier(0.34, 1.56, 0.64, 1.0);

    public static final CachedBezier EXPO = new CachedBezier(CubicBezier.EXPO);

    private TransitionCurveCache() {
    }

    public static final class CachedBezier implements MotionCurve {
        private final CubicBezier table;

        CachedBezier(double x1, double y1, double x2, double y2) {
            this(new CubicBezier(x1, y1, x2, y2));
        }

        private CachedBezier(CubicBezier table) {
            this.table = table;
        }

        @Override
        public double at(double time) {
            return table.at(time);
        }

        public double inverse(double value) {
            return table.inverse(value);
        }
    }
}

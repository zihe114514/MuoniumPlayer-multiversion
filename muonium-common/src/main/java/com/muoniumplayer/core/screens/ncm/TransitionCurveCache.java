package com.muoniumplayer.core.screens.ncm;

/**
 * 播放器各条转场共用的曲线缓存。
 *
 * <p>cubic-bezier 需要按 x 反解参数 u。原实现每读一次曲线都可能走牛顿法 + 二分，
 * 而一条转场一帧会读十几条通道；低配机器上这些小计算会和大量绘制调用叠在一起，
 * GC 与分支预测的代价都被放大。</p>
 *
 * <p>这里在类加载时把每条固定曲线各采样成 512 段的查找表，运行期只做一次数组插值。
 * 512 段的最大线性插值误差远小于 0.5/255，肉眼不可见；三张表合计约 6 KB，常驻内存可以忽略。</p>
 *
 * <p>类本身是 public：侧栏的高亮条在 {@code ncm.panels} 那一层，它要的落位手感必须和换页、
 * 浮层是<b>同一条</b>曲线，否则「同一个播放器里两套动效语言」迟早又长出来。</p>
 */
public final class TransitionCurveCache {

    private static final int SAMPLES = 513;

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
    public static final CachedBezier MOTION_LAGGING = new CachedBezier(0.4, 0.0, 0.2, 1.0);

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

    /**
     * easeOutExpo 的 bezier 近似（标准近似式 {@code cubic-bezier(0.16, 1, 0.3, 1)}）。
     * MuoniumConfig 那一族用它：整个界面的开关（scale 0.9→1）与换页横滑走同一条
     * 「前 20% 时间走完大半行程，尾巴长而轻」的曲线，是 OneConfig 观感的骨架之一。
     *
     * <p>与 {@link #MOTION}（M3 emphasized，出速更匀）的差别在前段：EXPO 起手更陡，
     * 适合「整个面板从无到有」这类大位移通道；小位移（几像素的落位）用它反而显得急。</p>
     */
    public static final CachedBezier EXPO = new CachedBezier(0.16, 1.0, 0.3, 1.0);

    private TransitionCurveCache() {
    }

    public static final class CachedBezier {
        private final float[] values = new float[SAMPLES];

        CachedBezier(double x1, double y1, double x2, double y2) {
            for (int i = 0; i < SAMPLES; i++) {
                double x = (double) i / (double) (SAMPLES - 1);
                values[i] = (float) axis(y1, y2, solve(x1, x2, x));
            }
        }

        public double at(double time) {
            if (time <= 0.0) return 0.0;
            if (time >= 1.0) return 1.0;

            double position = time * (SAMPLES - 1);
            int index = (int) position;
            if (index >= SAMPLES - 1) return values[SAMPLES - 1];

            double fraction = position - index;
            return values[index] + (values[index + 1] - values[index]) * fraction;
        }

        public double inverse(double value) {
            if (value <= values[0]) return 0.0;
            if (value >= values[SAMPLES - 1]) return 1.0;
            int low = 0, high = SAMPLES - 1;
            while (low + 1 < high) {
                int mid = (low + high) >>> 1;
                if (values[mid] < value) low = mid;
                else high = mid;
            }
            double span = values[high] - values[low];
            double fraction = span <= 1.0e-9 ? 0.0 : (value - values[low]) / span;
            return (low + fraction) / (SAMPLES - 1.0);
        }

        private static double axis(double a, double b, double u) {
            double iu = 1.0 - u;
            return 3.0 * iu * iu * u * a + 3.0 * iu * u * u * b + u * u * u;
        }

        private static double slope(double a, double b, double u) {
            double iu = 1.0 - u;
            return 3.0 * a * iu * (1.0 - 3.0 * u)
                    + 3.0 * b * u * (2.0 - 3.0 * u)
                    + 3.0 * u * u;
        }

        private static double solve(double x1, double x2, double x) {
            double u = x;
            for (int i = 0; i < 8; i++) {
                double error = axis(x1, x2, u) - x;
                if (Math.abs(error) < 1.0e-6) return u;
                double derivative = slope(x1, x2, u);
                if (Math.abs(derivative) < 1.0e-6) break;
                u -= error / derivative;
                if (u < 0.0 || u > 1.0) break;
            }

            double low = 0.0, high = 1.0;
            u = x;
            for (int i = 0; i < 32; i++) {
                if (axis(x1, x2, u) < x) low = u;
                else high = u;
                u = (low + high) * .5;
            }
            return u;
        }
    }
}

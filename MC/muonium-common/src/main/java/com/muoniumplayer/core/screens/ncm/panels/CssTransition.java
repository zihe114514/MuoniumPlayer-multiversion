package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;

/**
 * CSS {@code transition} 的逐帧等价物：一个进度值，目标一变就从<b>当前值</b>出发、用给定的时长和
 * 缓动曲线走过去；半路反向不从头来。
 *
 * <p>SPlayer 的页面是声明式的 —— {@code :class="collapsed ? 'size-20' : 'size-40'"} 配一句
 * {@code transition-[width,height] duration-300}，浏览器替它插值。这里没有浏览器，所以把那套语义
 * 收进一个对象：页面只管说「现在要折叠 / 要展开」，每一帧问一次「此刻走到哪了」。</p>
 *
 * <p>半路反向时按 CSS 的缩短规则走：新时长 = 原时长 × 剩余距离 / 原行程。折叠做到一半又滚回顶部，
 * 回程只花剩下那一段该花的时间，而不是重新等满一整段。</p>
 */
public final class CssTransition {
    private final double millis;
    private final TransitionCurveCache.CachedBezier curve;
    private double value;
    private double from;
    private double target;
    private long startedAt;
    private boolean running;
    private double durationMillis;
    private TransitionCurveCache.CachedBezier activeCurve;

    /** 初始值 0。之后可以随时 {@link #jumpTo} 到别处。 */
    public CssTransition(double millis, TransitionCurveCache.CachedBezier curve) {
        this.millis = Math.max(1.0, millis);
        this.curve = curve;
        this.activeCurve = curve;
        this.durationMillis = this.millis;
    }

    /** 不经过渡，直接落到 {@code value}（建页、重新加载数据时用）。 */
    public void jumpTo(double value) {
        this.value = value;
        this.from = value;
        this.target = value;
        this.running = false;
    }

    public double value() {
        return this.value;
    }

    /** 没有过渡在走。 */
    public boolean isSettled() {
        return !this.running;
    }

    public void setTarget(double target, long now) {
        this.setTarget(target, now, this.millis, this.curve);
    }

    /**
     * 换目标。目标与当前目标相同时什么都不做 —— CSS 里重复写同一个值不会重启过渡，
     * 每帧都调它是安全的。
     *
     * @param millis  这一段的时长；半路反向时会再按剩余距离缩短
     * @param curve   这一段的缓动曲线；{@code null} 表示沿用构造时那一条
     */
    public void setTarget(double target, long now, double millis, TransitionCurveCache.CachedBezier curve) {
        if (target == this.target) return;
        double duration = Math.max(1.0, millis);
        if (this.running) {
            double span = Math.abs(this.target - this.from);
            if (span > 1.0e-6) duration = Math.max(1.0, duration * Math.min(1.0, Math.abs(this.value - target) / span));
        }
        this.from = this.value;
        this.target = target;
        this.durationMillis = duration;
        this.activeCurve = curve == null ? this.curve : curve;
        this.running = true;
        this.startedAt = now;
    }

    /** 推进到 {@code now} 这一帧，返回当前值。 */
    public double advance(long now) {
        if (!this.running) return this.value;
        double age = (now - this.startedAt) / 1_000_000.0 / this.durationMillis;
        if (age >= 1.0) {
            this.value = this.target;
            this.running = false;
        } else {
            this.value = this.from + (this.target - this.from) * this.activeCurve.at(Math.max(0.0, age));
        }
        return this.value;
    }
}

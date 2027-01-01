package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;

/**
 * HUD 工作室的进出场时钟。
 *
 * <p>与设置弹层同一条节奏：进 200ms {@code cubic-bezier(0.16, 1, 0.3, 1)}，出 150ms {@code ease-in}，
 * 中途反向时从当前进度原路折回，不跳变。按墙上的毫秒走，帧率无关。</p>
 *
 * <p>纯数值，不依赖窗口：{@link #tick} 每帧推进一次，返回「已呈现多少」（0 全无，1 全部到位）。
 * 各层按这个进度错峰：背景先暗下去，舞台上的 HUD 再浮现，最后是工具条和设置栏。</p>
 */
public final class StudioClock {

    /** 进场时长，与 SPlayer 的 {@code dialog-in} 同值。 */
    public static final double IN_MS = 200;
    /** 退场时长，与 {@code dialog-out} 同值。 */
    public static final double OUT_MS = 150;

    /**
     * 进场曲线 {@code cubic-bezier(0.16, 1, 0.3, 1)} 与退场曲线 {@code cubic-bezier(0.4, 0, 1, 1)}：
     * 直接用 {@link TransitionCurveCache} 的公开常量，与设置弹层是<b>同一条</b>曲线，
     * 于是从设置页点「编辑」切到工作室时，两边的节奏是一致的。
     *
     * <p>{@code CachedBezier} 的构造器是包私有的，这里不能自己 new；而这两条恰好都有公开常量，
     * 不必为此扩大那个类的可见性。</p>
     */
    private static final TransitionCurveCache.CachedBezier ENTER = TransitionCurveCache.EXPO;
    private static final TransitionCurveCache.CachedBezier LEAVE = TransitionCurveCache.EASE_IN;

    /** 已走的毫秒数：进场时从 0 涨到 {@link #IN_MS}，退场时从当前值落回 0。 */
    private double elapsedMs;
    private long stamp;
    /** 是否已经收到过第一帧。不能用 {@code stamp == 0} 当哨兵：{@code nanoTime} 的原点任意，可能是 0 或负数。 */
    private boolean started;
    private boolean closing;
    private double displayed, from, start;

    /** 请求退场。之后 {@link #tick} 往回走。 */
    public void close() {
        if (closing) return;
        from = displayed;
        start = raw();
        closing = true;
    }

    /**
     * 取消退场：从当前进度继续往前走，而不是从头重播进场。
     *
     * <p>退场动画播到一半用户又触发了进入（比如连点编辑按钮）时用。重新建一个时钟会让画面
     * 先瞬间归零再淡入，看上去是闪一下；从当前进度折回才是连续的。</p>
     */
    public void reopen() {
        if (!closing) return;
        from = displayed;
        start = raw();
        closing = false;
    }

    public boolean closing() {
        return closing;
    }

    /** 退场是否走完 —— 走完就可以真正关闭界面了。 */
    public boolean gone() {
        return closing && elapsedMs <= 0.0;
    }

    /** 整体呈现进度（0..1），已经过缓动。 */
    public double tick() {
        return tick(System.nanoTime());
    }

    /**
     * 推进到 {@code nowNanos}。时间源由调用方传入，于是测试可以逐毫秒采样曲线。
     *
     * <p>第一帧只记时间戳、不前进：界面刚建起来的那一帧不该有任何时间流逝。</p>
     *
     * @return 整体呈现进度（0..1），已经过缓动
     */
    public double tick(long nowNanos) {
        double frameMs = started ? (nowNanos - stamp) / 1_000_000.0 : 0.0;
        started = true;
        stamp = nowNanos;
        // 夹住单帧时长：卡顿之后不一口气跳到位，退场也不在一帧内消失。
        frameMs = Math.max(0.0, Math.min(50.0, frameMs));
        // 进场：累计毫秒涨到 IN_MS。不在 0..1 上做加法 —— 那样累加若干帧后往往停在 0.99999…，
        // 动画永远差最后一丝。
        // 退场：同一个行程要在 OUT_MS 内走完，所以每毫秒消耗 IN_MS/OUT_MS 的量（退场比进场快）。
        elapsedMs = closing ? Math.max(0.0, elapsedMs - frameMs * (IN_MS / OUT_MS))
                : Math.min(IN_MS, elapsedMs + frameMs);
        if (closing) {
            displayed = start <= 0 ? 0 : from * (1 - LEAVE.at(1 - raw() / start));
        } else {
            displayed = start >= 1 ? 1 : from + (1 - from) * ENTER.at((raw() - start) / (1 - start));
        }
        return displayed;
    }

    /**
     * 原始进度（0..1，未经缓动）：已呈现了多少。
     *
     * <p>分母恒为进场时长 {@link #IN_MS}，与当前在进还是在退无关 —— 否则调用 {@link #close()} 的
     * 那一瞬，同一个已走毫秒数会按另一条时长换算，{@link #layer} 读到的进度就会跳一下。
     * 退场只是让这个数落得更快（每毫秒走 {@code 1/OUT_MS}），行程本身不变。</p>
     */
    public double raw() {
        return IN_MS <= 0.0 ? 1.0 : Math.max(0.0, Math.min(1.0, elapsedMs / IN_MS));
    }

    /**
     * 某一层自己的呈现进度（0..1，未经缓动）：整条时间线上，这一层只在 {@code [from, to]} 里从 0 走到 1。
     *
     * <p>退场时同一条时间线倒着走，于是各层严格反序收回 —— 后来的先走。</p>
     */
    public double layer(double from, double to) {
        double span = Math.max(1e-6, to - from);
        return Math.max(0.0, Math.min(1.0, (raw() - from) / span));
    }
}

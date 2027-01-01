package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;

/**
 * 窗口/播放器尺寸变化时，卡片重排的补间状态（全网格共享一份）。
 *
 * <p>问题：列宽一变，{@link GridMetrics} 当场改写几何，{@code ScrollPanel} 下一帧就把每张卡
 * 摆到新位置 —— 整屏卡片在<b>同一帧</b>瞬移，缩放窗口时看起来像画面被硬切了一下。</p>
 *
 * <p>做法：几何变化的那一刻记下「这一次重排」的起点，之后若干毫秒内每张卡片在<b>渲染期</b>
 * 把「旧位置 - 新位置」的差值按缓动补掉（走矩阵 translate，真实布局边界不动，滚动与点击
 * 判定完全不受影响）。补间结束偏移归零，之后每帧只付一次 long 比较。</p>
 *
 * <p>为什么不做成「每张卡各自一段动画」：拖窗口时列宽每帧都在变，各自起动画会互相打断、
 * 越拖越乱。这里用一条共享时钟，连续拖动时<b>只续命不重启</b>，卡片始终朝最新几何收敛。</p>
 */
final class GridReshape {

    /** 一次重排的时长。比换页(≈140ms)略长：这是「跟随尺寸变化」而不是「切换页面」。 */
    private static final long DURATION_MILLIS = 240L;
    /** 单帧毫秒上限，挡切后台回来那种断档（同 ScrollPanel 的口径）。 */
    private static final double MAX_FRAME_MS = 64.0;

    /** 这一次重排开始的时刻；0 = 当前没有重排在进行。 */
    private long startedAtNanos;
    /** 上一次推进时的缓动值，用来判断是否还在动。 */
    private double eased = 1.0;
    /**
     * 本帧的缓动值。由面板每帧推进一次（{@link #tick()}），卡片只读它 ——
     * 几十张卡各推进一次会把共享时钟推飞。
     */
    private double frameEased = 1.0;
    /**
     * 拖动窗口期间列宽会连续变化：每变一次就把时钟往前推一小段，
     * 让补间始终「还有一点没走完」，卡片于是平滑地跟着走而不是一顿一顿。
     */
    private boolean active;
    /**
     * 第几次几何变化。卡片据此判断「我手上的差值是不是这一代的」——
     * 连续拖动时每次几何变化都会换基准，旧差值必须作废重算。
     */
    long generation;

    /** 本帧卡片应当使用的缓动值（只读）。 */
    double frameEased() {
        return this.frameEased;
    }

    /** 几何变化时调用：开始或续期一次重排。 */
    void restart() {
        // 续期而不是重置：正在拖窗口时保持同一条时钟，卡片不会每次都从 0 重新起步。
        if (!this.active) {
            this.startedAtNanos = System.nanoTime();
            this.eased = 0.0;
            this.frameEased = 0.0;
            this.active = true;
        } else {
            // 已经在动：把起点往近处拉一点，等价于「再给 40% 的行程」，
            // 连续变化时曲线不会因为每次重置而卡在第一格。
            final long now = System.nanoTime();
            final long total = DURATION_MILLIS * 1_000_000L;
            final long minStart = now - (long) (total * .60);
            if (this.startedAtNanos < minStart) this.startedAtNanos = minStart;
        }
        // 每次几何变化都让这一代的补间从头计：卡片的 reshapeDx/Dy 是相对「上一次排版位置」的
        // 差值，几何一改差值就换了基准，缓动必须同步归零才不会把旧差值按旧进度画出去。
        this.generation++;
    }

    /** 推进到本帧，返回 0..1 的缓动值；没有重排在跑时恒为 1。 */
    double tick() {
        if (!this.active) {
            this.frameEased = 1.0;
            return 1.0;
        }

        final long now = System.nanoTime();
        final long elapsedNanos = now - this.startedAtNanos;
        final double totalNanos = DURATION_MILLIS * 1_000_000.0;
        final double progress = Math.max(0.0, Math.min(1.0, elapsedNanos / totalNanos));

        // 三次缓出：起步快、收尾缓，缩放窗口时卡片「滑过去」而不是「弹过去」。
        this.eased = 1.0 - Math.pow(1.0 - progress, 3.0);
        if (progress >= 1.0) {
            this.active = false;
            this.eased = 1.0;
        }
        this.frameEased = this.eased;
        return this.eased;
    }

    /** 是否还有卡片需要按偏移绘制（决定要不要挂矩阵变换）。 */
    boolean isRunning() {
        return this.active;
    }

    /** 立刻收尾（页面被换下去 / 进场被打断时用，避免留下半程偏移）。 */
    void finishImmediately() {
        this.active = false;
        this.eased = 1.0;
        this.frameEased = 1.0;
    }

    /**
     * 快速收尾：从「当前视觉位置」重新起步，用 30% 时长滑完剩余距离。
     *
     * <p>resize 结束的第一帧调它：几何已经不再变，与其放任 240ms 全程跑完（尾巴拖在
     * 静止画面上），也与其硬切 {@link #finishImmediately()}，不如重算一次差值、
     * 用一段短补间从当前画面位置优雅滑到终点。</p>
     *
     * <p>「重新起步」必须换代：卡片的 reshapeDx/Dy 定格于换代时刻的位置差，若只压时钟
     * 不换代，进度从已走的 5% 跳到 97%，画面瞬移。generation++ 让每张卡下一帧重新定格
     * 「当前位置 → 新位置」的差值（此刻两者已非常接近，差值只剩尾巴那一截），配合
     * 短时钟正好是一条短而准的收尾曲线。</p>
     */
    void settleSoon() {
        if (!this.active) return;
        final long now = System.nanoTime();
        final long total = DURATION_MILLIS * 1_000_000L;
        // 剩余不足三成就顺其自然走完，不值得再折腾一代。
        final double elapsed = (double) (now - this.startedAtNanos) / total;
        if (elapsed >= .70) return;
        this.startedAtNanos = now - (long) (total * .70);
        this.eased = 1.0 - Math.pow(1.0 - .70, 3.0);
        this.frameEased = this.eased;
        this.generation++;
    }
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * 主页网格的当前几何（列宽 / 封面边长）。
 *
 * <p>只在面板宽度变化时由 {@link HomePanel#refreshGridLayout()} 改写；所有卡片共享同一份
 * 实例，每帧只比较一次 {@link #revision}，命中就完全跳过 —— 不测量文本、不分配对象。</p>
 */
final class GridMetrics {
    /** 封面铺满卡片宽（SPlayer 的悬停是遮罩 + 播放键，不再外扩封面），所以不预留外扩量。 */
    private static final double COVER_HOVER_EXPANSION = 0.0;
    /** 一列的基准宽 = CoverList 的 {@code minSize 140} + 间距。 */
    private static final double GRID_COLUMN_PITCH = SPlayerStyle.px(140) + HomePanel.GRID_GAP;
    /**
     * 网格量化单位：1/64 L。
     *
     * <p>{@link ScrollPanel} 用 {@code offsetX + width > 视口宽} 判断换行，浮点累加只要多出
     * 1e-13，每行最后一格就会被挤到下一行。把卡片宽量化到 1/64 L 后，累加是精确的，
     * 且总量保证不超过视口宽；右侧余下的最大 1/64 L 肉眼不可见，左右边距仍然相等。</p>
     */
    private static final double GRID_QUANTUM = 64.0;

    /** 上一次计算用的网格视口宽度；-1 表示还没算过。 */
    private double viewportWidth = -1.0;
    /** 当前卡片宽，封面不额外外扩。 */
    double cardWidth = 105.0;
    /** 封面静态边长 = cardWidth - 5。 */
    double coverSize = 100.0;
    /** 每次几何变化 +1：卡片据此判断要不要重挂宽度、重算折行。 */
    long revision;
    /** 上一次的卡片宽：用来算这一步变化了多大幅度（见 {@link #lastStepDelta}）。 */
    private double lastCardWidth = 105.0;
    /**
     * 最近一次几何变化中卡片宽改变了多少。
     *
     * <p>这个值决定要不要给卡片加重排补间：面板连续缩放时每一步都很小（内置缩放是
     * 每帧逼近目标，一步常常不到 1L），此时补间会和面板自身的平滑运动叠加成抽搐；
     * 而窗口 resize 是一步到位的大跳变，补间才有意义。</p>
     */
    double lastStepDelta;
    /** 上一次的列数：跨列（6 列变 5 列）会让整行卡片换行，是必须补一次的拐点。 */
    private int lastColumns = -1;
    /** 这一次几何变化是否跨过了列数边界。 */
    boolean columnsChanged;

    /**
     * 用面板宽度刷新几何。O(1)；宽度没变时连列数除法都不做。
     *
     * @return 几何是否发生变化
     */
    boolean update(double panelWidth) {
        // 首帧之前面板宽还是 0：保留上一份几何，别把卡片排成一根 1px 的柱子。
        if (panelWidth <= 0.0) {
            return false;
        }
        final double viewport = Math.max(1.0, panelWidth - HomePanel.PAGE_MARGIN * 2.0);
        if (viewport == this.viewportWidth) {
            return false;
        }
        this.viewportWidth = viewport;

        // 密度公式沿用旧版：一列按 117L（105 卡片 + 12 间距）折算。
        final int columns = Math.max(1,
                (int) Math.floor((viewport + HomePanel.GRID_GAP) / GRID_COLUMN_PITCH));
        // 以 1/64 L 为单位做整数分配：保证 cols*cardW + (cols-1)*gap ≤ 视口宽，
        // 且 ScrollPanel 里的累加是精确的 —— 浮点残差会把每行最后一格挤到下一行。
        final long viewportUnits = (long) Math.floor(viewport * GRID_QUANTUM);
        final long gapUnits = Math.round(HomePanel.GRID_GAP * GRID_QUANTUM);
        final long cardUnits = Math.max(1L, (viewportUnits - (columns - 1L) * gapUnits) / columns);
        final double cardWidth = Math.max(1.0, (double) cardUnits / GRID_QUANTUM);
        final double coverSize = Math.max(1.0, cardWidth - COVER_HOVER_EXPANSION);

        this.viewportWidth = viewport;
        // 宽度只有零点几个 L 的变化常常量化到同一个卡片宽：这时不要 bump revision，
        // 否则拖动窗口的每一帧都会让所有可见卡片重算一次折行。
        if (cardWidth == this.cardWidth && coverSize == this.coverSize) {
            return false;
        }
        this.cardWidth = cardWidth;
        this.coverSize = coverSize;
        // 记下这一次几何变化相对上一次的幅度。调用方据此区分两种完全不同的情况：
        //   · 幅度很小 → 面板正在连续缩放（内置「播放器大小」每帧逼近目标，十几帧才停），
        //     这时卡片必须<b>直接跟随</b>，任何补间都会和面板自身的平滑运动打架，表现就是抽搐；
        //   · 幅度很大 → 真正的离散跳变（窗口 resize 一次到位），这时才值得补间。
        this.lastStepDelta = Math.abs(cardWidth - this.lastCardWidth);
        this.lastCardWidth = cardWidth;
        // 列数变化是网格重排的本质拐点：整行卡片会换行。哪怕这一步的宽度变化很小
        // （连续缩放刚好跨过 117L 的整数倍），也值得补一次，否则会看到一行卡片突然跳位。
        this.columnsChanged = columns != this.lastColumns;
        this.lastColumns = columns;
        this.revision++;
        return true;
    }
}

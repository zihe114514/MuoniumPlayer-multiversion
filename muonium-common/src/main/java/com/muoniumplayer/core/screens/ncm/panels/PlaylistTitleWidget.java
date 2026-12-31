package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;

/**
 * 显式绘制每条歌单标题行，使网易云卡片能用略宽松的
 * 行前进，而不改变全局字体渲染器。
 */
final class PlaylistTitleWidget extends AbstractWidget<PlaylistTitleWidget> {
    /** 标题块固定按两行预留高度：卡片高度不随标题长短变化，栅格行高才统一。 */
    private static final int BLOCK_LINES = 2;

    /** 标题超过两行时第二行的收尾省略号。 */
    private static final String TITLE_ELLIPSIS = "\u2026";
    /** 安全化后的标题，构建期算一次；渲染热路径不再 trim / 判空。 */
    private final String titleText;
    /** 折行缓存：只有 cover 宽度、字形就绪状态或字体度量代次变了才重算（文本每张卡固定）。 */
    private double titleLinesWidth = -1.0;
    private boolean titleLinesGlyphsReady;
    private long titleLinesMetrics = -1L;
    private String[] lines;
    private final CFontRenderer font;
    private final double lineGap;
    private double maxWidth;

    PlaylistTitleWidget(String title, CFontRenderer font, double lineGap, double maxWidth) {
        this.font = font;
        this.lineGap = lineGap;
        this.titleText = safePlaylistTitle(title);
        setLines(new String[]{titleText}, maxWidth);
    }

    /** 行数组与标题宽一起换；高度恒为两行，短标题不会把卡片撑矮。 */
    private void setLines(String[] lines, double maxWidth) {
        this.lines = lines == null || lines.length == 0 ? new String[]{""} : lines.clone();
        this.maxWidth = Math.max(1.0, maxWidth);
        setBounds(this.maxWidth, getBlockHeight());
    }

    /** 当前排版宽度。 */
    private double getMaxWidth() {
        return this.maxWidth;
    }

    /**
     * 只更新排版宽度，不动行数组。
     *
     * <p>连续缩放时折行结果没变（量化后仍同一档），但卡片宽确实变了：
     * 这时只需要把 bounds 跟上，不必重新 clone 行数组、更不必重新测量文本。</p>
     */
    private void setMaxWidth(double maxWidth) {
        this.maxWidth = Math.max(1.0, maxWidth);
        setBounds(this.maxWidth, getBlockHeight());
    }

    /** 两行标题块的高度（固定值，与当前实际画几行无关）。 */
    double getBlockHeight() {
        return lineAdvance(font, lineGap) * BLOCK_LINES;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        // 行高、宽度、行数组都在 setLines 里定死；这里只画，不再每帧重设 bounds。
        final double advance = lineAdvance(font, lineGap);
        for (int index = 0; index < lines.length; index++) {
            double lift = PlayerEntrance.lift(getWidgetAlpha()) * (.65 + .35 * index);
            font.drawString(lines[index], getX(), getY() + advance * index + lift, getHexColor());
        }
    }

    /**
     * 标题折行结果缓存：只有 cover 宽度、字形就绪状态或字体度量代次变化时才重算。
     *
     * <p>文本每张卡固定，构建期已经安全化过一次，这里既不 trim 也不判空；
     * 命中缓存时一帧一分钱都不花，滚动与 hover 都不会触发文本测量。</p>
     */
    void updateTitleLines(double coverWidth) {
        final boolean glyphsReady = font.areGlyphsLoaded(titleText);
        // 缓存键用「量化后的宽度」而不是精确值：内置「播放器大小」缩放时面板每帧都在
        // 平滑逼近目标，封面宽每帧都可能差零点几 L。若按精确值比，缓存每帧失效，
        // 于是每张卡每帧都重新 fitWidth + 贪心删字符 —— 240 张卡就是每帧几百次文本测量，
        // 这正是缩放时卡顿的主因。
        //
        // 量化到 1L：折行结果在 1L 之内的差别肉眼不可见（一行少一个字的边界情况除外，
        // 那种情况本来也会在真正跨过边界时重算），但缓存命中率从「每帧失效」变成「稳定」。
        // 度量代次（用户换字体时递增）必须在键里：宽度没变、度量变了，旧折行就是错的。
        final long metrics = font.metricsRevision();
        final double quantized = Math.floor(coverWidth);
        if (this.titleLinesWidth == quantized
                && this.titleLinesGlyphsReady == glyphsReady
                && this.titleLinesMetrics == metrics) {
            // 命中缓存：连 setLines 都不调 —— 它内部会 clone 数组并重设 bounds，
            // 240 张卡每帧各来一次就是白白的 240 次分配。
            // 但宽度确实变了（量化后仍在同一档）：只更新排版宽度，不重算折行。
            if (this.getMaxWidth() != Math.max(1.0, coverWidth)) {
                this.setMaxWidth(coverWidth);
            }
            return;
        }
        String[] wrapped = wrapTwoLineTitle(font, titleText, coverWidth);
        this.titleLinesWidth = quantized;
        this.titleLinesGlyphsReady = glyphsReady;
        this.titleLinesMetrics = metrics;
        this.setLines(wrapped, coverWidth);
    }

    private static String safePlaylistTitle(String title) {
        String safe = title == null ? "" : title.trim();
        return safe.isEmpty() ? "未命名歌单" : safe;
    }

    /**
     * 标题最多两行：先按封面宽度自然折行；超过两行时取前两行，第二行用「…」收尾
     * （贪心删字符，直到「前缀 + …」放得下）。
     *
     * <p>只在 {@link #updateTitleLines} 的缓存失效时调用，渲染热路径里不会执行。</p>
     */
    private static String[] wrapTwoLineTitle(CFontRenderer font, String title, double width) {
        if (width <= 1.0) {
            return new String[]{""};
        }
        final String[] fitted = font.fitWidth(title, width);
        if (fitted == null || fitted.length == 0) {
            return new String[]{""};
        }
        if (fitted.length <= 2) {
            return fitted;
        }

        String second = fitted[1];
        while (!second.isEmpty() && font.getStringWidthD(second + TITLE_ELLIPSIS) > width) {
            second = second.substring(0, second.length() - 1);
        }
        // 贪心删字符可能停在空格上，省略号前不该留它。
        while (!second.isEmpty() && second.charAt(second.length() - 1) == ' ') {
            second = second.substring(0, second.length() - 1);
        }
        if (second.isEmpty()) {
            // 极窄窗口连「…」都放不下：宁可只留第一行，也不画出超宽文本。
            return new String[]{fitted[0]};
        }
        return new String[]{fitted[0], second + TITLE_ELLIPSIS};
    }

    private static double lineAdvance(CFontRenderer font, double lineGap) {
        // 在首次字形上传前，CFontRenderer 报告负高度。
        // 配置的字号在测量就绪前是安全预留。
        double glyphHeight = Math.max(font.sizePx + 2.0, font.getFontHeight());
        return glyphHeight + Math.max(0.0, lineGap);
    }
}

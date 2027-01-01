package com.muoniumplayer.core.widget.impl;

import com.muoniumplayer.core.lyrics.LyricViewState;
import com.muoniumplayer.compat.d3d12.CompositionLyrics;
import com.muoniumplayer.render.skija.HudFrameClock;
import com.muoniumplayer.render.skija.HudTextRuns;
import com.muoniumplayer.render.skija.HudRegions;
import com.muoniumplayer.api.enums.EnumChatColor;
import com.muoniumplayer.api.enums.EnumModuleCategory;
import com.muoniumplayer.api.features.ExtensionModule;
import com.muoniumplayer.api.features.ExtensionWidget;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.BooleanValue;
import com.muoniumplayer.api.interfaces.modules.values.ColorValue;
import com.muoniumplayer.api.interfaces.modules.values.ModeValue;
import com.muoniumplayer.api.interfaces.modules.values.NumberValue;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.reflection.Reflection;
import com.muoniumplayer.core.rendering.RGBA;
import com.muoniumplayer.core.ncm.music.cover.CoverThemePalette;
import com.muoniumplayer.core.rendering.ScissorClipManager;
import com.muoniumplayer.core.rendering.Rect;
import com.muoniumplayer.core.rendering.StencilClipManager;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.lyrics.LyricDuetGroups;
import com.muoniumplayer.core.lyrics.LyricLine;
import com.muoniumplayer.core.screens.ncm.LyricsPanelGeometry;
import com.muoniumplayer.core.settings.ClientSettings;
import com.muoniumplayer.core.settings.DesktopLyricSetting;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.utils.Tuple;
import com.muoniumplayer.core.utils.WidgetWrapper;

import java.awt.Color;
import java.util.Map;

public class MusicLyricsWidget extends ExtensionModule implements SharedConstants, SharedRenderingConstants, EventHandler {
    public ModeValue alignMode = api.getValueManager().createModes("Align Mode", "Center", new String[]{ "Left", "Center", "Right" });

    public enum AlignMode {
        Left,
        Center,
        Right
    }

    public NumberValue width = api.getValueManager().createDouble("Width", 450, 225, 900, 5);
    public NumberValue height = api.getValueManager().createDouble("Height", 120, 60, 480, 5);
    public NumberValue lyricHeight = api.getValueManager().createDouble("Lyric Height", 20.0, 14.0, 50.0, 0.5);
    public ColorValue lyricColor = api.getValueManager().createColor("Lyric Color", Color.WHITE);
    public ColorValue currentLyricColor = api.getValueManager().createColor("Current Lyric Color", Color.WHITE);
    public BooleanValue shadow = api.getValueManager().createBoolean("Shadow", false);
    public BooleanValue singleLine = api.getValueManager().createBoolean("Single Line Mode", false);
    public BooleanValue showTranslation = api.getValueManager().createBoolean("Show Translation", true);
    public BooleanValue graceScroll = api.getValueManager().createBoolean("Elegant Scrolling", true);
    public BooleanValue showRoman = api.getValueManager().createBoolean("Show Romanization in Japanese songs", false);
    public BooleanValue dynIsland = api.getValueManager().createBoolean("Dynamic Island Lyrics", false);
    /** AMLL TTML 词库(人工校对的逐字歌词)优先于任何平台歌词。关掉后完全回到旧的解析链。 */
    public BooleanValue preferAmllLyrics = api.getValueManager().createBoolean("Prefer AMLL Word-by-Word Lyrics", true);
    /** AMLL 词库没有收录时,再用 QQ 音乐的 QRC 逐字歌词;仍然优先于任何行级歌词。 */
    public BooleanValue preferQqQrcLyrics = api.getValueManager().createBoolean("Prefer QQ Word-by-Word Lyrics", true);

    public ExtensionWidget widget;
    WidgetWrapper.WidgetPosSizeInterface wpsInterface;

    // 宽/高由 HudConfig 持有，使 HUD 编辑器和模块包装器都使用
    // 同一个响应式视口。将 NumberValues 保留在此处可维持包装器兼容性。
    private boolean editorPreviewActive;
    private float editorPreviewX;
    private float editorPreviewY;
    private float editorPreviewScale;

    /** 渲染线程复用。每帧按当前对齐、位置和对唱分列计算一次，不跨帧缓存坐标。 */
    private double[] karaokeLineLeft = new double[4];
    private final double[] featherStrip = new double[2];

    /**
     * 「Blossom」桌面歌词样式（modernMP 浮动挂件的移植）。
     *
     * <p>它自己持有跨帧的弹簧与排版缓存，所以必须是实例字段。没被选中时完全不参与绘制，
     * 也不消耗任何东西。</p>
     */
    private final BlossomLyricStyle blossomStyle = new BlossomLyricStyle();

    public MusicLyricsWidget() {
        super("Music Lyrics", "Show lyrics.", EnumModuleCategory.VISUAL);

        graceScroll.setHiddenPredicate(() -> singleLine.getValue());
        showRoman.setHiddenPredicate(() -> !showTranslation.getValue());
        dynIsland.setHiddenPredicate(() -> !Reflection.DYNAMIC_ISLAND_SUPPORTED);

        this.addValues(alignMode, lyricHeight, lyricColor, currentLyricColor, shadow, singleLine, graceScroll, showRoman, dynIsland, preferAmllLyrics, preferQqQrcLyrics);

        // 对齐值由 HudSettingsModel 维护；模块值仅保留为共享 API 镜像。
        alignMode.setValue(DesktopLyricSetting.modeName());

        Tuple<ExtensionWidget, WidgetWrapper.WidgetPosSizeInterface> wrapped = WidgetWrapper.createWrapper(this, this::onRender);
        this.widget = wrapped.getA();
        this.wpsInterface = wrapped.getB();
        this.setEventHandler(this);
    }

    /** 应用内置 HUD 编辑器存储的歌词外观设置。 */
    public void loadHudEditorSettings() {
        lyricColor.setValue(new Color(HudConfig.lyricColorRgb, true));
        currentLyricColor.setValue(new Color(HudConfig.currentLyricColorRgb, true));
        width.setValue((double) HudConfig.lyricWidth);
        height.setValue((double) HudConfig.lyricHeight);
        // 对齐配置独立于 HudConfig；更新模块值镜像，避免旧消费者读到过期值。
        alignMode.setValue(DesktopLyricSetting.modeName());
    }

    /**
     * 渲染与游戏中相同的动画桌面歌词路径，但位于 HUD 编辑器中
     * 选择的位置。持久化的 HudConfig 位置有意不被此预览修改。
     */
    public void renderEditorPreview(float x, float y, float scale) {
        if (this.widget == null) {
            return;
        }

        editorPreviewActive = true;
        editorPreviewX = x;
        editorPreviewY = y;
        editorPreviewScale = scale;
        try {
            this.widget.render();
        } finally {
            editorPreviewActive = false;
        }
    }

    private static final double CONTENT_HORIZONTAL_PADDING = 12.0;
    private static final double PRIMARY_LINE_SPACING = 3.0;
    private static final double SECONDARY_LINE_SPACING = 2.0;
    private static final double PRIMARY_TO_SECONDARY_SPACING = 5.0;
    private static final int KARAOKE_FEATHER_STEPS = 10;
    /** 块高超过 HUD 时，当前行（对唱是整组）的不透明度下限，避免整行被边缘淡出吃掉。 */
    private static final double MIN_OVERFLOW_BLOCK_ALPHA = .55;
    /**
     * KTV 光晕在「还没唱到这个字」时保留的强度比例。
     *
     * <p>整条链路只剩一个强度输入（{@link HudConfig#currentGlowStrength}），这里把它按演唱进度
     * 从这个下限插到 1.0。于是滑块读数就是「唱到这个字时的亮度」本身，不用再在心里乘一串系数
     * ——原来那三个 drive 常数把滑块的实际影响压到了 .18~.52 倍。</p>
     */
    private static final double KARAOKE_GLOW_FLOOR = .35;

    public static boolean hasSecondaryLyrics() {
        return CloudMusic.hasSecondaryLyrics();
    }

    public static String getSecondaryLyrics(LyricLine bean) {
        return CloudMusic.getSecondaryLyrics(bean);
    }

    public void onRender() {

        if (!shouldRender()) {
            return;
        }

        // HUD 位置 + 缩放（HudConfig，由 GuiHudEditor 拖拽/滚轮调整）。
        // 位置公式与参考实现一致：pixel = pos * (screen - baseSize * scale)；缩放围绕左上锚点等比进行。
        // 跨度取布局轴（getLayoutWidth/Height，与 GUI Scale 无关）：玩家把游戏 GUI 倍率调大时
        // 控件不再跟着变巨，物理占屏比例恒定，与 HUD 编辑器面板、其它窗口同一套比例语言。
        // 矩阵同步补上 correction（布局单位 → 当前 canvas 的 GUI 逻辑坐标）：canvas 已按
        // guiScale 缩放，布局单位必须先乘这一层，物理尺寸才与 GUI Scale 档位脱钩（NCMScreen
        // 同款方向）。编辑器预览除外：编辑器 HUD 段的外层矩阵已经带 correction（预览选框
        // 与它对齐），这里再乘就是双乘——选框和实物会差一个 correction 因子（guiScale=3
        // 时 11% 的尺寸差与明显错位）。所以 correction 只在真实 HUD 回调路径压入。
        float hudScale = editorPreviewActive ? editorPreviewScale : HudConfig.lyricScale;
        float baseW = HudConfig.lyricWidth;
        float baseH = HudConfig.lyricHeight;
        wpsInterface.setWidth(baseW);
        wpsInterface.setHeight(baseH);
        float hudX = editorPreviewActive
                ? editorPreviewX
                : (float) (HudConfig.lyricX * (RenderSystem.getLayoutWidth() - baseW * hudScale));
        float hudY = editorPreviewActive
                ? editorPreviewY
                : (float) (HudConfig.lyricY * (RenderSystem.getLayoutHeight() - baseH * hudScale));
        wpsInterface.setX(hudX);
        wpsInterface.setY(hudY);

        boolean needCorrection = !editorPreviewActive;
        if (needCorrection) {
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().scale(com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale.correctionX(),
                    com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale.correctionY(), 1);
        }
        api.getGLStateManager().pushMatrix();
        try {
            api.getGLStateManager().translate(hudX, hudY, 0);
            api.getGLStateManager().scale(hudScale, hudScale, 1);
            api.getGLStateManager().translate(-hudX, -hudY, 0);
            // Includes the two extra layout units of the classic clip and the Blossom rim.
            if (!ClientSettings.DEBUG_MODE) HudRegions.item(hudX - 4, hudY - 4, baseW + 8, baseH + 8, 4);
            renderContents();
            HudRegions.endItem();
        } finally {
            api.getGLStateManager().popMatrix();
            if (needCorrection) api.getGLStateManager().popMatrix();
        }
    }

    private boolean scrollingLines;

    public boolean needsContinuousHudFrames() {
        return shouldRender() && (BlossomLyricStyle.isActive()
                ? blossomStyle.isSettling(singleLine.getValue()) : scrollingLines);
    }

    private void renderContents() {
        scrollingLines = false;
        // 镜像态下没有内部引擎：进度取快照，否则这一行先 NPE，桌面歌词也永远出不来。
        float songProgress = (float) HudFrameClock.positionMillis(CloudMusic::positionMsNow);

        boolean shouldNotDisplayOtherLyrics = this.singleLine.getValue();

        handleSingleLineMode(shouldNotDisplayOtherLyrics);
        if (Reflection.DYNAMIC_ISLAND_SUPPORTED && dynIsland.getValue()) {
            LyricLine currentLine = CloudMusic.currentLyric;
            if (currentLine != null) {

                if (currentLine.isBreakLine) {
                    LyricLine neighbor = CloudMusic.adjacentLyric(currentLine, true);
                    if (neighbor != null) currentLine = neighbor;
                }
                setDynIslandLyrics(islandText.format(currentLine, songProgress, CloudMusic.haveNoWords));
            } else {
                setDynIslandLyrics("");
            }
        } else {
            setDynIslandLyrics("");

            api.getGLStateManager().pushMatrix();

            try {
                if (BlossomLyricStyle.isActive()) {
                    // 两种样式共用外层变换，Blossom 自己裁剪圆角。
                    blossomStyle.render(wpsInterface.getX(), wpsInterface.getY(),
                            wpsInterface.getWidth(), wpsInterface.getHeight(),
                            lyricColor.getValue().getRGB(), currentLyricColor.getValue().getRGB(),
                            shouldNotDisplayOtherLyrics);
                } else {
                    try {
                        StencilClipManager.beginClip(() -> Rect.draw(wpsInterface.getX() - 2,
                                wpsInterface.getY(), wpsInterface.getWidth() + 4,
                                wpsInterface.getHeight(), -1));
                        renderAllLyrics(shouldNotDisplayOtherLyrics, songProgress);
                    } finally {
                        // 裁剪在歌词变换内建立，也要在弹出变换前结束。
                        StencilClipManager.endClip();
                    }
                }
            } finally {
                cleanupRender();
            }
        }

        if (ClientSettings.DEBUG_MODE) {
            LyricLine currentLine = CloudMusic.currentLyric;
            if (currentLine != null && !CloudMusic.haveNoWords && !currentLine.words.isEmpty()) {
                LyricLine.Word current = currentLine.words.get(currentWordIndex(currentLine, songProgress));
                FontManager.pf28bold.drawStringWithShadow("Current word: " + current.word, 100, 100, -1);
                double value = (songProgress - current.timestamp) / (double) (current.duration);
                FontManager.pf28bold.drawStringWithShadow("Perc: " + value, 100, 120, -1);
                FontManager.pf28bold.drawStringWithShadow("Dur: " + current.duration, 100, 140, -1);
                FontManager.pf28bold.drawStringWithShadow("Pos: " + (songProgress - current.timestamp), 100, 160, -1);
            }
        }
    }

    private boolean shouldRender() {
        // lyricsMatchCurrentTrack()：切歌后歌词时间轴还属于上一首时整块不画，否则桌面歌词会用
        // 新歌的进度去填涂旧歌的字。
        return CloudMusic.hasLiveTrack()
                && !CloudMusic.lyrics.isEmpty() && CloudMusic.lyricsMatchCurrentTrack();
    }

    /**
     * 灵动岛歌词桥（系统属性 {@code ncm.dynIslandLyrics}）。
     *
     * <p>这条属性本模组自己不读（留给外部工具/未来的岛内引擎），但以前是<b>每帧无条件</b>
     * 拼整行字符串 + {@code setProperty}——后者是同步方法还会触发属性监听。逐字高亮期间
     * 内容每帧都在变，去重只能省掉静止行那一部分；但按下分隔线（岛未开）时每帧都是
     * 同一个空串，去重后这条路径就是零分配。</p>
     */
    private final IslandText islandText = new IslandText();

    static final class IslandText {
        private LyricLine line;
        private long revision;
        private int index, split;
        private String text;

        String format(LyricLine current, float position, boolean plain) {
            int wordIndex = plain || current.words.isEmpty() ? -1 : currentWordIndex(current, position);
            int offset = 0;
            if (wordIndex >= 0) {
                LyricLine.Word word = current.words.get(wordIndex);
                double value = Math.max(0, Math.min(1, (position - word.timestamp) / (double) word.duration));
                int length = word.word.length();
                offset = value > 0 && length == 1 ? 1 : (int) (length * value);
            }
            long version = CloudMusic.lyricsRevision;
            if (revision == version && line == current && index == wordIndex && split == offset) return text;
            revision = version;
            StringBuilder out = new StringBuilder().append(EnumChatColor.WHITE);
            if (wordIndex < 0) {
                out.append(current.getLyric());
            } else {
                for (int i = 0; i < current.words.size(); i++) {
                    String word = current.words.get(i).word;
                    if (i == wordIndex) {
                        out.append(word, 0, offset).append(EnumChatColor.GRAY).append(word, offset, word.length());
                    } else out.append(word);
                }
            }
            line = current;
            index = wordIndex;
            split = offset;
            return text = out.toString();
        }
    }

    private static final String DYN_ISLAND_LYRICS_PROPERTY = "ncm.dynIslandLyrics";
    private static volatile String lastDynIslandLyrics = null;

    private static void setDynIslandLyrics(String value) {
        String previous = lastDynIslandLyrics;
        if (java.util.Objects.equals(previous, value)) return;
        lastDynIslandLyrics = value;
        System.setProperty(DYN_ISLAND_LYRICS_PROPERTY, value);
    }

    private void handleSingleLineMode(boolean shouldNotDisplayOtherLyrics) {
        if (shouldNotDisplayOtherLyrics && CloudMusic.currentLyric == null) {
            if (!CloudMusic.lyrics.isEmpty()) {
                CloudMusic.currentLyric = CloudMusic.lyrics.get(0);
            }
        }
    }

    private int lastCurrentIndex = -1;

    private void renderAllLyrics(boolean singleLineMode, float songProgress) {
        synchronized (CloudMusic.lyrics) {
            this.currentBlockOverflows = false;
            if (CloudMusic.lyrics.isEmpty()) {
                return;
            }

            LyricLine current = CloudMusic.currentLyric;
            int currentIndex = lastCurrentIndex;
            if (currentIndex < 0 || currentIndex >= CloudMusic.lyrics.size()
                    || CloudMusic.lyrics.get(currentIndex) != current) {
                lastCurrentIndex = currentIndex = CloudMusic.lyrics.indexOf(current);
            }
            if (currentIndex < 0) return;

            // 对唱组同时居中；单行模式只隐藏组外的歌词。
            int groupStart = LyricDuetGroups.groupStart(CloudMusic.lyrics, currentIndex);
            int groupEnd = LyricDuetGroups.groupEnd(CloudMusic.lyrics, currentIndex);
            int groupSize = groupEnd - groupStart + 1;

            if (osdLayoutCache == null || !osdLayoutCache.matches(getContentWidth())) {
                osdLayoutCache = new LayoutCache(getContentWidth());
            }
            LyricLayout[] groupLayouts = osdLayoutCache.groupBuffer(groupSize);
            for (int i = 0; i < groupSize; i++) {
                groupLayouts[i] = createLyricLayout(CloudMusic.lyrics.get(groupStart + i));
            }
            double blockHeight = measureBlockHeight(groupLayouts);

            double viewportTop = wpsInterface.getY();
            double viewportHeight = wpsInterface.getHeight();
            double viewportBottom = viewportTop + viewportHeight;

            /*
             * 对唱把"当前行"从一行变成两三行，块高很容易超过 HUD 高度：两行各自折行、各自还带一行
             * 译文。块高一旦超过视口，居中摆放会让首行顶端和末行底端同时落在 stencil 之外，再加上
             * calculateEdgeAlpha 会把贴边的行淡到 0（alpha <= .01 直接不画），表现就是"对唱溢出、
             * 有一行整行不见了"。
             *
             * 第一级：丢掉这一组的译文（原文优先）。译文本来就是辅助信息，比整行原文消失好得多。
             * 第二级：仍然放不下就把块顶对齐到视口顶部（而不是让它跑到视口上方），并给这一组的行
             *        一个不透明度下限，保证两位歌手的行都还看得见。
             */
            if (blockHeight > viewportHeight && groupSize > 1 && osdLayoutCache.secondaryEnabled) {
                for (int i = 0; i < groupSize; i++) {
                    groupLayouts[i] = groupLayouts[i].withoutSecondary();
                }
                blockHeight = measureBlockHeight(groupLayouts);
            }
            this.currentBlockOverflows = blockHeight > viewportHeight;

            double blockTop = this.currentBlockOverflows
                    ? viewportTop
                    : viewportTop + (viewportHeight - blockHeight) * .5;

            double fadePadding = singleLineMode ? 0 : getEdgeFadeSize();
            double y = blockTop;
            if (!singleLineMode) {
                for (int i = groupStart - 1; i >= 0; i--) {
                    LyricLine line = CloudMusic.lyrics.get(i);
                    LyricLayout layout = createLyricLayout(line);
                    y -= layout.rowHeight;
                    if (y + layout.visualHeight < viewportTop - fadePadding) break;
                    renderLyricLine(line, false, y, layout, songProgress);
                }
            }

            y = blockTop;
            for (int i = 0; i < groupSize; i++) {
                renderLyricLine(CloudMusic.lyrics.get(groupStart + i), true, y,
                        groupLayouts[i], songProgress);
                y += groupLayouts[i].rowHeight;
            }

            if (singleLineMode) return;
            for (int i = groupEnd + 1; i < CloudMusic.lyrics.size(); i++) {
                if (y > viewportBottom + fadePadding) {
                    break;
                }
                LyricLine line = CloudMusic.lyrics.get(i);
                LyricLayout layout = createLyricLayout(line);
                renderLyricLine(line, false, y, layout, songProgress);
                y += layout.rowHeight;
            }
        }
    }

    private void renderLyricLine(LyricLine line, boolean isCurrent,
                                 double targetY, LyricLayout layout, float songProgress) {
        double animatedY = updateLineY(line, targetY);
        double edgeAlpha = calculateEdgeAlpha(animatedY, layout.visualHeight);
        if (isCurrent && this.currentBlockOverflows) {
            // 块比 HUD 还高时，靠边那一行的中心必然落在淡出带里，边缘淡出会把它整行淡到不画。
            // 对唱段落里那就是"另一位歌手的整句消失"，比让它半透明地挤在边上糟糕得多。
            edgeAlpha = Math.max(edgeAlpha, MIN_OVERFLOW_BLOCK_ALPHA);
        }
        if (edgeAlpha <= .01) {
            return;
        }

        updateLyricAnimation(line, isCurrent, edgeAlpha);
        renderLyricText(line, animatedY, edgeAlpha, isCurrent, layout, songProgress);
    }

    private final LyricViewState<LyricViewState.Row> lyricRows = new LyricViewState<>(LyricViewState.Row::new);

    private double updateLineY(LyricLine line, double targetY) {
        var row = lyricRows.row(line);
        double resetDistance = Math.max(wpsInterface.getHeight() * 1.5, 160.0);
        if (row.offsetY == Double.MIN_VALUE || Math.abs(row.offsetY - targetY) > resetDistance) {
            row.offsetY = targetY;
        } else if (this.graceScroll.getValue()) {
            float follow = 0.35f - HudConfig.scrollSmoothness * 0.26f;
            row.offsetY = Interpolations.interpolate(row.offsetY, targetY, follow);
        } else {
            row.offsetY = targetY;
        }
        if (Math.abs(row.offsetY - targetY) > .01) scrollingLines = true;
        return row.offsetY;
    }

    private double calculateEdgeAlpha(double y, double visualHeight) {
        if (!HudConfig.lyricEdgeFadeEnabled) {
            return 1.0;
        }
        double top = wpsInterface.getY();
        double bottom = top + wpsInterface.getHeight();
        double center = y + visualHeight * .5;
        double distanceToEdge = Math.min(center - top, bottom - center);
        double progress = Math.max(0.0, Math.min(1.0, distanceToEdge / getEdgeFadeSize()));
        return progress * progress * (3.0 - 2.0 * progress);
    }

    private double getEdgeFadeSize() {
        return Math.max(6.0, Math.min(HudConfig.edgeFadeSize, wpsInterface.getHeight() * .48));
    }

    /**
     * 当前歌词块（对唱时是整组）是否高于 HUD 视口。
     *
     * <p>为真时块顶对齐视口顶部，并且这一组的行不允许被边缘淡出吃掉。用字段而不是给
     * {@link #renderLyricLine} 加参数：只有当前组需要这个下限。渲染只在渲染线程上
     * 发生，每帧在 {@link #renderAllLyrics} 开头重置。</p>
     */
    private boolean currentBlockOverflows;

    /**
     * 一组行叠起来的可视高度。
     *
     * <p>最后一行只贡献字形高度：它后面那段行距不属于眼睛读到的"块"。</p>
     */
    private static double measureBlockHeight(LyricLayout[] layouts) {
        double height = 0.0;
        double advance = 0.0;
        for (LyricLayout layout : layouts) {
            height = advance + layout.visualHeight;
            advance += layout.rowHeight;
        }
        return height;
    }

    /** 同帧所有行共用一套布局条件。换字体时即便度量版本碰巧相同，也不能复用旧行。 */
    private static final int OSD_LAYOUT_CACHE_LIMIT = 64;
    private LayoutCache osdLayoutCache;

    private static final class LayoutCache extends java.util.LinkedHashMap<LyricLine, LyricLayout> {
        final long revision = CloudMusic.lyricsRevision;
        final int widthBucket;
        final CFontRenderer main = getFontRenderer(), small = getSmallFontRenderer();
        final long mainRevision = main.metricsRevision(), smallRevision = small.metricsRevision();
        final int normalSpacingBits = Float.floatToIntBits(HudConfig.normalLineSpacing);
        final boolean secondaryEnabled = hasSecondaryLyrics();
        final boolean romanizationEnabled = romanizationEnabled();
        private LyricLayout[] group = new LyricLayout[1];

        LayoutCache(double width) {
            super(32, .75f, true);
            widthBucket = (int) Math.round(width);
        }

        private static boolean romanizationEnabled() {
            return MuoniumPlayerExtension.getInstance().musicLyrics.showRoman.getValue();
        }

        boolean matches(double width) {
            return revision == CloudMusic.lyricsRevision && widthBucket == (int) Math.round(width)
                    && main == getFontRenderer() && small == getSmallFontRenderer()
                    && mainRevision == main.metricsRevision() && smallRevision == small.metricsRevision()
                    && normalSpacingBits == Float.floatToIntBits(HudConfig.normalLineSpacing)
                    && secondaryEnabled == hasSecondaryLyrics() && romanizationEnabled == romanizationEnabled();
        }

        LyricLayout[] groupBuffer(int count) {
            // 异常大的对唱组只借用一帧，避免它在缓存之外长期持有整首歌。
            if (count > OSD_LAYOUT_CACHE_LIMIT) return new LyricLayout[count];
            if (group.length != count) group = new LyricLayout[count];
            return group;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<LyricLine, LyricLayout> eldest) {
            return size() > OSD_LAYOUT_CACHE_LIMIT;
        }
    }

    private LyricLayout createLyricLayout(LyricLine line) {
        LyricLayout cached = osdLayoutCache.get(line);
        if (cached != null) return cached;
        // 只有真实的逐字时间戳可以进入 KTV 渲染器。普通 LRC 在解析后
        // 可能携带词元，但没有时长时每个词元会同时解析，
        // 会错误地将整行重新着色。
        KaraokeLayoutBuilder.Layout karaokeLayout = line.hasTimedWords() ? createKaraokeLayout(line) : null;
        String[] primaryLines = karaokeLayout == null
                ? fitText(getFontRenderer(), line.getLyric()) : karaokeLayout.primaryLines;
        String secondaryLyric = osdLayoutCache.secondaryEnabled ? getSecondaryLyrics(line) : "";
        String[] secondaryLines = secondaryLyric.isEmpty()
                ? LyricLayout.NO_LINES : fitText(getSmallFontRenderer(), secondaryLyric);
        LyricLayout layout = new LyricLayout(primaryLines, secondaryLines, karaokeLayout);
        osdLayoutCache.put(line, layout);
        return layout;
    }

    /**
     * 保留每个 YRC 词的时序，同时生成与 HUD 相同的响应式物理行。
     * 比 HUD 更宽的词被拆分为带时序的片段，
     * 因此在调整组件大小时 KTV 高亮永远不会溢出。
     */
    private KaraokeLayoutBuilder.Layout createKaraokeLayout(LyricLine line) {
        return KaraokeLayoutBuilder.build(getFontRenderer(), line, getContentWidth());
    }

    private String[] fitText(CFontRenderer font, String text) {
        return KaraokeLayoutBuilder.fitText(font, text, getContentWidth());
    }
    private double getContentWidth() {
        return Math.max(40.0, wpsInterface.getWidth() - CONTENT_HORIZONTAL_PADDING * 2.0);
    }

    private double getContentLeft() {
        return wpsInterface.getX() + CONTENT_HORIZONTAL_PADDING;
    }
    private void updateLyricAnimation(LyricLine line, boolean isCurrent, double edgeAlpha) {
        float idleAlpha = (float) (HudConfig.normalOpacity * (.72 + .28 * edgeAlpha));
        var row = lyricRows.row(line);
        row.lineAlpha = Interpolations.interpolate(
                row.lineAlpha,
                isCurrent ? 1f : idleAlpha,
                isCurrent ? .14f : .10f
        );
    }

    /**
     * 正在绘制的这一行的对齐覆盖。对唱行左右分列时为 {@code "Left"} / {@code "Right"}，
     * 其余行为 {@code null}（沿用用户在配置里选的对齐方式，行为与改动前完全一致）。
     *
     * <p>用字段而不是给下游一串方法都加参数：OSD 的对齐值在 KTV 逐字、整行文本、译文三条
     * 绘制路径里各取一次，而这三条路径下游都拿不到 {@link LyricLine}。渲染只在渲染线程上发生，
     * 且在 {@link #renderLyricText} 里成对设置/清除，不存在跨行泄漏。</p>
     */
    private String duetAlignOverride;

    /** 本帧应当使用的对齐方式。 */
    private String activeAlignMode() {
        // 对唱行仍然按段左右分列；其余行读共享的桌面歌词对齐设置。
        return duetAlignOverride != null ? duetAlignOverride : DesktopLyricSetting.modeName();
    }

    /**
     * 对唱行的对齐覆盖：偶数序号偏左、奇数序号偏右；独唱行返回 null。
     *
     * <p>返回的仍然是 {@code "Left"} / {@code "Right"}，真正偏多少由 {@link #applyDuetSpread}
     * 按配置往中间收，所以这里不需要知道分列幅度。</p>
     */
    private static String duetAlignMode(LyricLine line) {
        if (line == null || line.duetSlot < 0) return null;
        return LyricDuetGroups.rightAligned(line.duetSlot) ? "Right" : "Left";
    }

    private void renderLyricText(LyricLine line, double y, double visibilityAlpha,
                                 boolean isCurrent, LyricLayout layout,
                                 float songProgress) {
        // KaraokeLayout 仅从解析的逐字时序创建。只要该时序可用，
        // 当前 OSD 行必须使用唯一的 KTV 渲染器；可选的旧效果
        // 绝不能替代其从左到右的填充。
        boolean useKaraoke = isCurrent && layout.karaokeLayout != null;
        int effectAlpha = (int) (255 * lyricRows.row(line).lineAlpha * visibilityAlpha);

        // 对唱段落：两位歌手同时在唱，两行分别偏左、偏右，一眼能分出这一句是谁的。
        // 偏移幅度由 HudConfig.osdDuetSpread 决定（见 applyDuetSpread），默认往中间收一些。
        this.duetAlignOverride = duetAlignMode(line);
        try {
            if (useKaraoke) {
                // 基础文字、辉光、模板裁剪和移动高亮必须共享同一个变换。
                // 否则当前行缩放会使着色层偏离字形。
                renderKaraokeBlock(layout, y, songProgress, effectAlpha);
            } else {
                // 当前色只留给逐字前景；普通整行和翻译始终使用基础色。
                renderWrapped(layout.primaryLines, y, getBaseLyricColor(effectAlpha), isCurrent,
                        getFontRenderer(), PRIMARY_LINE_SPACING);
            }

            if (layout.secondaryLines.length > 0) {
                int secondaryAlpha = (int) (255 * lyricRows.row(line).lineAlpha * visibilityAlpha
                        * HudConfig.secondaryOpacity);
                double secondaryY = y + layout.primaryVisualHeight
                        + PRIMARY_TO_SECONDARY_SPACING;
                renderWrapped(layout.secondaryLines, secondaryY, getBaseLyricColor(secondaryAlpha), isCurrent,
                        getSmallFontRenderer(), SECONDARY_LINE_SPACING);
            }
        } finally {
            this.duetAlignOverride = null;
        }
    }

    /*
     * ===== 当前行缩放必须留在裁剪框内 =====
     *
     * onRender 里那层 stencil 只覆盖 [widgetX - 2, widgetX + width + 2]，而内容区还要各让出
     * CONTENT_HORIZONTAL_PADDING(12)，所以内容区外侧只剩十来个逻辑像素的余量。
     *
     * 「当前行缩放」(currentLineScale 0.95~1.16) 是绕某个锚点等比放大的，放大量 = 块宽 ×
     * (倍率-1)。原来的锚点是内容区中心 / 文本自身中心：
     *   · 居中对齐的行本来就落在中间，放大量向两侧各分一半，勉强还在余量里；
     *   · <b>对唱行被强制贴左或贴右</b>，放大量全部落到同一侧。HUD 宽度 900 时内容区 876，
     *     倍率 1.16 就是 70 像素的单侧外扩，远超余量 —— 表现正是"对唱行溢出、外侧的字不显示"。
     *
     * 修法与全屏歌词页一致（LyricsPanelGeometry.clampScaleAnchorX）：先把倍率夹到"放大后仍装得下"
     * 的上限，再把锚点夹到能让整块完整留在裁剪框内的区间。贴边的行只向内侧生长，居中的行行为不变。
     */

    /** stencil 裁剪框的左边界，内缩 1 像素留给字形抗锯齿。 */
    private double clipLeftBound() {
        return wpsInterface.getX() - 1.0;
    }

    /** stencil 裁剪框的右边界，内缩 1 像素。 */
    private double clipRightBound() {
        return wpsInterface.getX() + wpsInterface.getWidth() + 3.0;
    }

    /** 放大后仍能整块留在裁剪框内的最大倍率；永不小于 1，也永不放大原本要缩小的行。 */
    private double clampScaleToClip(double blockWidth, double scale) {
        return KaraokeAnimationMath.clampScaleToWidth(blockWidth, scale,
                clipRightBound() - clipLeftBound());
    }

    private double clampScaleAnchorX(double blockLeft, double blockWidth, double scale) {
        return LyricsPanelGeometry.clampScaleAnchorX(blockLeft, blockWidth, scale,
                clipLeftBound(), clipRightBound());
    }

    private void renderKaraokeBlock(LyricLayout layout, double y,
                                     float songProgress, int effectAlpha) {
        LyricVisualStyle visualStyle = getLyricVisualStyle(true);
        KaraokeLayoutBuilder.Layout karaoke = layout.karaokeLayout;
        int rows = karaoke.primaryLines.length;
        if (karaokeLineLeft.length < rows) karaokeLineLeft = new double[rows];
        String align = activeAlignMode();
        double blockLeft = Double.POSITIVE_INFINITY, right = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < rows; i++) {
            double advance = karaoke.lineAdvance(i);
            double left = alignmentX(advance, align);
            karaokeLineLeft[i] = left;
            blockLeft = Math.min(blockLeft, left);
            right = Math.max(right, left + advance);
        }
        double blockWidth = Math.max(0, right - blockLeft);
        double scale = clampScaleToClip(blockWidth, visualStyle.scale);
        visualStyle = visualStyle.withScale(scale);

        double centerX = clampScaleAnchorX(blockLeft, blockWidth, scale);
        double centerY = y + layout.primaryVisualHeight * .5;

        api.getGLStateManager().pushMatrix();
        try {
            scaleAtPos(centerX, centerY, scale);
            renderKaraokeCharacters(karaoke, y, songProgress, effectAlpha, visualStyle);
        } finally {
            api.getGLStateManager().popMatrix();
        }
    }

    /** 合成与逐字回退共享同一次布局和计时。中途合成失败仍从下一帧起整行回退。 */
    private void renderKaraokeCharacters(KaraokeLayoutBuilder.Layout layout, double y, float songProgress,
                                         int effectAlpha, LyricVisualStyle style) {
        boolean fallback = KaraokeTextCompositor.isUnavailable();
        int baseColor = getBaseLyricColor((int) (effectAlpha * .70f));
        int highlightColor = getCurrentLyricColor(effectAlpha);
        double lineStride = getFontRenderer().getHeight() + PRIMARY_LINE_SPACING;
        double featherLimit = fallback ? Math.min(Math.max(1.5, HudConfig.osdKaraokeTransitionWidth),
                Math.max(1.5, getFontRenderer().getFontHeight() * .42)) : 0;
        boolean batch = !fallback && !editorPreviewActive && HudTextRuns.enabled();
        try (var words = CompositionLyrics.words(songProgress)) {
            if (words != null && HudFrameClock.active() && !editorPreviewActive) {
                var font = getFontRenderer();
                words.style(CloudMusic.lyricsRevision, font, font.metricsRevision(), baseColor, highlightColor,
                        shadow.getValue(), HudConfig.osdKaraokeEmphasisEnabled ? style.glowStrength : 0,
                        HudConfig.lyricGlowSpread);
            }
            for (int i = 0, size = layout.segments.size(); i < size; i++) {
                KaraokeLayoutBuilder.Segment segment = layout.segments.get(i);
                double x = karaokeLineLeft[segment.lineIndex] + segment.offsetX;
                double top = y + segment.lineIndex * lineStride;
                if (words != null) {
                    if (segment.width > .05 && words.near(segment.word.timestamp, segment.word.timestamp + segment.word.duration)
                            && deferWord(words, segment, x, top, baseColor, highlightColor, style)) continue;
                    words.flush();
                }
                double progress = segment.word.getProgress(songProgress);
                double front = segment.front(progress);
                if (batch && segment.width > .05 && (front == 0 || front == segment.width)) {
                    boolean lit = front == segment.width;
                    int end = i + 1;
                    while (end < size) {
                        var next = layout.segments.get(end);
                        if (next.lineIndex != segment.lineIndex || next.width <= .05
                                || words != null && words.near(next.word.timestamp, next.word.timestamp + next.word.duration))
                            break;
                        double where = next.front(next.word.getProgress(songProgress));
                        if (where != (lit ? next.width : 0)) break;
                        end++;
                    }
                    if (end - i >= 2) {
                        drawFixedWords(layout, i, end, top, lit ? highlightColor : baseColor, lit, style);
                        i = end - 1;
                        continue;
                    }
                }
                double timeline = progress * segment.totalCharacterCount;
                if (fallback) {
                    renderFallbackSegment(segment, x, top, front, timeline, Math.min(featherLimit, front),
                            baseColor, highlightColor, style);
                } else {
                    renderKaraokeSegment(segment, x, top, front, timeline, baseColor, highlightColor, style);
                }
            }
        }
    }

    private void drawFixedWords(KaraokeLayoutBuilder.Layout layout, int start, int end, double y, int color,
                                boolean lit, LyricVisualStyle style) {
        var first = layout.segments.get(start);
        var last = layout.segments.get(end - 1);
        double left = karaokeLineLeft[first.lineIndex];
        double width = last.offsetX + last.width - first.offsetX;
        boolean glowing = lit && HudConfig.osdKaraokeEmphasisEnabled && style.glowStrength > .004;
        boolean hit = HudTextRuns.draw(layout, start, end, getFontRenderer(), color, left + first.offsetX,
                y, width, shadow.getValue(), glowing ? style.glowStrength : 0, HudConfig.lyricGlowSpread,
                () -> paintFixedWords(layout, start, end, left, 2, color, glowing, style),
                i -> layout.segments.get(i).text, i -> left + layout.segments.get(i).offsetX);
        if (!hit) paintFixedWords(layout, start, end, left, y, color, glowing, style);
    }

    private void paintFixedWords(KaraokeLayoutBuilder.Layout layout, int start, int end, double left, double y,
                                 int color, boolean glowing, LyricVisualStyle style) {
        for (int i = start; i < end; i++) {
            var part = layout.segments.get(i);
            double x = left + part.offsetX;
            if (glowing) drawKaraokeSegmentGlow(part.text, x, y, color, style, 1);
            bigFrString(part.text, x, y, color);
        }
    }

    private boolean deferWord(CompositionLyrics.Words words, KaraokeLayoutBuilder.Segment segment, double x, double top,
                              int base, int lit, LyricVisualStyle style) {
        double height = getFontRenderer().getFontHeight();
        double pad = karaokeGlowPadding(style) + 6;
        double startX = x - segment.wordOffset;
        var span = new CompositionLyrics.Span(segment.word.timestamp, segment.word.timestamp + segment.word.duration,
                startX, startX + segment.wordWidth);
        var area = io.github.humbleui.types.Rect.makeXYWH((float)(x - pad), (float)(top - pad),
                (float)(segment.width + 2 * pad), (float)(height + 2 * pad));
        double feather = KaraokeAnimationMath.maskGradientWidth(HudConfig.osdKaraokeTransitionWidth,
                height, segment.width);
        double pulse = HudConfig.osdKaraokeEmphasisEnabled
                ? Math.min(.15, Math.max(0, HudConfig.osdKaraokePulseStrength)) : 0;
        if (words.reusesInk()) {
            var fixed = io.github.humbleui.types.Rect.makeXYWH((float)(x - pad), (float)(2 - pad),
                    (float)(segment.width + 2 * pad), (float)(height + 2 * pad));
            return words.cached(segment, span, area, fixed, x, top, segment.width, top + height * .5, feather, pulse,
                    () -> bigFrString(segment.text, x, 2, base), () -> {
                        drawKaraokeSegmentGlow(segment.text, x, 2, lit, style, 1.0);
                        bigFrString(segment.text, x, 2, lit);
                    });
        }
        return words.add(span, area, x, segment.width, top + height * .5, feather, pulse,
                () -> bigFrString(segment.text, x, top, base), () -> {
                    drawKaraokeSegmentGlow(segment.text, x, top, lit, style, 1.0);
                    bigFrString(segment.text, x, top, lit);
                });
    }

    /**
     * 画一个字词：未唱 / 正在唱 / 已唱完三种状态各自只有必要的那几次绘制。
     *
     * <p>逐字放大在这里是「按字词鼓一下」：倍率与锚点在进入之前一次算好，本字词的未唱底色层和
     * 已唱合成层共用同一份变换。以前是每个字各自绕自身中心放大，遮罩与字形分属两份不同的变换，
     * 于是既有重影又在已唱/未唱交界处脱节。布局推进量仍是未放大的，换行不会抖动。</p>
     */
    private void renderKaraokeSegment(KaraokeLayoutBuilder.Segment segment, double x, double y,
                                      double front, double characterTimeline,
                                      int baseColor, int highlightColor,
                                      LyricVisualStyle visualStyle) {
        if (segment.width <= .05) {
            return;
        }

        double progress = front / segment.width;
        boolean sung = front >= segment.width - .02;
        boolean unsung = front <= .02;

        boolean pulseEnabled = progress > 0 && progress < 1 && HudConfig.osdKaraokeEmphasisEnabled
                && HudConfig.osdKaraokePulseStrength > .001f;
        // 唱到这个字词的一瞬间鼓一下，唱完立刻回到 1.0 倍：长期停在一个非整数倍率上会让字形
        // 一直处于重采样状态（字形图集是按 2 倍超采样、精确 0.5 倍缩小来保证锐利的）。
        double pulse = pulseEnabled ? Math.sin(Math.PI * smoothStep(progress)) : 0.0;
        double scale = 1.0 + Math.min(.15, Math.max(0.0, HudConfig.osdKaraokePulseStrength)) * pulse;
        boolean scaled = scale > 1.0005;
        if (scaled) api.getGLStateManager().pushMatrix();
        try {
            if (scaled) {
                // 不取整字高，避免缩放锚点与遮罩错开半像素。
                scaleAtPos(x + segment.width * .5, y + getFontRenderer().getFontHeight() * .5, scale);
            }
            if (!sung) {
                // 唱完的字词不再画未唱底色：底色与激活色不同时，抗锯齿边缘会透出一圈底色（描边感）。
                bigFrString(segment.text, x, y, baseColor);
            }

            if (sung) {
                // 已经唱完，不需要遮罩：整段一次光晕 + 一次字形，一共两次绘制。
                drawKaraokeSegmentGlow(segment.text, x, y, highlightColor, visualStyle, 1.0);
                bigFrString(segment.text, x, y, highlightColor);
            } else if (!unsung
                    && !compositeKaraokeSegment(segment, x, y, front, characterTimeline,
                            highlightColor, visualStyle)) {
                // 离屏路径在当前显卡/Mod 组合下不可用：这一帧用单次 scissor 硬边填涂顶一下，
                // 下一帧起 isUnavailable() 为真，整体回到原来的逐条羽化画法。
                renderKaraokeLayer(segment.text, x, y, 0.0, front, highlightColor);
            }
        } finally {
            if (scaled) {
                api.getGLStateManager().popMatrix();
            }
        }
    }

    /**
     * 把正在唱的字词合成到屏幕上。
     *
     * @return {@code false} 表示离屏路径不可用，调用方需要兜底
     */
    private boolean compositeKaraokeSegment(KaraokeLayoutBuilder.Segment segment, double x, double y,
                                            double front, double characterTimeline,
                                            int highlightColor, LyricVisualStyle visualStyle) {
        final int glowPad = karaokeGlowPadding(visualStyle);
        int logicalWidth = KaraokeAnimationMath.alignTextureSize(segment.width + glowPad * 2 + 2.0, 8);
        int logicalHeight = KaraokeAnimationMath.alignTextureSize(
                getFontRenderer().getFontHeight() + 6.0 + glowPad * 2, 4);
        double gradientWidth = KaraokeAnimationMath.maskGradientWidth(HudConfig.osdKaraokeTransitionWidth,
                getFontRenderer().getFontHeight(), segment.width);
        // 遮罩整体右移 glowPad（与 base 纹理里的字形同步），左侧那段留白一并放行，
        // 否则字词最左边那个字向左扩散的光晕会被遮罩切掉。
        double solidRight = glowPad + KaraokeAnimationMath.maskSolidRight(front, gradientWidth);
        double frontRight = glowPad + Math.max(0.0, front);

        /*
         * CFontRenderer.drawString 内部先 y -= 2 再 scale(0.5)，所以字形墨迹的顶端在 y - 2。
         * 要让墨迹顶端落在纹理内的 glowPad 处，drawString 的 y 就得是 glowPad + 2；
         * 对应地，合成四边形的左上角要反向平移到 (x - glowPad, y - 2 - glowPad)。
         */
        return KaraokeTextCompositor.composite(x - glowPad, y - 2.0 - glowPad,
                logicalWidth, logicalHeight, solidRight, frontRight,
                () -> paintKaraokeSegmentInk(segment, glowPad, glowPad + 2.0, characterTimeline,
                        highlightColor, visualStyle));
    }

    /**
     * 在离屏纹理里画字词的墨迹：逐字亮起的光晕 + 一次整段字形。
     *
     * <p>字形只画一遍（而不是逐字画）：{@code drawString} 自带 kerning，逐字画会丢掉字距并沿行
     * 累积偏移，最终让字形与遮罩错开。光晕则必须逐字画，因为它的亮度只跟"这个字已经唱了多久"
     * 有关；它和字形一起进 base 纹理，最终被同一张遮罩裁掉未唱的部分，所以光晕是随着填涂前沿
     * 一个字一个字亮起来的。</p>
     */
    private void paintKaraokeSegmentInk(KaraokeLayoutBuilder.Segment segment, double originX,
                                        double originY, double characterTimeline,
                                        int highlightColor, LyricVisualStyle visualStyle) {
        if (HudConfig.osdKaraokeEmphasisEnabled && visualStyle.glowStrength > .004
                && RGBA.alpha(highlightColor) > 0) {
            LyricWordRun run = segment.characters(getFontRenderer());
            for (int i = 0; i < run.glyphs.length; i++) {
                double progress = getCharacterKaraokeProgress(characterTimeline, segment.characterOffset + i);
                drawKaraokeSegmentGlow(run.glyphs[i], originX + run.offsets[i], originY,
                        highlightColor, visualStyle, progress);
            }
        }
        // 墨迹保持整段绘制，不能把逐字光晕的位置当成字形排版。
        getFontRenderer().paintLabel(segment.text, originX, originY, highlightColor, false);
    }

    /**
     * 离屏纹理四周需要留出的发光留白。
     *
     * <p>光晕是围绕字形向外扩的，不留白就会被纹理边界切成一个方块。留白必须是整数，这样
     * 合成四边形与纹理仍然一一对应。发光完全关闭时留 1 像素，只为避免最外圈的抗锯齿被纹理
     * 边界和线性过滤啃掉。</p>
     *
     * <p>留白直接问 {@link TextGlow#padding}，不再自己按环半径反推：高斯的 sigma 由字号和扩散
     * 倍率决定，比原先那套偏移半径大得多（默认口径下 11px vs 8px），照旧公式算会把光晕削成方块。</p>
     */
    private int karaokeGlowPadding(LyricVisualStyle visualStyle) {
        if (!HudConfig.osdKaraokeEmphasisEnabled || visualStyle.glowStrength <= .004) {
            return 1;
        }
        return Math.max(1, TextGlow.padding(getFontRenderer(), HudConfig.lyricGlowSpread));
    }

    /**
     * 一个字（或整段）的光晕，亮度只取决于它已经唱了多久。
     *
     * <p>原来这里按「发光 / 晕染 / 发光半径」三个滑块各算一到两圈偏移环。画法换成真高斯之后
     * 那套半径就成了错的口径：最内圈折算出来只有 σ≈0.5px，比一个像素还小，于是「发光程度」
     * 从 0 拉到 1 肉眼没有任何区别（同时它的 alpha 在半程就被补偿系数顶到饱和），
     * 真正看得见的那点光全部来自「晕染」那两圈。</p>
     *
     * <p>现在整条链路只有一个强度 + 一个扩散，三层 sigma 由 {@link TextGlow} 按字号推出，
     * 和全屏歌词页完全同一个口径。</p>
     */
    private void drawKaraokeSegmentGlow(String text, double x, double y, int color,
                                        LyricVisualStyle visualStyle, double intensity) {
        if (!HudConfig.osdKaraokeEmphasisEnabled || RGBA.alpha(color) <= 0) {
            return;
        }
        double progress = Math.max(0.0, Math.min(1.0, intensity));
        double strength = visualStyle.glowStrength
                * (KARAOKE_GLOW_FLOOR + (1.0 - KARAOKE_GLOW_FLOOR) * progress);
        TextGlow.draw(getFontRenderer(), text, x, y, color & 0xFFFFFF,
                RGBA.alpha(color) / 255.0, strength, HudConfig.lyricGlowSpread);
    }

    /** 离屏合成不可用时，逐字使用同一个片段的前沿与羽化窗口。 */
    private void renderFallbackSegment(KaraokeLayoutBuilder.Segment segment, double x, double y,
                                       double front, double timeline, double featherWidth,
                                       int baseColor, int highlightColor, LyricVisualStyle style) {
        LyricWordRun run = segment.characters(getFontRenderer());
        for (int i = 0; i < run.glyphs.length; i++) {
            double offset = run.offsets[i];
            double progress = getCharacterKaraokeProgress(timeline, segment.characterOffset + i);
            renderKaraokeCharacter(run.glyphs[i], x + offset, y, run.width(i), front - offset,
                    featherWidth, progress, baseColor, highlightColor, style);
        }
    }

    /**
     * 单个字的完整绘制：一次未唱底色 + 一次裁剪过的已唱高亮，两者共用同一个逐字缩放矩阵。
     *
     * @param front        填涂前沿相对本字左边缘的位置，可能为负（还没到）或大于字宽（已唱完）
     * @param featherWidth 羽化窗口宽度，按整个片段的前沿计算，允许跨字边界
     */
    private void renderKaraokeCharacter(String character, double x, double y, double width,
                                        double front, double featherWidth, double characterProgress,
                                        int baseColor, int highlightColor,
                                        LyricVisualStyle visualStyle) {
        if (width <= .05) {
            return;
        }

        boolean emphasisEnabled = HudConfig.osdKaraokeEmphasisEnabled
                && HudConfig.osdKaraokePulseStrength > .001f;
        /*
         * 强调是"唱到这个字的一瞬间鼓一下"，而不是"唱过就一直保持放大"。
         *
         * 保持放大会让整段已唱文本长期停在一个非整数倍率上。字形图集是按 2 倍超采样、再以
         * 精确 0.5 倍缩小来保证锐利的，任何额外的非整数倍率都会重新采样成一团发虚的墨；而且
         * 每个字是绕自身中心放大的，放大后必然压到相邻字上，于是既模糊又带重影。改成脉冲后
         * 只有正在唱的那一个字被放大，唱完立刻回到 1.0 倍恢复锐利。
         */
        double emphasis = emphasisEnabled
                ? Math.sin(Math.PI * smoothStep(characterProgress))
                : 0.0;
        // 这一点放大量量化到 1/128，可以稳定 1.8.9 HUD 上的次像素采样。
        double requestedScale = 1.0
                + Math.min(.085, Math.max(0.0, HudConfig.osdKaraokePulseStrength)) * emphasis;
        double characterScale = Math.round(requestedScale * 128.0) / 128.0;
        boolean scaled = characterScale > 1.0005;

        if (scaled) {
            double centerX = x + width * .5;
            // 用 getFontHeight() 而不是取整过的 getHeight()：锚点偏离字形真实中心会让
            // 放大后的字形与裁剪框在纵向上错开半个像素。
            double centerY = y + getFontRenderer().getFontHeight() * .5;
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().translate(centerX, centerY, 0);
            api.getGLStateManager().scale(characterScale, characterScale, 1);
            api.getGLStateManager().translate(-centerX, -centerY, 0);
        }
        try {
            bigFrString(character, x, y, baseColor);
            renderKaraokeSweep(character, x, y, front, featherWidth, width,
                    highlightColor, visualStyle, emphasis);
        } finally {
            if (scaled) {
                api.getGLStateManager().popMatrix();
            }
        }
    }

    /**
     * 把本字已唱的部分画成实心 + 前沿羽化。羽化完全位于真实播放前沿的内侧，
     * 并且窗口是按整个片段算出来的，所以前沿的软边可以横跨字与字的边界。
     */
    private void renderKaraokeSweep(String text, double x, double y, double front,
                                    double featherWidth, double textWidth,
                                    int highlightColor, LyricVisualStyle visualStyle,
                                    double emphasis) {
        double paintedWidth = Math.min(front, textWidth);
        if (paintedWidth <= .05 || textWidth <= .05) {
            return;
        }

        // 光晕整段只画一次，裁剪到真实已唱区域。以前每条羽化带都自带一圈光晕(8 次偏移绘制)，
        // 十条就是八十次同字形叠加，前沿必然过曝糊成一团。
        renderKaraokeGlowLayer(text, x, y, 0.0, paintedWidth, highlightColor,
                .18 + .30 * emphasis, visualStyle);

        double solidRight = KaraokeAnimationMath.solidRight(front, featherWidth, textWidth);
        if (solidRight > .05) {
            renderKaraokeLayer(text, x, y, 0.0, solidRight, highlightColor);
        }
        if (featherWidth <= .01) {
            return;
        }

        // 羽化带条数按它在屏幕上真正占几个像素来定，避免亚像素窄条被取整撑开后互相重叠。
        int steps = KaraokeAnimationMath.featherSteps(featherWidth,
                karaokeScreenScale() * visualStyle.scale, KARAOKE_FEATHER_STEPS);
        double[] strip = featherStrip;
        for (int step = 0; step < steps; step++) {
            if (!KaraokeAnimationMath.featherStrip(front, featherWidth, textWidth,
                    step, steps, strip)) {
                continue;
            }
            double distanceBehindFront = 1.0 - step / (double) steps;
            double opacity = .16 + .84 * smoothStep(distanceBehindFront);
            renderKaraokeLayer(text, x, y, strip[0], strip[1],
                    multiplyAlpha(highlightColor, opacity));
        }
    }

    /** 一个逻辑单位在屏幕上对应几个像素：GUI 缩放 × 本 HUD 的缩放。 */
    private double karaokeScreenScale() {
        double hudScale = editorPreviewActive ? editorPreviewScale : HudConfig.lyricScale;
        return Math.max(.5, RenderSystem.getScaleFactor() * Math.max(.1, hudScale));
    }

    /**
     * 已唱高亮层的纵向裁剪范围。
     *
     * <p>{@code CFontRenderer.drawString} 内部先 {@code y -= 2} 再 {@code scale(0.5)}，因此一个
     * 字形实际占据 {@code [y - 2, y - 2 + fontHeight * 0.5]}，也就是
     * {@code [y - 2, y + getFontHeight() + 2.25]}。旧的裁剪框是
     * {@code [y - 1, y - 1 + getHeight() + 4]}——上边界比墨迹顶端低了一个逻辑像素，而且行高还被
     * {@code getHeight()} 向下取整过。结果是已唱高亮层的顶部被削平、未唱底色层却是完整的，
     * 两层叠在一起就表现为"KTV 染色显示不全"。这里按真实墨迹盒给出上下各约一像素的余量。</p>
     */
    private static final double KARAOKE_CLIP_TOP_OFFSET = -3.0;

    private double karaokeClipHeight() {
        return getFontRenderer().getFontHeight() + 7.0;
    }

    /** 只画光晕的一层，裁剪到给定区间。 */
    private void renderKaraokeGlowLayer(String text, double x, double y, double clipLeft,
                                        double clipRight, int color, double glowStrength,
                                        LyricVisualStyle visualStyle) {
        if (clipRight - clipLeft <= .05 || glowStrength <= .001) {
            return;
        }

        ScissorClipManager.begin(x + clipLeft, y + KARAOKE_CLIP_TOP_OFFSET,
                clipRight - clipLeft, karaokeClipHeight());
        try {
            renderKaraokeGlow(text, x, y, color, glowStrength, visualStyle);
        } finally {
            ScissorClipManager.end();
        }
    }

    private void renderKaraokeLayer(String text, double x, double y, double clipLeft,
                                     double clipRight, int color) {
        if (clipRight - clipLeft <= .05) {
            return;
        }

        /*
         * 不要在此使用嵌套模板。桌面 OSD 渲染到 Minecraft 的
         * 共享 HUD 帧缓冲区，OptiFine/其他 mod 的通道可能使模板附件
         * 或其测试状态不可用。在这种情况下，整个高亮词
         * 到达屏幕，看起来像瞬间的整行颜色切换。
         *
         * 投影裁剪矩形跟随当前 HUD 缩放矩阵，并与任何父裁剪矩形相交。
         * 因此它将辉光和字形绘制裁剪到实际移动的 KTV 填充宽度，
         * 而不改变外部视口裁剪或外部渲染状态。
         */
        ScissorClipManager.begin(x + clipLeft, y + KARAOKE_CLIP_TOP_OFFSET,
                clipRight - clipLeft, karaokeClipHeight());
        try {
            bigFrString(text, x, y, color);
        } finally {
            ScissorClipManager.end();
        }
    }

    /**
     * 离屏路径不可用时的兜底光晕。当前行的发光强度在进入这个分支之前就解析好了，
     * 所以原文和译文吃的是同一个滑块。
     *
     * <p>原来这里另外乘了一层「OSD 发光/晕染」的 accent 系数（{@code .35 + .65 * 滑块}）：
     * 同一件事被两个滑块相乘，而且 accent 有 35% 的下限——把「OSD发光程度」拉到 0 也关不掉。
     * 现在这两项已经删掉，强度只由当前行那一个滑块决定。</p>
     *
     * @param strength 这一帧的演唱进度形状（0~1），与配置无关
     */
    private void renderKaraokeGlow(String text, double x, double y, int color, double strength,
                                   LyricVisualStyle visualStyle) {
        if (!HudConfig.osdKaraokeEmphasisEnabled || strength <= .001 || RGBA.alpha(color) <= 0) {
            return;
        }
        TextGlow.draw(getFontRenderer(), text, x, y, color & 0xFFFFFF,
                RGBA.alpha(color) / 255.0,
                visualStyle.glowStrength * Math.min(1.0, strength), HudConfig.lyricGlowSpread);
    }

    private int multiplyAlpha(int color, double multiplier) {
        int alpha = (int) Math.max(0, Math.min(255, Math.round(RGBA.alpha(color) * multiplier)));
        return RGBA.color(color & 0xFFFFFF, alpha);
    }

    private double smoothStep(double value) {
        return KaraokeAnimationMath.smoothStep(value);
    }

    private double getCharacterKaraokeProgress(double characterTimeline, int characterIndex) {
        return KaraokeAnimationMath.characterProgress(characterTimeline, characterIndex,
                HudConfig.osdKaraokeSmoothing);
    }

    private void renderWrapped(String[] lines, double y, int color, boolean isCurrent,
                               CFontRenderer font, double spacing) {
        LyricVisualStyle style = getLyricVisualStyle(isCurrent);
        String align = activeAlignMode();
        double step = font.getHeight() + spacing;
        for (int i = 0; i < lines.length; i++) {
            String text = lines[i];
            double width = font.getStringWidthD(text);
            renderScaledText(text, alignmentX(width, align), y + i * step, color, font, width, style);
        }
    }

    /** 解析原文和翻译文字共享的当前/普通视觉配置。 */
    private LyricVisualStyle activeStyle, inactiveStyle;

    private LyricVisualStyle getLyricVisualStyle(boolean isCurrent) {
        double scale = isCurrent ? getCurrentLineScale() : HudConfig.normalScale;
        double strength = isCurrent
                ? (HudConfig.currentLyricEffectsEnabled ? HudConfig.currentGlowStrength : 0.0)
                : (HudConfig.normalLyricEffectsEnabled ? HudConfig.normalGlowStrength : 0.0);
        LyricVisualStyle previous = isCurrent ? activeStyle : inactiveStyle;
        if (previous != null && previous.scale == scale && previous.glowStrength == strength) return previous;
        LyricVisualStyle updated = new LyricVisualStyle(scale, strength);
        if (isCurrent) activeStyle = updated;
        else inactiveStyle = updated;
        return updated;
    }

    /**
     * 当前行只用配置里的固定倍率，不再叠正弦呼吸。
     *
     * <p>字形图集是 2 倍超采样再精确缩小 0.5 倍画出来的，只有整数倍率能一像素对一像素。
     * 呼吸让倍率每帧都是个不一样的非整数，当前行于是一直在重采样，看着就是持续发虚；
     * 而且它和 {@code clampScaleToClip} 打架——倍率一过裁剪上限就被夹住，呼吸到峰值那段
     * 直接卡平，动画本身也不完整。</p>
     */
    private double getCurrentLineScale() {
        return HudConfig.currentLineScale;
    }

    private void renderScaledText(String text, double x, double y, int color, CFontRenderer font,
                                  double textWidth, LyricVisualStyle style) {
        // 缩放锚点必须夹在裁剪框内，理由见 renderKaraokeBlock 上方的说明：贴边的行（对唱被强制
        // 贴左/贴右，译文跟随同一列）按自身中心放大时，放大量整份落到外侧，会被裁剪框切掉。
        double safeScale = clampScaleToClip(textWidth, style.scale);
        double centerX = clampScaleAnchorX(x, textWidth, safeScale);
        double centerY = y + font.getHeight() * .5;
        api.getGLStateManager().pushMatrix();
        api.getGLStateManager().translate(centerX, centerY, 0);
        api.getGLStateManager().scale(safeScale, safeScale, 1);
        api.getGLStateManager().translate(-centerX, -centerY, 0);
        try {
            renderTextGlow(font, text, x, y, color, style.glowStrength);
            font.paintLabel(text, x, y, color, this.shadow.getValue());
        } finally {
            api.getGLStateManager().popMatrix();
        }
    }

    /**
     * 非当前行 / 无逐字时间轴时的整行光晕。与 KTV 逐字光晕、全屏歌词页共用
     * {@link TextGlow} 的同一套三层 sigma，只是强度换成本行自己那一个滑块。
     *
     * <p>原来这里另算三圈偏移环（{@code .45 + r * .48} / {@code r * 1.35 + .8} /
     * {@code r * 2.15 + 1.2}）。那些半径是偏移距离而不是高斯 sigma，直接折算过来最内圈
     * 不到一个像素，「微光程度」滑块因此看不出效果。</p>
     */
    private void renderTextGlow(CFontRenderer font, String text, double x, double y, int color,
                                double glowStrength) {
        if (RGBA.alpha(color) <= 0 || glowStrength <= .001) {
            return;
        }
        TextGlow.draw(font, text, x, y, color & 0xFFFFFF, RGBA.alpha(color) / 255.0,
                glowStrength, HudConfig.lyricGlowSpread);
    }

    /**
     * HUD 编辑器拥有歌词外观的持久化。在绘制时从 HudConfig 解析颜色，
     * 使当前颜色选择器永远无法通过旧版 ClickGUI ColorValue 实例
     * 修改普通歌词颜色。
     *
     * <p>「颜色跟随封面」开着时改取封面调色板的主色（Blossom 样式不经过这里，
     * 它在 render 处分流时自带颜色参数，所以这个开关天然只对经典样式生效）。</p>
     */
    private int getBaseLyricColor(int alpha) {
        return getHudConfiguredColor(followCoverColor(HudConfig.lyricColorRgb, false), alpha);
    }

    /** 当前颜色专用于已裁剪的、定时的 KTV 前景字形。 */
    private int getCurrentLyricColor(int alpha) {
        return getHudConfiguredColor(followCoverColor(HudConfig.currentLyricColorRgb, true), alpha);
    }

    /**
     * 「桌面歌词颜色跟随封面」的取色闸。关着原样返回；开着时从 {@link CoverThemePalette}
     * 快照取最亮的颜色当基色 —— 桌面歌词浮在任何画面上，太暗的颜色会直接糊进背景里。
     * 当前行的 KTV 前景提亮一档，与未唱底色保持可辨的明度差（经典样式读色即所见）。
     * 调色板还没就绪（无歌/封面未解码）时回落玩家配置的颜色，不闪黑。
     */
    private static int followCoverColor(int fallbackArgb, boolean foreground) {
        if (!HudConfig.osdLyricColorFollowCover) return fallbackArgb;
        int[] palette = CoverThemePalette.snapshot();
        if (palette == null || palette.length == 0) return fallbackArgb;
        int best = -1;
        long bestLuma = -1;
        for (int argb : palette) {
            int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
            long luma = Math.round(r * 0.2126 + g * 0.7152 + b * 0.0722)
                    + (foreground ? 96 : 0);
            if (luma > bestLuma) {
                bestLuma = luma;
                best = argb;
            }
        }
        if (best < 0) return fallbackArgb;
        if (foreground) {
            // KTV 前景向白推 35%：封面整体偏暗时已唱部分仍读得出「正在唱到这里」。
            int r = (best >> 16) & 0xFF, g = (best >> 8) & 0xFF, b = best & 0xFF;
            r = Math.min(255, Math.round(r + (255 - r) * .35f));
            g = Math.min(255, Math.round(g + (255 - g) * .35f));
            b = Math.min(255, Math.round(b + (255 - b) * .35f));
            best = (r << 16) | (g << 8) | b;
        }
        return 0xFF000000 | best;
    }

    private int getHudConfiguredColor(int configuredArgb, int requestedAlpha) {
        int configuredAlpha = (configuredArgb >>> 24) & 0xFF;
        int combinedAlpha = (int) Math.max(0, Math.min(255,
                Math.round(Math.max(0, Math.min(255, requestedAlpha)) * configuredAlpha / 255.0)));
        return RGBA.color(configuredArgb & 0x00FFFFFF, combinedAlpha);
    }

    /**
     * 解析当前正在播放的定时词。保留此项用于灵动岛文字桥接
     * 和诊断；OSD 绘制本身使用上述逐码点 KTV 路径。
     */
    private static int currentWordIndex(LyricLine line, float songProgress) {
        for (int k = 0; k < line.words.size(); k++) {
            if (line.words.get(k).timestamp > songProgress) return Math.max(0, k - 1);
        }
        return line.words.size() - 1;
    }

    /**
     * 已知渲染宽度时的对齐起点。
     *
     * <p>KTV 逐字路径必须走这一版并传入{@link KaraokeLayoutBuilder.Layout#lineAdvance 行步进宽度}，
     * 不能用整行 {@code getStringWidthD}：后者含字间 kerning，而字词落点是逐词宽度累加出来的。
     * 右对齐时两个基准不一致，行尾就正好溢出这个差值。</p>
     */
    private double alignmentX(double textWidth, String alignMode) {
        switch (alignMode) {
            case "Left":
                return applyDuetSpread(getContentLeft(), textWidth);
            case "Center":
                return applyDuetSpread(getContentLeft() + (getContentWidth() - textWidth) * .5, textWidth);
            case "Right":
                return applyDuetSpread(getContentLeft() + getContentWidth() - textWidth, textWidth);
            default:
                throw new IllegalStateException("Unexpected value: " + alignMode);
        }
    }

    /**
     * 对唱行的横向收拢。
     *
     * <p>对唱段落原来是一行完全贴内容区左边缘、一行完全贴右边缘，在窄一点的 HUD 上两行之间空出
     * 一大块、读起来很突兀。这里把落点在「完全居中」和「完全贴边」之间按
     * {@link HudConfig#osdDuetSpread} 线性插值：{@code 1} 就是改动之前的贴边，{@code 0} 是两行都
     * 摆正中间（仍然分两行渲染），默认 {@code 0.55} 是往中间收一半多一点。</p>
     *
     * <p>做成插值而不是「贴边再往里缩固定像素」有两个原因：一是无论文本多宽、HUD 多窄，两个端点
     * 本身都在内容区里，插值结果必然也在内容区里，不会重新引入对唱行横向溢出；二是幅度与 HUD 宽度
     * 自动成比例，换个宽度不需要重新调参。</p>
     *
     * <p>只在 {@link #duetAlignOverride} 生效时才动。用户自己在配置里选了「靠左」/「靠右」的普通
     * 行照旧完全贴边——那是他明确要求的对齐方式，不该被这一项偷偷改掉。</p>
     */
    private double applyDuetSpread(double alignedX, double textWidth) {
        if (this.duetAlignOverride == null) return alignedX;
        double spread = Math.max(0.0, Math.min(1.0, HudConfig.osdDuetSpread));
        if (spread >= .9995) return alignedX;
        double centered = getContentLeft() + (getContentWidth() - textWidth) * .5;
        return centered + (alignedX - centered) * spread;
    }

    private void cleanupRender() {
        api.getGLStateManager().popMatrix();
        wpsInterface.setWidth(HudConfig.lyricWidth);
        wpsInterface.setHeight(HudConfig.lyricHeight);
    }

    /**
     * 主歌词和翻译歌词渲染共享的不可变已解析样式。
     *
     * <p>发光只剩一个强度。「晕染」和「发光半径」是八向偏移时代的两个旋钮，真高斯下
     * 前者就是同一束光的外层、后者由字号 × 扩散倍率推出，留着只会让三个滑块互相抵消。</p>
     */
    private static class LyricVisualStyle {
        final double scale;
        final double glowStrength;

        LyricVisualStyle(double scale, double glowStrength) {
            this.scale = scale;
            this.glowStrength = glowStrength;
        }

        /**
         * 换一个缩放倍率，其余项不变。
         *
         * <p>缩放倍率被裁剪框夹小之后，必须把夹过的那一份传给下游：逐条裁剪回退用它决定
         * 羽化条数，避免实际缩放与裁剪步长不一致。</p>
         */
        LyricVisualStyle withScale(double newScale) {
            return Math.abs(newScale - this.scale) < 1e-9 ? this
                    : new LyricVisualStyle(newScale, glowStrength);
        }
    }

    /** 响应式换行后一个逻辑歌词行的缓存几何数据。 */
    private static final class LyricLayout {
        static final String[] NO_LINES = new String[0];
        private LyricLayout compact;
        final String[] primaryLines;
        final String[] secondaryLines;
        final KaraokeLayoutBuilder.Layout karaokeLayout;
        final double primaryVisualHeight;
        final double visualHeight;
        final double rowHeight;

        LyricLayout(String[] primaryLines, String[] secondaryLines, KaraokeLayoutBuilder.Layout karaokeLayout) {
            this.primaryLines = primaryLines;
            this.secondaryLines = secondaryLines;
            this.karaokeLayout = karaokeLayout;

            double primaryLineHeight = getFontRenderer().getHeight();
            this.primaryVisualHeight = primaryLines.length * primaryLineHeight
                    + Math.max(0, primaryLines.length - 1) * PRIMARY_LINE_SPACING;

            double secondaryVisualHeight = 0;
            if (secondaryLines.length > 0) {
                double secondaryLineHeight = getSmallFontRenderer().getHeight();
                secondaryVisualHeight = secondaryLines.length * secondaryLineHeight
                        + Math.max(0, secondaryLines.length - 1) * SECONDARY_LINE_SPACING;
            }

            this.visualHeight = primaryVisualHeight + (secondaryLines.length > 0
                    ? PRIMARY_TO_SECONDARY_SPACING + secondaryVisualHeight : 0.0);
            this.rowHeight = visualHeight + HudConfig.normalLineSpacing;
        }

        LyricLayout withoutSecondary() {
            if (secondaryLines.length == 0) return this;
            // 只改变块高，原文折行、逐词时间轴和已量过的逐字宽度都不变。
            if (compact == null) compact = new LyricLayout(primaryLines, NO_LINES, karaokeLayout);
            return compact;
        }
    }

    private static CFontRenderer getFontRenderer() {
        return FontManager.pf28bold;
    }

    private static CFontRenderer getSmallFontRenderer() {
        return FontManager.pf18bold;
    }

    private void bigFrString(String text, double x, double y, int color) {
        getFontRenderer().paintLabel(text, x, y, color, this.shadow.getValue());
    }
}

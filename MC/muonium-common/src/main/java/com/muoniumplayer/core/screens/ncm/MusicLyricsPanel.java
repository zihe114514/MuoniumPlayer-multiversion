package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.lyrics.LyricDuetGroups;
import com.muoniumplayer.core.lyrics.LyricGraphemeTimeline;
import com.muoniumplayer.core.lyrics.LyricLine;
import com.muoniumplayer.automix.ui.AutomixCuePainter;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.screens.ncm.panels.PlaybackBarFrame;
import com.muoniumplayer.core.settings.TouchSettings;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.automix.ui.AutomixCueMarker;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.PlaybackPresentation;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.*;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.render.skija.SkijaEffects;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.compat.d3d12.CompositionPlayback;
import com.muoniumplayer.compat.d3d12.CompositionLyrics;
import com.muoniumplayer.core.rendering.texture.ITextureObject;
import com.muoniumplayer.core.rendering.ui.widgets.IconWidget;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.utils.cursor.CursorUtils;

import java.awt.*;
import java.util.Arrays;
import java.util.List;

/**
 */
public class MusicLyricsPanel implements SharedRenderingConstants, SharedConstants {
    private final LyricBrowse browse = new LyricBrowse();

    private Music outgoingTrack;
    private Music prevMusic;

    float alpha = 0f;
    boolean closing = false;
    /**
     * 退场时低于这个不透明度就不再绘制整层内容。
     *
     * <p>原来是 0.09：那时 {@code alpha} 走指数逼近、永远到不了 0，只能靠一个「肉眼分辨不出」的
     * 阈值提前收工。现在 {@code alpha} 由 {@link CoverHeroTransition} 的时钟给，退场末段本身就
     * 严格等于 0，于是这个常数退化成「已经全透明了就别再画」的守卫，贴着 0 取即可。
     *
     * <p>它也不再决定「什么时候算关掉」—— 那件事归 {@link #shouldClose()}，由转场时钟说话：
     * 接力封面要飞回控制栏，比这一层的内容消失得晚。</p>
     */
    private static final float CLOSE_ALPHA_EPSILON = 0.002f;

    /**
     * 封面在「没出声」时缩到最小。问 {@link CloudMusic#isAudibleNow()} 而不是
     * {@code player == null || player.isPausing()}：系统播放器镜像态下我们的音频引擎
     * 根本没参与，按旧写法封面会一直停在最小档。
     */
    double coverSize = CloudMusic.isAudibleNow() ? this.getCoverSizeMax() : this.getCoverSizeMin();
    float coverAlpha = 1f;

    private PlaybackBarFrame dragOrigin;
    private boolean progressBarDragging;
    private boolean releasedPreview;
    private static volatile long seekRevision;
    private long displayedSeekRevision;
    double progressBarProgressOverride = 0;
    double progressBarHeight = 8, volumeBarHeight = 8;
    private final VolumeControl volumeControl = new VolumeControl();
    /** 全屏播放页手动上一曲/下一曲的即时方向反馈，不参与音频状态。 */
    private final TrackNavigationMotion navigationMotion = new TrackNavigationMotion();

    boolean prevMouse = false;

    private final ClassicLyricPointer classicLyricPointer = new ClassicLyricPointer();
    private ClassicLyricPointer.Track applePressTrack;

    /** 本帧是否出现按下沿（onRender 头部捕获）：进度条拖拽起手用，拖不属于点按语义。 */
    private boolean lmbPressEdge;

    /** automix 接缝记号在这条进度条上的平滑，见 {@link AutomixCueMarker.Glide}。 */
    private final AutomixCueMarker.Glide automixCueGlide = new AutomixCueMarker.Glide();
    /** 上一次画记号时归属的那一首；换歌时让记号吸附而不是从上一首飘过来。 */
    private long automixCueSongId = Long.MIN_VALUE;

    /** 左上角「A-Z」逐字特效快捷面板；只影响全屏歌词页的两项配置，实时预览。 */
    private final LyricStyleQuickPanel styleQuickPanel = new LyricStyleQuickPanel();
    /** QPlayer 流体背景的音频响应状态；背景不再叠加旧的模糊封面层。 */
    private final QPlayerFluidLyricBackground fluidLyricBackground = new QPlayerFluidLyricBackground();
    private final AppleCoverBackdrop coverBackdrop = new AppleCoverBackdrop();

    /** folia 背景（与 QPlayer 那套完全独立，见 {@code foliabg} 包）。 */
    private final com.muoniumplayer.core.screens.ncm.foliabg.FoliaBackgroundHost foliaBackground =
            new com.muoniumplayer.core.screens.ncm.foliabg.FoliaBackgroundHost();
    /**
     * 「逐行滚动」的滚动动效：换行用什么弹簧、每行晚多久出发、seek 怎么收尾都在里面。
     * 只有经典样式走它，别的样式各自有自己的一套运动。
     */
    private final LyricScrollMotion scrollMotion = new LyricScrollMotion();

    private LyricLineMetrics metrics(LyricLine line) {
        return scrollMotion.layout.row(line);
    }
    /** 每帧算出的文档坐标，按行数复用；这是渲染热路径，不值得每帧新建一个数组。 */
    private double[] lyricDocTop = new double[0];
    /** qplayer 组模型：首行、末行（排他结束约定在此为包含）。 */
    private int[] qplayerGroupStart = new int[0];
    private int[] qplayerGroupEnd = new int[0];
    private int[] qplayerLineToGroup = new int[0];
    private double[] qplayerInterludeBefore = new double[0];
    private int qplayerGroupCount;
    private boolean qplayerInInterlude;
    private int qplayerInterludeNextGroup = -1;
    private long qplayerInterludeStartMs;
    /** qplayer 缓存塑形后的行；这是我们逐字放置的等价缓存。 */
    private final java.util.IdentityHashMap<LyricLine, LyricWordPlacement> qplayerPlacementCache =
            new java.util.IdentityHashMap<>();
    /**
     * 除「逐行滚动」以外的各套样式的渲染器，下标与 {@link FullscreenLyricStyle} 的序号一一对应
     * （{@code CLASSIC} 那一位固定为 {@code null}，它走下面经典样式的整套流程）。
     *
     * <p>为什么全部提前 new 好：这些对象只持有布局缓存与几个动画量，构造代价可以忽略，
     * 而按需创建就得在渲染热路径上做判空 + 赋值，还会在切样式的那一帧多一次 GC 压力。</p>
     */
    private final FullscreenLyricRenderer[] styleRenderers = buildStyleRenderers();

    private static FullscreenLyricRenderer[] buildStyleRenderers() {
        FullscreenLyricRenderer[] renderers =
                new FullscreenLyricRenderer[FullscreenLyricStyle.values().length];
        renderers[FullscreenLyricStyle.CADENZA.ordinal()] = new CadenzaLyricRenderer();
        renderers[FullscreenLyricStyle.FUME.ordinal()] = new FumeLyricRenderer();
        renderers[FullscreenLyricStyle.LUMINOUS.ordinal()] = new LuminousLyricRenderer();
        renderers[FullscreenLyricStyle.PARTITA.ordinal()] = new PartitaLyricRenderer();
        renderers[FullscreenLyricStyle.CAPPELLA.ordinal()] = new CappellaLyricRenderer();
        renderers[FullscreenLyricStyle.TILT.ordinal()] = new TiltLyricRenderer();
        renderers[FullscreenLyricStyle.DIORAMA.ordinal()] = new DioramaLyricRenderer();
        renderers[FullscreenLyricStyle.PENDOLO.ordinal()] = new PendoloLyricRenderer();
        renderers[FullscreenLyricStyle.APPLE.ordinal()] = new AppleLyricRenderer();
        renderers[FullscreenLyricStyle.LUMINOUS_CLASSIC.ordinal()] = new LuminousClassicLyricRenderer();
        return renderers;
    }

    /** 当前样式对应的渲染器；{@code null} 表示走经典的滚动歌词。 */
    private AppleLyricRenderer appleRenderer() {
        return (AppleLyricRenderer) styleRenderers[FullscreenLyricStyle.APPLE.ordinal()];
    }

    private FullscreenLyricRenderer currentStyleRenderer() {
        int index = FullscreenLyricStyle.current().ordinal();
        if (index < 0 || index >= styleRenderers.length) return null;
        return styleRenderers[index];
    }

    /**
     * 封面下方的曲目信息块（曲名 / 副标题 / 标签 / 艺人 / 专辑）。
     *
     * <p>连同曲名一起搬进去了：这五行的纵向让位要一起算，拆在两个地方就没法保证"收行之后
     * 仍然不压到进度条"。</p>
     */
    private final NowPlayingInfo nowPlaying = new NowPlayingInfo();
    IconWidget playPauseButton = new IconWidget("G", FontManager.music40, 0, 0, 24, 24);
    IconWidget prev = new IconWidget("E", FontManager.music40, 0, 0, 32, 32);
    IconWidget next = new IconWidget("H", FontManager.music40, 0, 0, 32, 32);
    {
        // 回调体永远不变，挂一次就够。原来在 renderControlsPart 里每帧重挂——
        // 全屏歌词页每帧多出 5+ 个 lambda 分配与回调表写入，纯浪费。
        // 图标切换逻辑本来就读实时状态（isAudibleNow），留在 beforeRender 里没损失。
        playPauseButton.setBeforeRenderCallback(() -> {
            if (!CloudMusic.isAudibleNow()) {
                playPauseButton.setIcon("G");
            } else {
                playPauseButton.setIcon("F");
            }
        });
        playPauseButton.setOnClickCallback((x, y, i) -> {
            if (i == 0) {
                // 与控制栏、全局快捷键共用 CloudMusic.togglePlayPause()（含一起听房间拦截）。
                CloudMusic.togglePlayPause();
            }
            return true;
        });
        prev.setOnClickCallback((x, y, i) -> {
            if (i == 0) {
                if (CloudMusic.hasPlaybackClock() && CloudMusic.currentlyPlaying != null) {
                    navigationMotion.trigger(-1);
                    CloudMusic.prev();
                }
            }
            return true;
        });
        next.setOnClickCallback((x, y, i) -> {
            if (i == 0) {
                if (CloudMusic.hasPlaybackClock() && CloudMusic.currentlyPlaying != null) {
                    navigationMotion.trigger(1);
                    CloudMusic.next();
                }
            }
            return true;
        });
    }

    /**
     * 传送带（进度条 / 时间 / 三枚控制键 / 音量条）的最小垂直区间。
     *
     * <p>三键是在进度条与音量条正中间的，区间再小控制键就会压到时间那一行上：
     * 8 像素进度条 + 12 像素时间行，再加三键自身 32 像素、居中后上下各占 16。
     * 平时按面板高度取 17.5%，为的是在大面板上保持和改版前一样的疏密。</p>
     */
    private static final double TRANSPORT_ZONE_MIN = 88.0;

    /** 信息块底边到进度条的呼吸量。取 8 是为了和改版前"艺人行到进度条"的间距一模一样。 */
    private static final double INFO_BAR_GAP = 8.0;

    private double lastViewportLyricWidth = -1;
    private double lastViewportAnchorY = Double.NaN;

    // 歌词分组只随时间轴变化，不随播放位置变化。原先每帧都扫描整首歌词并重建
    // line -> group 映射；接力转场最短只有约 170ms，这个重复工作会和首帧字体/图片
    // 上传叠在一起，低配机尤其容易出现「封面已经起飞、歌词却卡住」的感觉。
    private boolean qplayerGroupsDirty = true;
    private String qplayerGroupsTrackKey;
    private long qplayerGroupsRevision = -1;
    private long[] qplayerGroupStartTimes = new long[0];
    private long[] qplayerGroupEndTimes = new long[0];

    /**
     * 所有歌词层的唯一权威视口。它每帧从
     * 播放器的实时边界推导，因此文本、KTV 合成和模糊都跟随缩放。
     */
    private static final class LyricViewport {
        final double left;
        final double top;
        final double width;
        final double height;

        LyricViewport(double left, double top, double width, double height) {
            this.left = left;
            this.top = top;
            this.width = Math.max(0.0, width);
            this.height = Math.max(0.0, height);
        }

        double right() {
            return left + width;
        }

        double bottom() {
            return top + height;
        }
    }

    /** Only one future page is retained. All preparation stays on the render thread. */
    private static MusicLyricsPanel preparedPanel;
    private static final int PREWARM_LINES_PER_FRAME = 8;
    private static final long PREWARM_BUDGET_NANOS = 750_000L;
    private final Music music;
    private boolean handoffPrewarmed;
    private final LyricPreparationQueue preparation = new LyricPreparationQueue();
    private long preparedRevision = -1;
    private double preparedWidth = -1;
    private int preparedCount = -1, preparedAnchor = -1;
    private LyricLine preparedFirst, preparedLast;
    private CFontRenderer preparedFont, preparedTranslationFont;
    private long preparedFontRevision, preparedTranslationFontRevision;

    public MusicLyricsPanel(Music music) {
        this(music, false);
    }

    private MusicLyricsPanel(Music music, boolean prepareOnly) {
        this.music = music;
        if (!prepareOnly) {
            CoverHeroTransition.ensureOpen();
            // The first visible frame lays out its reading window using the animated viewport.
        }
    }

    private static boolean sameTrack(Music a, Music b) {
        return a != null && b != null && a.getStableKey().equals(b.getStableKey());
    }

    /** A hidden page needs no font measurement. Active panels consume lyricsRevision in prepareFrame. */
    static void timelineChanged() {
        if (preparedPanel != null && preparedPanel.preparedRevision != CloudMusic.lyricsRevision) {
            preparedPanel = null;
        }
    }

    public static void prewarm(Music target) {
        if (target == null || target != CloudMusic.currentlyPlaying
                || !CloudMusic.lyricsMatchCurrentTrack()) {
            preparedPanel = null;
            return;
        }
        if (preparedPanel == null || !sameTrack(preparedPanel.music, target)) {
            preparedPanel = new MusicLyricsPanel(target, true);
        }
        NCMScreen screen = NCMScreen.getInstance();
        preparedPanel.prepareFrame(createLyricViewport(screen.getPanelX(), screen.getPanelY(),
                screen.getPanelWidth(), screen.getPanelHeight()));
    }

    public static MusicLyricsPanel takePrewarmed(Music target) {
        MusicLyricsPanel candidate = preparedPanel;
        preparedPanel = null;
        // A partially prepared page is useful too: finish missing work in the invisible entrance
        // frames, rather than throw it away and synchronously rebuild it inside the click handler.
        if (candidate == null || !sameTrack(candidate.music, target)) {
            candidate = new MusicLyricsPanel(target, false);
        } else {
            candidate.handoffPrewarmed = true;
            // 预热后窗口和播放状态均可能改变，首帧与接力预估落点使用相同的尺寸。
            candidate.coverSize = CloudMusic.isAudibleNow() ? candidate.getCoverSizeMax() : candidate.getCoverSizeMin();
            CoverHeroTransition.ensureOpen();
        }
        candidate.browse.reset();
        return candidate;
    }

    private void prepareFrame(LyricViewport viewport) {
        if (viewport.width <= 1 || !CloudMusic.lyricsMatchCurrentTrack()) return;
        synchronized (CloudMusic.lyrics) {
            List<LyricLine> lines = CloudMusic.lyrics;
            int count = lines.size();
            if (count == 0) return;
            CFontRenderer font = FontManager.pf65bold, translationFont = FontManager.pf34bold;
            long revision = CloudMusic.lyricsRevision;
            boolean changed = preparedRevision != revision || preparedCount != count
                    || preparedFirst != lines.get(0) || preparedLast != lines.get(count - 1)
                    || preparedFont != font || preparedTranslationFont != translationFont
                    || preparedFontRevision != font.metricsRevision()
                    || preparedTranslationFontRevision != translationFont.metricsRevision()
                    || Math.abs(preparedWidth - viewport.width) >= 1.0;
            int anchor = changed || preparedAnchor < 0 || lines.get(preparedAnchor) != CloudMusic.currentLyric
                    ? Math.max(0, lines.indexOf(CloudMusic.currentLyric)) : preparedAnchor;
            if (changed || preparedAnchor != anchor) {
                if (changed) {
                    qplayerGroupsDirty = true;
                    qplayerPlacementCache.clear();
                }
                preparedRevision = revision;
                preparedCount = count;
                preparedFirst = lines.get(0);
                preparedLast = lines.get(count - 1);
                preparedWidth = viewport.width;
                preparedFont = font;
                preparedTranslationFont = translationFont;
                preparedFontRevision = font.metricsRevision();
                preparedTranslationFontRevision = translationFont.metricsRevision();
                preparedAnchor = anchor;
                preparation.reset(count, anchor);
            }
            if (preparation.finished()) return;
            preparation.advance(PREWARM_LINES_PER_FRAME, PREWARM_BUDGET_NANOS, index -> {
                LyricLine line = lines.get(index);
                if (line.isBreakLine) return;
                double columnWidth = LyricDuetGroups.columnWidth(viewport.width, line.duetSlot);
                metrics(line).computeHeight(line, LyricLineLayout.wrapWidth(columnWidth));
                // Only warm native text geometry for the reading window, not thousands of offscreen glyphs.
                if (Math.abs(index - preparedAnchor) <= LyricPreparationQueue.RADIUS) {
                    if (!line.words.isEmpty()) {
                        double left = LyricDuetGroups.columnLeft(viewport.left, viewport.width, line.duetSlot);
                        qplayerPlacement(line, line.words, left, LyricLineLayout.wrapWidth(columnWidth),
                                LyricDuetGroups.rightAligned(line.duetSlot));
                        for (LyricLine.Word word : line.words) font.prepareText(word.word);
                        LyricGraphemeTimeline.of(line);
                    } else {
                        for (String row : metrics(line).wrappedRows(font, line.lyric, LyricLineLayout.wrapWidth(columnWidth))) font.prepareText(row);
                    }
                    if (line.translationText != null) {
                        for (String row : metrics(line).wrappedRows(translationFont, line.translationText, columnWidth)) {
                            translationFont.prepareText(row);
                        }
                    }
                }
            });
        }
    }

    static void relayoutAfterSeek() {
        // The visible panel already measures the anchor window with the actual viewport.
        // Never measure off-screen lyrics or initialize the screen from a playback callback.
        seekRevision++;
    }

    public static double getLyricWidthFactor() {
        return .48;
    }

    /**
     * 在动画歌词层淡出期间把它保持在播放器内。
     *
     * 旧的关闭动画用最大 1.10 缩放，使
     * 背景、模糊和字形四边形超出动态尺寸的播放器。
     * 全不透明时内容仍用确切的播放器尺寸；在
     * 过渡期间它只收缩，因此缩放播放器不会暴露一个
     * 更大的第二歌词视口。
     */
    private static double getContentScale(float alpha) {
        return LyricsPanelGeometry.contentScale(alpha);
    }

    private static double getLyricLineSpacing() {
        return LyricsPanelGeometry.lyricLineSpacing();
    }

    private static double lyricFraction() {
        return LyricsPanelGeometry.lyricAnchorFraction();
    }

    /**
     * 歌词列刻意使用当前播放器边界，而非全局
     * 屏幕比例。右侧和垂直内边距让动效字形、其光晕和
     * 模糊核在每个配置的播放器缩放下都保持在实时播放器窗口内。
     */
    private static LyricViewport createLyricViewport(double posX, double posY, double width, double height) {
        LyricsPanelGeometry.Viewport viewport = LyricsPanelGeometry.createViewport(posX, posY, width, height,
                NCMScreen.getInstance().getPlayerBorderThickness());
        return new LyricViewport(viewport.left, viewport.top, viewport.width, viewport.height);
    }

    public static void updateLyricPositionsImmediate(double width) {
        MusicLyricsPanel panel = NCMScreen.getInstance().musicLyricsPanel;
        if (panel != null) panel.scrollMotion.layout.place(width, getCurrentViewportAnchorY(), CloudMusic.currentLyric, getLyricLineSpacing());
    }

    public static void updateLyricPositionsImmediate(double width, double playbackProgress) {
        MusicLyricsPanel panel = NCMScreen.getInstance().musicLyricsPanel;
        if (panel != null) panel.scrollMotion.layout.place(width, getCurrentViewportAnchorY(), CloudMusic.findCurrentLyric(playbackProgress), getLyricLineSpacing());
    }

    private static double getCurrentViewportAnchorY() {
        NCMScreen screen = NCMScreen.getInstance();
        return screen.getPanelY() + screen.getPanelHeight() * lyricFraction();
    }

    private static void resetLyricStatus() {
        CloudMusic.resetLyricStatus();
    }

    private void updateScrub(PlaybackPresentation presentation, CloudMusic.PlaybackSnapshot snapshot,
                             boolean clockReady, boolean lmbDown, double offset, double width) {
        if (!clockReady || !PlaybackBarFrame.forDrag(presentation, snapshot).continues(dragOrigin)) {
            cancelScrub();
        } else {
            // Sample even on mouse-up. The last motion and release can share a frame.
            progressBarProgressOverride = dragOrigin.fractionAt(offset, width);
            if (!lmbDown) {
                var expected = dragOrigin.expectedSession();
                cancelScrub();
                releasedPreview = CloudMusic.seekToMillis(
                        (float) (progressBarProgressOverride * snapshot.durationMs), expected);
                if (releasedPreview) browse.reset();
            }
        }
    }

    private void cancelScrub() {
        progressBarDragging = releasedPreview = false;
        dragOrigin = null;
    }

    public void onInit() {
        cancelScrub();
        invalidateLyricPointers();
        fluidLyricBackground.reset();
        foliaBackground.reset();
        coverBackdrop.reset();
        if (handoffPrewarmed) {
            resetVisibleLyricStatus();
        } else {
            resetLyricStatus();
            qplayerPlacementCache.clear();
            // A cold panel has no valid group cache yet.
            qplayerGroupsDirty = true;
            qplayerGroupsTrackKey = null;
            qplayerGroupsRevision = -1;
        }
        // 上一首的锚点与布局指纹留着的话，新歌第一帧会被当成一次"布局变了"，整屏歌词飞一次。
        scrollMotion.reset();
        // 换歌重开歌词页时清掉各样式的上一行状态，否则会看到上一首的内容退场一次。
        for (int i = 0; i < styleRenderers.length; i++) {
            if (styleRenderers[i] != null) styleRenderers[i].reset();
        }
        handoffPrewarmed = false;
    }

    /** Reset only the reading window; keep the height/word geometry prepared before the click. */
    private void resetVisibleLyricStatus() {
        List<LyricLine> lines = CloudMusic.lyrics;
        for (LyricLine line : lines) {
            LyricLineMetrics row = metrics(line);
            row.shouldUpdatePosition = false;
            row.clearEmphasis();
        }
    }

    /** Release the native fluid compositor when the panel is removed from the screen. */
    public void dispose() {
        scrollMotion.layout.clear();
        qplayerPlacementCache.clear();
        fluidLyricBackground.dispose();
        foliaBackground.dispose();
        coverBackdrop.reset();
        appleRenderer().disposeLyricBlur();
        // 三级景深的模糊滤镜缓存：native 对象，渲染层整体关闭时统一释放。
        for (io.github.humbleui.skija.ImageFilter filter : EDGE_BLUR_FILTERS.values()) {
            filter.close();
        }
        EDGE_BLUR_FILTERS.clear();
    }

    public void close() {
        invalidateLyricPointers();
        closing = true;
        cancelScrub();
        CoverHeroTransition.beginClose();
    }

    /**
     * 由转场时钟宣布结束，而不是等本层 alpha 跌破阈值：内容消失之后接力封面还要飞回控制栏，
     * 提前把面板置空会让封面在半空中断掉。
     */
    public boolean shouldClose() {
        return closing && CoverHeroTransition.isFinished();
    }

    public void onRender(double mouseX, double mouseY, double posX, double posY, double width, double height, int dWheel) {

        // The progress slider still uses the press edge; lyric clicks resolve through mouse events.
        boolean lmbDownNow = Mouse.isButtonDown(0);
        this.lmbPressEdge = lmbDownNow && !prevMouse;
        prevMouse = lmbDownNow;

        // 本层不透明度不再自己插值，而是读转场时钟：整条「播放器主页 到 全屏歌词页」的进退场由
        // CoverHeroTransition 统一编排（页面底色、接力封面、本层内容、左栏、歌词各有时间窗），
        // 这里自己算一份就会和接力封面的落地时刻错开，交接那一帧看得出跳变。
        alpha = (float) CoverHeroTransition.contentAlpha();
        LyricViewport lyricViewport = createLyricViewport(posX, posY, width, height);
        if (!closing) prepareFrame(lyricViewport);
        // 进场前 16% 与退场末段本层都是全透明的。此前只有退场会跳过，进场仍会完整画一遍
        // 背景、控制栏与歌词；低配机上这就是开头连续掉帧的来源之一。
        if (alpha <= CLOSE_ALPHA_EPSILON) {
            invalidateLyricPointers();
            return;
        }
        if (lmbDownNow) {
            classicLyricPointer.pointerMoved(mouseX, mouseY, Math.max(1, TouchSettings.DRAG_THRESHOLD_PX));
            appleRenderer().dragLyric(mouseX, mouseY);
        }

        // 面板尺寸动画过程中按真实视口重排。阈值可避免亚像素变化导致每帧重建全部歌词。
        double viewportLyricWidth = lyricViewport.width;
        double viewportAnchorY = posY + height * lyricFraction();
        if (Math.abs(viewportLyricWidth - this.lastViewportLyricWidth) >= 2.0
                || Double.isNaN(this.lastViewportAnchorY)
                || Math.abs(viewportAnchorY - this.lastViewportAnchorY) >= 1.0) {
            // First layout is anchored by scrollMotion.apply; do not rescan fonts here.
            // Non-classic styles own their layout and never need classic row heights.
            this.lastViewportLyricWidth = viewportLyricWidth;
            this.lastViewportAnchorY = viewportAnchorY;
        }

        // 渲染一帧只获取一次播放快照：本帧歌词、进度条、逐字高亮、时间文字共享同一 positionMs/durationMs
        CloudMusic.PlaybackSnapshot snapshot = CloudMusic.getSnapshot();
        PlaybackPresentation presentation = CloudMusic.playbackPresentation();

        api.getGLStateManager().pushMatrix();
        double contentScale = getContentScale(alpha);
        scaleAtPos(posX + width * .5, posY + height * .5, contentScale);

        // The first few transition frames are below perceptual visibility. Keep the hero/scrim,
        // but do not bind a blurred cover or build the chrome until those layers can contribute pixels.
        if (alpha > .012f) {
            this.renderBackground(posX, posY, width, height, alpha, snapshot);
        }
        releasedPreview = false;
        if (CoverHeroTransition.chromeFade() > .004) {
            this.renderControlsPart(mouseX, mouseY, posX, posY, width, height, alpha, snapshot, presentation);
        } else {
            cancelScrub();
        }

        // 歌词整列在转场里最后入场，除了 alpha 还带一小段自下而上的浮起：位移与 lyricsFade
        // 读同一个时钟，稳态严格归零。歌词窗口尚未开始显现时直接跳过整列布局/绘制；
        // 这不改变任何可见像素，却避免进场前半段在低配机上白算一整首歌词。
        double lyricsFade = CoverHeroTransition.lyricsFade();
        if (lyricsFade > .002) {
            double lyricRise = (1.0 - lyricsFade) * height * .014;
            // 快捷面板的触摸滚动先于歌词列认领（面板浮在歌词之上，同一点按下时上面那层赢）。
            this.styleQuickPanel.advanceTouchDrag();
            int lyricWheel = this.styleQuickPanel.handleScroll(dWheel, mouseX, mouseY) ? 0 : dWheel;
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().translate(0, lyricRise, 0);
            if (presentation.preparing) {
                invalidateLyricPointers();
                renderPendingLyricStatus(lyricViewport, alpha);
            } else {
                this.renderLyrics(mouseX, mouseY, posX, posY, width, height, lyricWheel, alpha, snapshot, contentScale, lyricRise);
            }
            api.getGLStateManager().popMatrix();
        } else {
            invalidateLyricPointers();
        }
        // 快捷面板画在最后：它是浮层，必须盖在封面与歌词之上。
        this.styleQuickPanel.render(mouseX, mouseY, posX, posY, width, height, alpha);
        api.getGLStateManager().popMatrix();
    }

    private void renderPendingLyricStatus(LyricViewport viewport, float alphaIn) {
        float opacity = alphaIn * (float) CoverHeroTransition.lyricsFade();
        if (opacity <= .01f || viewport.width <= 1.0) return;
        int accent = NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
        double phase = System.nanoTime() / 1_000_000_000.0;
        String title = "正在准备下一曲";
        String subtitle = "当前歌曲继续播放";
        double titleWidth = FontManager.pf18bold.getStringWidthD(title);
        double subtitleWidth = FontManager.pf14.getStringWidthD(subtitle);
        double contentWidth = Math.max(titleWidth, subtitleWidth) + 28.0;
        double contentHeight = 42.0;
        double x = viewport.left + (viewport.width - contentWidth) * .5;
        double y = viewport.top + (viewport.height - contentHeight) * .5;
        double iconX = x;
        double textX = x + 28.0;
        for (int index = 0; index < 3; index++) {
            double barHeight = 8.0 + (4.0 + 4.0 * Math.sin(phase * 5.0 - index * .8));
            roundedRect(iconX + index * 6.0, y + 7.0 + (18.0 - barHeight) * .5,
                    3.0, barHeight, 1.5, reAlpha(accent, opacity * .72f));
        }
        FontManager.pf18bold.drawString(title, textX, y + 11.0,
                hexColor(1, 1, 1, opacity * .94f));
        FontManager.pf14.drawString(subtitle, textX, y + 34.0,
                hexColor(1, 1, 1, opacity * .54f));
    }

    private void renderLyrics(double mouseX, double mouseY, double posX, double posY, double width, double height, int dWheel, float alphaIn, CloudMusic.PlaybackSnapshot snapshot,
                              double contentScale, double lyricRise) {
        float alpha = alphaIn * (float) CoverHeroTransition.lyricsFade();

        long lyricRevision = CloudMusic.lyricsRevision;
        if (CloudMusic.lyrics.isEmpty() || !CloudMusic.lyricsMatchCurrentTrack()) {
            invalidateLyricPointers();
            return;
        }

        // 「有没有可用的播放时钟」不能问 snapshot.player：镜像态下出声的是外部播放器，
        // player 恒为 null，而进度与歌词都要照常走。
        double songProgress = LyricTimeline.position(snapshot, CloudMusic.hasPlaybackClock(),
                progressBarDragging || releasedPreview, progressBarProgressOverride);

        LyricViewport lyricViewport = createLyricViewport(posX, posY, width, height);
        if (lyricViewport.width <= .5 || lyricViewport.height <= .5) {
            invalidateLyricPointers();
            return;
        }

        double lyricsWidth = lyricViewport.width;
        LyricLine displayedCurrentLyric = qplayerVisualAnchorLyric(songProgress);

        FullscreenLyricRenderer styleRenderer = currentStyleRenderer();
        if (styleRenderer != null) {
            classicLyricPointer.invalidate();
            if (styleRenderer instanceof AppleLyricRenderer apple && allowAppleLyricPointer()
                    && lyricPointerTrack(snapshot, lyricRevision) != null) {
                if (dWheel != 0) cancelLyricPointerPress();
                apple.lyricPointer(mouseX, mouseY, snapshot, lyricRevision);
            } else {
                appleRenderer().invalidateLyricPointer();
                applePressTrack = null;
            }
            styleRenderer.render(lyricViewport.left, lyricViewport.top,
                    lyricViewport.width, lyricViewport.height, alpha, songProgress, displayedCurrentLyric);
            return;
        }

        appleRenderer().invalidateLyricPointer();
        applePressTrack = null;
        long revision = seekRevision;
        boolean snap = displayedSeekRevision != revision || progressBarDragging || releasedPreview;
        displayedSeekRevision = revision;
        if (snap) scrollMotion.snapToPlayhead();
        boolean lyricManualScroll = browse.manual();
        updateLyricPositions(posY, height, lyricsWidth, displayedCurrentLyric,
                songProgress, lyricManualScroll || snap);

        boolean hoveringLyrics = isHovered(mouseX, mouseY, lyricViewport.left, lyricViewport.top,
                lyricViewport.width, lyricViewport.height);
        // 触屏拖动滚动（认领/跟手/甩动），语义与滚轮同源，符号见方法注释。
        long now = System.nanoTime();
        browse.touch(hoveringLyrics, now);
        if (hoveringLyrics && dWheel != 0) {
            double strength = 24;
            if (Keyboard.isKeyDown(Keyboard.KEY_LSHIFT)) strength *= 2;
            browse.wheel(dWheel, strength, height, now);
        }
        browse.tick(now);

        double lyricsViewportTop = lyricViewport.top;
        double lyricsViewportBottom = lyricViewport.bottom();

        StencilClipManager.beginClip(() -> Rect.draw(lyricViewport.left, lyricsViewportTop,
                lyricsWidth, lyricViewport.height, -1));
        ScissorClipManager.begin(lyricViewport.left, lyricsViewportTop, lyricsWidth, lyricViewport.height);
        boolean lyricScissorActive = true;
        try {
            List<LyricLine> lines = CloudMusic.lyrics;
            int anchorIndex = Math.max(0, lines.indexOf(displayedCurrentLyric));
            int anchorGroup = anchorIndex < lines.size() && qplayerLineToGroup[anchorIndex] >= 0
                    ? qplayerLineToGroup[anchorIndex] : 0;
            int renderStart = Math.max(0, qplayerGroupStart[anchorGroup] - 16);
            int renderEnd = Math.min(lines.size(), qplayerGroupEnd[anchorGroup] + 16 + 1);
            double fontHeight = FontManager.pf65bold.getHeight();
            var blurCanvas = HudConfig.fullscreenLyricEdgeBlur && !lyricManualScroll
                    ? SkijaGfx.canvas() : null;
            int playbackGroup = -1;
            if (blurCanvas != null) {
                for (int group = 0; group < qplayerGroupCount; group++) {
                    if (qplayerGroupStartMs(group) > songProgress) break;
                    playbackGroup = group;
                }
            }
            int hoveredLine = updateClassicLyricPointer(lyricViewport, lines, renderStart, renderEnd,
                    posX + width * .5, posY + height * .5, contentScale, lyricRise,
                    posY + height * lyricFraction(), songProgress, mouseX, mouseY, dWheel,
                    snapshot, lyricRevision);
            if (hoveredLine >= 0) CursorUtils.setOverride(CursorUtils.HAND);

            for (int k = renderStart; k < renderEnd; k++) {
                LyricLine lyric = lines.get(k);
                if (lyric == null || lyric.isBreakLine) continue;
                LyricLineMetrics row = metrics(lyric);
                if (row.posY + row.height + browse.offset() < lyricsViewportTop - 32.0) continue;
                if (row.posY + browse.offset() > lyricsViewportBottom + 32.0) continue;

                int groupIndex = qplayerLineToGroup[k];
                float activeK = groupIndex >= 0 ? qplayerActiveK(groupIndex, songProgress) : 0f;
                row.alpha = activeK;
                row.hoveringAlpha = Interpolations.interpolate(row.hoveringAlpha,
                        k == hoveredLine ? 1f : 0f, 0.2f);

            }

            double anchorY = posY + height * lyricFraction();
            for (int k = renderStart; k < renderEnd; k++) {
                LyricLine lyric = lines.get(k);
                if (!visibleLyric(lyric, lyricsViewportTop, lyricsViewportBottom)) continue;
                int order = qplayerLineToGroup[k] - playbackGroup;
                float blur = blurCanvas == null || qplayerLineToGroup[k] < 0 ? 0f :
                        (float) LyricPlaybackFocus.blur(
                                order, lyric.timestamp - songProgress, Math.max(metrics(lyric).alpha, metrics(lyric).hoveringAlpha));
                drawFocusedLyric(blurCanvas, lyric, k, blur, songProgress, alpha, lyricViewport, anchorY, fontHeight);
            }

            renderQplayerInterludeDots(lyricViewport.left, lyricsWidth,
                    fontHeight, fontHeight, songProgress, alpha);
        } finally {
            if (lyricScissorActive) ScissorClipManager.end();
            StencilClipManager.restoreActiveClip();
            StencilClipManager.endClip();
        }
    }

    private int updateClassicLyricPointer(LyricViewport viewport, List<LyricLine> lines,
                                         int start, int end, double centerX, double centerY,
                                         double scale, double rise, double anchorY, double songProgress,
                                         double mouseX, double mouseY, int wheel,
                                         CloudMusic.PlaybackSnapshot snapshot, long revision) {
        var track = lyricPointerTrack(snapshot, revision);
        if (!allowLyricPointer() || track == null) {
            classicLyricPointer.invalidate();
            return -1;
        }
        if (wheel != 0 || browse.dragging()) classicLyricPointer.cancel();
        classicLyricPointer.beginFrame(track, centerX, centerY, scale, rise,
                viewport.left, viewport.top, viewport.width, viewport.height);
        double fontHeight = FontManager.pf65bold.getHeight();
        for (int k = start; k < end; k++) {
            LyricLine lyric = lines.get(k);
            if (lyric == null || lyric.isBreakLine) continue;
            double rowTop = metrics(lyric).posY + browse.offset();
            if (rowTop + metrics(lyric).height < viewport.top - 32 || rowTop > viewport.bottom() + 32) continue;
            double columnWidth = LyricDuetGroups.columnWidth(viewport.width, lyric.duetSlot);
            double columnLeft = LyricDuetGroups.columnLeft(viewport.left, viewport.width, lyric.duetSlot);
            int rows = lyric.words.isEmpty()
                    ? metrics(lyric).wrappedRows(FontManager.pf65bold, lyric.lyric, LyricLineLayout.wrapWidth(columnWidth)).length
                    : qplayerPlacement(lyric, lyric.words, columnLeft, LyricLineLayout.wrapWidth(columnWidth),
                            LyricDuetGroups.rightAligned(lyric.duetSlot)).first.length;
            if (rows == 0) continue;
            double mainTextHeight = rows * fontHeight;
            double paintedHeight = mainTextHeight;
            if (lyric.translationText != null && !lyric.translationText.isBlank()) {
                CFontRenderer translationFont = FontManager.pf34bold;
                int translationRows = metrics(lyric).wrappedRows(translationFont, lyric.translationText,
                        LyricLineLayout.wrapWidth(columnWidth)).length;
                if (translationRows > 0) {
                    double translationBottom = (rows - 1) * fontHeight + fontHeight * .85 + 8
                            + translationRows * translationFont.getHeight() + 4 * (translationRows - 1);
                    paintedHeight = Math.max(paintedHeight, translationBottom);
                }
            }
            float activeK = qplayerActiveK(qplayerLineToGroup[k], songProgress);
            double rowScale = qplayerLineScale(activeK, anchorY, rowTop + mainTextHeight * .5, mainTextHeight);
            classicLyricPointer.addRow(k, lyric.timestamp, columnLeft, rowTop, columnWidth,
                    paintedHeight, mainTextHeight, rowScale);
        }
        return classicLyricPointer.hover(mouseX, mouseY);
    }

    private boolean allowLyricPointer() {
        return !closing && !styleQuickPanel.isExpanded() && !progressBarDragging
                && !NCMScreen.getInstance().isModalOverlayActive() && CloudMusic.hasPlaybackClock()
                && !CloudMusic.playbackPresentation().preparing;
    }

    private static ClassicLyricPointer.Track lyricPointerTrack(CloudMusic.PlaybackSnapshot snapshot, long revision) {
        if (snapshot.preparing || snapshot.durationMs <= 0 || snapshot.music == null
                || !CloudMusic.lyricsMatchCurrentTrack()) return null;
        return new ClassicLyricPointer.Track(snapshot.sessionId, snapshot.music.getStableKey(), revision);
    }

    private boolean allowAppleLyricPointer() {
        return allowLyricPointer() && !CoverHeroTransition.isRunning() && !PlayerIslandTransition.isRunning();
    }

    private void invalidateLyricPointers() {
        classicLyricPointer.invalidate();
        appleRenderer().invalidateLyricPointer();
        applePressTrack = null;
    }

    boolean pressLyricPointer(double mouseX, double mouseY) {
        if (!allowLyricPointer()) return false;
        var snapshot = CloudMusic.getSnapshot();
        long revision = CloudMusic.lyricsRevision;
        var track = lyricPointerTrack(snapshot, revision);
        var renderer = currentStyleRenderer();
        if (renderer instanceof AppleLyricRenderer apple && allowAppleLyricPointer() && track != null
                && apple.pressLyric(mouseX, mouseY, snapshot, revision)) {
            applePressTrack = track;
            return true;
        }
        return renderer == null && classicLyricPointer.press(mouseX, mouseY, track);
    }

    boolean hasLyricPointerPress() {
        return classicLyricPointer.isPressed() || appleRenderer().hasLyricPress();
    }

    void cancelLyricPointerPress() {
        classicLyricPointer.cancel();
        appleRenderer().cancelLyricPress();
        applePressTrack = null;
    }

    void releaseLyricPointer(double mouseX, double mouseY) {
        if (!allowLyricPointer()) {
            cancelLyricPointerPress();
            return;
        }
        var snapshot = CloudMusic.getSnapshot();
        long revision = CloudMusic.lyricsRevision;
        var track = lyricPointerTrack(snapshot, revision);
        var renderer = currentStyleRenderer();
        long millis = -1;
        if (renderer instanceof AppleLyricRenderer apple && allowAppleLyricPointer()
                && track != null && track.equals(applePressTrack)) {
            millis = apple.releaseLyric(mouseX, mouseY, snapshot, revision);
        } else if (renderer == null) {
            millis = classicLyricPointer.release(mouseX, mouseY, Math.max(1, TouchSettings.DRAG_THRESHOLD_PX), track);
        }
        cancelLyricPointerPress();
        seekToLyric(millis, snapshot);
    }

    private void seekToLyric(long millis, CloudMusic.PlaybackSnapshot snapshot) {
        // Mirrored playback has no local player/session to satisfy the local seek guard.
        // Its identity was already checked against the captured frame before dispatch.
        if (millis >= 0 && CloudMusic.seekToMillis(millis, snapshot.player == null ? null : snapshot)) {
            browse.follow();
        }
    }

    private boolean visibleLyric(LyricLine lyric, double top, double bottom) {
        if (lyric == null || lyric.isBreakLine) return false;
        double y = metrics(lyric).posY + browse.offset();
        return y + metrics(lyric).height >= top - 32 && y <= bottom + 32;
    }

    private void drawFocusedLyric(io.github.humbleui.skija.Canvas canvas, LyricLine lyric, int index,
                                  float blur, double progress, float alpha, LyricViewport viewport,
                                  double anchorY, double fontHeight) {
        float sigma = (float) Math.min(5.5, fontHeight * .077) * blur;
        if (canvas == null || sigma < .25f) {
            renderQplayerColumn(lyric, index, progress, alpha, 0f,
                    viewport.left, viewport.width, viewport.top, viewport.bottom(), anchorY);
            return;
        }
        float pad = sigma * 3 + 8;
        double y = metrics(lyric).posY + browse.offset();
        var area = LyricBlurClip.layer(viewport.left, viewport.top, viewport.left + viewport.width,
                viewport.bottom(), y, y + metrics(lyric).height, pad);
        if (area == null) return;
        try (var paint = new io.github.humbleui.skija.Paint()) {
            paint.setImageFilter(edgeBlurFilter(sigma));
            int saved = canvas.saveLayer(area, paint);
            try {
                renderQplayerColumn(lyric, index, progress, alpha, .22f + .07f * blur,
                        viewport.left, viewport.width, viewport.top, viewport.bottom(), anchorY);
            } finally {
                canvas.restoreToCount(saved);
            }
        }
    }

    private static final java.util.Map<Integer, io.github.humbleui.skija.ImageFilter> EDGE_BLUR_FILTERS =
            new java.util.HashMap<>();

    private static io.github.humbleui.skija.ImageFilter edgeBlurFilter(float sigma) {
        int key = Math.round(sigma * 4f);
        return EDGE_BLUR_FILTERS.computeIfAbsent(key, k ->
                io.github.humbleui.skija.ImageFilter.makeBlur(k / 4f, k / 4f,
                        io.github.humbleui.skija.FilterTileMode.DECAL));
    }

    /**
     * qplayer 列绘制主体（自主循环抽出，主循环与模糊补画两个阶段共用）。
     * 坐标口径与抽出的原循环体一致：viewport* 为本帧歌词视口，anchorY 为阅读锚点。
     */
    private void renderQplayerColumn(LyricLine lyric, int lineIndex, double songProgress,
                                     float alpha, float inkFloor, double viewportLeft,
                                     double viewportWidth, double viewportTop, double viewportBottom,
                                     double anchorY) {
        int groupIndex = lineIndex >= 0 && lineIndex < qplayerLineToGroup.length
                ? qplayerLineToGroup[lineIndex] : -1;
        float activeK = groupIndex >= 0 ? qplayerActiveK(groupIndex, songProgress) : 0f;
        // inkFloor 是模糊通路的墨水地板：闲置行的 0.22 基础亮度被抬高到地板值，
        // 让高斯摊薄后的字迹仍然可见；清晰通路传 0，行为与移植前完全一致。
        float qBaseAlpha = Math.max(qplayerBaseAlpha(activeK), inkFloor);
        double fontHeight = FontManager.pf65bold.getHeight();
        double lineStep = fontHeight;
            double columnWidth = LyricDuetGroups.columnWidth(viewportWidth, lyric.duetSlot);
            double columnLeft = LyricDuetGroups.columnLeft(viewportLeft, viewportWidth, lyric.duetSlot);
            boolean columnRightAligned = LyricDuetGroups.rightAligned(lyric.duetSlot);
            double renderBaseY = metrics(lyric).posY + browse.offset();

            List<LyricLine.Word> words = lyric.words;
            LyricWordPlacement placement = null;
            String[] plainRows = null;
            int rowCount;
            if (!words.isEmpty()) {
                placement = qplayerPlacement(lyric, words, columnLeft,
                        LyricLineLayout.wrapWidth(columnWidth), columnRightAligned);
                rowCount = placement.first.length;
            } else {
                plainRows = metrics(lyric).wrappedRows(FontManager.pf65bold, lyric.lyric, LyricLineLayout.wrapWidth(columnWidth));
                if (plainRows.length == 0) return;
                rowCount = Math.max(1, plainRows.length);
            }

            double mainTextHeight = lineStep * rowCount;
            double maxRowRightX = columnLeft;
            double lineScaleAnchorX = columnRightAligned ? columnLeft + columnWidth : columnLeft;
            double lineScaleAnchorY = renderBaseY + mainTextHeight * .5;
            double lineScale = qplayerLineScale(activeK,
                    anchorY, lineScaleAnchorY, mainTextHeight);
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().translate(lineScaleAnchorX, lineScaleAnchorY, 0);
            api.getGLStateManager().scale(lineScale, lineScale, 1);
            api.getGLStateManager().translate(-lineScaleAnchorX, -lineScaleAnchorY, 0);

            boolean animatePerToken = lyric.hasTimedWords();
            for (int row = 0; row < rowCount; row++) {
                double rowRenderY = renderBaseY + row * lineStep;

                if (placement != null) {
                    int first = placement.first[row];
                    int last = placement.last[row];
                    if (first < 0) continue;

                    double rowLeft = placement.x[first];
                    double rowRight = placement.x[last]
                            + placement.widths[last];
                    maxRowRightX = Math.max(maxRowRightX, rowRight);
                    double rowWidth = Math.max(1.0, rowRight - rowLeft);
                    double rowHScale = Math.min(1.0,
                            columnWidth / (rowWidth * Math.max(1.0, lineScale)));
                    boolean rowHGuard = rowHScale < .999;
                    if (rowHGuard) {
                        api.getGLStateManager().pushMatrix();
                        api.getGLStateManager().translate(lineScaleAnchorX, rowRenderY, 0);
                        api.getGLStateManager().scale(rowHScale, 1, 1);
                        api.getGLStateManager().translate(-lineScaleAnchorX, -rowRenderY, 0);
                    }
                    try {
                    if (!animatePerToken || activeK <= .001f) {
                        for (int wordIndex = first; wordIndex <= last; wordIndex++) {
                            String text = words.get(wordIndex).word;
                            FontManager.pf65bold.drawString(text, placement.x[wordIndex], rowRenderY + 2.0,
                                    hexColor(0, 0, 0, alpha * qBaseAlpha * .48f));
                            FontManager.pf65bold.drawString(text, placement.x[wordIndex], rowRenderY,
                                    qplayerTextColor(alpha * qBaseAlpha));
                        }
                        continue;
                    }

                    for (int wordIndex = first; wordIndex <= last; wordIndex++) {
                        double[] lifts = placement.lifts[wordIndex];
                        long[] starts = placement.charStarts[wordIndex];
                        for (int c = 0; c < lifts.length; c++) {
                            lifts[c] = qplayerSyllableLift(starts[c], songProgress);
                        }
                    }

                    int glowPad = TextGlow.padding(FontManager.pf65bold, .034);
                    double layerLeft = rowLeft - 8.0 - glowPad;
                    double layerRight = rowRight + 8.0 + glowPad;
                    double layerTop = rowRenderY - 2.0 - glowPad;
                    double layerBottom = rowRenderY + fontHeight + 6.0 + glowPad;
                    io.github.humbleui.skija.Canvas ktvCanvas = SkijaGfx.canvas();
                    var area = io.github.humbleui.types.Rect.makeLTRB(
                            (float) layerLeft, (float) layerTop, (float) layerRight, (float) layerBottom);
                    boolean deferred = !progressBarDragging && CompositionLyrics.near(songProgress,
                            words.get(first).timestamp, words.get(last).timestamp + Math.max(0, words.get(last).duration))
                            && deferQplayerRow(words, placement, first, last, rowRenderY, songProgress, activeK,
                            alpha * qBaseAlpha, area, rowLeft, rowRight);
                    if (!deferred) {
                        int ktvLayer = ktvCanvas == null ? -1 : ktvCanvas.saveLayer(area, null);
                        try {
                            drawQplayerInk(words, placement, first, last, rowRenderY, songProgress,
                                    activeK, alpha * qBaseAlpha);
                            if (ktvCanvas != null) {
                                double sweepX = qplayerSweepX(words, placement, first, last,
                                        rowLeft, rowRight, songProgress);
                                applyQplayerSweepMask(ktvCanvas, sweepX, layerLeft, layerRight,
                                        layerTop, layerBottom - layerTop, activeK);
                            }
                        } finally {
                            if (ktvLayer >= 0) ktvCanvas.restoreToCount(ktvLayer);
                        }
                    }

                    // 副歌强调：整行的持续音发光更足。曲线由段号（bar/circle/beam）决定，
                    // 非副歌行恒为 0，所以这里的系数退化成 1，行为与加这段之前一致。
                    float chorusK = (float) CloudMusic.chorusEmphasis(lyric, songProgress);
                    for (int wordIndex = first; wordIndex <= last; wordIndex++) {
                        LyricLine.Word word = words.get(wordIndex);
                        long wordEnd = word.timestamp + Math.max(0L, word.duration);
                        long wordDuration = wordEnd - word.timestamp;
                        if (wordDuration < 1500L) continue;
                        if (songProgress < word.timestamp || songProgress > wordEnd) continue;
                        double progress = (songProgress - word.timestamp) / (double) Math.max(1L, wordDuration);
                        float glowAlpha = activeK
                                * LyricTimeline.smoothStep(progress / .18)
                                * (1f - LyricTimeline.smoothStep((progress - .90) / .10))
                                * (.55f * (1f + .9f * chorusK)) * qBaseAlpha;
                        if (glowAlpha <= .01f) continue;
                        LyricWordGlow.draw(word, placement.x[wordIndex],
                                rowRenderY - qplayerWordRibbonLift(word, songProgress, activeK),
                                alpha * glowAlpha);
                    }
                    } finally {
                        if (rowHGuard) api.getGLStateManager().popMatrix();
                    }
                } else {
                    String text = plainRows[row];
                    double rowX = columnRightAligned
                            ? columnLeft + columnWidth - FontManager.pf65bold.getStringWidthD(text)
                            : columnLeft;
                    double rowWidth = Math.max(1.0, FontManager.pf65bold.getStringWidthD(text));
                    double rowHScale = Math.min(1.0,
                            columnWidth / (rowWidth * Math.max(1.0, lineScale)));
                    boolean rowHGuard = rowHScale < .999;
                    if (rowHGuard) {
                        api.getGLStateManager().pushMatrix();
                        api.getGLStateManager().translate(lineScaleAnchorX, rowRenderY, 0);
                        api.getGLStateManager().scale(rowHScale, 1, 1);
                        api.getGLStateManager().translate(-lineScaleAnchorX, -rowRenderY, 0);
                    }
                    try {
                    FontManager.pf65bold.drawString(text, rowX, rowRenderY + 2.0,
                            hexColor(0, 0, 0, alpha * qBaseAlpha * .48f));
                    FontManager.pf65bold.drawString(text, rowX, rowRenderY,
                            qplayerTextColor(alpha * qBaseAlpha));
                    maxRowRightX = Math.max(maxRowRightX,
                            rowX + FontManager.pf65bold.getStringWidthD(text));
                    } finally {
                        if (rowHGuard) api.getGLStateManager().popMatrix();
                    }
                }
            }

            if (lyric.translationText != null && !lyric.translationText.trim().isEmpty()) {
                double translationY = renderBaseY + (rowCount - 1) * lineStep
                        + fontHeight * .85 + 8.0;
                String[] strings = metrics(lyric).wrappedRows(FontManager.pf34bold, lyric.translationText, LyricLineLayout.wrapWidth(columnWidth));
                for (String string : strings) {
                    double translationX = columnRightAligned
                            ? columnLeft + columnWidth - FontManager.pf34bold.getStringWidthD(string)
                            : columnLeft;
                    FontManager.pf34bold.drawString(string, translationX, translationY + 2.0,
                            hexColor(0, 0, 0, alpha * qBaseAlpha * .75f * .48f));
                    FontManager.pf34bold.drawString(string, translationX, translationY,
                            qplayerTextColor(alpha * qBaseAlpha * .75f));
                    translationY += FontManager.pf34bold.getHeight() + 4;
                }
            }

            api.getGLStateManager().popMatrix();
    }

    // ── qplayer 全屏歌词动效 ───────────────────────────────────────

    private int qplayerTextColor(float alpha) {
        return hexColor(.902f, .902f, .902f, alpha);
    }

    private void qplayerBuildGroups() {
        List<LyricLine> lines = CloudMusic.lyrics;
        int size = lines.size();
        String trackKey = CloudMusic.lyricsTrackKey;
        if (!qplayerGroupsDirty && java.util.Objects.equals(qplayerGroupsTrackKey, trackKey)
                && qplayerGroupsRevision == CloudMusic.lyricsRevision
                && qplayerLineToGroup.length == size) {
            return;
        }
        if (qplayerGroupStart.length != size || qplayerGroupEnd.length != size
                || qplayerLineToGroup.length != size || qplayerInterludeBefore.length != size) {
            qplayerGroupStart = new int[size];
            qplayerGroupEnd = new int[size];
            qplayerLineToGroup = new int[size];
            qplayerInterludeBefore = new double[size];
        }
        java.util.Arrays.fill(qplayerLineToGroup, -1);

        int groupCount = 0;
        int index = 0;
        while (index < size) {
            if (lines.get(index).isBreakLine) {
                index++;
                continue;
            }
            int start = index;
            int end = index;
            while (end + 1 < size && !lines.get(end + 1).isBreakLine
                    && LyricDuetGroups.sharesGroup(lines.get(start), lines.get(end + 1))) {
                end++;
            }
            qplayerGroupStart[groupCount] = start;
            qplayerGroupEnd[groupCount] = end;
            for (int i = start; i <= end; i++) qplayerLineToGroup[i] = groupCount;
            groupCount++;
            index = end + 1;
        }
        qplayerGroupCount = groupCount;
        if (qplayerGroupStartTimes.length < groupCount) {
            qplayerGroupStartTimes = new long[groupCount];
            qplayerGroupEndTimes = new long[groupCount];
        }
        for (int group = 0; group < groupCount; group++) {
            long startMs = Long.MAX_VALUE;
            long endMs = Long.MIN_VALUE;
            for (int i = qplayerGroupStart[group]; i <= qplayerGroupEnd[group]; i++) {
                LyricLine line = lines.get(i);
                startMs = Math.min(startMs, line.timestamp);
                endMs = Math.max(endMs, line.timestamp + Math.max(line.duration, 0L));
            }
            qplayerGroupStartTimes[group] = startMs == Long.MAX_VALUE ? 0L : startMs;
            qplayerGroupEndTimes[group] = endMs == Long.MIN_VALUE ? 0L : endMs;
        }
        qplayerGroupsTrackKey = trackKey;
        qplayerGroupsRevision = CloudMusic.lyricsRevision;
        qplayerGroupsDirty = false;
    }

    private long qplayerGroupStartMs(int groupIndex) {
        return groupIndex < 0 || groupIndex >= qplayerGroupCount ? 0L : qplayerGroupStartTimes[groupIndex];
    }

    private long qplayerGroupEndMs(int groupIndex) {
        return groupIndex < 0 || groupIndex >= qplayerGroupCount ? 0L : qplayerGroupEndTimes[groupIndex];
    }

    private float qplayerActiveK(int groupIndex, double positionMs) {
        if (groupIndex < 0 || groupIndex >= qplayerGroupCount) return 0f;
        return LyricTimeline.active(qplayerGroupStartMs(groupIndex), qplayerGroupEndMs(groupIndex), positionMs);
    }

    /**
     * qplayer 在滚动锚点交给下一组时，是在它首次可见变亮、
     * 早于它演唱 450ms 时。退出组保持自己的淡出和扫光时间线。
     */
    private LyricLine qplayerVisualAnchorLyric(double positionMs) {
        qplayerBuildGroups();
        List<LyricLine> lines = CloudMusic.lyrics;
        if (lines.isEmpty() || qplayerGroupCount == 0) return CloudMusic.currentLyric;

        int resultGroup = 0;
        for (int group = 0; group < qplayerGroupCount; group++) {
            if (LyricTimeline.fadeInStart(qplayerGroupStartMs(group)) > positionMs) break;
            resultGroup = group;
        }
        return lines.get(qplayerGroupStart[resultGroup]);
    }

    /** qplayer 的欠阻尼音节抬升：2px 峰值，ω0=3.7416574，ζ=0.935414。 */
    private static double qplayerSyllableLift(long startMs, double positionMs) {
        double elapsed = (positionMs - startMs) / 1000.0;
        if (elapsed <= 0.0) return 0.0;

        final double omega0 = 3.7416574;
        final double zeta = .935414;
        double dampedFrequency = zeta * omega0;
        double frequency = omega0 * Math.sqrt(1.0 - zeta * zeta);
        double envelope = Math.exp(-dampedFrequency * elapsed);
        double value = 1.0 - envelope * (Math.cos(frequency * elapsed)
                + (dampedFrequency / frequency) * Math.sin(frequency * elapsed));
        return 2.0 * Math.max(0.0, value);
    }

    /** qplayer 为持续词额外加的 2px 词带抬升，由词进度驱动。 */
    private static double qplayerWordRibbonLift(LyricLine.Word word, double positionMs, float activeK) {
        long end = word.timestamp + Math.max(0L, word.duration);
        long duration = Math.max(1L, end - word.timestamp);
        if (end - word.timestamp < 1500L) return 0.0;
        double progress = Math.max(0.0, Math.min(1.0, (positionMs - word.timestamp) / (double) duration));
        return 2.0 * Math.sin(Math.PI * progress) * Math.max(0f, Math.min(1f, activeK));
    }

    /** 按行和视口几何缓存 qplayer 换行，避免逐帧分配。 */
    private LyricWordPlacement qplayerPlacement(LyricLine lyric, List<LyricLine.Word> words,
                                           double columnLeft, double columnWidth, boolean rightAligned) {
        LyricWordPlacement placement = qplayerPlacementCache.get(lyric);
        if (placement == null || !placement.matches(lyric, FontManager.pf65bold,
                columnLeft, columnWidth, rightAligned)) {
            placement = LyricWordPlacement.build(lyric, metrics(lyric), FontManager.pf65bold,
                    columnLeft, columnWidth, rightAligned);
            qplayerPlacementCache.put(lyric, placement);
        }
        return placement;
    }

    private void drawQplayerInk(List<LyricLine.Word> words, LyricWordPlacement placement, int first, int last,
                                double rowRenderY, double songProgress, float activeK, float opacity) {
        for (int wordIndex = first; wordIndex <= last; wordIndex++) {
            LyricLine.Word word = words.get(wordIndex);
            String[] glyphs = placement.glyphs[wordIndex];
            double[] advances = placement.charAdvances[wordIndex];
            double x = placement.x[wordIndex];
            for (int charIndex = 0; charIndex < glyphs.length; charIndex++) {
                double y = rowRenderY - placement.lifts[wordIndex][charIndex]
                        - qplayerWordRibbonLift(word, songProgress, activeK);
                String glyph = glyphs[charIndex];
                FontManager.pf65bold.drawString(glyph, x, y + 2.0, hexColor(0, 0, 0, opacity * .48f));
                FontManager.pf65bold.drawString(glyph, x, y, qplayerTextColor(opacity));
                x += advances[charIndex];
            }
        }
    }

    private boolean deferQplayerRow(List<LyricLine.Word> words, LyricWordPlacement placement, int first, int last,
                                    double y, double position, float activeK, float opacity,
                                    io.github.humbleui.types.Rect bounds, double left, double right) {
        var spans = new java.util.ArrayList<CompositionLyrics.Span>(last - first + 1);
        for (int i = first; i <= last; i++) {
            LyricLine.Word word = words.get(i);
            long start = word.timestamp;
            long end = word.duration > 0 ? start + word.duration : i < last ? words.get(i + 1).timestamp : start + 1;
            spans.add(new CompositionLyrics.Span(start, Math.max(start + 1, end),
                    placement.x[i], placement.x[i] + placement.widths[i]));
        }
        return CompositionLyrics.row(position, spans, bounds, left - 32, right + 32, 16, 8,
                0xffffffff, qplayerDarkMask(activeK), false,
                () -> drawQplayerInk(words, placement, first, last, y, position, activeK, opacity));
    }

    private static int qplayerDarkMask(float activeK) {
        float maskAlpha = 1f - (1f - .36f) * Math.max(0f, Math.min(1f, activeK));
        return ((int) (maskAlpha * 255f) << 24) | 0x00FFFFFF;
    }

    /** qplayer 的行扫光前沿。在该行之外偏移两个羽化宽度。 */
    private static double qplayerSweepX(List<LyricLine.Word> words, LyricWordPlacement placement,
                                        int first, int last, double rowLeft, double rowRight,
                                        double positionMs) {
        LyricLine.Word firstWord = words.get(first);
        LyricLine.Word lastWord = words.get(last);
        long lastEnd = lastWord.timestamp + Math.max(0L, lastWord.duration);
        if (positionMs < firstWord.timestamp) return rowLeft - 32.0;
        if (positionMs >= lastEnd) return rowRight + 32.0;

        for (int index = first; index <= last; index++) {
            LyricLine.Word word = words.get(index);
            long start = word.timestamp;
            long end = word.duration > 0L ? start + word.duration
                    : (index + 1 <= last ? words.get(index + 1).timestamp : start + 1L);
            if (end <= start) end = start + 1L;
            if (positionMs < start) return placement.x[index];

            double left = placement.x[index];
            double right = left + placement.widths[index];
            if (positionMs < end) {
                return left + (right - left) * ((positionMs - start) / (double) (end - start));
            }
        }
        return rowRight;
    }

    /**
     * qplayer 的 16px DST_IN 扫光。渐变本身只有 16px 宽，但 DST_IN
     * 矩形覆盖整行层，正如 qplayer 平移的大矩形。
     */
    private static void applyQplayerSweepMask(io.github.humbleui.skija.Canvas canvas,
                                              double sweepX, double layerLeft, double layerRight,
                                              double layerTop, double layerHeight, float activeK) {
        int dark = qplayerDarkMask(activeK);
        try (io.github.humbleui.skija.Shader gradient = io.github.humbleui.skija.Shader.makeLinearGradient(
                (float) (sweepX - 8.0), (float) layerTop,
                (float) (sweepX + 8.0), (float) layerTop,
                new int[]{0xFFFFFFFF, dark})) {
            io.github.humbleui.skija.Paint paint = SkijaGfx.fillShader(gradient);
            paint.setBlendMode(io.github.humbleui.skija.BlendMode.DST_IN);
            canvas.drawRect(io.github.humbleui.types.Rect.makeLTRB(
                    (float) layerLeft, (float) layerTop,
                    (float) layerRight, (float) (layerTop + layerHeight)), paint);
            paint.setShader(null);
            paint.setBlendMode(SkijaGfx.blendMode());
        }
    }

    /** qplayer 闲置/活动基础亮度：0.22 → 1.0，由组时间线驱动。 */
    private static float qplayerBaseAlpha(float activeK) {
        return .22f + .78f * Math.max(0f, Math.min(1f, activeK));
    }

    /** 适配到 MuoniumPlayer 原生主文本框的 qplayer 深度强调。 */
    private static double qplayerLineScale(float activeK, double readingCenterY,
                                           double lineCenterY, double referenceHeight) {
        double reference = Math.max(40.0, referenceHeight);
        double proximity = 1.0 - Math.min(1.0, Math.abs(lineCenterY - readingCenterY) / reference);
        double emphasis = Math.max(0f, Math.min(1f, activeK)) * proximity;
        return .97 + .17 * emphasis;
    }

    /** 项目原生副车绘制助手：原始顶部坐标语义和 +4 行距。 */
    private double drawQplayerSubline(LyricLine lyric, String text, double columnLeft, double columnWidth,
                                      boolean rightAligned, double subY, float alpha) {
        String[] rows = metrics(lyric).wrappedRows(FontManager.pf34bold, text, columnWidth);
        for (String row : rows) {
            double x = rightAligned
                    ? columnLeft + columnWidth - FontManager.pf34bold.getStringWidthD(row)
                    : columnLeft;
            FontManager.pf34bold.drawString(row, x, subY + 2.0,
                    hexColor(0, 0, 0, alpha * .48f));
            FontManager.pf34bold.drawString(row, x, subY, qplayerTextColor(alpha));
            subY += FontManager.pf34bold.getHeight() + 4;
        }
        return subY;
    }

    /**
     * qplayer 的间奏常量是为 28px 歌词字体调的。MuoniumPlayer 的 pf65 槽按
     * 32.5px 创建并报告不同的行框，因此缩放几何，而非使用
     * 原始像素常量。
     */
    private static double qplayerInterludeScale() {
        return Math.max(1.0, FontManager.pf65bold.getHeight() / 28.0);
    }

    /**
     * 原生歌词组已含 20px 行间距。从缩放后的 qplayer
     * 槽中减去它，使两个歌词块之间的总距离保持 qplayer 大小，而非
     * 在 MuoniumPlayer 的原生间距之上意外再加上 qplayer 的槽。
     */
    private static double qplayerInterludeSlotHeight() {
        return Math.max(0.0, 40.0 * qplayerInterludeScale() - getLyricLineSpacing());
    }

    private static double qplayerInterludeDotRadius() {
        return 6.8 * qplayerInterludeScale();
    }

    private static double qplayerInterludeDotSpacing() {
        return 27.0 * qplayerInterludeScale();
    }

    /**
     * 重建 qplayer 的文档布局。间奏槽是动态的，随播放头扩展/折叠，
     * 因此 lineTops 和 targetScroll 刻意每帧重算。
     */
    private void updateLyricPositions(double posY, double height, double width,
                                      LyricLine currentLyric, double playheadMs, boolean manualScroll) {
        if (currentLyric == null) return;
        List<LyricLine> lines = CloudMusic.lyrics;
        int size = lines.size();
        if (size == 0) return;

        synchronized (CloudMusic.lyrics) {
            qplayerBuildGroups();
            if (qplayerGroupCount == 0) return;
            if (lyricDocTop.length != size) lyricDocTop = new double[size];
            double[] docTop = lyricDocTop;

            int anchorIndex = preparedAnchor >= 0 && preparedAnchor < size && lines.get(preparedAnchor) == currentLyric
                    ? preparedAnchor : Math.max(0, lines.indexOf(currentLyric));
            int visibleStart = Math.max(0, LyricDuetGroups.groupStart(lines, anchorIndex) - LyricPreparationQueue.RADIUS);
            int visibleEnd = Math.min(size, LyricDuetGroups.groupEnd(lines, anchorIndex) + LyricPreparationQueue.RADIUS + 1);
            // Far-away heights are filled cooperatively by prepareFrame. Their prefix contribution
            // cancels out in docTop + restOffset, so the visible window keeps the identical geometry.
            for (int i = visibleStart; i < visibleEnd; i++) {
                LyricLine lyric = lines.get(i);
                if (!lyric.isBreakLine) metrics(lyric).computeHeight(lyric, LyricLineLayout.wrapWidth(LyricDuetGroups.columnWidth(width, lyric.duetSlot)));
            }

            for (int group = 0; group < qplayerGroupCount; group++) {
                long previousEnd = group == 0 ? 0L : qplayerGroupEndMs(group - 1);
                long currentStart = qplayerGroupStartMs(group);
                long effectiveEnd = currentStart - 250L;
                long gap = effectiveEnd - previousEnd;
                qplayerInterludeBefore[group] = gap >= 2000L
                        ? qplayerInterludeSlot(playheadMs, previousEnd, effectiveEnd, qplayerInterludeSlotHeight())
                        : 0.0;
            }

            double cursor = 0.0;
            for (int group = 0; group < qplayerGroupCount; group++) {
                double groupTop = cursor + qplayerInterludeBefore[group];
                for (int i = qplayerGroupStart[group]; i <= qplayerGroupEnd[group]; i++) {
                    docTop[i] = groupTop;
                    groupTop += metrics(lines.get(i)).height + getLyricLineSpacing();
                }
                cursor = groupTop;
            }
            for (int i = 0; i < size; i++) {
                if (lines.get(i).isBreakLine) docTop[i] = cursor;
            }

            int anchorGroup = -1;
            for (int group = 0; group < qplayerGroupCount; group++) {
                if (LyricTimeline.fadeInStart(qplayerGroupStartMs(group)) > playheadMs) break;
                anchorGroup = group;
            }

            double targetScroll = 0.0;
            if (anchorGroup >= 0) {
                double blockTop = docTop[qplayerGroupStart[anchorGroup]];
                double groupBottom = docTop[qplayerGroupEnd[anchorGroup]]
                        + metrics(lines.get(qplayerGroupEnd[anchorGroup])).height;
                targetScroll = (blockTop + groupBottom) * .5;
                double topLimit = blockTop + height * lyricFraction() - 12.0;
                targetScroll = Math.min(targetScroll, topLimit);
                double bottomLimit = groupBottom - height * (1.0 - lyricFraction()) + 12.0;
                if (bottomLimit <= topLimit) {
                    targetScroll = Math.max(targetScroll, bottomLimit);
                }
            }

            qplayerInInterlude = false;
            qplayerInterludeNextGroup = -1;
            int timelineGroup = -1;
            for (int group = 0; group < qplayerGroupCount; group++) {
                if (qplayerGroupStartMs(group) > playheadMs) break;
                timelineGroup = group;
            }

            int nextGroup = -1;
            long gapStart = -1L;
            if (timelineGroup < 0 && qplayerGroupCount > 0) {
                nextGroup = 0;
                gapStart = 0L;
            } else if (timelineGroup >= 0 && timelineGroup + 1 < qplayerGroupCount
                    && playheadMs >= qplayerGroupEndMs(timelineGroup)) {
                nextGroup = timelineGroup + 1;
                gapStart = qplayerGroupEndMs(timelineGroup);
            }
            if (nextGroup >= 0) {
                long effectiveEnd = qplayerGroupStartMs(nextGroup) - 250L;
                long gap = effectiveEnd - gapStart;
                if (playheadMs < effectiveEnd && gap >= 2000L) {
                    qplayerInInterlude = true;
                    qplayerInterludeNextGroup = nextGroup;
                    qplayerInterludeStartMs = gapStart;
                    if (anchorGroup != nextGroup) {
                        double slotHeight = qplayerInterludeBefore[nextGroup];
                        targetScroll = docTop[qplayerGroupStart[nextGroup]]
                                - slotHeight + slotHeight * .5;
                    }
                }
            }

            int lastLine = qplayerGroupEnd[qplayerGroupCount - 1];
            double contentEnd = docTop[lastLine] + metrics(lines.get(lastLine)).height;
            if (contentEnd > height) {
                double edgePad = height * .7;
                double minimum = height * lyricFraction() - edgePad;
                double maximum = contentEnd - height * (1.0 - lyricFraction()) + edgePad;
                targetScroll = Math.max(minimum, Math.min(maximum, targetScroll));
            }

            double centerY = posY + height * lyricFraction();
            double restOffset = centerY - targetScroll;
            scrollMotion.apply(lines, docTop, restOffset,
                    qplayerGroupStart[Math.max(0, anchorGroup)], playheadMs,
                    qplayerInInterlude, manualScroll);
        }
    }

    /** qplayer/AMLL 间奏槽：两端各 150ms smoothstep 展开。 */
    private static double qplayerInterludeSlot(double positionMs, long startMs, long endMs, double height) {
        if (positionMs < startMs || positionMs > endMs) return 0.0;
        double elapsed = positionMs - startMs;
        double progress;
        if (elapsed < 150.0) progress = elapsed / 150.0;
        else if (endMs - positionMs < 150.0) progress = (endMs - positionMs) / 150.0;
        else progress = 1.0;
        return height * LyricTimeline.smoothStep(progress);
    }

    private void renderQplayerInterludeDots(double left, double width, double firstRowHeight,
                                            double fontHeight, double positionMs, float alpha) {
        if (!qplayerInInterlude || qplayerInterludeNextGroup < 0
                || qplayerInterludeNextGroup >= qplayerGroupCount) return;
        List<LyricLine> lines = CloudMusic.lyrics;
        int nextLineIndex = qplayerGroupStart[qplayerInterludeNextGroup];
        if (nextLineIndex >= lines.size()) return;
        double slotHeight = qplayerInterludeBefore[qplayerInterludeNextGroup];
        if (slotHeight <= 4.0) return;

        LyricLine nextLine = lines.get(nextLineIndex);
        double nextTop = metrics(nextLine).posY + browse.offset();
        // MuoniumPlayer 的行顶已是原生文本顶坐标。qplayer 的基线
        //偏移不得在此添加；那样做会把点推向下一首歌词。
        double totalGap = slotHeight + getLyricLineSpacing();
        double prevTextBottom = nextTop - totalGap;
        double nextTextTop = nextTop;
        double dotRadius = qplayerInterludeDotRadius();
        double dotSpacing = qplayerInterludeDotSpacing();
        double anchorY = (prevTextBottom + nextTextTop) * .5 - dotRadius;
        boolean dotsRight = LyricDuetGroups.rightAligned(nextLine.duetSlot);
        double dotsWidth = 2.0 * dotRadius + 2.0 * dotSpacing;
        double dotsX = dotsRight ? Math.max(left, left + width - dotsWidth) : left;

        long effectiveEnd = qplayerGroupStartMs(qplayerInterludeNextGroup) - 250L;
        long interludeDuration = effectiveEnd - qplayerInterludeStartMs;
        renderQplayerInterludeDots(dotsX, anchorY,
                (long) Math.floor(positionMs) - qplayerInterludeStartMs,
                interludeDuration, alpha);
    }

    private void renderQplayerInterludeDots(double left, double anchorY,
                                            long currentDuration, long interludeDuration, float alpha) {
        if (currentDuration < 0L || currentDuration > interludeDuration || interludeDuration <= 0L) return;

        long fadeInEnd = Math.min(600L, (long) (interludeDuration * 0.20));
        long scaleRamp = Math.min(1500L, (long) (interludeDuration * 0.35));
        long exitScale = Math.min(750L, (long) (interludeDuration * 0.20));
        long exitOpacity = Math.min(375L, (long) (interludeDuration * 0.10));
        if (fadeInEnd <= 0L) fadeInEnd = 1L;

        double breatheDuration = interludeDuration / Math.ceil(interludeDuration / 1500.0);
        double scale = 1.0 + Math.sin(1.5 * Math.PI - (currentDuration / breatheDuration) * 2.0) / 20.0;
        double globalOpacity = 1.0;
        if (currentDuration < fadeInEnd) globalOpacity *= currentDuration / (double) fadeInEnd;
        if (currentDuration < scaleRamp) scale *= 1.0 - Math.pow(2.0, -10.0 * currentDuration / (double) scaleRamp);
        long remaining = interludeDuration - currentDuration;
        if (remaining < exitScale) {
            scale *= 1.0 - easeInOutBackQplayer((exitScale - remaining) / (double) exitScale / 2.0);
        }
        if (remaining < exitOpacity) {
            globalOpacity *= Math.max(0.0, Math.min(1.0, remaining / (double) exitOpacity));
        }

        long dotsDuration = Math.max(1L, interludeDuration - exitScale);
        scale = Math.max(0.0, scale) * .7;
        if (scale < .01) return;

        double opacity0 = clampQplayer(.25, currentDuration * 3.0 / dotsDuration * .75, 1.0);
        double opacity1 = clampQplayer(.25, (currentDuration - dotsDuration / 3.0) * 3.0 / dotsDuration * .75, 1.0);
        double opacity2 = clampQplayer(.25, (currentDuration - dotsDuration * 2.0 / 3.0) * 3.0 / dotsDuration * .75, 1.0);

        double dotRadius = qplayerInterludeDotRadius();
        double dotSpacing = qplayerInterludeDotSpacing();
        double cx0 = left + dotRadius;
        double cy = anchorY + dotRadius;
        api.getGLStateManager().pushMatrix();
        api.getGLStateManager().translate(cx0 + dotSpacing, cy, 0);
        api.getGLStateManager().scale(scale, scale, 1);
        api.getGLStateManager().translate(-(cx0 + dotSpacing), -cy, 0);
        try {
            io.github.humbleui.skija.Canvas canvas = SkijaGfx.canvas();
            if (canvas == null) return;
            double[] opacities = {globalOpacity * opacity0, globalOpacity * opacity1, globalOpacity * opacity2};
            for (int i = 0; i < 3; i++) {
                float dotAlpha = (float) Math.max(0.0, Math.min(1.0, opacities[i])) * alpha;
                io.github.humbleui.skija.Paint paint = SkijaGfx.fill(0x00FFFFFF | ((int) (dotAlpha * 255f) << 24));
                paint.setAntiAlias(true);
                canvas.drawCircle((float) (cx0 + i * dotSpacing), (float) cy,
                        (float) dotRadius, paint);
            }
        } finally {
            api.getGLStateManager().popMatrix();
        }
    }

    private static double easeInOutBackQplayer(double value) {
        double c1 = 1.70158;
        double c2 = c1 * 1.525;
        return value < .5
                ? (Math.pow(2 * value, 2) * ((c2 + 1) * 2 * value - c2)) / 2
                : (Math.pow(2 * value - 2, 2) * ((c2 + 1) * (value * 2 - 2) + c2) + 2) / 2;
    }

    private static double clampQplayer(double minimum, double value, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private double getCoverSizeMax() {
        NCMScreen screen = NCMScreen.getInstance();
        return getCoverSizeMax(screen.getPanelWidth(), screen.getPanelHeight());
    }

    private double getCoverSizeMax(double width, double height) {
        return LyricsPanelGeometry.coverSizeMax(width, height);
    }

    private double getCoverSizeMin() {
        return getCoverSizeMax() * .8;
    }

    /**
     * 把 automix 的接缝画在这条进度条上：竖线是「从这里开始切」，半透明带子是「这一段两首叠着」。
     *
     * <p>读数只有 {@link CloudMusic#automixCueNow()} 这一个来源，它返回 {@code null} 的几种情况
     * （还没预备、预备已作废、系统播放器镜像态、设置里关掉）一律不画，也不补一个「大概在曲尾」的
     * 猜测位置 —— 那些场合下一次切换根本不会交叠，画出来就是预报一件不会发生的事。</p>
     *
     * <p>本帧的播放位置用传进来的 {@code snapshot}，与进度条自身同一个时钟；记号归属的那一首也
     * 从同一份快照取 id，换歌时直接吸附而不是从上一首的位置飘过来。</p>
     */
    private void drawAutomixCue(double barX, double barTop, double barWidth, double barHeight,
                                float alpha, CloudMusic.PlaybackSnapshot snapshot) {
        AutomixCueMarker cue = CloudMusic.automixCueNow();
        long songId = snapshot == null ? Long.MIN_VALUE : snapshot.songId;
        if (songId != automixCueSongId) {
            automixCueSongId = songId;
            automixCueGlide.reset();
        }
        if (cue == null) {
            automixCueGlide.reset();
            return;
        }
        AutomixCuePainter.paint(barX, barTop, barWidth, barHeight,
                automixCueGlide.update(cue), cue.fading, alpha);
    }

    private void renderControlsPart(double mouseX, double mouseY, double posX, double posY, double width, double height,
                                    float alphaIn, CloudMusic.PlaybackSnapshot snapshot, PlaybackPresentation presentation) {
        // 左栏这一簇（信息块 / 进度条 / 音量 / 控制键）比页面底色再晚一档到场：接力封面正飞在
        // 它们头上，一起冒出来会糊成一片。用局部量而不是就地改参数，理由同 renderLyrics ——
        // 封面阴影那个 bloom lambda 捕获了它。
        float alpha = alphaIn * (float) CoverHeroTransition.chromeFade();

        // 这里不再取 snapshot.player：镜像态下它恒为 null，进度与拖动都改问 hasPlaybackClock()。
        // 播完最后一首、或者被停止之后 currentlyPlaying 就是 null，而这一层还在淡出、仍要画好几帧。
        // renderBackground 早就按 null 处理了，这里漏了整整三处 —— 于是「一起听最后一曲结束」直接
        // 崩渲染线程。没有曲目时封面与曲名整组让位（这也正是曲名本该消失的样子），进度条与控制键
        // 照常画：它们只依赖 snapshot 里的时间与 player，和曲目对象无关。
        Music music = presentation.displayTrack;

        double coverSizeMax = this.getCoverSizeMax(width, height);
        double coverSizeMin = coverSizeMax * .8;
        double coverCenterX = posX + width * .24;
        double coverCenterY = posY + height * .30;
        coverSize = Interpolations.interpolate(coverSize, !CloudMusic.isAudibleNow() ? coverSizeMin : coverSizeMax, 0.2f);

        double coverSizePerc = coverSize / coverSizeMax;
        double coverRadius = 7;
        double coverLeft = coverCenterX - coverSize * .5;
        double coverTop = coverCenterY - coverSize * .575;

        // 把封面这一帧真正落在屏幕上的矩形回报给接力动画。接力封面画在 onRender 那层 contentScale
        // 之外，所以要先按面板中心把矩形换算过去，两边才在同一坐标空间里，落地才能严丝合缝。
        double coverContentScale = getContentScale(this.alpha);
        double panelCenterX = posX + width * .5;
        double panelCenterY = posY + height * .5;
        CoverHeroTransition.setTarget(
                panelCenterX + (coverLeft - panelCenterX) * coverContentScale,
                panelCenterY + (coverTop - panelCenterY) * coverContentScale,
                coverSize * coverContentScale,
                coverRadius * coverSizePerc * coverContentScale);

        // 飞行期间这张封面连同它的阴影一起让位，交给 CoverHeroTransition 在更外层画：
        // 不让位的话同一张封面会同时出现在两个位置。
        boolean heroOwnsCover = CoverHeroTransition.suppressPanelCover();
        if (alpha <= .004f) return;

        if (!heroOwnsCover) {
            api.getGLStateManager().pushMatrix();
            this.scaleAtPos(posX + width * .5, posY + height * .5, (.925 + (alpha * 0.075)));
            SkijaEffects.bloom(() -> {
                this.roundedRect(coverLeft, coverTop, coverSize, coverSize, coverRadius * coverSizePerc, -.5, 0, 0, 0, alpha * .4f);
            });
            api.getGLStateManager().popMatrix();
        }

        api.getGLStateManager().disableAlpha();

        // 没有新曲目时也不要留着上一张封面淡出：那是换歌交叉淡入用的，停播时它只会挂在原地。
        if (coverAlpha >= .999f) outgoingTrack = null;
        ITextureObject outgoingCover = music == null ? null
                : CoverHeroTransition.texture(presentation.preparing ? snapshot.music : outgoingTrack);
        if (!heroOwnsCover && outgoingCover != null) {
            api.getGLStateManager().bindTexture(outgoingCover.getGlTextureId());
            this.roundedRectTextured(coverLeft, coverTop, coverSize, coverSize, coverRadius * coverSizePerc, alpha);
        }

        // 动态封面(网易云 MP4 抽帧)就绪后优先用它,否则保持静态封面。
        ITextureObject tex = CoverHeroTransition.texture(music);
        if (tex != null && !presentation.preparing) coverAlpha = Interpolations.interpolate(coverAlpha, 1.0f, 0.2f);
        float mix = presentation.preparing
                ? (float) Math.min(1.0, navigationMotion.progress(SPlayerStyle.frameNanos()) * 3.0) : coverAlpha;
        if (heroOwnsCover) {
            CoverHeroTransition.setArtwork(tex, outgoingCover, mix);
        } else if (tex != null) {
            api.getGLStateManager().bindTexture(tex.getGlTextureId());
            tex.linearFilter();
            this.roundedRectTextured(coverLeft, coverTop, coverSize, coverSize,
                    coverRadius * coverSizePerc, alpha * mix);
        }

        double elementsXOffset = coverCenterX - coverSizeMax * .5;
        double elementsYOffset = coverCenterY + coverSizeMax * .45 + 8;

        // 传送带整块贴着底边算，位置与曲目信息无关：信息块的高度会随"这一首有没有别名、
        // 有没有专辑名"变化，让进度条跟着它排版就会每次换歌上下跳一下。
        double volumeBarYOffset = posY + height - Math.max(18, height * .08);
        double progressBarYOffset = volumeBarYOffset - Math.max(TRANSPORT_ZONE_MIN, height * .175);

        if (presentation.preparing && !heroOwnsCover && tex == null) {
            int accent = NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
            roundedRect(coverLeft, coverTop, coverSize, coverSize, coverRadius * coverSizePerc,
                    reAlpha(accent, alpha * .14f));
            double center = coverLeft + coverSize * .5;
            double phase = System.nanoTime() / 1_000_000_000.0;
            for (int index = 0; index < 3; index++) {
                double pulse = .5 + .5 * Math.sin(phase * 5.0 - index * .8);
                roundedRect(center - 11 + index * 8, coverTop + coverSize * .5 - 2 - pulse * 5,
                        4, 4 + pulse * 10, 2, reAlpha(accent, alpha * .75f));
            }
        }

        double infoBottom = nowPlaying.render(music, elementsXOffset, elementsYOffset, coverSizeMax,
                alpha, progressBarYOffset - INFO_BAR_GAP);
        // 面板矮到连"曲名 + 艺人"两行都塞不进去时让进度条让路：宁可挤了传送带，也不压住文字。
        progressBarYOffset = Math.max(progressBarYOffset, infoBottom + INFO_BAR_GAP);

        // progressbar 背景
        double progressBarWidth = coverSizeMax;

        roundedRect(elementsXOffset, progressBarYOffset - progressBarHeight * .5, progressBarWidth, progressBarHeight, (this.progressBarHeight / 8.0f) * 2.5, hexColor(1, 1, 1, alpha * .5f));

        double currentTimeMillis = snapshot.positionMs;
        double totalTimeMillis = snapshot.durationMs;
        // 「有没有可用的播放时钟」不能问 snapshot.player：镜像态下出声的是外部播放器，
        // player 恒为 null，而进度条会因此整条停在 0、拖动也没反应。
        boolean clockReady = !presentation.preparing && CloudMusic.hasPlaybackClock()
                && !closing && progressBarWidth > 0 && totalTimeMillis > 0
                && !NCMScreen.getInstance().isModalOverlayActive() && !TouchGestures.get().isVerticalDrag();
        boolean lmbDown = Mouse.isButtonDown(0);
        if (progressBarDragging) {
            updateScrub(presentation, snapshot, clockReady, lmbDown, mouseX - elementsXOffset, progressBarWidth);
        }
        // 直播态 durationMs=0、positionMs=已收听时长：总时长没落地时进度比例必须归 0，
        // 否则 elapsed/0 会被 Math.max(1.0, 0) 放大成巨数，进度条画出一个溢出的巨块。
        // 恢复态仍展示记忆比例；clockReady 只约束后面的拖动/seek，不清空显示。
        double perc = presentation.preparing || totalTimeMillis <= 0.0 ? 0
                : Math.max(0.0, Math.min(1.0, clockReady && (progressBarDragging || releasedPreview)
                        ? progressBarProgressOverride : currentTimeMillis / totalTimeMillis));

        // 播放进度条填充：MC 1.8.9 主 framebuffer 无 stencil，stencil 裁剪失效，改为按 perc 直接画 partial 宽度圆角矩形。
        double fillWidth = progressBarWidth * perc;
        if (presentation.preparing) {
            double phase = System.nanoTime() / 440_000_000.0;
            double travel = .5 - .5 * Math.cos(phase * Math.PI * 2);
            double span = progressBarWidth * .22;
            int waiting = reAlpha(NCMScreen.getColor(NCMScreen.ColorType.ACCENT), alpha * .85f);
            if (!CompositionPlayback.loading(elementsXOffset, progressBarYOffset, progressBarWidth,
                    progressBarHeight, 2.5, span, waiting, phase, .44)) {
                roundedRect(elementsXOffset + (progressBarWidth - span) * travel,
                        progressBarYOffset - progressBarHeight * .5, span, progressBarHeight,
                        Math.min(2.5, progressBarHeight * .5), waiting);
            }
        } else if ((!clockReady || progressBarDragging || !CompositionPlayback.progress(snapshot, elementsXOffset,
                progressBarYOffset, progressBarWidth, progressBarHeight, progressBarHeight * .3125,
                hexColor(1, 1, 1, alpha))) && fillWidth > 0) {
            roundedRect(elementsXOffset, progressBarYOffset - progressBarHeight * .5, fillWidth,
                    progressBarHeight, Math.min((this.progressBarHeight / 8.0f) * 2.5, fillWidth * .5),
                    hexColor(1, 1, 1, alpha));
        }

        // automix 的接缝画在这条进度条上。画在时间标签之前，所以后面那两句 00:00 压在记号之上，
        // 竖线出头的一小截不会盖住数字。
        if (!presentation.preparing) drawAutomixCue(elementsXOffset, progressBarYOffset - progressBarHeight * .5,
                progressBarWidth, progressBarHeight, alpha, snapshot);

        boolean hoveringProgressBar = progressBarDragging || this.isHovered(mouseX, mouseY, elementsXOffset, progressBarYOffset - progressBarHeight * .5, progressBarWidth, 8);
        this.progressBarHeight = Interpolations.interpolate(this.progressBarHeight, hoveringProgressBar ? 8 : 5, 0.3f);

        if (clockReady && hoveringProgressBar && lmbDown && lmbPressEdge) {
            PlaybackBarFrame frame = PlaybackBarFrame.forDrag(presentation, snapshot);
            if (frame.seekable()) {
                dragOrigin = frame;
                progressBarDragging = true;
                progressBarProgressOverride = frame.fractionAt(mouseX - elementsXOffset, progressBarWidth);
            }
        }

        // curTime
        float curTime = progressBarDragging || releasedPreview ? (float) (progressBarProgressOverride * totalTimeMillis) : (float) currentTimeMillis;
        boolean buffering = !progressBarDragging && snapshot.player != null && snapshot.player.waitingForNetwork();
        FontManager.pf12bold.drawString(presentation.preparing ? "准备中" : buffering ? "缓冲中" : formatDuration(curTime), elementsXOffset, progressBarYOffset + 8, hexColor(1, 1, 1, alpha * .5f));
        String remainingTime = presentation.preparing ? "--:--" : "-" + formatDuration((float) (totalTimeMillis - curTime));
        FontManager.pf12bold.drawString(remainingTime, elementsXOffset + progressBarWidth - FontManager.pf12bold.getStringWidthD(remainingTime), progressBarYOffset + 8, hexColor(1, 1, 1, alpha * .5f));

        double volumeBarWidth = coverSizeMax - FontManager.music40.getStringWidthD("I")
                - FontManager.music40.getStringWidthD("J");
        double volumeBarXOffset = elementsXOffset + FontManager.music40.getStringWidthD("I") - 2;
        // 两个播放器界面都委托到这个确切控件，使拖拽行为、主题颜色、
        //悬停动画和灵动岛反馈保持同步。
        boolean hoveringVolumeBar = volumeControl.render(mouseX, mouseY, elementsXOffset - 8,
                volumeBarYOffset, progressBarWidth + 12.0, alpha);

        if (hoveringProgressBar || hoveringVolumeBar) {
            CursorUtils.setOverride(CursorUtils.HAND);
        }
        playPauseButton.setAlpha(alpha);
        playPauseButton.setWidth(32);
        playPauseButton.setHeight(32);
        playPauseButton.setPosition(volumeBarXOffset + volumeBarWidth * .5 - playPauseButton.getWidth() * .5, progressBarYOffset + (volumeBarYOffset - progressBarYOffset) * .5 - playPauseButton.getHeight() * .5);
        playPauseButton.renderWidget(mouseX, mouseY, 0);
        playPauseButton.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));

        // 回调已在字段初始化块挂一次（见上面的字段声明），每帧重挂是纯分配浪费。

        playPauseButton.fontOffsetY = 0;
        prev.setAlpha(alpha);
        prev.setWidth(32);
        prev.setHeight(32);
        prev.setPosition(volumeBarXOffset + volumeBarWidth * .5 - playPauseButton.getWidth() * .5 - 16 - prev.getWidth(), playPauseButton.getY());
        prev.renderWidget(mouseX, mouseY, 0);
        prev.fr = FontManager.music40;
        prev.fontOffsetY = 0;
        prev.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));

        next.setAlpha(alpha);
        next.setWidth(32);
        next.setHeight(32);
        next.setPosition(volumeBarXOffset + volumeBarWidth * .5 + playPauseButton.getWidth() * .5 + 16, playPauseButton.getY());
        next.renderWidget(mouseX, mouseY, 0);
        next.fr = FontManager.music40;
        next.fontOffsetY = 0;
        next.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));

        renderNavigationFeedback(playPauseButton.getX() + playPauseButton.getWidth() * .5,
                playPauseButton.getY() + playPauseButton.getHeight() + 4, alpha);
    }

    /** 只在点击后的短窗口出现：方向箭头 + 一条轻量滑入胶囊，随后自动淡出。 */
    private void renderNavigationFeedback(double centerX, double topY, float alpha) {
        if (!navigationMotion.active()) return;
        long now = System.nanoTime();
        float motionAlpha = alpha * navigationMotion.alpha(now);
        if (motionAlpha <= .01f) return;

        int accent = NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
        String label = navigationMotion.direction() < 0 ? "上一曲" : "下一曲";
        String icon = navigationMotion.direction() < 0 ? "E" : "H";
        double labelWidth = FontManager.pf12bold.getStringWidthD(label);
        double chipWidth = 47.0 + labelWidth;
        double chipHeight = 21.0;
        double chipX = centerX - chipWidth * .5 + navigationMotion.travel(now);
        double chipY = topY;

        roundedRect(chipX, chipY, chipWidth, chipHeight, 10.5,
                reAlpha(accent, motionAlpha * .16f));
        roundedOutline(chipX, chipY, chipWidth, chipHeight, 10.5, .75,
                new Color(reAlpha(accent, motionAlpha * .62f), true));
        FontManager.music40.drawString(icon, chipX + 8.0,
                chipY + chipHeight * .5 - FontManager.music40.getFontHeight() * .5 + 2.0,
                reAlpha(accent, motionAlpha));
        FontManager.pf12bold.drawString(label,
                chipX + 31.0 + Math.max(0.0, (chipWidth - 31.0 - labelWidth) * .5),
                chipY + chipHeight * .5 - FontManager.pf12bold.getFontHeight() * .5 + 1.0,
                hexColor(1, 1, 1, motionAlpha * .92f));
    }

    public void mouseClicked(double mouseX, double mouseY, int mouseButton) {
        // 浮层优先吃掉点击，避免穿透到下面的播放控件。
        if (this.styleQuickPanel.consumeClick(mouseX, mouseY, mouseButton)) {
            return;
        }
        playPauseButton.onMouseClickReceived(mouseX, mouseY, mouseButton);
        prev.onMouseClickReceived(mouseX, mouseY, mouseButton);
        next.onMouseClickReceived(mouseX, mouseY, mouseButton);
    }

    private String formatDuration(float totalMillis) {
        return LyricsPanelGeometry.formatDuration(totalMillis);
    }

    private void renderBackground(double posX, double posY, double width, double height,
                                  float alpha, CloudMusic.PlaybackSnapshot snapshot) {
        if (alpha <= .004f) return;
        Music current = snapshot.music;

        // The cover transition state also feeds the foreground album-art handoff.
        // Keep it independent from the backdrop implementation being replaced.
        if (current != null && current != prevMusic) {
            browse.reset();
            if (prevMusic != null) coverAlpha = 0.0f;
            outgoingTrack = prevMusic;
            prevMusic = current;
        }

        // 档位平级：0 = QPlayer 流体，1 = 模糊封面（独立音频律动背景），2 以后是 Folia 的四种样式。
        // 流体档走 QPlayerFluidLyricBackground 时临时把背景模式设为 0，画完立刻还原 ——
        // 于是「切到 Folia 再切回来」不会改写用户原来的 QPlayer 选择，两套参数各存各的。
        int kind = com.muoniumplayer.core.screens.ncm.foliabg.FoliaBackgroundOptions.currentKind();
        boolean rendered;
        if (kind == 1) {
            rendered = coverBackdrop.render(posX, posY, width, height, alpha, snapshot,
                    HudConfig.fullscreenLyricFluidStatic);
        } else if (!com.muoniumplayer.core.screens.ncm.foliabg.FoliaBackgroundOptions.isQPlayer(kind)) {
            rendered = foliaBackground.render(posX, posY, width, height, alpha, current);
        } else if (current == null) {
            rendered = false;
        } else {
            int previous = HudConfig.fullscreenLyricBackgroundMode;
            HudConfig.fullscreenLyricBackgroundMode = 0;
            try {
                rendered = fluidLyricBackground.render(posX, posY, width, height, alpha, current);
            } finally {
                HudConfig.fullscreenLyricBackgroundMode = previous;
            }
        }
        if (!rendered) {
            Rect.draw(posX, posY, width, height, reAlpha(0xFF0A0A0E, alpha));
        }
    }
    /**
     * 横向把图层 alpha 从 1 渐变到 0，做出填涂前沿的羽化。
     *
     * <p>{@code DST_IN} 的效果是 {@code Da *= Sa}，而且只作用在实际画到的那一块上，
     * 所以羽化段与「还没唱到」那一段可以各画一次、互不干扰。
     */
    private static void applyKaraokeFeather(io.github.humbleui.skija.Canvas canvas,
                                            double x, double y, double width, double height) {
        try (io.github.humbleui.skija.Shader gradient =
                     io.github.humbleui.skija.Shader.makeLinearGradient(
                             (float) x, (float) y, (float) (x + width), (float) y,
                             new int[]{0xFFFFFFFF, 0x00FFFFFF})) {
            io.github.humbleui.skija.Paint paint = SkijaGfx.fillShader(gradient);
            paint.setBlendMode(io.github.humbleui.skija.BlendMode.DST_IN);
            canvas.drawRect(io.github.humbleui.types.Rect.makeXYWH(
                    (float) x, (float) y, (float) width, (float) height), paint);
            paint.setShader(null);
            paint.setBlendMode(SkijaGfx.blendMode());
        }
    }

    /** 把「还没唱到」的那一段图层 alpha 乘成 0。 */
    private static void eraseKaraokeTail(io.github.humbleui.skija.Canvas canvas,
                                         double x, double y, double width, double height) {
        io.github.humbleui.skija.Paint paint = SkijaGfx.fill(0x00000000);
        paint.setBlendMode(io.github.humbleui.skija.BlendMode.DST_IN);
        canvas.drawRect(io.github.humbleui.types.Rect.makeXYWH(
                (float) x, (float) y, (float) width, (float) height), paint);
        paint.setBlendMode(SkijaGfx.blendMode());
    }
}

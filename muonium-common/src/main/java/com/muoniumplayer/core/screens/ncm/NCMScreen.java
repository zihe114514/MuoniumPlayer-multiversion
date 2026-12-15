package com.muoniumplayer.core.screens.ncm;

import lombok.Getter;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.settings.TouchSettings;
import com.muoniumplayer.compat.gl.GL11;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.automix.model.FoliaModelNotice;
import com.muoniumplayer.core.ncm.music.BodianMusicService;
import com.muoniumplayer.core.ncm.music.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.Rect;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.StencilClipManager;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.ScrollInput;
import com.muoniumplayer.core.rendering.ui.widgets.RectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.update.SponsorNotice;
import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.screens.ncm.panels.ControlsBar;
import com.muoniumplayer.core.screens.ncm.panels.DeferredPanel;
import com.muoniumplayer.core.screens.ncm.panels.FavoritePages;
import com.muoniumplayer.core.screens.ncm.panels.FavoritesPanel;
import com.muoniumplayer.core.screens.ncm.panels.HomePanel;
import com.muoniumplayer.core.screens.ncm.panels.NavigateBar;
import com.muoniumplayer.core.screens.ncm.panels.PlaylistPanel;
import com.muoniumplayer.core.screens.ncm.panels.PersonalFmPanel;
import com.muoniumplayer.core.screens.ncm.panels.PlayQueuePanel;
import com.muoniumplayer.core.screens.ncm.panels.QueuePopover;
import com.muoniumplayer.core.screens.ncm.panels.QueueSurface;
import com.muoniumplayer.core.screens.ncm.panels.StatisticsPanel;
import com.muoniumplayer.core.utils.IMBlockerCompat;
import com.muoniumplayer.core.utils.cursor.CursorUtils;

import com.muoniumplayer.party.ui.MpPartyOverlay;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import com.muoniumplayer.render.skija.SkijaGfx;

/**
 */
public class NCMScreen extends ExtensionScreen implements SharedConstants, SharedRenderingConstants {

    /** 统一的播放器外框线宽；内容裁剪使用同一尺寸，避免模糊污染外框。 */
    public static final double PLAYER_BORDER_THICKNESS = .8;

    /** 侧栏/控制栏等基础控件树是否已经在后台 HUD 帧预热过。 */
    private static boolean layoutPrewarmed;
    /** 预热后的第一次 initGui 可以复用这棵基础控件树；后续 markDirty 仍要完整重建。 */
    private static boolean skipNextLayoutAfterPrewarm;

    private AbstractWidget<?> captureLayer;
    private final ScrollInput.Capture scrollCapture = new ScrollInput.Capture();
    @Getter
    private static NCMScreen instance = new NCMScreen();

    float alpha = 0f;
    boolean closing = false;

    Panel basePanel = new Panel();

    @Getter
    NavigateBar playlistsPanel;

    RectWidget currentPanelBg = new RectWidget();

    /**
     * 换页转场的历史基准时长（毫秒）。实际时长还要除以用户配置的「界面切换动画速度」
     * （{@link HudConfig#playerUiSwitchSpeed}，默认 3.0），与 {@code CoverHeroTransition} 同一口径：
     * 默认观感约 200ms，把倍率调回 1.0 就是这条基准值。
     */
    private static final double PANEL_TRANSITION_MS = 600.0;
    /** 横向推入/推出的幅度（设计像素）。短距离只交代方向，不制造拖拽感。 */
    private static final double PANEL_SLIDE_DISTANCE = 18.0;
    /** 旧页透明到这个程度以后不再跑整棵控件树，避免为不可见内容付渲染成本。 */
    private static final double PANEL_OLD_PAGE_RENDER_CUTOFF = .045;

    /** 转场期间被换下去的那张旧页。它和新页<b>同时</b>画，见渲染里的换页段。 */
    NCMPanel prevAnimatingPanel = null;
    NCMPanel currentPanel = null;
    /** 旧页被换下去那一刻的不透明度。中途再切页时它小于 1，转场就从这里接着往下淡。 */
    float prevAnimatingPanelAlpha = 0f;
    /** 本次换页的进度：0 = 刚切页，1 = 已经停稳。没有旧页时它就是 1。 */
    private double panelTransitionT = 1.0;
    /** 当前帧是否正在绘制栏目切换。面板条目据此跳过自己的二级进场，避免动画套动画。 */
    private boolean panelTransitionActive;
    /** 这次换页是「后退」。位移方向要镜像，否则返回键看起来像又前进了一页。 */
    private boolean panelTransitionBackward;
    /**
     * 下一次换页按后退播。
     *
     * <p>历史栈里的条目是 {@link #actions} 存的 {@code Runnable}，它们不知道自己是被点出来的还是被
     * 返回键退出来的，所以方向只能由调用方先声明、换页时取走并清掉。</p>
     */
    private boolean pendingNavigationBackward;

    /**
     * 音源切换专场换页：只让新页从背景里淡入，旧源内容<b>不参与</b>交叉淡入。
     *
     * <p>换音源时旧页展示的是另一个平台的内容（另一份推荐、另一位用户的歌单），如果按普通换页
     * 做交叉淡入，两层内容会在同一块区域里叠上 200ms —— 用户看到的就是「上一层的残留」。这里把
     * 旧页直接收掉、只淡入新页；背景本来就是内容区自己的不透明底，清底层不会露出任何东西。</p>
     */
    private boolean panelSoloFadeRequested;
    private boolean panelSoloFadeActive;
    private final SPlayerRouteTransition splayerRouteTransition = new SPlayerRouteTransition();
    private boolean splayerQuietReplaceRequested;

    /**
     * 面板切换帧的轻量渲染闸门。
     *
     * <p>栏目切换本身已经负责整页的淡入与位移，主页卡片、曲目行再各自做一遍落入动画会
     * 同时增加矩阵和透明度层，而且看起来像两套动画互相抢节奏。进场条目在切换帧直接
     * 落位，滚动到新视口的条目仍然保留自己的进场。</p>
     */
    public static boolean isPanelTransitionRunning() {
        return instance != null && (instance.panelTransitionActive || instance.splayerRouteTransition.isRunning());
    }

    @Getter
    ControlsBar controlsBar;

    /**
     * 底部“下一首播放”的表面；与 controlsBar 一样由本屏幕直接渲染，不属于 basePanel。
     * 经典布局是 {@link PlayQueuePanel} 抽屉，SPlayer 布局是 {@link QueuePopover} 弹层，
     * 由 {@link #layoutQueue()} 按当前布局二选一。
     *
     * <p>不挂 {@code @Getter}：这一字段要对外给两种读法（见 {@link #getPlayQueuePanel()} 与
     * {@link #queueSurface()}），返回类型不同，Lombok 生成的那一个会让手写的同名方法落空。</p>
     */
    QueueSurface playQueuePanel;

    public MusicLyricsPanel musicLyricsPanel = null;

    /** 主题色插值由 NCMTheme 负责；此渲染器只负责按钮起点的波浪与玻璃高光。 */
    private final ThemeTransitionRenderer themeTransitionRenderer = new ThemeTransitionRenderer();

    /**
     * 播放器尺寸通过真实布局边界动画，而不是在最外层叠加 GL scale。
     * 这样鼠标命中、Stencil 裁剪、Framebuffer 和文字换行始终共享同一坐标系。
     */
    private double animatedPanelScale = -1.0;
    private double panelWidth = -1.0;
    private double panelHeight = -1.0;

    /**
     * 加入歌单弹窗（模态覆盖层）。为 null 表示未打开。
     */
    public AddToPlaylistOverlay addToPlaylistOverlay = null;

    /** 双平台账号管理（含二维码登录二级页面）的模态覆盖层。 */
    public AccountManagerOverlay accountManagerOverlay = null;

    /** 二级音乐来源菜单：固定内容平台与 GD音乐台 聚合音源统一在此处管理。 */
    public MusicSourceOverlay musicSourceOverlay = null;
    /** Spotify 设备控制面板（含「接管到模组界面」镜像开关）。 */
    public SpotifyConnectSheet spotifyConnectSheet = null;

    /** 一起听房间面板。与来源/账号面板同层，仅在网易云官方源下可以打开。 */
    public ListenTogetherOverlay listenTogetherOverlay = null;

    /** 服务器一起听（mpsync 服务端 mod）的房间面板。与网易云一起听同层，互不相干。 */
    public MpPartyOverlay mpPartyOverlay = null;

    /** 音效调音台面板：播放条右下角那颗调音图标打开的浮层（蝰蛇预设页 + 场景声学页）。 */
    public ViperOverlay viperOverlay = null;

    /** 主题调色板：主题按钮右键打开的二级菜单，实时预览主题颜色配置项。 */
    public ThemePaletteOverlay themePaletteOverlay = null;

    /** 界面字体选择：与主题调色板同层，换字体后整个界面（含本浮层）当帧生效。 */
    public FontPickerOverlay fontPickerOverlay = null;

    /**
     * SPlayer 全局设置：盖在主界面上的应用内对话框（不是独立 Screen）。
     *
     * <p>和字体选择、主题调色板同一类：读 {@code HudSettingsModel} 的同一批条目，共用主界面的
     * 主题色、字体、图标与尺寸口径。它有自己的搜索框，所以键盘、滚轮都按带输入框的模态那一套走。</p>
     */
    public SPlayerSettingsSheet settingsSheet = null;

    /** 全渠道歌单导入面板：侧栏「导入歌单」标题行「＋」打开，自动识别平台，全程匿名。 */
    public PlaylistImportOverlay playlistImportOverlay = null;

    /** 建一张本地歌单：只要一个名字，曲目之后从任意音源加进来。与导入面板互斥打开。 */
    public PlaylistCreateSheet playlistCreateSheet = null;

    /** 建/改名一张汽水云歌单：写请求经本机签名后端落在汽水账号里。与本地建单页互斥打开。 */
    public QishuiCloudPlaylistSheet qishuiCloudPlaylistSheet = null;

    /** Search modal opened from the SPlayer header field. */
    public MusicSearchOverlay musicSearchOverlay = null;

    /**
     * 歌词搜索弹窗：给正在放的这首歌手动挑一份歌词（四张源标签 + 候选列表 + 预览）。
     *
     * <p>它和导入面板是同一类东西 —— 带可编辑输入框的模态，所以键盘、滚轮、ESC 都按那套走。
     * 层级放在导入面板之上、账号管理之下：从侧栏打开它时不该被导入面板挡住。</p>
     */
    public LyricSearchOverlay lyricSearchOverlay = null;


    /** 对取消收藏等破坏性操作的二次确认层。 */
    public ConfirmationOverlay confirmationOverlay = null;

    /** 参考 SPlayer 的「播放速度」对话框。 */
    public PlaybackSpeedOverlay playbackSpeedOverlay = null;
    /** 参考 SPlayer 的「输出信息」对话框。 */
    public OutputInfoOverlay outputInfoOverlay = null;

    /**
     * 「还没装 Folia 分析模型」的一次性提示层。
     *
     * <p>与二次确认同层、同样独占输入。只在<b>本次启动第一次打开播放器</b>时挂上去一次，
     * 判定与闸门都在 {@link FoliaModelNotice}。</p>
     */
    public ModelInstallNoticeOverlay modelInstallNoticeOverlay = null;

    public SponsorNoticeOverlay sponsorNoticeOverlay = null;
    public DownloadManagerOverlay downloadManagerOverlay = null;
    /** 模型提示占用了本次打开时，赞助提示延到下一次打开，不连续催促。 */
    private boolean sponsorDeferredForHost;

    /**
     * 表示是否需要重新布局, 当用户信息和用户歌单加载完设置为 true,
     * 然后会自动进行重新布局并设为 false
     */
    private boolean dirty = true;
    private boolean hostOpen;
    private long contentHostGeneration;
    private long transitionContentGeneration;
    /** 外框、侧栏、控制栏和队列分帧装配；主页最后接入，不挡住首个表面帧。 */
    private int initialLayoutStage;
    private int initialSurfaceFrames;
    private final PlayerOpeningReveal openingReveal = new PlayerOpeningReveal();
    private static int prewarmStage;
    private final PlayerTransitionMetrics transitionMetrics = new PlayerTransitionMetrics();
    private final PlayerTransitionContentCache transitionContent = PlayerTransitionContentCache.get();
    private boolean transitionWasRunning;
    private int cachedMotionFrames;
    private boolean contentHitStateStale;
    private double lastContentMouseX = Double.NaN, lastContentMouseY = Double.NaN;

    public NCMScreen() {

    }

    @Override
    public void initGui() {
        scrollCapture.release();
        captureLayer = null;
        boolean reopening = !this.hostOpen;
        if (reopening) {
            this.sponsorDeferredForHost = false;
            this.initialLayoutStage = this.currentPanel == null
                    ? (skipNextLayoutAfterPrewarm ? 5 : 1) : 0;
        }
        this.hostOpen = true;
        alpha = 0f;
        closing = false;
        settledAtNanos = 0L;
        if (reopening) this.initialSurfaceFrames = 0;
        if (reopening) this.openingReveal.reset(this.initialLayoutStage);
        // 只复用同一次宿主生命周期内的画面；重开和 resize 不允许旧尺寸/旧输入状态穿透。
        this.transitionContent.clear();
        this.transitionMetrics.begin(true);
        PlayerIslandTransition.open(HudConfig.playerFadeSpeed);
        if (reopening && this.currentPanel instanceof HomePanel) {
            ((HomePanel) this.currentPanel).onHostOpened();
        }
        if (this.currentPanel == null && this.initialLayoutStage != 0) {
            skipNextLayoutAfterPrewarm = false;
            if (reopening) this.dirty = false;
        }

        if (this.musicLyricsPanel != null)
            this.musicLyricsPanel.onInit();

        Keyboard.enableRepeatEvents(true);
        // IMBlocker 会在 setScreen 开头按「未知屏幕=游戏界面」把窗口 IME 摘掉；
        // 它的任务比这里早入队，主线程队列 FIFO，这里再挂回去即等价于屏幕白名单。
        IMBlockerCompat.keepIMEOn();
        CursorUtils.setCursor(CursorUtils.ARROW);
    }

    private boolean uiStyleReloadRequested;

    /** Apply style changes in the next UI update after the current input dispatch finishes. */
    public void reloadUiStyle() {
        this.uiStyleReloadRequested = true;
        this.markDirty();
    }

    /** Geometry and input must follow the built shell until its replacement is ready. */
    private boolean isSPlayerLayout() {
        return this.playlistsPanel == null ? NCMPlayerConfig.isSPlayerUiEnabled()
                : this.playlistsPanel.isSPlayerLayout();
    }

    private void discardUiStyleState() {
        if (this.currentPanel instanceof HomePanel) ((HomePanel) this.currentPanel).onHostClosed();
        if (this.prevAnimatingPanel instanceof HomePanel) ((HomePanel) this.prevAnimatingPanel).onHostClosed();
        if (this.currentPanel != null) this.finishDroppedPanel(this.currentPanel);
        if (this.prevAnimatingPanel != null) this.finishDroppedPanel(this.prevAnimatingPanel);
        ++this.contentHostGeneration;
        this.navigationRequests.invalidate();
        this.actions.clear();
        this.currentActionPointer = 0;
        this.pendingNavigationBackward = false;
        this.pendingPanelNavigationKey = null;
        this.panelSoloFadeRequested = false;
        this.panelSoloFadeActive = false;
        this.panelTransitionActive = false;
        this.prevAnimatingPanel = null;
        this.currentPanel = null;
        this.panelTransitionT = 1.0;
        this.contentHitStateStale = false;
        this.transitionContent.clear();
        PlaylistCoverHero.end();
        this.splayerRouteTransition.reset();
        this.splayerQuietReplaceRequested = false;
        this.clearKeepAliveCache();
        // Do not reuse the old sidebar's input fields, header menu or animation state.
        this.playlistsPanel = null;
    }

    private HomePanel keepAliveHome;
    private StatisticsPanel keepAliveStats;
    private FavoritesPanel keepAliveFavorites;
    private long keepAliveHostGeneration = -1L;
    private String keepAliveSourceKey = "";

    private void syncKeepAliveEpoch() {
        String sourceKey = currentKeepAliveSourceKey();
        if (this.keepAliveHostGeneration != this.contentHostGeneration
                || !sourceKey.equals(this.keepAliveSourceKey)) {
            this.clearKeepAliveCache();
            this.keepAliveHostGeneration = this.contentHostGeneration;
            this.keepAliveSourceKey = sourceKey;
        }
    }

    private void clearKeepAliveCache() {
        this.keepAliveHome = null;
        this.keepAliveStats = null;
        this.keepAliveFavorites = null;
    }

    private static String currentKeepAliveSourceKey() {
        MusicPlatform platform = NeteaseMusicService.getCurrentPlatform();
        if (platform == MusicPlatform.BODIAN) {
            return platform.name() + ":" + BodianMusicService.getAccountId();
        }
        return String.valueOf(platform);
    }

    public void markDirty() {
        this.dirty = true;
        skipNextLayoutAfterPrewarm = false;
        this.keepAliveFavorites = null;
        invalidateTransitionContent();
    }

    public boolean isContentPanelActive(NCMPanel panel) {
        return this.hostOpen && !this.closing && this.currentPanel == panel;
    }

    public long getContentHostGeneration() {
        return this.contentHostGeneration;
    }

    public boolean isOpeningSurfaceReady() {
        return this.hostOpen && this.openingReveal.baseAlpha() >= .999f;
    }

    public boolean isContentLayoutReady() {
        return this.hostOpen && !this.closing && this.initialLayoutStage == 0
                && this.openingReveal.isComplete()
                && !PlayerIslandTransition.needsFrameBudget() && settleGraceElapsed();
    }

    public void invalidateTransitionContent() {
        ++this.transitionContentGeneration;
    }

    /** HUD 每次只预热一段；成功后才推进，冷开可以复用已经完成的基础树。 */
    public static boolean isLayoutPrewarmComplete() {
        return layoutPrewarmed;
    }

    public static void prewarmLayout() {
        if (layoutPrewarmed) return;
        NCMScreen screen = getInstance();
        if (screen.hostOpen) return;
        switch (prewarmStage) {
            case 0: screen.layoutSurface(); break;
            case 1: screen.layoutNavigation(); break;
            case 2: screen.layoutControls(); break;
            case 3:
                screen.layoutQueue();
                skipNextLayoutAfterPrewarm = true;
                break;
            case 4: HomePanel.prewarm(); break;
            case 5: PlayerIconAssets.prewarm(); break;
            default: return;
        }
        ++prewarmStage;
        layoutPrewarmed = prewarmStage >= 6;
    }

    public void checkDirty() {
        // 展开动画期间不重建控件树。异步账号/歌单落地会随时 markDirty，而整棵 layout()
        // （侧栏 + 控制栏 + 队列抽屉）是几十毫秒级的主线程重活，落在形变帧上就是肉眼可见的
        // 一顿 —— 用户看到的是「打开播放器卡一下」。脏标记保持置位，转场一结束（含关闭
        // 方向：CLOSING 同样避开）补上。几何本身每帧照常更新，不受影响。
        //
        // 补账的时机刻意再错开一拍：转场 state 翻转发生在同一帧 tick() 里（tick 在
        // checkDirty 之前），立刻补会把「落定」和「整树重建」叠在同一帧 —— 用户看到的是
        // 动画收尾瞬间又顿一下。宽限期（材质交接窗走完）过后才补，落定帧只做淡入，
        // 重活挪到画面完全停稳之后。
        boolean settled = settleGraceElapsed();
        if (this.initialLayoutStage != 0 || !this.hostOpen || !this.openingReveal.isComplete()) return;
        if (this.dirty && (PlayerIslandTransition.isRunning() || !settled)) {
            return;
        }
        if (this.dirty) {
            this.dirty = false;
            if (this.uiStyleReloadRequested) {
                this.uiStyleReloadRequested = false;
                this.discardUiStyleState();
            }

            /*
             * 刷新帐号/歌单会重建侧栏和控制栏，但内容面板并不属于 basePanel，
             * 因此可以安全保留。此前这里无条件 new HomePanel()，导致用户在
             * 歌单详情、搜索结果等页面点击刷新后被强制送回主页。
             */
            NCMPanel panelBeforeLayout = this.currentPanel;
            if (skipNextLayoutAfterPrewarm) {
                skipNextLayoutAfterPrewarm = false;
            } else {
                this.layout();
            }

            if (panelBeforeLayout == null) {
                // 首次打开播放器仍默认进入主页。
                this.openHome();
            } else if (this.playlistsPanel != null) {
                // 新侧栏需要重新映射当前面板的选中状态；内容页面保持原样。
                this.playlistsPanel.selectCurrentPanel(panelBeforeLayout);
            }
        }
    }

    /** 上一次展开转场落定的单调时刻；0 = 尚未落定。 */
    private static long settledAtNanos;
    /** 落定后的静默期：材质交接走完再补布局。 */
    private static final long SETTLE_GRACE_NANOS = 200_000_000L;

    private static boolean settleGraceElapsed() {
        if (PlayerIslandTransition.isRunning()) {
            settledAtNanos = 0L;
            return false;
        }
        if (PlayerIslandTransition.contentAlpha() < 0.999) {
            settledAtNanos = 0L;
            return true;
        }
        long now = System.nanoTime();
        if (settledAtNanos == 0L) {
            settledAtNanos = now;
            return false;
        }
        return PlayerIslandTransition.surfaceHandoff() >= 0.999
                && now - settledAtNanos >= SETTLE_GRACE_NANOS;
    }

    @Override
    public void onGuiClosed() {
        scrollCapture.release();
        captureLayer = null;
        this.hostOpen = false;
        ++this.contentHostGeneration;
        if (this.currentPanel instanceof HomePanel) {
            ((HomePanel) this.currentPanel).onHostClosed();
        }
        this.transitionMetrics.end();
        this.transitionContent.clear();
        this.transitionWasRunning = false;
        this.contentHitStateStale = false;
        this.pendingClickActive = false;
        this.pendingClickSponsorOwner = null;
        if (this.viperOverlay != null) {
            this.viperOverlay.onHostClosed();
            this.viperOverlay = null;
        }
        if (this.musicLyricsPanel != null) {
            this.musicLyricsPanel.dispose();
            this.musicLyricsPanel = null;
        }
        Keyboard.enableRepeatEvents(false);
        // closing 是「屏幕正在收尾」的标志：displayScreen(null) 之后屏幕生命周期已经结束，
        // 该标志必须随之清零。留着不清的后果是 PlayerIslandTransition.isBusy()（= 动画中
        // 或收尾中）永久为 true —— 灵动岛快捷搜索的 open 闸被整场拒绝、布局预热被永久顺延。
        // 此刻撞击脉冲已由转场 tick 在 t=0 时交给 beginPlayerAbsorbImpact 接管，不依赖本标志。
        this.closing = false;
        PlayerIslandTransition.abort();
        // 提示层不跨「一次打开播放器」存活：下次打开时由 maybeShowModelNotice 重新决定要不要弹，
        // 而「本次启动已弹过」的闸门在 FoliaModelNotice 里，所以这里清掉不会导致重复提示。
        this.modelInstallNoticeOverlay = null;
        if (this.sponsorNoticeOverlay != null) {
            this.sponsorNoticeOverlay.onHostClosed();
            this.sponsorNoticeOverlay = null;
        }
        if (this.downloadManagerOverlay != null) {
            this.downloadManagerOverlay.handleEscape();
            this.downloadManagerOverlay = null;
        }
        // 速度对话框可能在拖动途中（滑块只改本地值，松手才写）：宿主关闭算一种松手，
        // 把拖到一半的值结算掉，而不是连同这一层一起丢掉。输出信息只读，直接摘除。
        if (this.playbackSpeedOverlay != null) {
            this.playbackSpeedOverlay.onHostClosed();
            this.playbackSpeedOverlay = null;
        }
        if (this.outputInfoOverlay != null) {
            this.outputInfoOverlay = null;
        }
        if (this.settingsSheet != null) {
            // 设置层可能在拖动途中（滑条/取色器只改了内存）：宿主关闭时把待落盘的值补上。
            this.settingsSheet.flush();
            this.settingsSheet = null;
        }
    }

    public void layout() {
        this.layoutSurface();
        this.layoutNavigation();
        this.layoutControls();
        this.layoutQueue();
        invalidateTransitionContent();
    }

    private void layoutSurface() {
        this.basePanel.getChildren().clear();

        // 真玻璃的底色必须排在面板底色<em>之前</em>：它是「糊过的游戏画面」，下面那张
        // GENERIC_BACKGROUND 是压在它上面的主题色。顺序反了就等于拿实色盖住背景，
        // 玩家只会看到「开了琉璃什么也没变」。
        ThemeGlassBackdropWidget glassBackdrop = new ThemeGlassBackdropWidget();
        glassBackdrop.setBeforeRenderCallback(() -> glassBackdrop.setBounds(
                0, 0, glassBackdrop.getParentWidth(), glassBackdrop.getParentHeight()));
        this.basePanel.addChild(glassBackdrop);

        RoundedRectWidget bg = new RoundedRectWidget();
        bg.setBeforeRenderCallback(() -> {
            bg.setBounds(0, 0, bg.getParentWidth(), bg.getParentHeight());
            bg.setRadius(this.getPlayerCornerRadius());
            bg.setColor(getColor(ColorType.GENERIC_BACKGROUND));
            // 液态玻璃保留足够实体感，同时让游戏画面能轻微透入形成材质层次。
            // 真玻璃那一档再把这层按「玻璃浓度」压薄，让背后那张真画面透出来；
            // 浓度推到 1 时压薄系数正好是 1，也就是完全退回上面这个数。
            bg.setAlpha(GlassLook.tintedAlpha(GlassLook.Surface.PLAYER,
                    1.0f - NCMTheme.getLiquidGlassAmount() * 0.14f));
        });
        this.basePanel.addChild(bg);

        ThemeGlassWidget glassSurface = new ThemeGlassWidget();
        glassSurface.setBeforeRenderCallback(() ->
                glassSurface.setBounds(0, 0, glassSurface.getParentWidth(), glassSurface.getParentHeight()));
        this.basePanel.addChild(glassSurface);

        this.basePanel.setBeforeRenderCallback(() -> this.basePanel.center());
    }

    private void layoutNavigation() {
        this.playlistsPanel = new NavigateBar(this.playlistsPanel);
        this.basePanel.addChild(this.playlistsPanel);

        this.basePanel.addChild(this.currentPanelBg);

        this.currentPanelBg.setBeforeRenderCallback(() -> {
            // SPlayer 额外预留顶栏与横跨底边的播放栏；Classic 保持 dev 原来的内容区几何。
            boolean splayer = this.isSPlayerLayout();
            double headerHeight = splayer ? this.getHeaderHeight() : 0.0;
            double controlsHeight = splayer
                    ? this.getControlsHeight()
                    : Math.min(this.getPanelHeight(), Math.max(28.0, this.getPanelHeight() * .07));
            this.currentPanelBg.setBounds(
                    playlistsPanel.getWidth(),
                    headerHeight,
                    Math.max(0.0, this.currentPanelBg.getParentWidth() - playlistsPanel.getWidth()),
                    Math.max(0.0, this.getPanelHeight() - headerHeight - controlsHeight)
            );
            this.currentPanelBg.setColor(getColor(ColorType.GENERIC_BACKGROUND));
            // 这一层是<em>叠在 bg 之上</em>的第二张底，走内层那一档：两档共用一条曲线时，
            // 两张 0.6 的深色叠完就是 0.85，玩家管这个叫「外面是玻璃，页面里面一块黑斑」。
            this.currentPanelBg.setAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER,
                    1.0f - NCMTheme.getLiquidGlassAmount() * 0.24f));
        });
    }

    private void layoutControls() {
        boolean qualityWasOpen = this.controlsBar != null && this.controlsBar.isQualityMenuOpen();
        this.controlsBar = new ControlsBar();
        this.controlsBar.onInit();
        if (qualityWasOpen) this.controlsBar.reopenQualityMenu();
    }

    private void layoutQueue() {
        boolean queueWasOpen = this.playQueuePanel != null && this.playQueuePanel.isOpen();
        // 两种布局各用各的表面：经典是底部滑入的抽屉，SPlayer 是从待播键上方长出的弹层。
        // 字段名与这个方法名不变：FirstOpenPrewarmStaticTest 钉着预热顺序，宿主的十二处
        // 调用点也只认 QueueSurface 这一组契约。
        this.playQueuePanel = NCMPlayerConfig.isSPlayerUiEnabled()
                ? new QueuePopover() : new PlayQueuePanel();
        ((NCMPanel) this.playQueuePanel).onInit();
        if (queueWasOpen) this.playQueuePanel.setOpen(true);
    }

    /**
     * 经典布局的抽屉实例。{@code ClassicControlsBar} 只在经典布局下运行，那时字段里装的就是它；
     * SPlayer 布局下返回 null，那一侧的 {@code ControlsBar} 走 {@link #queueSurface()}，不会调到这里。
     *
     * <p>手写这一份是为了保住返回类型：字段已经是 {@link QueueSurface}，Lombok 见到同名手写方法
     * 就不再生成 getter。</p>
     */
    public PlayQueuePanel getPlayQueuePanel() {
        return this.playQueuePanel instanceof PlayQueuePanel ? (PlayQueuePanel) this.playQueuePanel : null;
    }

    /** 当前布局下那块待播队列的表面（经典抽屉或 SPlayer 弹层）；布局尚未装配时为 null。 */
    public QueueSurface queueSurface() {
        return this.playQueuePanel;
    }

    private void advanceInitialLayout() {
        if (this.initialLayoutStage == 0 || this.closing || !this.hostOpen) return;
        // 首个表面帧只画轮廓。装配留到后续帧，且不同时补多个阶段。
        if (++this.initialSurfaceFrames <= 1) return;
        long started = this.transitionMetrics.start();
        switch (this.initialLayoutStage) {
            case 1: this.layoutSurface(); break;
            case 2: this.layoutNavigation(); break;
            case 3: this.layoutControls(); break;
            case 4:
                this.layoutQueue();
                prewarmStage = Math.max(prewarmStage, 4);
                break;
            case 5:
                this.setCurrentPanel(new HomePanel());
                this.initialLayoutStage = 0;
                invalidateTransitionContent();
                this.transitionMetrics.finish(PlayerTransitionMetrics.PREPARE, started);
                return;
            default: return;
        }
        ++this.initialLayoutStage;
        this.transitionMetrics.finish(PlayerTransitionMetrics.PREPARE, started);
    }

    private float initialContentReveal() {
        return this.openingReveal.baseAlpha();
    }

    private float initialPageReveal() {
        float base = this.openingReveal.baseAlpha();
        return base <= 0f ? 0f : Math.min(1f, this.openingReveal.pageAlpha() / base);
    }

    private float initialControlsReveal() {
        float base = this.openingReveal.baseAlpha();
        return base <= 0f ? 0f : Math.min(1f, this.openingReveal.controlsAlpha() / base);
    }

    public double getSpacing() {
        return 16.0;
    }

    /** 顶栏高（SPlayer {@code h-16}）。面板被压得很矮时不超过面板高的 12%。 */
    public double getHeaderHeight() {
        return Math.min(SPlayerStyle.HEADER_HEIGHT, this.getPanelHeight() * .12);
    }

    /** 底部播放栏高（SPlayer {@code h-20}），横跨整个面板宽度。 */
    public double getControlsHeight() {
        // 下限 28 与旧底栏一致：面板压得很矮时传输键与进度条仍要放得下。
        return Math.min(this.getPanelHeight(), Math.max(28.0, Math.min(SPlayerStyle.BAR_HEIGHT, this.getPanelHeight() * .16)));
    }

    public double getPlayerBorderThickness() {
        return PLAYER_BORDER_THICKNESS;
    }

    public double getPlayerCornerRadius() {
        return Math.max(8.0, Math.min(18.0, this.getPanelHeight() * .028));
    }

    public double getPanelWidth() {
        if (this.panelWidth > 0) return this.panelWidth;
        return this.getAvailablePanelWidth() * this.getEffectiveTargetScale();
    }

    public double getPanelHeight() {
        if (this.panelHeight > 0) return this.panelHeight;
        return this.getAvailablePanelHeight() * this.getEffectiveTargetScale();
    }

    public double getPanelX() {
        return RenderSystem.getWidth() * .5 - this.getPanelWidth() * .5;
    }

    public double getPanelY() {
        return RenderSystem.getHeight() * .5 - this.getPanelHeight() * .5;
    }

    private double getAvailablePanelWidth() {
        return Math.max(1.0, RenderSystem.getWidth() - this.getSpacing() * 2);
    }

    private double getAvailablePanelHeight() {
        return Math.max(1.0, RenderSystem.getHeight() - this.getSpacing() * 2);
    }

    /** 返回用户选择的真实尺寸；响应式子组件负责在较小面板中重新排版。 */
    private double getEffectiveTargetScale() {
        return NCMPlayerConfig.getPlayerScale();
    }

    private void updatePanelScaleAnimation() {
        double targetScale = this.getEffectiveTargetScale();
        if (this.animatedPanelScale < 0) {
            this.animatedPanelScale = targetScale;
        } else {
            this.animatedPanelScale = Interpolations.interpolate(this.animatedPanelScale, targetScale, .18f);
            if (Math.abs(this.animatedPanelScale - targetScale) < .0005) {
                this.animatedPanelScale = targetScale;
            }
        }

        this.panelWidth = this.getAvailablePanelWidth() * this.animatedPanelScale;
        this.panelHeight = this.getAvailablePanelHeight() * this.animatedPanelScale;
    }

    @Override
    public void drawScreen(int mX, int mY) {
        // 响应式布局：GuiScreen 打开期间 RenderGameOverlayEvent 不触发，width/height/scaleFactor
        // 停留在上一次游戏帧值。每帧刷新 ScaledResolution，保证窗口 resize / GUI Scale 变化后
        // 布局与鼠标坐标映射立即正确。
        long frameStarted = this.transitionMetrics.frameStart();
        RenderSystem.refreshResolution();
        // 所有播放器几何和过渡目标都必须在自适应布局中捕获。
        //在 updatePanelScaleAnimation()/tick() 把形变目标留在 Minecraft
        //GUI 坐标后进入它，而渲染变换期望自适应坐标。
        WindowAdaptiveScale.begin();
        // 手势层每帧推进：喂的是与点击分发同一口径的布局坐标。必须在所有消费者
        // （ScrollPanel/歌词页/队列抽屉/延迟点击）之前跑，它们在下面的渲染回调里查询。
        // 手势层喂的是布局坐标，但 TouchSettings.DRAG_THRESHOLD_PX 的契约是 GUI 像素：
        // 先把「1 GUI 像素 = 多少布局单位」告诉它，否则 guiScale 3/4（correctionX<1）时
        // 点按容忍度会被压到 5.33/4.0 GUI 像素，手指的轻微漂移就判成拖动、整次点击被吞。
        TouchGestures.get().setLayoutUnitsPerGuiPixel(WindowAdaptiveScale.layoutUnitsPerGuiPixel());
        TouchGestures.get().advance(System.nanoTime(),
                mX / WindowAdaptiveScale.inputScaleX(),
                mY / WindowAdaptiveScale.inputScaleY(),
                Mouse.isButtonDown(0));
        this.updatePanelScaleAnimation();
        // 两条时钟互不接管：外层从岛展开/收回，内部主页 -> 全屏歌词页。
        PlayerIslandTransition.tick();
        CoverHeroTransition.tick(this.musicLyricsPanel != null);

        if (closing && PlayerIslandTransition.isFinished()) {
            api.displayScreen(null);
            WindowAdaptiveScale.end();
            return;
        }

        if (!PlayerIslandTransition.isClosing()) {
            this.openingReveal.advance(this.initialLayoutStage, PlayerIslandTransition.lastFrameMillis());
        }
        alpha = (float) PlayerIslandTransition.contentAlpha() * this.initialContentReveal();
        float pageReveal = this.initialPageReveal();
        float controlsReveal = this.initialControlsReveal();

        CursorUtils.resetOverride();

//        Shaders.GAUSSIAN_BLUR_SHADER.run(Collections.singletonList(() -> {
//            Rect.draw(0, 0, RenderSystem.getWidth(), RenderSystem.getHeight(), hexColor(1, 1, 1, alpha));
//        }));

        if (alpha <= .075f && this.currentPanel instanceof HomePanel && this.initialLayoutStage == 0) {
            ((HomePanel) this.currentPanel).pumpPendingUi();
        }
        this.checkDirty();
        if (!PlayerIslandTransition.needsFrameBudget()) {
            com.muoniumplayer.core.management.FontAssetDownload.pollFromRenderThread();
        }
        this.panelTransitionActive = false;

        // 「本次启动第一次打开播放器」的模型提示。放在这里而不是 initGui：岛屿展开动画跑完
        // 才算真的「打开了播放器」，在动画中间糊一张卡片会跟展开过程打架。内部自带
        // 「本次启动只弹一次」「确实还缺组件」「没有别的模态占着」三道闸，条件不满足时
        // 只是一次布尔判断。
        this.maybeShowModelNotice();
        this.maybeShowSponsorNotice();

        AbstractWidget<?> touchInputRoot = topInputLayer();
        scrollCapture.beginFrame(Mouse.isButtonDown(0) && !closing && (musicLyricsPanel == null || touchInputRoot != null)
                && touchInputRoot == captureLayer);
        try (ScrollPanel.TouchInputScope ignored = ScrollPanel.restrictTouchInputTo(touchInputRoot)) {
            SPlayerStyle.beginFrame(System.nanoTime());
            drawPlayerContents(mX, mY, pageReveal, controlsReveal, frameStarted, touchInputRoot);
        } finally {
            SPlayerStyle.endFrame();
            scrollCapture.endFrame();
            if (!scrollCapture.active()) captureLayer = null;
        }
    }

    // Same priority as dispatchClick. Snapshot before rendering so a closing layer cannot pass input down.
    private AbstractWidget<?> topInputLayer() {
        AbstractWidget<?> notice = this.downloadManagerOverlay != null ? this.downloadManagerOverlay : this.sponsorNoticeOverlay;
        if (notice != null) return notice;
        if (this.modelInstallNoticeOverlay != null) return this.modelInstallNoticeOverlay;
        if (this.confirmationOverlay != null) return this.confirmationOverlay;
        if (this.playbackSpeedOverlay != null) return this.playbackSpeedOverlay;
        if (this.outputInfoOverlay != null) return this.outputInfoOverlay;
        if (this.themePaletteOverlay != null) return this.themePaletteOverlay;
        if (this.fontPickerOverlay != null) return this.fontPickerOverlay;
        if (this.settingsSheet != null) return this.settingsSheet;
        if (this.playlistImportOverlay != null) return this.playlistImportOverlay;
        if (this.playlistCreateSheet != null) return this.playlistCreateSheet;
        if (this.qishuiCloudPlaylistSheet != null) return this.qishuiCloudPlaylistSheet;
        if (this.musicSearchOverlay != null) return this.musicSearchOverlay;
        if (this.lyricSearchOverlay != null) return this.lyricSearchOverlay;
        if (this.musicSourceOverlay != null) return this.musicSourceOverlay;
        if (this.spotifyConnectSheet != null) return this.spotifyConnectSheet;
        if (this.viperOverlay != null) return this.viperOverlay;
        if (this.listenTogetherOverlay != null) return this.listenTogetherOverlay;
        if (this.mpPartyOverlay != null) return this.mpPartyOverlay;
        if (this.accountManagerOverlay != null) return this.accountManagerOverlay;
        if (this.addToPlaylistOverlay != null) return this.addToPlaylistOverlay;
        return null;
    }

    private void renderCurrentPanelViewport(double mouseX, double mouseY, int dWheel, int baseDWheel,
                                            boolean motionRunning, boolean cachedViewport,
                                            float alpha, float currentAlpha, double translateX) {
        this.currentPanel.setAlpha(currentAlpha);
        // Move hit rectangles with the page, leaving the outer clip fixed.
        double lift = this.splayerRouteTransition.enterOffset(this.panelTransitionBackward);
        this.currentPanel.setBounds(this.currentPanelBg.getX(), this.currentPanelBg.getY() + lift,
                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
        if (this.currentPanel instanceof HomePanel) {
            ((HomePanel) this.currentPanel).pumpPendingUi();
        }

        StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), -1));

        boolean translate = Math.abs(translateX) > 1e-4;
        if (translate) {
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().translate(translateX, 0.0, 0.0);
        }
        // 正常界面始终实时；运动期才复用最近的稳定内容区，控制栏不进缓存。
        boolean cacheFrame = motionRunning && this.transitionContent.isArmed();
        long contentStarted = this.transitionMetrics.start();
        boolean cached = cacheFrame && this.transitionContent.draw(this.currentPanel,
                this.transitionContentGeneration, this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), alpha);
        if (!cached) {
            if (cachedViewport) {
                this.basePanel.renderWidget(mouseX, mouseY, 0);
                StencilClipManager.restoreActiveClip();
            }
            this.currentPanel.renderWidget(mouseX, mouseY, baseDWheel);
            this.contentHitStateStale = false;
        } else {
            this.contentHitStateStale = true;
            ++this.cachedMotionFrames;
            this.transitionMetrics.cachedFrame();
        }
        this.transitionMetrics.finish(cached ? PlayerTransitionMetrics.COMPOSITE
                : PlayerTransitionMetrics.CONTENT, contentStarted);
        if (translate) {
            api.getGLStateManager().popMatrix();
        }

        if (!motionRunning && this.isContentLayoutReady() && alpha >= .999f
                && this.currentPanel instanceof HomePanel
                && ((HomePanel) this.currentPanel).isTransitionSnapshotReady()
                && !this.dirty && !isModalOverlayActive() && this.musicLyricsPanel == null
                && this.prevAnimatingPanel == null && !this.panelSoloFadeActive
                && !this.splayerRouteTransition.isRunning()
                && !this.themeTransitionRenderer.isActive()
                && (this.playQueuePanel == null || !this.playQueuePanel.isVisible())
                && !Mouse.isButtonDown(0) && dWheel == 0) {
            long captureStarted = this.transitionMetrics.start();
            this.transitionContent.capture(this.currentPanel, this.transitionContentGeneration,
                    this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                    this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
            this.transitionMetrics.finish(PlayerTransitionMetrics.CAPTURE, captureStarted);
        }
        StencilClipManager.endClip();
    }

    private void drawPlayerContents(int mX, int mY, float pageReveal, float controlsReveal, long frameStarted,
                                    AbstractWidget<?> modal) {
        int dWheel = Mouse.getDWheel();
        if (scrollCapture.active()) dWheel = 0;
        final int wheel = dWheel;

        // —— GL 状态隔离（关键修复：播放器打开/关闭时半透明元素发白）——
        // 在界面边界压一层绘制状态与变换：内部有 push/pop 不配对的写法，
        // 压一层能把影响限制在这一屏之内。
        SkijaGfx.pushAttrib();
        SkijaGfx.pushMatrix();

        // 复位到已知的 2D 状态，避免继承上一段绘制留下的混合模式与当前颜色。
        SkijaGfx.setBlendMode(io.github.humbleui.skija.BlendMode.SRC_OVER);
        SkijaGfx.setColor(1.0F, 1.0F, 1.0F, 1.0F);

        api.getGLStateManager().pushMatrix();
        double xScale = WindowAdaptiveScale.inputScaleX();
        double yScale = WindowAdaptiveScale.inputScaleY();
        double mouseX = mX / xScale;
        double mouseY = mY / yScale;
        if (!PlayerIslandTransition.isRunning()
                && (mouseX != this.lastContentMouseX || mouseY != this.lastContentMouseY)) {
            invalidateTransitionContent();
        }
        this.lastContentMouseX = mouseX;
        this.lastContentMouseY = mouseY;
        api.getGLStateManager().scale(xScale, yScale, 1);

        // 弹窗为模态：滚轮只应作用于弹窗自己的列表，不能穿透到下层的 basePanel/controlsBar/歌词页。
        // 弹窗是居中绘制在歌单之上的，鼠标停在弹窗列表上时同样落在下层列表里，不拦截就会两层一起滚。
        // 队列抽屉同理：它盖在内容页上，滚它的时候下面的歌单必须停住。
        boolean queueCapturesWheel = this.playQueuePanel != null
                && this.playQueuePanel.capturesWheel(mouseX, mouseY);
        boolean headerMenu = isSPlayerLayout() && playlistsPanel != null
                && playlistsPanel.getHeaderLayer() != null && playlistsPanel.getHeaderLayer().isMenuOpen();
        boolean controlsCapture = controlsBar != null && controlsBar.capturesWheel(mouseX, mouseY);
        boolean blocked = modal != null || musicLyricsPanel != null || headerMenu;
        int baseDWheel = blocked || queueCapturesWheel || controlsCapture ? 0 : wheel;
        int lyricsDWheel = modal == null ? wheel : 0;
        int queueDWheel = !blocked && queueCapturesWheel && !controlsCapture ? wheel : 0;
        int controlsWheel = !blocked && (controlsCapture || !queueCapturesWheel) ? wheel : 0;

        boolean motionRunning = PlayerIslandTransition.isRunning();
        if (motionRunning && !this.transitionWasRunning) {
            this.transitionContent.arm(this.currentPanel, this.transitionContentGeneration);
            this.cachedMotionFrames = 0;
        }
        this.transitionWasRunning = motionRunning;
        if (dWheel != 0 || Mouse.isButtonDown(0) || isModalOverlayActive()
                || this.musicLyricsPanel != null || this.prevAnimatingPanel != null
                || this.panelSoloFadeActive
                || this.themeTransitionRenderer.isActive()
                || (this.playQueuePanel != null && this.playQueuePanel.isVisible())) {
            this.transitionContent.clear();
        }

        double[] surface = PlayerIslandTransition.surfaceBounds();
        double surfaceX = surface[0];
        double surfaceY = surface[1];
        double surfaceWidth = surface[2];
        double surfaceHeight = surface[3];
        double surfaceRadius = surface[4];
        double contentScale = PlayerIslandTransition.contentScale();
        double surfaceCenterX = surfaceX + surfaceWidth * .5;
        double surfaceCenterY = surfaceY + surfaceHeight * .5;
        double targetCenterX = this.getPanelX() + this.getPanelWidth() * .5;
        double targetCenterY = this.getPanelY() + this.getPanelHeight() * .5;

        this.basePanel.setBounds(this.getPanelWidth(), this.getPanelHeight());
        this.basePanel.setPosition(this.getPanelX(), this.getPanelY());
        final double cornerRadius = this.getPlayerCornerRadius();

        // 表面必须在内容 alpha 变为非零之前存在。否则灵动岛形变的
        //首尾 10% 在几何上在动，视觉上却不可见。
        PlayerIslandTransition.renderSurface();

        // 低于 7.5% 时跳过内容树，保留连续的形变表面。
        if (alpha > .075f) {
            // 裁剪必须在缩放矩阵外：surfaceBounds 已经是屏幕坐标；
            // 矩阵只负责把 target 面板内容压进这块 surface。
            StencilClipManager.beginClip(() -> roundedRect(surfaceX, surfaceY,
                    surfaceWidth, surfaceHeight, surfaceRadius, -1));

            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().translate(surfaceCenterX, surfaceCenterY, 0);
            api.getGLStateManager().scale(contentScale, contentScale, 1);
            api.getGLStateManager().translate(-targetCenterX, -targetCenterY, 0);

            // 简化后的 Hero 转场不再缩放整棵主界面树；只保留一层播放器内容矩阵，
            // 避免文字、玻璃和控件在进场时重复采样。

            if (this.musicLyricsPanel == null || this.musicLyricsPanel.alpha <= .9f) {
                boolean cachedViewport = motionRunning && this.transitionContent.canDraw(this.currentPanel,
                        this.transitionContentGeneration, this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                        this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
                this.basePanel.setAlpha(alpha);
                if (cachedViewport) {
                    // 快照已包含内容区底色；这里只画内容区以外的部分，避免半透明背景被叠两次。
                    // Classic 只需补侧栏；SPlayer 还要补顶栏和横跨底边的播放栏。
                    StencilClipManager.beginClip(() -> {
                        Rect.draw(this.basePanel.getX(), this.basePanel.getY(),
                                Math.max(0.0, this.currentPanelBg.getX() - this.basePanel.getX()),
                                this.basePanel.getHeight(), -1);
                        if (this.isSPlayerLayout()) {
                            Rect.draw(this.currentPanelBg.getX(), this.basePanel.getY(), this.currentPanelBg.getWidth(),
                                    Math.max(0.0, this.currentPanelBg.getY() - this.basePanel.getY()), -1);
                            double contentBottom = this.currentPanelBg.getY() + this.currentPanelBg.getHeight();
                            Rect.draw(this.currentPanelBg.getX(), contentBottom, this.currentPanelBg.getWidth(),
                                    Math.max(0.0, this.basePanel.getY() + this.basePanel.getHeight() - contentBottom), -1);
                        }
                    });
                }
                this.basePanel.renderWidget(mouseX, mouseY, baseDWheel);
                if (cachedViewport) StencilClipManager.endClip();
                // 在子组件/帧缓冲渲染后重新断言根圆角裁剪。
                StencilClipManager.restoreActiveClip();

                // 换页转场：SPlayer 布局严格对齐 SPlayer-Next（route-fade out-in 纯淡切换、无横移；
                // 仅封面接力禁用根过渡等待、保留 320ms 封面飞行）；Classic 保留既有交叉横移。
                if (this.isSPlayerLayout()) {
                    this.splayerRouteTransition.step(Math.min(40.0, SPlayerStyle.frameMillis()), HudConfig.playerUiSwitchSpeed);
                    if (this.splayerRouteTransition.consumeCompletedLeave() && this.prevAnimatingPanel != null) {
                        this.finishDroppedPanel(this.prevAnimatingPanel);
                        this.prevAnimatingPanel = null;
                    }
                    this.panelTransitionActive = this.splayerRouteTransition.isRunning();
                    final double heroProgress = this.splayerRouteTransition.coverEased();
                    if (this.splayerRouteTransition.isLeaving() && this.prevAnimatingPanel != null) {
                        float oldAlpha = Math.min(this.basePanel.getAlpha(), this.splayerRouteTransition.oldAlpha());
                        this.prevAnimatingPanel.setAlpha(oldAlpha);
                        this.prevAnimatingPanel.setBounds(this.currentPanelBg.getX(),
                                this.currentPanelBg.getY() + this.splayerRouteTransition.leaveOffset(),
                                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
                        if (oldAlpha > PANEL_OLD_PAGE_RENDER_CUTOFF) {
                            StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(),
                                    this.currentPanelBg.getY(), this.currentPanelBg.getWidth(),
                                    this.currentPanelBg.getHeight(), -1));
                            this.prevAnimatingPanel.renderWidget(-1000000.0, -1000000.0, 0);
                            StencilClipManager.endClip();
                        }
                        if (this.currentPanel != null) {
                            this.currentPanel.setAlpha(0f);
                            this.currentPanel.setBounds(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                                    this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
                            if (this.currentPanel instanceof HomePanel) {
                                ((HomePanel) this.currentPanel).pumpPendingUi();
                            }
                        }
                    } else if (this.currentPanel != null) {
                        float currentAlpha = Math.min(this.basePanel.getAlpha() * pageReveal,
                                this.splayerRouteTransition.newAlpha());
                        this.renderCurrentPanelViewport(mouseX, mouseY, dWheel, baseDWheel,
                                motionRunning, cachedViewport, alpha, currentAlpha, 0.0);
                    }
                    if (!this.splayerRouteTransition.isRunning()) {
                        this.panelSoloFadeActive = false;
                    }
                    StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                            this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), -1));
                    PlaylistCoverHero.render(heroProgress);
                    StencilClipManager.endClip();
                    this.panelTransitionActive = false;
                } else {
                    if (this.prevAnimatingPanel != null || this.panelSoloFadeActive) {
                        this.panelTransitionT = Math.min(1.0,
                                this.panelTransitionT + panelTransitionStepMillis() / panelTransitionMillis());
                    }
                    final double transitionEased = (PlaylistCoverHero.isActive()
                            ? TransitionCurveCache.COVER : TransitionCurveCache.MOTION).at(this.panelTransitionT);
                    // 音源切换没有「上一页」可推：只让新页淡入，不做横向位移，免得和侧栏换代抢方向。
                    final double slideDistance = this.panelSoloFadeActive ? 0.0
                            : PANEL_SLIDE_DISTANCE * (this.panelTransitionBackward ? -1.0 : 1.0);
                    this.panelTransitionActive = this.prevAnimatingPanel != null || this.panelSoloFadeActive;

                    // 旧页淡出比新页淡入更快一档：两层同框的时间越短，越读不出「叠影」，收尾也更利落。
                    final float oldPageAlpha = this.prevAnimatingPanel == null ? 0f
                            : this.prevAnimatingPanelAlpha
                            * (float) Math.pow(1.0 - transitionEased, 1.45);

                    if (this.prevAnimatingPanel != null) {
                        // 中途再切一次页时，这张旧页可能还在自己淡进来的半路上。从它<b>当前</b>的不透明度
                        // 接着往下淡，而不是先跳回全亮。旧页透明到阈值以下后不再遍历它，最后这段只画新页。
                        this.prevAnimatingPanel.setAlpha(Math.min(this.basePanel.getAlpha(), oldPageAlpha));
                        this.prevAnimatingPanel.setBounds(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());

                        if (oldPageAlpha > PANEL_OLD_PAGE_RENDER_CUTOFF) {
                            // 位移必须裁在内容区里：旧页推出去不允许糊到左侧导航栏上。
                            StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(),
                                    this.currentPanelBg.getY(), this.currentPanelBg.getWidth(),
                                    this.currentPanelBg.getHeight(), -1));

                            api.getGLStateManager().pushMatrix();
                            api.getGLStateManager().translate(-slideDistance * transitionEased, 0.0, 0.0);
                            // 旧页只做视觉退场，不参与悬停、滚轮或光标命中，避免两个页面同时跑交互状态。
                            this.prevAnimatingPanel.renderWidget(-1000000.0, -1000000.0, 0);
                            api.getGLStateManager().popMatrix();

                            StencilClipManager.endClip();
                        }

                        if (this.panelTransitionT >= 1.0) {
                            this.finishDroppedPanel(this.prevAnimatingPanel);
                            this.prevAnimatingPanel = null;
                        }
                    }

                    if (this.currentPanel != null) {
                        float currentAlpha = Math.min(this.basePanel.getAlpha() * pageReveal, (float) transitionEased);
                        this.renderCurrentPanelViewport(mouseX, mouseY, dWheel, baseDWheel,
                                motionRunning, cachedViewport, alpha, currentAlpha,
                                slideDistance * (1.0 - transitionEased));
                    }

                    // 音源切换专场的淡入收尾：下一帧起恢复普通换页判定。
                    if (this.panelSoloFadeActive && this.panelTransitionT >= 1.0) {
                        this.panelSoloFadeActive = false;
                    }

                    // 接力封面画在两页之上、仍裁在内容区里。这层裁剪是最后一道保险，不是主要手段：
                    // 真正保证画面不漏出去的是 PlaylistCoverHero 自己拒绝对不上视口的起落点（见它的
                    // {@code viewport} 参数）。进度直接喂转场那条 eased，封面才和新页同一次落地。
                    StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                            this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), -1));
                    PlaylistCoverHero.render(transitionEased);
                    StencilClipManager.endClip();
                    this.panelTransitionActive = false;
                }

                // 队列抽屉盖在内容页之上、控制栏之下，并且被裁剪在内容区域内，
                // 因此它的滑入滑出只会在播放器里发生，不会溢到外框上。
                if (this.playQueuePanel != null && this.playQueuePanel.isVisible()) {
                    // 装配/渲染按 NCMPanel 调（那几个链式 setter 的返回类型是各实现自己的 SELF）。
                    NCMPanel queueSurface = (NCMPanel) this.playQueuePanel;
                    queueSurface.setAlpha(alpha);
                    queueSurface.setBounds(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                            this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
                    StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                            this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), -1));
                    queueSurface.renderWidget(mouseX, mouseY, queueDWheel);
                    StencilClipManager.restoreActiveClip();
                    StencilClipManager.endClip();
                }

                // 顶栏（后退/前进、搜索、音源、账号、设置）画在内容页与队列抽屉之上：
                // 搜索联想下拉要压住内容区，而不是被内容区盖住。
                if (this.isSPlayerLayout() && this.playlistsPanel != null) {
                    NavigateBar.HeaderLayer header = this.playlistsPanel.getHeaderLayer();
                    header.setAlpha(alpha * pageReveal);
                    header.setBounds(this.currentPanelBg.getX(), this.basePanel.getY(), this.currentPanelBg.getWidth(),
                            Math.max(0.0, this.currentPanelBg.getY() - this.basePanel.getY()));
                    header.renderWidget(mouseX, mouseY, baseDWheel);
                    StencilClipManager.restoreActiveClip();
                }

                if (this.controlsBar != null && (this.initialLayoutStage == 0 || this.initialLayoutStage >= 4)) {
                    this.controlsBar.setAlpha(alpha * controlsReveal);
                    if (this.isSPlayerLayout()) {
                        double controlsHeight = this.getControlsHeight();
                        this.controlsBar.setBounds(this.basePanel.getX(),
                                this.basePanel.getY() + this.getPanelHeight() - controlsHeight,
                                this.getPanelWidth(), controlsHeight);
                    } else {
                        // Same rect the dev shell used before the SPlayer merge: the content area
                        // starts right of the sidebar and stops above this bar.
                        double classicControlsHeight = Math.min(this.getPanelHeight(),
                                Math.max(28.0, this.getPanelHeight() * .07));
                        this.controlsBar.setBounds(
                                this.basePanel.getX() + this.playlistsPanel.getWidth(),
                                this.basePanel.getY() + this.getPanelHeight() - classicControlsHeight,
                                Math.max(0.0, this.getPanelWidth() - this.playlistsPanel.getWidth()),
                                classicControlsHeight);
                    }
                    this.controlsBar.renderWidget(mouseX, mouseY, controlsWheel);
                    StencilClipManager.restoreActiveClip();
                }
            }
            api.getGLStateManager().popMatrix();
            PlayerIslandTransition.renderSurfaceDetail();
            StencilClipManager.endClip();

        } else {
            // 打开转场前 10% 与关闭转场最后一段内容完全透明。这里连 Stencil、矩阵和整棵
            // 控件树都跳过，低配设备上可以把这几帧的 GPU/CPU 工作直接归零。
            PlayerIslandTransition.renderSurfaceDetail();
        }

        if (this.musicLyricsPanel != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            // 压暗层读 scrimAlpha 而不是面板 alpha：它要领先内容一档（先把主页压下去，内容才好
            // 在暗底上浮现），面板 alpha 现在是 contentAlpha，比 scrim 晚一个时间窗。
            roundedRect(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(),
                    cornerRadius, getColor(ColorType.GENERIC_BACKGROUND)
                            | ((int) (CoverHeroTransition.scrimAlpha() * 255)) << 24);
            this.musicLyricsPanel.onRender(mouseX, mouseY, basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(), lyricsDWheel);
            StencilClipManager.restoreActiveClip();
            StencilClipManager.endClip();

            if (this.musicLyricsPanel.shouldClose()) {
                this.musicLyricsPanel.dispose();
                this.musicLyricsPanel = null;
            }
        }

        // 接力封面画在歌词页之上、裁剪之外：它飞行时要从控制栏一路压过压暗层与面板内容，
        // 起落两点都在面板矩形内，出界的只有那圈飞行阴影。
        CoverHeroTransition.render();

        // 波浪绘制在播放器内容之上、模态弹窗之下，并复用播放器圆角 Stencil。
        if (this.themeTransitionRenderer.isActive()) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.themeTransitionRenderer.renderWave(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), alpha);
            StencilClipManager.endClip();
        }
        // 加入歌单弹窗：渲染在面板之上、与 basePanel 同一坐标空间，作为模态覆盖层。
        if (this.addToPlaylistOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.addToPlaylistOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.addToPlaylistOverlay.setAlpha(alpha);
            dWheel = modal == this.addToPlaylistOverlay ? wheel : 0;
            this.addToPlaylistOverlay.renderWidget(mouseX, mouseY, dWheel);

            if (this.addToPlaylistOverlay.shouldClose())
                this.addToPlaylistOverlay = null;
            StencilClipManager.endClip();
        }

        // 音乐来源菜单是侧栏来源按钮的二级入口，阻止其下方歌单和搜索控件接收输入。
        if (this.musicSourceOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.musicSourceOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.musicSourceOverlay.setAlpha(alpha);
            dWheel = modal == this.musicSourceOverlay ? wheel : 0;
            this.musicSourceOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.musicSourceOverlay.shouldClose()) {
                this.musicSourceOverlay.dispose();
                this.musicSourceOverlay = null;
            }
            StencilClipManager.endClip();
        }

        // Spotify 设备控制面板与来源菜单同层：侧栏 Spotify 栏目的二级入口，样式同族。
        if (this.spotifyConnectSheet != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.spotifyConnectSheet.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.spotifyConnectSheet.setAlpha(alpha);
            dWheel = modal == this.spotifyConnectSheet ? wheel : 0;
            this.spotifyConnectSheet.renderWidget(mouseX, mouseY, dWheel);
            if (this.spotifyConnectSheet.shouldClose()) {
                this.spotifyConnectSheet.dispose();
                this.spotifyConnectSheet = null;
            }
            StencilClipManager.endClip();
        }

        // 独立音效工作台：壳只交接布局轴和输入权，页面不复用其他浮层的样式。
        if (this.viperOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.viperOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.viperOverlay.setAlpha(alpha);
            this.viperOverlay.setInteractionOwned(effectsWorkbenchOwnsInput());
            dWheel = modal == this.viperOverlay ? wheel : 0;
            this.viperOverlay.renderWidget(mouseX, mouseY, effectsWorkbenchOwnsInput() ? dWheel : 0);
            if (this.viperOverlay.shouldClose()) {
                this.viperOverlay.onHostClosed();
                this.viperOverlay = null;
            }
            StencilClipManager.endClip();
        }
        // 一起听房间面板与来源菜单同层：进行中的房间靠后台线程推进状态，
        // 因此这里只负责布局与回收，不在渲染链路里做网络判断。
        if (this.listenTogetherOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.listenTogetherOverlay.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.listenTogetherOverlay.setAlpha(alpha);
            dWheel = modal == this.listenTogetherOverlay ? wheel : 0;
            this.listenTogetherOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.listenTogetherOverlay.shouldClose()) {
                this.listenTogetherOverlay.dispose();
                this.listenTogetherOverlay = null;
            }
            StencilClipManager.endClip();
        }
        // 服务器一起听面板：房间状态由 MpPartyClient 的网络线程推进，
        // 这里同样只负责布局与回收，不在渲染链路里做网络判断。
        if (this.mpPartyOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.mpPartyOverlay.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.mpPartyOverlay.setAlpha(alpha);
            dWheel = modal == this.mpPartyOverlay ? wheel : 0;
            this.mpPartyOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.mpPartyOverlay.shouldClose()) {
                this.mpPartyOverlay.dispose();
                this.mpPartyOverlay = null;
            }
            StencilClipManager.endClip();
        }
        // 主题调色板与其它二级菜单同层，阻止下方歌单与控件接收输入。
        if (this.themePaletteOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.themePaletteOverlay.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.themePaletteOverlay.setAlpha(alpha);
            dWheel = modal == this.themePaletteOverlay ? wheel : 0;
            this.themePaletteOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.themePaletteOverlay.shouldClose()) {
                this.themePaletteOverlay.dispose();
                this.themePaletteOverlay = null;
            }
            StencilClipManager.endClip();
        }
        // 字体选择与主题调色板同层：两者都是"改外观"的二级菜单，且互斥打开。
        if (this.fontPickerOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.fontPickerOverlay.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.fontPickerOverlay.setAlpha(alpha);
            dWheel = modal == this.fontPickerOverlay ? wheel : 0;
            this.fontPickerOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.fontPickerOverlay.shouldClose()) {
                this.fontPickerOverlay.dispose();
                this.fontPickerOverlay = null;
            }
            StencilClipManager.endClip();
        }
        // SPlayer 全局设置：与字体选择同层的应用内对话框，带搜索框，滚轮一并下发。
        if (this.settingsSheet != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.settingsSheet.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.settingsSheet.setAlpha(alpha);
            dWheel = modal == this.settingsSheet ? wheel : 0;
            this.settingsSheet.renderWidget(mouseX, mouseY, dWheel);
            if (this.settingsSheet.shouldClose()) {
                this.settingsSheet.dispose();
                this.settingsSheet = null;
            }
            StencilClipManager.endClip();
        }
        // 汽水歌单导入面板：与字体选择同层的二级弹窗，含可编辑输入框，滚轮一并下发。
        if (this.playlistImportOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.playlistImportOverlay.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.playlistImportOverlay.setAlpha(alpha);
            dWheel = modal == this.playlistImportOverlay ? wheel : 0;
            this.playlistImportOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.playlistImportOverlay.shouldClose()) {
                this.playlistImportOverlay.dispose();
                this.playlistImportOverlay = null;
            }
            StencilClipManager.endClip();
        }
        // 建单页与导入面板同层：两者互斥、都是「往本机上落一张单子」的两种说法。
        if (this.playlistCreateSheet != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.playlistCreateSheet.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.playlistCreateSheet.setAlpha(alpha);
            dWheel = modal == this.playlistCreateSheet ? wheel : 0;
            this.playlistCreateSheet.renderWidget(mouseX, mouseY, dWheel);
            if (this.playlistCreateSheet.shouldClose()) {
                this.playlistCreateSheet.dispose();
                this.playlistCreateSheet = null;
            }
            StencilClipManager.endClip();
        }
        // 汽水云歌单表单与本地建单页同层同形状：都是「往一个歌单体系里落一张单子」，
        // 只是落点一个在本机、一个在汽水账号。互斥由 openQishuiCloudPlaylistSheet 保证。
        if (this.qishuiCloudPlaylistSheet != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.qishuiCloudPlaylistSheet.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.qishuiCloudPlaylistSheet.setAlpha(alpha);
            dWheel = modal == this.qishuiCloudPlaylistSheet ? wheel : 0;
            this.qishuiCloudPlaylistSheet.renderWidget(mouseX, mouseY, dWheel);
            if (this.qishuiCloudPlaylistSheet.shouldClose()) {
                this.qishuiCloudPlaylistSheet.dispose();
                this.qishuiCloudPlaylistSheet = null;
            }
            StencilClipManager.endClip();
        }
        // 歌词搜索弹窗：两栏宽面板，同样有输入框，键盘/滚轮由它独占。
        //
        // 这一页的排版数值是照 folia 的 CSS px 抄来的（弹窗最大宽 1024、卡片高 92、正文 14），
        // 只有在「1 单位 = 1 CSS px」那一档里才成立。播放器自己的轴是它的对折（见
        // {@link WindowAdaptiveScale#designWidth()}），照抄的数值落在那条轴上就整体大一倍：
        // {@code max-w-5xl} 永远夹不到，只剩 {@code 85vh} 那一档在夹，接近正方形的弹窗被压成一条
        // 横幅。所以这一层单独换轴 —— 绕原点乘上倍率的倒数，边界与鼠标坐标一起乘上倍率。
        // 三者必须一起改：只换绘制不换命中，就是看得见点不着。
        //
        // 倍率不是写死的对折，而是用户那一档「弹窗界面缩放」——见
        // {@link WindowAdaptiveScale#lyricSearchUnitsPerLayout()}。那一层的 pf14 与播放器主界面
        // 的 pf14 是否一样大，全看这一档；放大是整层等比，弹窗内部与 folia 的比例一点没动。
        if (this.lyricSearchOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            final double unit = WindowAdaptiveScale.lyricSearchUnitsPerLayout();
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().scale(1.0 / unit, 1.0 / unit, 1);
            this.lyricSearchOverlay.setBounds(basePanel.getX() * unit, basePanel.getY() * unit,
                    basePanel.getWidth() * unit, basePanel.getHeight() * unit);
            this.lyricSearchOverlay.setAlpha(alpha);
            dWheel = modal == this.lyricSearchOverlay ? wheel : 0;
            this.lyricSearchOverlay.renderWidget(mouseX * unit, mouseY * unit, dWheel);
            api.getGLStateManager().popMatrix();
            if (this.lyricSearchOverlay.shouldClose()) {
                this.lyricSearchOverlay.dispose();
                this.lyricSearchOverlay = null;
            }
            StencilClipManager.endClip();
        }
        // Search is the top-level content modal: dim the player surface and keep input inside its tree.
        if (this.musicSearchOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.musicSearchOverlay.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.musicSearchOverlay.setAlpha(alpha);
            dWheel = modal == this.musicSearchOverlay ? wheel : 0;
            this.musicSearchOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.musicSearchOverlay.shouldClose()) {
                MusicSearchOverlay dismissed = this.musicSearchOverlay;
                this.musicSearchOverlay = null;
                NCMPanel pending = dismissed.consumePendingPanel();
                if (pending != null) this.setCurrentPanel(pending);
            }
            StencilClipManager.endClip();
        }

        // 账号管理始终位于最上层，并独占鼠标/滚轮输入。
        if (this.accountManagerOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.accountManagerOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.accountManagerOverlay.setAlpha(alpha);
            dWheel = modal == this.accountManagerOverlay ? wheel : 0;
            this.accountManagerOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.accountManagerOverlay.shouldClose()) {
                this.accountManagerOverlay.dispose();
                this.accountManagerOverlay = null;
            }
            StencilClipManager.endClip();
        }

        // 二次确认始终位于所有播放器内容之上，并独占鼠标/滚轮输入。
        if (this.confirmationOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.confirmationOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.confirmationOverlay.setAlpha(alpha);
            dWheel = modal == this.confirmationOverlay ? wheel : 0;
            this.confirmationOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.confirmationOverlay.shouldClose()) {
                this.confirmationOverlay = null;
            }
            StencilClipManager.endClip();
        }

        // 播放速度 / 输出信息：参考 SPlayer 的 SDialog 样式，与确认框同层、同样独占输入。
        if (this.playbackSpeedOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.playbackSpeedOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.playbackSpeedOverlay.setAlpha(alpha);
            dWheel = modal == this.playbackSpeedOverlay ? wheel : 0;
            this.playbackSpeedOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.playbackSpeedOverlay.shouldClose()) {
                this.playbackSpeedOverlay = null;
            }
            StencilClipManager.endClip();
        }
        if (this.outputInfoOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.outputInfoOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.outputInfoOverlay.setAlpha(alpha);
            dWheel = modal == this.outputInfoOverlay ? wheel : 0;
            this.outputInfoOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.outputInfoOverlay.shouldClose()) {
                this.outputInfoOverlay = null;
            }
            StencilClipManager.endClip();
        }

        // 未安装分析模型的一次性提示：与二次确认同层，同样独占鼠标/滚轮输入。
        // 这组边框使用最终 basePanel 坐标。岛屿展开/收回期间内容被压进移动中的 surface，
        if (this.modelInstallNoticeOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.modelInstallNoticeOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.modelInstallNoticeOverlay.setAlpha(alpha);
            dWheel = modal == this.modelInstallNoticeOverlay ? wheel : 0;
            this.modelInstallNoticeOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.modelInstallNoticeOverlay.shouldClose()) {
                this.modelInstallNoticeOverlay = null;
            }
            StencilClipManager.endClip();
        }

        if (this.sponsorNoticeOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.sponsorNoticeOverlay.setBounds(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight());
            this.sponsorNoticeOverlay.setAlpha(alpha);
            dWheel = modal == this.sponsorNoticeOverlay ? wheel : 0;
            this.sponsorNoticeOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.sponsorNoticeOverlay.shouldClose()) {
                this.pendingClickActive = false;
                this.pendingClickSponsorOwner = null;
                this.sponsorNoticeOverlay.releaseResources();
                this.sponsorNoticeOverlay = null;
            }
            StencilClipManager.endClip();
        }
        if (this.downloadManagerOverlay != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            this.downloadManagerOverlay.setBounds(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight());
            this.downloadManagerOverlay.setAlpha(alpha);
            dWheel = modal == this.downloadManagerOverlay ? wheel : 0;
            this.downloadManagerOverlay.renderWidget(mouseX, mouseY, dWheel);
            if (this.downloadManagerOverlay.shouldClose()) this.downloadManagerOverlay = null;
            StencilClipManager.endClip();
        }

        // 这组边框使用最终 basePanel 坐标。岛屿展开/收回期间内容被压进移动中的 surface，
        // 如果这里照常绘制，屏幕上会出现一个提前停在最终播放器大小的静态落点边框。
        // 转场表面自己已有跟随几何的 outline；最终外框等动画完全停稳后再出现。
        if (this.initialLayoutStage == 0 && !PlayerIslandTransition.isRunning()) {
            roundedOutline(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(),
                    cornerRadius, getPlayerBorderThickness(), new Color(255, 255, 255,
                            Math.max(0, Math.min(255, (int) (alpha * 25)))));
            float glassAmount = NCMTheme.getLiquidGlassAmount()
                    * GlassLook.edgeGlow(GlassLook.Surface.PLAYER);
            if (glassAmount > 0.001f && GlassLook.amount(GlassLook.Surface.PLAYER) <= 0.001f) {
                int glassBorderAlpha = Math.max(0, Math.min(255, (int) (alpha * glassAmount * 88)));
                roundedOutlineGradient(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(),
                        cornerRadius, .72,
                        new Color(92, 138, 196, glassBorderAlpha / 3),
                        new Color(255, 255, 255, glassBorderAlpha),
                        new Color(115, 164, 230, glassBorderAlpha / 2),
                        new Color(225, 244, 255, glassBorderAlpha));
                roundedRect(basePanel.getX() + cornerRadius * 1.25, basePanel.getY() + .75,
                        Math.max(1.0, basePanel.getWidth() - cornerRadius * 2.5), .7, .35,
                        1.0f, 1.0f, 1.0f, alpha * glassAmount * .30f);
            }
        }
        api.getGLStateManager().popMatrix();
        WindowAdaptiveScale.end();
        CursorUtils.setOverride();

        // 恢复投影矩阵与全部 GL 属性（替代原先只 enableTexture2D 的不完整恢复）。
        SkijaGfx.popMatrix();
        SkijaGfx.popAttrib();
        this.advanceInitialLayout();
        if (this.isContentLayoutReady() && this.currentPanel != null && !this.dirty) {
            this.transitionContent.prepareEffect();
        }
        this.transitionMetrics.frameEnd(frameStarted);

    }

    /** 由主题按钮传入绝对 GUI 坐标，保证涟漪确实从按钮处开始。 */
    public void cycleThemeFrom(double originX, double originY) {
        NCMTheme.next();
        this.themeTransitionRenderer.begin(originX, originY, NCMTheme.getTargetColor(ColorType.ACCENT));
    }

    private final class ThemeGlassWidget extends AbstractWidget<ThemeGlassWidget> {
        private ThemeGlassWidget() {
            this.setClickable(false);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            // 展开期间透镜整面不画（表面由转场贴图接管）；落定后的材质交接窗里按
            // surfaceHandoff 淡入铺上来，盖住下面保持全浓度的转场贴图 —— 覆盖式交接，
            // 背景覆盖率恒为 1，材质切换没有跳变也没有中段凹陷。
            // isRunning 必须单独挡：落定后立刻 ESC 时 handoff 还在回卷半路上（>0），
            // 而 isRunning 已经为真 —— 不挡的话假高光会画在正在移动的表面上。
            double handoff = PlayerIslandTransition.surfaceHandoff();
            if (PlayerIslandTransition.isRunning() || handoff <= 0.001
                    || GlassLook.amount(GlassLook.Surface.PLAYER) > 0.001f) return;
            // 边缘光滑块只在真玻璃铺上来的时候吃：没有真背景时这套高光就是「玻璃」本身，
            // 拿它去压暗会让原来那几款液态玻璃主题凭空变淡。
            float amount = (float) (NCMTheme.getLiquidGlassAmount() * handoff) * this.getAlpha()
                    * GlassLook.edgeGlow(GlassLook.Surface.PLAYER);
            if (amount <= 0.001f) return;
            themeTransitionRenderer.renderLiquidGlassSurface(this.getX(), this.getY(),
                    this.getWidth(), this.getHeight(), getPlayerCornerRadius(), amount);
            // 折射压在高光之上：它是「玻璃表面」的效应，跟在底色后面会被那层深色压掉。
            GlassLook.paintEdge(GlassLook.Surface.PLAYER, this.getX(), this.getY(),
                    this.getWidth(), this.getHeight(), getPlayerCornerRadius(), this.getAlpha());
        }
    }

    /**
     * 真玻璃的底色层：把每帧从游戏画面采下来的那张图糊过，铺满整块面板。
     *
     * <p>刻意做成一个单独的不接收点击的控件，而不是在 {@link ThemeGlassWidget} 里顺手画：
     * 那个控件的高光必须压在主题底色<em>之上</em>，而这一层在底色<em>之下</em>，
     * 两者中间隔着 {@code bg}。合成一个控件就得在里面自己排两遍层序，反而读不出来。</p>
     *
     * <p>没有背景可采时（主题不是琉璃、采集失败、Skia 停用）这一层什么都不画，
     * 面板于是和改动前一模一样——它只加一层，永远不接管任何既有绘制。</p>
     */
    private final class ThemeGlassBackdropWidget extends AbstractWidget<ThemeGlassBackdropWidget> {
        private ThemeGlassBackdropWidget() {
            this.setClickable(false);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            // 落定后的材质交接窗里按 handoff 淡入：转场贴图（renderSurface）在更下面
            // 保持全浓度垫底，这里铺上来把它盖住 —— 覆盖式交接，背景浓度恒定，
            // 不会两层半透明叠出「先变亮再回落」的中段凹陷。
            double handoff = PlayerIslandTransition.surfaceHandoff();
            float alpha = (float) (this.getAlpha() * handoff);
            if (alpha <= 0.004f) return;
            GlassLook.paintFrost(GlassLook.Surface.PLAYER, this.getX(), this.getY(),
                    this.getWidth(), this.getHeight(), getPlayerCornerRadius(), alpha);
        }
    }
    public LoginRenderer loginRenderer = null;

    int currentActionPointer = 0;
    List<Runnable> actions = new ArrayList<>();

    /**
     * 搜索联想那类「新请求作废旧请求」的闸门。<b>不是</b>换页加载用的 —— 换页加载见
     * {@link DeferredPanel}，它自己校验宿主代际。这里只服务 {@link #beginContentRequest}。
     */
    private final NavigationRequestGate navigationRequests = new NavigationRequestGate();
    /** 侧栏点击到异步结果落地之间暂存的语义键；由目标面板接管后进入历史。 */
    private String pendingPanelNavigationKey;

    /** 新搜索使旧请求失效；仅重建控件树不算离开当前内容页。 */
    public long beginContentRequest() {
        return this.navigationRequests.begin();
    }

    public boolean isContentRequestCurrent(long ticket) {
        return this.navigationRequests.isCurrent(ticket);
    }

    /**
     * 侧栏在启动同步/异步导航前声明目标语义，避免多个入口复用同一面板类型时选中条丢失。
     */
    public void setPendingPanelNavigationKey(String key) {
        this.pendingPanelNavigationKey = key == null || key.trim().isEmpty() ? null : key;
    }

    public void setCurrentPanel(NCMPanel panel) {
        this.setCurrentPanel(panel, true);
    }

    private void setCurrentPanel(NCMPanel panel, boolean initOnMount) {
        this.innerSetCurrentPanel(panel, initOnMount);

        if (panel != null) {
            Runnable action = () -> this.innerSetCurrentPanel(panel, false);

            if (actions.isEmpty()) {
                currentActionPointer = 0;
                actions.add(action);
            } else {
                ++ currentActionPointer;

                while (actions.size() > currentActionPointer + 1)
                    actions.remove(actions.size() - 1);

                if (currentActionPointer < actions.size()) {
                    actions.set(currentActionPointer, action);
                } else {
                    actions.add(action);
                }
            }
        }
    }

    /**
     * 换页但<b>不新增历史记录</b>，而是覆盖当前这一条。
     *
     * <p>给"中转页"用：一个页面加载完就把用户送到别处时，历史里不该留下它。留下来的后果是按返回
     * 会退回那个中转页，它的 {@code onInit} 又重新加载一次再把人送走 —— 返回键看起来失效。</p>
     */
    public void replaceCurrentPanel(NCMPanel panel) {
        if (this.isSPlayerLayout() && panel != null && this.currentPanel != null
                && this.currentPanel.getClass() == panel.getClass()) {
            this.splayerQuietReplaceRequested = true;
        }
        this.innerSetCurrentPanel(panel, true);
        if (panel == null) return;

        Runnable action = () -> this.innerSetCurrentPanel(panel, false);
        if (actions.isEmpty()) {
            currentActionPointer = 0;
            actions.add(action);
            return;
        }
        while (actions.size() > currentActionPointer + 1)
            actions.remove(actions.size() - 1);
        actions.set(currentActionPointer, action);
    }

    /**
     * 点了侧栏入口<b>立刻切页</b>，目标页先亮出页头和加载态，数据回来再原地换成真正的页面。
     *
     * <p>SPlayer 的做法是点了就 {@code router.push}：路由当场跳转，旧页先退、新页再进，
     * 目标页自己在「加载中 / 空状态 / 错误态」之间切。这里照同样的次序 —— 用户点完看到的
     * 就是那一页的页头，而不是盖在旧页上的一枚转子。</p>
     *
     * <p>原来是反过来的：盖着旧页转圈，取到数据才一次性切页，没有内容就留在旧页上吐一行
     * 会自己消失的字。用户的感受是「转圈了，但页面没切过去」，也不知道自己身在何处。</p>
     *
     * @param label  这一页的标题，例如「排行榜」；它会显示在页头上
     * @param loader <b>在工作线程</b>调用，返回要切去的页面；返回 {@code null} 表示没有内容，
     *               此时这一页显示空状态。抛异常则显示错误态并给出重试。它的 {@code onInit}
     *               仍由主线程调用，所以 loader 里只该取数据、不要碰 GL
     */
    public void navigateAsync(String label, Supplier<NCMPanel> loader) {
        if (loader == null) return;
        this.navigateDeferred(new DeferredPanel(label, loader));
    }

    /**
     * 同 {@link #navigateAsync(String, Supplier)}，但空状态的图标与文案由调用方指定
     * （例如「还没有播放记录」配一枚历史图标，而不是通用的「暂无数据」）。
     */
    public void navigateAsync(String label, String emptyIcon, String emptyMessage, Supplier<NCMPanel> loader) {
        if (loader == null) return;
        this.navigateDeferred(new DeferredPanel(label, emptyIcon, emptyMessage, loader));
    }

    /**
     * 把一张 {@link DeferredPanel} 立刻设为当前页，并把侧栏刚声明的语义键转交给它。
     *
     * <p>语义键要在这里转交：{@link #innerSetCurrentPanel} 会把 {@code pendingPanelNavigationKey}
     * 取走赋给<b>传进来的这一页</b>并清空。如果不先存下来交给加载页，等数据回来换成真页面时
     * 键已经没了 —— 侧栏高亮就找不到对应的那一行。</p>
     */
    private void navigateDeferred(DeferredPanel page) {
        final String navigationKey = this.pendingPanelNavigationKey;
        if (navigationKey != null) page.setPendingNavigationKey(navigationKey);
        this.setCurrentPanel(page);
    }

    /** 当前内容页。侧栏用它判断「点的就是当前栏目」，避免把同一页重建一遍、多闪一次转场。 */
    public NCMPanel getCurrentPanel() {
        return this.currentPanel;
    }

    /**
     * 立即返回前一个内容页。现有鼠标侧键导航使用
     * 同一历史，因此页面动画
     * 和生命周期与播放器其余部分保持一致。
     */
    public void reloadCurrentPanel() {
        if (this.currentPanel instanceof PlaylistPanel || this.currentPanel instanceof PersonalFmPanel) {
            this.currentPanel.onInit();
        }
    }

    /**
     * 音源切换后的视觉交接：内容区「清底淡入」，侧栏整列<b>整块交接</b>。
     *
     * <p>调用方（音源浮层）已经先改好 {@code NeteaseMusicService} 的当前平台。这里把两件事收成
     * 一个动作：</p>
     * <ul>
     *   <li>旧页直接收掉（不交叉淡入）—— 另一个平台的内容不该在本平台的新页淡入时还留在屏幕上；</li>
     *   <li>保留侧栏逐项差量动画（不变栏目静止、缺位上滑补齐、新增项分布式入场），仅刷新非搜索内容页；</li>
     *   <li>仍走正常换页时钟（默认约 200ms），新页从内容区底色里淡入，节奏与其它栏目一致。</li>
     * </ul>
     */
    public void switchSourcePanel(NCMPanel panel) {
        this.clearKeepAliveCache();
        this.panelSoloFadeRequested = true;
        this.setCurrentPanel(panel);
        this.markDirty();
    }

    /**
     * 音源切换后保留用户当前搜索上下文：
     * 停留在任意搜索结果页（统一搜索 / 单曲列表搜索 / 歌手搜索 / 歌单搜索）时原位切换音源并自动重搜；
     * 非搜索页才切到新音源主页。侧栏同时按差量 diff 做分布式动画，不动固定栏目。
     */
    public void handleSourceChanged() {
        NCMPanel current = this.currentPanel;
        if (current instanceof com.muoniumplayer.core.screens.ncm.panels.MusicSearchResultsPanel) {
            this.clearKeepAliveCache();
            ((com.muoniumplayer.core.screens.ncm.panels.MusicSearchResultsPanel) current).reloadForCurrentSource();
            this.markDirty();
            return;
        }
        if (current instanceof com.muoniumplayer.core.screens.ncm.panels.ArtistSearchPanel) {
            this.clearKeepAliveCache();
            ((com.muoniumplayer.core.screens.ncm.panels.ArtistSearchPanel) current).reloadForCurrentSource();
            this.markDirty();
            return;
        }
        if (current instanceof PlaylistPanel && ((PlaylistPanel) current).isSearchResultsPage()) {
            this.clearKeepAliveCache();
            ((PlaylistPanel) current).reloadSearchForCurrentSource();
            this.markDirty();
            return;
        }
        if (current instanceof HomePanel && ((HomePanel) current).isPlaylistSearchPage()) {
            this.clearKeepAliveCache();
            ((HomePanel) current).reloadPlaylistSearchForCurrentSource();
            this.markDirty();
            return;
        }
        this.switchSourcePanel(new HomePanel());
    }

    /** Finish visual state before a dropped page can be reused from navigation history. */
    private void finishDroppedPanel(NCMPanel panel) {
        if (panel == null) return;
        panel.finishTransientAnimations();
        panel.setTransformations(null);
        panel.setAlpha(0f);
    }

    private void innerSetCurrentPanel(NCMPanel panel, boolean shouldCallInit) {
        this.transitionContent.clear();
        invalidateTransitionContent();
        this.navigationRequests.invalidate();

        boolean quietReplace = this.splayerQuietReplaceRequested;
        this.splayerQuietReplaceRequested = false;

        // Do not turn the same page into both current and previous during a repeated click.
        if (panel == this.currentPanel) {
            this.pendingNavigationBackward = false;
            this.pendingPanelNavigationKey = null;
            // 同页重复点击不该把「音源切换专场」的口子留给下一次真正的换页。
            this.panelSoloFadeRequested = false;
            return;
        }

        if (this.isSPlayerLayout()) {
            boolean soloFade = this.panelSoloFadeRequested;
            this.panelSoloFadeRequested = false;
            this.splayerRouteTransition.captureDirection(this.panelTransitionBackward, this.pendingNavigationBackward);
            this.panelTransitionBackward = this.pendingNavigationBackward;
            this.pendingNavigationBackward = false;

            if (quietReplace || soloFade || PlaylistCoverHero.isActive()) {
                if (this.prevAnimatingPanel != null && this.prevAnimatingPanel != panel) {
                    this.finishDroppedPanel(this.prevAnimatingPanel);
                }
                if (this.currentPanel != null && this.currentPanel != panel) {
                    this.finishDroppedPanel(this.currentPanel);
                }
                this.prevAnimatingPanel = null;
                this.prevAnimatingPanelAlpha = 0f;
                this.currentPanel = panel;
                if (quietReplace) {
                    this.splayerRouteTransition.reset();
                    this.panelSoloFadeActive = false;
                } else {
                    this.panelSoloFadeActive = soloFade;
                    this.splayerRouteTransition.begin(false, 0f, soloFade, PlaylistCoverHero.isActive());
                }
            } else if (this.splayerRouteTransition.isLeaving() && this.prevAnimatingPanel != null) {
                // Interrupted while previous page is still fading out: keep the outgoing fade continuous
                // and swap out only the not-yet-shown pending panel so there is zero blink.
                if (this.currentPanel != null && this.currentPanel != panel && this.currentPanel != this.prevAnimatingPanel) {
                    this.finishDroppedPanel(this.currentPanel);
                }
                this.currentPanel = panel;
                this.splayerRouteTransition.begin(true, this.prevAnimatingPanelAlpha, false, false);
            } else {
                if (this.prevAnimatingPanel != null
                        && this.prevAnimatingPanel != this.currentPanel
                        && this.prevAnimatingPanel != panel) {
                    this.finishDroppedPanel(this.prevAnimatingPanel);
                }
                this.prevAnimatingPanelAlpha = this.currentPanel == null ? 0f : this.currentPanel.getAlpha();
                this.prevAnimatingPanel = this.currentPanel;
                this.currentPanel = panel;
                this.splayerRouteTransition.begin(this.prevAnimatingPanel != null,
                        this.prevAnimatingPanelAlpha, false, false);
                if (!this.splayerRouteTransition.isLeaving()) {
                    if (this.prevAnimatingPanel != null && this.prevAnimatingPanel != panel) {
                        this.finishDroppedPanel(this.prevAnimatingPanel);
                    }
                    this.prevAnimatingPanel = null;
                    this.prevAnimatingPanelAlpha = 0f;
                }
            }
            this.panelTransitionT = this.splayerRouteTransition.isRunning() ? 0.0 : 1.0;
            this.panelTransitionActive = this.splayerRouteTransition.isRunning();
            if (panel != null) {
                if (this.pendingPanelNavigationKey != null) {
                    panel.setNavigationKey(this.pendingPanelNavigationKey);
                }
                this.pendingPanelNavigationKey = null;
                if (shouldCallInit) {
                    this.currentPanel.onInit();
                }
                this.currentPanel.setAlpha(this.splayerRouteTransition.isRunning()
                        ? this.splayerRouteTransition.newAlpha() : 1f);
            }
            if (this.playlistsPanel != null) {
                this.playlistsPanel.selectCurrentPanel(panel);
            }
            return;
        }

        this.splayerRouteTransition.reset();

        // A new click can abandon the old previous page before its fade reaches zero.
        // Clean its row/card animations now; when the target is that page, keep it for reversal.
        if (this.prevAnimatingPanel != null
                && this.prevAnimatingPanel != this.currentPanel
                && this.prevAnimatingPanel != panel) {
            this.finishDroppedPanel(this.prevAnimatingPanel);
        }
        this.prevAnimatingPanelAlpha = this.currentPanel == null ? 0f : this.currentPanel.getAlpha();
        this.prevAnimatingPanel = this.currentPanel;
        this.currentPanel = panel;
        this.panelTransitionBackward = this.pendingNavigationBackward;
        this.pendingNavigationBackward = false;
        if (this.panelSoloFadeRequested) {
            // 音源切换：旧页直接收掉，只让新页从主题底色里淡入。旧页的条目动画也在这一下收干净，
            // 否则它们会挂在不再绘制的树上继续持有矩阵。
            this.panelSoloFadeRequested = false;
            if (this.prevAnimatingPanel != null) this.finishDroppedPanel(this.prevAnimatingPanel);
            this.prevAnimatingPanel = null;
            this.prevAnimatingPanelAlpha = 0f;
            this.panelSoloFadeActive = true;
            this.panelTransitionT = 0.0;
        } else {
            // 没有上一页、或者上一页几乎还没露脸（连点两个歌单时很常见），就没有什么可交代的：
            // 时钟直接给到终点，新页按停稳态画，不硬凑一次转场。
            this.panelTransitionT = this.prevAnimatingPanel == null || this.prevAnimatingPanelAlpha <= .02f
                    ? 1.0 : 0.0;
        }
        this.panelTransitionActive = this.prevAnimatingPanel != null || this.panelSoloFadeActive;
        if (panel != null) {
            if (this.pendingPanelNavigationKey != null) {
                panel.setNavigationKey(this.pendingPanelNavigationKey);
            }
            this.pendingPanelNavigationKey = null;
            if (shouldCallInit)
                this.currentPanel.onInit();
            this.currentPanel.setAlpha(0);
        }
        if (this.playlistsPanel != null) {
            this.playlistsPanel.selectCurrentPanel(panel);
        }
    }

    /** 本次转场该走多久：基准时长除以用户的「界面切换动画速度」倍率。 */
    private static double panelTransitionMillis() {
        if (PlaylistCoverHero.isActive()) return TransitionCurveCache.playlistMillis(HudConfig.playerUiSwitchSpeed);
        return PANEL_TRANSITION_MS / Math.max(.30, HudConfig.playerUiSwitchSpeed);
    }

    /**
     * 本帧推进的毫秒数。抄 {@code CoverHeroTransition#step}：{@code getFrameDeltaTime()} 的单位是
     * 10ms，并且它在帧间隔过大时会把值压小，所以卡顿时转场是整体变慢而不是跳过去 —— 一帧跨掉
     * 小半条曲线就是「一顿一顿」的由来。这里再夹一道 40ms 上限，低于 25fps 宁可慢也不要跳。
     */
    private static double panelTransitionStepMillis() {
        return Math.min(40.0, Math.max(0.0, RenderSystem.getFrameDeltaTime() * 10.0));
    }

    // 独立的二级面板仍可提供有用的退路。
    /** 沿历史栈前进一页（顶栏「前进」按钮与鼠标侧键共用）。已经在最新一页时什么都不做。 */
    public void navigateForward() {
        if (currentActionPointer >= actions.size() - 1) {
            currentActionPointer = Math.max(0, actions.size() - 1);
        } else {
            currentActionPointer++;
            actions.get(currentActionPointer).run();
        }
    }

    public void navigateBack() {
        // 两条出口（退历史、退回主页）都是后退。方向标志只能紧挨着真正那次换页设：
        // 它在 innerSetCurrentPanel 里被取走并清零，所以在「已经在主页、按了个空」这条
        // 什么都不做的分支上提前置位，会一路留到下一次前进，把该往右推的页推成往左。
        if (currentActionPointer > 0) {
            NCMPanel from = this.currentPanel;
            --currentActionPointer;
            this.pendingNavigationBackward = true;
            actions.get(currentActionPointer).run();
            this.handCoverBackIfNeeded(from);
            return;
        }

        /**
     * 打开“加入歌单”弹窗。由 MusicWidget 的「+」按钮调用。
     * 复用原项目 PlayList.addToList(musicId) → CloudMusicApi.playlistTracks("add", pid, musicId)。
     */
        if (!(this.currentPanel instanceof HomePanel)) {
            NCMPanel from = this.currentPanel;
            this.pendingNavigationBackward = true;
            this.openHome();
            this.handCoverBackIfNeeded(from);
        }
    }

    /**
     * 返回这一趟的封面接力：把详情页那张大封面交回主页里同一个歌单的卡片。
     *
     * <p>只有「详情页 → 主页」这一趟有落点可飞，而且必须等换页之后再交起点 —— 此刻才知道目标
     * 是不是主页；主页的卡片也要等它自己排版完才认得出该接住谁。目标主页可能把这张卡片滚在
     * 视口外，那没人认领落点，{@code PlaylistCoverHero} 会在第一帧自己收手。</p>
     */
    private void handCoverBackIfNeeded(NCMPanel from) {
        if (from instanceof PlaylistPanel && this.currentPanel instanceof HomePanel) {
            ((PlaylistPanel) from).handCoverBack();
            if (this.isSPlayerLayout() && PlaylistCoverHero.isActive()) {
                this.splayerRouteTransition.activateCoverHero();
                if (this.prevAnimatingPanel != null && this.prevAnimatingPanel != this.currentPanel) {
                    this.finishDroppedPanel(this.prevAnimatingPanel);
                }
                this.prevAnimatingPanel = null;
                this.prevAnimatingPanelAlpha = 0f;
                this.panelTransitionActive = true;
                if (this.currentPanel != null) {
                    this.currentPanel.setAlpha(this.basePanel == null ? 1f : this.basePanel.getAlpha());
                }
            }
        }
    }

    /**
     * 打开“加入歌单”弹窗。由 MusicWidget 的「+」按钮调用。
     * 复用原项目 PlayList.addToList(musicId) → CloudMusicApi.playlistTracks("add", pid, musicId)。
     */
    public void openAddToPlaylist(Music music) {
        openAddToPlaylist(music, null);
    }

    /** @param heroFrom 歌曲行那枚「+」在按下那一刻的矩形，飞进弹窗顶部那一行。 */
    public void openAddToPlaylist(Music music, SheetHeroRelay.Origin heroFrom) {
        if (music != null && music.isQQ()) {
            return; // QQ 曲目不可提交到网易云歌单。
        }
        // 酷狗曲目走酷狗歌单，前提是登录了——没登录时弹窗只会列出一片空白，不如直接提示。
        if (music != null && music.isKuGou() && !KuGouMusicService.isLoggedIn()) {
            openConfirmation("需要登录酷狗音乐", "加入歌单需要登录酷狗账号，请先在账号管理器里登录。",
                    "知道了", () -> {
                    });
            return;
        }
        this.addToPlaylistOverlay = new AddToPlaylistOverlay(music);
        this.addToPlaylistOverlay.claimHero(heroFrom);
        this.addToPlaylistOverlay.onInit();
    }

    /**
     * 本次启动第一次打开播放器、且确实还有分析组件没装时，挂上安装提示。
     *
     * <p>判定与「本次启动只弹一次」的闸门都在 {@link FoliaModelNotice} 里；这里只负责挑时机：
     * 岛屿展开动画已经跑完、没有别的模态占着、也不在全屏歌词页上。条件不满足时它只是一串
     * 布尔判断，所以每帧问一次是安全的。</p>
     */
    public void openConfirmation(String title, String message, String confirmText, Runnable onConfirm) {
        // 已有一层确认框还在时先丢弃旧实例：直接 new 覆盖会让旧层的退场回调悬空、
        // 它未决的 onConfirm 被静默吞掉。resolve 之外没有别的回收入口，这里不调
        // requestDismiss（那会执行旧确认动作），只换新——与旧版行为一致，只是引用干净了。
        this.confirmationOverlay = new ConfirmationOverlay(title, message, confirmText, onConfirm);
        this.confirmationOverlay.onInit();
    }

    /**
     * 播放栏「… → 输出信息」（参考 SPlayer 的 {@code quality.outputInfo}）。
     * 只读浮层，底部只有「关闭」。
     *
     * <p>与播放速度互斥：两张都是盖住整个播放器的 {@code SDialog}，叠着开会有两层遮罩，
     * 而点击只分发给排在前面的那一层。换开之前先结算旧的那张——它可能正拖到一半。</p>
     */
    public void openOutputInfo() {
        if (this.playbackSpeedOverlay != null) {
            this.playbackSpeedOverlay.onHostClosed();
            this.playbackSpeedOverlay = null;
        }
        this.outputInfoOverlay = new OutputInfoOverlay();
        this.outputInfoOverlay.onInit();
    }

    /** 播放栏「… → 播放速度」（参考 SPlayer 的 {@code speed.title}）。与输出信息互斥，理由同上。 */
    public void openPlaybackSpeed() {
        this.outputInfoOverlay = null;
        this.playbackSpeedOverlay = new PlaybackSpeedOverlay();
        this.playbackSpeedOverlay.onInit();
    }

    /**
     * 侧栏固定栏目「我喜欢的音乐」（SPlayer 的 {@code Liked} 页）。栏目与平台无关，行永远在；
     * 内容接入<b>当前音源</b>的能力：网易红心歌单、酷狗 {@code listid=2} 歌单、波点 fond 虚拟单、
     * 汽水账号里系统建的「我喜欢的音乐」歌单（认不出时退回收藏歌曲流）、YouTube {@code LM} 歌单；
     * 其余音源给不出列表，如实落到空态。
     * 取数与分发在 {@link FavoritePages#likedMusicPanel}。
     */
    public void openLikedMusic() {
        if (this.isSPlayerLayout()) {
            this.setCurrentPanel(PlaylistPanel.async(
                    "我喜欢的音乐", SPlayerIcons.HEART,
                    "当前音源暂不支持，或尚未登录 · 登录后这里会显示你喜欢的音乐",
                    FavoritePages::likedMusicPlaylist));
            return;
        }
        this.navigateAsync("我喜欢的音乐", SPlayerIcons.HEART,
                "当前音源暂不支持，或尚未登录 · 登录后这里会显示你喜欢的音乐", FavoritePages::likedMusicPanel);
    }

    /**
     * 侧栏固定栏目「我的收藏」（SPlayer 的 {@code Favorites} 页）：歌单 / 专辑 / 歌手三个 tab 的
     * 封面网格，按当前音源的能力取数（{@link FavoritePages#favoritesPanel}）。
     */
    public void openHome() {
        if (!this.isSPlayerLayout()) {
            this.setCurrentPanel(new HomePanel());
            return;
        }
        this.syncKeepAliveEpoch();
        if (this.keepAliveHome != null && this.keepAliveHome.isDefaultHomePage()) {
            this.setCurrentPanel(this.keepAliveHome, false);
            return;
        }
        HomePanel home = new HomePanel();
        this.keepAliveHome = home;
        this.setCurrentPanel(home);
    }

    public void openStatistics() {
        if (!this.isSPlayerLayout()) {
            this.setCurrentPanel(new StatisticsPanel());
            return;
        }
        this.syncKeepAliveEpoch();
        if (this.keepAliveStats != null) {
            this.setCurrentPanel(this.keepAliveStats, false);
            return;
        }
        StatisticsPanel stats = new StatisticsPanel();
        this.keepAliveStats = stats;
        this.setCurrentPanel(stats);
    }

    public void openFavorites() {
        if (this.isSPlayerLayout()) {
            this.syncKeepAliveEpoch();
            if (this.keepAliveFavorites != null) {
                this.setCurrentPanel(this.keepAliveFavorites, false);
                return;
            }
            FavoritesPanel favorites = new FavoritesPanel();
            this.keepAliveFavorites = favorites;
            this.setCurrentPanel(favorites);
            return;
        }
        this.navigateAsync("我的收藏", SPlayerIcons.STAR,
                "还没有收藏的内容", FavoritePages::favoritesPanel);
    }

    /** 打开主题调色板；重复打开时先回收上一次的实例，避免两层叠在一起。 */
    private void maybeShowModelNotice() {
        if (this.modelInstallNoticeOverlay != null) return;
        // 展开动画期间播放器表面还在动，这时弹一张居中卡片会跟着一起漂。
        if (PlayerIslandTransition.isRunning()) return;
        // 落定后的静默期同理：卡片 onInit（构造 + 类加载）不与材质交接的淡入同帧。
        if (!settleGraceElapsed()) return;
        // 正在关闭的播放器不需要再来一张新卡片。
        if (this.closing) return;
        // 全屏歌词页上不打断；与其它模态浮层同理，一次只让一层独占输入。
        if (this.musicLyricsPanel != null) return;
        if (isModalOverlayActive()) return;
        if (!FoliaModelNotice.shouldShow()) return;
        this.sponsorDeferredForHost = true;
        this.modelInstallNoticeOverlay = new ModelInstallNoticeOverlay();
        this.modelInstallNoticeOverlay.onInit();
        FoliaModelNotice.markShownThisSession();
    }

    /**
     * 当前内容页是否正在等数据回来。
     *
     * <p>原来这个判据是「导航等待遮罩可见」。加载不再是盖在旧页上的遮罩，而是当前页自己
     * （{@link DeferredPanel}）在显示加载态 —— 但「用户正盯着一个加载中的页面」这件事没变，
     * 这时候不该再弹赞助卡片、也不该把半成品画面存成换页快照。</p>
     */
    private boolean isContentPageLoading() {
        return (this.currentPanel instanceof DeferredPanel && ((DeferredPanel) this.currentPanel).isLoading())
                || (this.currentPanel != null && this.currentPanel.isContentLoading());
    }

    private void maybeShowSponsorNotice() {
        if (this.sponsorDeferredForHost || this.sponsorNoticeOverlay != null) return;
        if (!isContentLayoutReady() || this.dirty || this.closing) return;
        if (this.musicLyricsPanel != null || isModalOverlayActive()) return;
        if (this.prevAnimatingPanel != null || this.panelSoloFadeActive
                || this.splayerRouteTransition.isRunning()
                || this.isContentPageLoading() || this.themeTransitionRenderer.isActive()) return;
        if (this.playQueuePanel != null && this.playQueuePanel.isVisible()) return;
        // 不把用户按到一半的点击交给刚出现的弹窗。
        if (this.pendingClickActive || Mouse.isButtonDown(0)) return;
        if (!SponsorNotice.shouldShow()) return;
        SponsorNotice.Snapshot snapshot = SponsorNotice.snapshot();
        SponsorNoticeOverlay overlay = new SponsorNoticeOverlay(snapshot.launches(), snapshot.canHideForever());
        try {
            overlay.onInit();
            if (SponsorNotice.markShownThisSession()) this.sponsorNoticeOverlay = overlay;
            else overlay.releaseResources();
        } catch (RuntimeException | Error failure) {
            overlay.releaseResources();
            throw failure;
        }
    }

    /**
     * 打开公告中心。
     *
     * <p>它是一个独立的 Screen 而不是播放器浮层：主菜单那颗按钮与 HUD 设置里的入口都承载不了浮层，
     * 三处共用同一个宿主，于是「关掉即整批已读」这一条行为只有一处实现，不必各写一遍。
     * 走 {@code setScreen} 而不是共享的 {@code displayScreen}：后者只收 {@code ExtensionScreen}。</p>
     */
    public void openAnnouncements() {
        GuiAnnouncements.open(this);
    }

    public void openDownloadManager() {
        if (!com.muoniumplayer.core.download.DownloadCatalog.shouldShowEntry()) return;
        this.downloadManagerOverlay = new DownloadManagerOverlay();
        this.downloadManagerOverlay.onInit();
    }

    public void openAccountManager() {
        openAccountManager((SheetHeroRelay.Origin) null);
    }

    /** 打开账号管理并直接落到某个平台的账号页（音源浮层的账号角标用）。 */
    public void openAccountManager(com.muoniumplayer.core.ncm.music.MusicPlatform landingPlatform) {
        openAccountManager((SheetHeroRelay.Origin) null);
        if (landingPlatform != null && this.accountManagerOverlay != null) {
            this.accountManagerOverlay.openPlatform(landingPlatform);
        }
    }

    /**
     * 打开账号管理。
     *
     * @param heroFrom 触发它的那颗侧栏控件在<b>按下那一刻</b>的矩形，接力板从那儿飞进来；
     *                 没有起点就只走普通的进出场。必须在 {@code onInit()} 之前交到 ——
     *                 那之后弹窗骨架已经建好了。
     */
    public void openAccountManager(SheetHeroRelay.Origin heroFrom) {
        if (this.accountManagerOverlay != null) this.accountManagerOverlay.dispose();
        this.accountManagerOverlay = new AccountManagerOverlay();
        this.accountManagerOverlay.claimHero(heroFrom);
        this.accountManagerOverlay.onInit();
    }

    /** 打开 Spotify 设备控制面板；重复打开时先回收上一次的实例，避免两层叠在一起。 */
    public void openSpotifyConnectSheet() {
        if (this.spotifyConnectSheet != null) this.spotifyConnectSheet.dispose();
        this.spotifyConnectSheet = new SpotifyConnectSheet();
        this.spotifyConnectSheet.onInit();
    }

    /** 打开主题调色板；重复打开时先回收上一次的实例，避免两层叠在一起。 */
    public void openThemePalette() {
        if (this.themePaletteOverlay != null) this.themePaletteOverlay.dispose();
        this.themePaletteOverlay = new ThemePaletteOverlay();
        this.themePaletteOverlay.onInit();
    }

    /** 打开界面字体选择；重复打开时先回收上一次的实例，避免两层叠在一起。 */
    public void openFontPicker() {
        if (this.fontPickerOverlay != null) this.fontPickerOverlay.dispose();
        this.fontPickerOverlay = new FontPickerOverlay();
        this.fontPickerOverlay.onInit();
    }

    /** 打开 SPlayer 全局设置；它盖在主界面上，不是独立 Screen。重复打开先回收旧实例。 */
    public void openSettings() {
        if (this.settingsSheet != null) this.settingsSheet.dispose();
        this.settingsSheet = new SPlayerSettingsSheet();
        this.settingsSheet.onInit();
    }

    /** 打开全渠道歌单导入面板（自动识别平台）；同样先回收旧实例，避免两层叠在一起。 */
    public void openPlaylistImport() {
        if (this.playlistCreateSheet != null) this.playlistCreateSheet.dispose();
        this.playlistCreateSheet = null;
        if (this.qishuiCloudPlaylistSheet != null) this.qishuiCloudPlaylistSheet.dispose();
        this.qishuiCloudPlaylistSheet = null;
        if (this.playlistImportOverlay != null) this.playlistImportOverlay.dispose();
        this.playlistImportOverlay = new PlaylistImportOverlay();
        this.playlistImportOverlay.onInit();
    }

    /** 打开建单页。它和导入面板回答的是同一个问题（「我要一张单子」），所以互斥打开。 */
    public void openPlaylistCreate() {
        openPlaylistSheet(new PlaylistCreateSheet());
    }

    /** 把建单页换成「重命名这一张」：同一份表单，落盘的动作不同（见 {@link PlaylistCreateSheet}）。 */
    public void openPlaylistRename(PlayList playlist) {
        if (playlist == null) return;
        openPlaylistSheet(new PlaylistCreateSheet(playlist));
    }

    private void openPlaylistSheet(PlaylistCreateSheet sheet) {
        if (this.playlistImportOverlay != null) this.playlistImportOverlay.dispose();
        this.playlistImportOverlay = null;
        if (this.qishuiCloudPlaylistSheet != null) this.qishuiCloudPlaylistSheet.dispose();
        this.qishuiCloudPlaylistSheet = null;
        if (this.playlistCreateSheet != null) this.playlistCreateSheet.dispose();
        this.playlistCreateSheet = sheet;
        this.playlistCreateSheet.onInit();
    }

    /** 打开网易云歌单的「编辑简介」：同一张建单表单，只是这次提交的是简介。 */
    public void openPlaylistDescription(PlayList playlist) {
        if (playlist == null) return;
        openPlaylistSheet(PlaylistCreateSheet.describing(playlist));
    }

    /** 打开汽水云歌单建单页：写操作经本机签名后端落在汽水账号里（汽水源侧栏「＋」入口）。 */
    public void openQishuiCloudPlaylistCreate() {
        openQishuiCloudPlaylistSheet(new QishuiCloudPlaylistSheet());
    }

    /** 打开汽水云歌单改名页：同一份表单，提交走 /luna/pc/me/playlist/update。 */
    public void openQishuiCloudPlaylistRename(PlayList playlist) {
        if (playlist == null) return;
        openQishuiCloudPlaylistSheet(new QishuiCloudPlaylistSheet(playlist));
    }

    private void openQishuiCloudPlaylistSheet(QishuiCloudPlaylistSheet sheet) {
        if (this.playlistImportOverlay != null) this.playlistImportOverlay.dispose();
        this.playlistImportOverlay = null;
        if (this.playlistCreateSheet != null) this.playlistCreateSheet.dispose();
        this.playlistCreateSheet = null;
        if (this.qishuiCloudPlaylistSheet != null) this.qishuiCloudPlaylistSheet.dispose();
        this.qishuiCloudPlaylistSheet = sheet;
        this.qishuiCloudPlaylistSheet.onInit();
    }

    /** Open the header search modal, replacing any previous search session. */
    public void openMusicSearch() {
        if (this.musicSearchOverlay != null) this.musicSearchOverlay.requestClose();
        this.musicSearchOverlay = new MusicSearchOverlay();
        this.musicSearchOverlay.onInit();
    }

    /**
     * 打开歌词搜索弹窗（二级界面），目标默认就是正在播的这一首。
     *
     * <p>它一次只服务一首歌：弹窗在构造时就把目标记死了，中途切歌不会让它变成另一首
     * 的搜索，所以重复打开一律换成新实例，而不是复用旧的。</p>
     */
    public void openLyricSearch() {
        openLyricSearch(CloudMusic.currentlyPlaying);
    }

    /**
     * 给指定的一首歌开手动选词弹窗（歌单行上的入口）。
     *
     * <p>目标不一定是正在播的那首，所以弹窗里的预览时钟会停住，钉词也只写这一首的配置。</p>
     */
    public void openLyricSearch(Music target) {
        if (target == null) return;
        if (this.lyricSearchOverlay != null) this.lyricSearchOverlay.dispose();
        this.lyricSearchOverlay = new LyricSearchOverlay(target);
        this.lyricSearchOverlay.onInit();
    }

    /**
     * 「同名搜索」：把一首歌的歌名填进导航栏搜索框并发起一次歌曲搜索（歌曲右键菜单用）。
     * 没有可用导航栏时不做事，返回 {@code false}。
     */
    public boolean searchSameName(Music music) {
        if (music == null || this.playlistsPanel == null) return false;
        return this.playlistsPanel.searchFor(music.getName());
    }

    /** 打开音乐来源面板；重复打开时先回收上一次的实例，避免两层叠在一起。 */
    public void openMusicSourceManager() {
        openMusicSourceManager(null);
    }

    /** @param heroFrom 见 {@link #openAccountManager(SheetHeroRelay.Origin)}：侧栏那枚来源按钮的矩形。 */
    public void openMusicSourceManager(SheetHeroRelay.Origin heroFrom) {
        if (this.musicSourceOverlay != null) this.musicSourceOverlay.dispose();
        this.musicSourceOverlay = new MusicSourceOverlay();
        this.musicSourceOverlay.claimHero(heroFrom);
        this.musicSourceOverlay.onInit();
    }

    /** 音效工作台只在没有其他模态时拥有交互，画面遮挡和原始鼠标轮询使用同一个判断。 */
    private boolean effectsWorkbenchOwnsInput() {
        return this.sponsorNoticeOverlay == null
                && this.downloadManagerOverlay == null
                && this.modelInstallNoticeOverlay == null
                && this.confirmationOverlay == null
                && this.playbackSpeedOverlay == null
                && this.outputInfoOverlay == null
                && this.themePaletteOverlay == null
                && this.fontPickerOverlay == null
                && this.settingsSheet == null
                && this.playlistImportOverlay == null
                && this.playlistCreateSheet == null
                && this.qishuiCloudPlaylistSheet == null
                && this.lyricSearchOverlay == null
                && this.musicSearchOverlay == null
                && this.musicSourceOverlay == null
                && this.spotifyConnectSheet == null
                && this.listenTogetherOverlay == null
                && this.mpPartyOverlay == null
                && this.accountManagerOverlay == null
                && this.addToPlaylistOverlay == null;
    }

    /** 打开独立音效工作台；不允许叠在其他模态上，重复打开先结束旧编辑会话。 */
    public void openViperEffects() {
        if (!effectsWorkbenchOwnsInput()) return;
        if (this.viperOverlay != null) this.viperOverlay.onHostClosed();
        this.viperOverlay = new ViperOverlay();
        this.viperOverlay.onInit();
    }

    /**
     * 打开一起听面板；重复打开时先回收上一次的实例，避免两层叠在一起。
     *
     * <p>dispose 是延迟生效的标志位（旧实例要等下一帧 shouldClose 才真正摘除），
     * 而输入链按固定优先级查各浮层——不把旧字段立即置 null，dispose→open 的
     * 单帧窗口里按键与点击会落到已废弃的实例上（一次「点了没反应/关错层」）。
     * 三个 open 之间互跳的路径都走同一约定：开对方前先把自己置 null。</p>
     */
    public void openListenTogether() {
        this.mpPartyOverlay = null;
        if (this.listenTogetherOverlay != null) this.listenTogetherOverlay.dispose();
        this.listenTogetherOverlay = new ListenTogetherOverlay();
        this.listenTogetherOverlay.onInit();
    }

    /** 打开服务器一起听（房间）面板；同样先回收上一次的实例。 */
    public void openMpParty() {
        this.listenTogetherOverlay = null;
        if (this.mpPartyOverlay != null) this.mpPartyOverlay.dispose();
        this.mpPartyOverlay = new MpPartyOverlay();
        this.mpPartyOverlay.onInit();
    }

    /** 打开服务器一起听面板并直接落到「直连房间」页（二级菜单的直连卡片跳进来）。 */
    public void openMpDirect() {
        this.listenTogetherOverlay = null;
        if (this.mpPartyOverlay != null) this.mpPartyOverlay.dispose();
        this.mpPartyOverlay = new MpPartyOverlay();
        this.mpPartyOverlay.onInit();
        this.mpPartyOverlay.openDirect();
    }

    /** 打开服务器一起听面板并直接落到「中继房间」页（二级菜单的中继卡片跳进来）。 */
    public void openMpRelay() {
        this.listenTogetherOverlay = null;
        if (this.mpPartyOverlay != null) this.mpPartyOverlay.dispose();
        this.mpPartyOverlay = new MpPartyOverlay();
        this.mpPartyOverlay.onInit();
        this.mpPartyOverlay.openRelay();
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        if (this.initialLayoutStage != 0) {
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.closing = true;
                this.transitionMetrics.begin(false);
                PlayerIslandTransition.close();
            } else if (keyCode == Keyboard.KEY_SPACE) {
                CloudMusic.togglePlayPause();
            }
            return;
        }
        if (keyCode != Keyboard.KEY_ESCAPE) this.transitionContent.clear();

        if (this.downloadManagerOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) this.downloadManagerOverlay.handleEscape();
            return;
        }
        if (this.sponsorNoticeOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) this.sponsorNoticeOverlay.handleEscape();
            return;
        }

        if (this.modelInstallNoticeOverlay != null) {
            // ESC 等价于「稍后再说」，不会顺手把播放器一起关掉。
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.modelInstallNoticeOverlay.handleEscape();
            }
            return;
        }

        if (this.confirmationOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.confirmationOverlay.cancel();
            }
            return;
        }

        if (this.playbackSpeedOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) this.playbackSpeedOverlay.requestClose();
            return;
        }

        if (this.outputInfoOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) this.outputInfoOverlay.requestClose();
            return;
        }

        if (this.themePaletteOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.themePaletteOverlay.handleEscape();
            }
            return;
        }

        if (this.fontPickerOverlay != null) {
            // ESC 抢在控件树之前：搜索框一旦聚焦，TextFieldWidget 会把每一个按键都当成
            // 自己处理掉（包括 ESC），那样这一层就再也关不掉了。其余按键照常下发，
            // 否则搜索框的输入和粘贴都像没反应。
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.fontPickerOverlay.handleEscape();
                return;
            }
            this.fontPickerOverlay.onKeyTypedReceived(typedChar, keyCode);
            return;
        }

        if (this.settingsSheet != null) {
            // 与字体选择同理：搜索框聚焦时会吞按键，ESC 必须抢在控件树之前。
            // 设置层自己先收一道：下拉/取色器打开时，ESC 只关浮层，不关整个面板。
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.settingsSheet.handleEscape();
                return;
            }
            this.settingsSheet.onKeyTypedReceived(typedChar, keyCode);
            return;
        }

        if (this.playlistImportOverlay != null) {
            // 与字体选择同理：输入框聚焦时会吞掉所有按键，ESC 必须抢在控件树之前处理，
            // 其余按键下发给输入框，否则打字与 Ctrl+V 粘贴都没有反应。
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.playlistImportOverlay.handleEscape();
                return;
            }
            this.playlistImportOverlay.onKeyTypedReceived(typedChar, keyCode);
            return;
        }

        if (this.playlistCreateSheet != null) {
            // 建单页的输入框同样会吞掉所有按键，ESC 要抢在控件树之前。
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.playlistCreateSheet.handleEscape();
                return;
            }
            this.playlistCreateSheet.onKeyTypedReceived(typedChar, keyCode);
            return;
        }

        if (this.qishuiCloudPlaylistSheet != null) {
            // 汽水云歌单表单同款：ESC 抢在控件树之前（busy 时表单自己会忽略 ESC）。
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.qishuiCloudPlaylistSheet.handleEscape();
                return;
            }
            this.qishuiCloudPlaylistSheet.onKeyTypedReceived(typedChar, keyCode);
            return;
        }

        if (this.musicSearchOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.musicSearchOverlay.requestClose();
                return;
            }
            this.musicSearchOverlay.onKeyTypedReceived(typedChar, keyCode);
            return;
        }

        if (this.lyricSearchOverlay != null) {
            // 同导入面板：ESC 必须抢在控件树之前，否则焦点在搜索框里时按 ESC 会先吃掉一层。
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.lyricSearchOverlay.handleEscape();
                return;
            }
            this.lyricSearchOverlay.onKeyTypedReceived(typedChar, keyCode);
            return;
        }

        if (this.musicSourceOverlay != null) {
            if (this.musicSourceOverlay.onKeyTypedReceived(typedChar, keyCode)) {
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.musicSourceOverlay.handleEscape();
            }
            return;
        }

        if (this.spotifyConnectSheet != null) {
            if (this.spotifyConnectSheet.onKeyTypedReceived(typedChar, keyCode)) {
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.spotifyConnectSheet.handleEscape();
            }
            return;
        }

        if (this.viperOverlay != null && effectsWorkbenchOwnsInput()) {
            if (this.viperOverlay.onKeyTypedReceived(typedChar, keyCode)) {
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.viperOverlay.handleEscape();
            }
            return;
        }
        // 一起听的「加入房间」页有可编辑的邀请码输入框，必须先让控件树看到按键，
        // 否则粘贴和输入都会像没反应。
        if (this.listenTogetherOverlay != null) {
            if (this.listenTogetherOverlay.onKeyTypedReceived(typedChar, keyCode)) {
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.listenTogetherOverlay.handleEscape();
            }
            return;
        }
        // 服务器一起听的子页有可编辑的邀请码 / 玩家名 / 链接输入框，同样要先让控件树看到按键。
        if (this.mpPartyOverlay != null) {
            if (this.mpPartyOverlay.onKeyTypedReceived(typedChar, keyCode)) {
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.mpPartyOverlay.handleEscape();
            }
            return;
        }
        if (this.accountManagerOverlay != null) {
            // 账号覆盖层包含可编辑的 Cookie 字段。此前这个模态
            //在其组件树看到按键前就消费了每个键，因此
            //正常输入和 Ctrl+V 粘贴都看似无效。
            if (this.accountManagerOverlay.onKeyTypedReceived(typedChar, keyCode)) {
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.accountManagerOverlay.handleEscape();
            }
            return;
        }

        // 加入歌单弹窗为模态：仅处理 ESC，其余按键不穿透到下层面板。
        // ESC 走 overlay 自己的收尾（SheetClock 退场 + closing 置位），而不是直接置 null——
        // 硬置 null 会跳过退场动画，还会让在途的提交请求失去作废闸门。
        if (this.addToPlaylistOverlay != null) {
            if (keyCode == Keyboard.KEY_ESCAPE)
                this.addToPlaylistOverlay.requestClose();
            return;
        }

        if (this.isSPlayerLayout() && this.musicLyricsPanel == null
                && com.muoniumplayer.core.utils.KeyboardUtils.isKeyComboCtrl(keyCode, Keyboard.KEY_F)) {
            this.openMusicSearch();
            return;
        }

        if (this.isSPlayerLayout() && this.playlistsPanel != null
                && this.playlistsPanel.getHeaderLayer().onKeyTypedReceived(typedChar, keyCode)) {
            return;
        }

        if (this.basePanel.onKeyTypedReceived(typedChar, keyCode)) {
            return;
        }

        if (this.currentPanel != null && this.currentPanel.onKeyTypedReceived(typedChar, keyCode)) {
            return;
        }

        if (keyCode == Keyboard.KEY_ESCAPE) {

            // 先收起最上层的临时界面，和其它覆盖层的 ESC 行为保持一致。
            if (this.playQueuePanel != null && this.playQueuePanel.isOpen()) {
                this.playQueuePanel.setOpen(false);
                return;
            }

            if (this.musicLyricsPanel != null)
                this.musicLyricsPanel.close();
            else {
                closing = true;
                this.transitionMetrics.begin(false);
                this.transitionContent.arm(this.currentPanel, this.transitionContentGeneration);
                this.transitionWasRunning = true;
                this.cachedMotionFrames = 0;
                PlayerIslandTransition.close();
            }

        }

        // 与全局快捷键共用 CloudMusic.togglePlayPause()，两处的判空与暂停语义始终一致。
        if (keyCode == Keyboard.KEY_SPACE) {
            CloudMusic.togglePlayPause();
        }

    }

    /**
     * 模态浮层是否压在界面上。点击链路（{@link #mouseClicked}）本来就是逐层 return 的模态处理，
     * 滚轮必须用同一套判断，否则弹窗里滚动会连带下层一起滚。
     *
     * <p>渲染循环里那些<b>不走</b> {@link #mouseClicked} 分发的原始鼠标轮询（底栏进度条 seek、
     * 音量条拖动、全屏页歌词行 seek 与进度条拖拽）也必须问这一句：浮层打开时它们照常读
     * {@code Mouse.isButtonDown(0)} 的话，点一下遮罩就会同时拖动下面的进度条 / 音量——
     * 「打开歌词选择页会穿透控制」正是这个缝。</p>
     */
    public boolean isModalOverlayActive() {
        return this.sponsorNoticeOverlay != null
                || this.downloadManagerOverlay != null
                || this.modelInstallNoticeOverlay != null
                || this.confirmationOverlay != null
                || this.playbackSpeedOverlay != null
                || this.outputInfoOverlay != null
                || this.themePaletteOverlay != null
                || this.fontPickerOverlay != null
                || this.settingsSheet != null
                || this.playlistImportOverlay != null
                || this.playlistCreateSheet != null
                || this.qishuiCloudPlaylistSheet != null
                || this.lyricSearchOverlay != null
                || this.musicSearchOverlay != null
                || this.musicSourceOverlay != null
                || this.spotifyConnectSheet != null
                || this.viperOverlay != null
                || this.listenTogetherOverlay != null
                || this.mpPartyOverlay != null
                || this.accountManagerOverlay != null
                || this.addToPlaylistOverlay != null;
    }

    /**
     * 被延迟分发的按压：按下时记下坐标与按钮，松手时（若不是拖动）由
     * {@link #mouseReleased} 补发。见 {@link #mouseClicked} 的类注释级说明。
     */
    private boolean pendingClickActive;
    private double pendingClickX;
    private double pendingClickY;
    private int pendingClickButton;
    private SponsorNoticeOverlay pendingClickSponsorOwner;
    /**
     * 按下瞬间「搜索联想遮挡层是否可见」的快照（{@link NavigateBar#suggestionLayerVisibleNow()}）。
     *
     * <p>联想面板的状态是每帧变的：异步结果到达、入场动画、提交搜索都会让它消失/变形，
     * 而触屏时代的分发隔着按下→松手一整段时间。可见性若在松手时现查，「按下面板在、
     * 松手面板没了」的那一下点击就会从联想层漏过去，穿透到底下的歌单条目/音乐来源卡片。
     * 几何照旧用松手时刻的（行还点得中），唯独可见性裁决用按下时的快照。</p>
     */
    private boolean pendingClickSuggestionVisible;
    /**
     * 按下瞬间悬停的联想行下标（{@link NavigateBar#suggestionHoveredRowNow()}）。
     *
     * <p>面板内容在按下→松手之间被异步新结果换过一茬时，松手时刻的几何命中会落空
     * （{@code suggestionRowAt} 返回 -1），表现就是「点了联想词没反应」。用户瞄准的是
     * 按下时看到的那一行，用它兜底。</p>
     */
    private int pendingClickSuggestionRow = -1;

    /**
     * 触屏时代的点击时机：按下只记账，松手才分发。
     *
     * <h2>为什么必须延迟</h2>
     * FCL 系启动器把触屏映射成左键。手指想滚动列表时必然先「按下在某一行上」——如果按下
     * 即分发（旧行为），歌单行立刻误触播放，拖动滚动根本无从谈起。改为松手分发后，
     * {@code TouchGestures} 在松手沿上给出「这次按压从未超过拖动阈值」的结论
     * （{@link TouchGestures#consumeTap()}），是点按才补发，是拖动就整体吞掉。
     *
     * <h2>哪些交互不受影响</h2>
     * 滑条/进度条/文本选择这一类不依赖 click 事件的交互（它们每帧轮询
     * {@code Mouse.isButtonDown(0)}，按下即开始拖动）语义不变——它们与滚动的冲突由
     * 手势层的<b>主轴锁定</b>仲裁（纵向手势滑过进度条不触发 seek，见各站点加的门）。
     * 右键不参与拖动仲裁，但也延迟到松手分发，行为统一。
     *
     * <h2>回滚</h2>
     * {@code TouchSettings.ENABLED=false} 时 {@link #mouseClicked} 立即走
     * {@link #dispatchClick}（与旧版逐字节同一条路径），松手什么都不做。
     */
    @Override
    public void mouseClicked(int mX, int mY, int mouseButton) {
        this.transitionContent.clear();
        if (this.initialLayoutStage != 0) return;

        RenderSystem.refreshResolution();
        WindowAdaptiveScale.begin();
        double xScale = WindowAdaptiveScale.inputScaleX();
        double yScale = WindowAdaptiveScale.inputScaleY();
        double mouseX = mX / xScale;
        double mouseY = mY / yScale;
        WindowAdaptiveScale.end();

        if (mouseButton == 0 && this.musicLyricsPanel != null) {
            this.musicLyricsPanel.cancelLyricPointerPress();
            if (this.musicLyricsPanel.pressLyricPointer(mouseX, mouseY)) {
                this.pendingClickActive = false;
                this.pendingClickSponsorOwner = null;
                return;
            }
        }

        if (TouchSettings.ENABLED) {
            // 按下只记账（坐标已换算到布局空间，与 dispatchClick 内部口径一致）；
            // 松手沿上由 TouchGestures 判定这是点按还是拖动滚动。联想可见性与悬停行
            // 在此拍快照：它是每帧都可能消失/换内容的层，松手时现查会把「按下面板在、
            // 松手面板没了/换了」的点击漏给下层（穿透误点）或落空（点了没反应）。
            // 悬停行用的是本方法刚换算好的布局坐标——绝不让联想层自己从裸 Mouse 重推
            // （compat Mouse.getY() 是底原点 framebuffer 轴，自己换算必翻错方向）。
            this.pendingClickActive = true;
            this.pendingClickX = mouseX;
            this.pendingClickY = mouseY;
            this.pendingClickButton = mouseButton;
            this.pendingClickSponsorOwner = this.sponsorNoticeOverlay;
            this.pendingClickSuggestionVisible = this.playlistsPanel != null
                    && this.playlistsPanel.suggestionLayerVisibleNow();
            this.pendingClickSuggestionRow = this.pendingClickSuggestionVisible
                    ? this.playlistsPanel.suggestionHoveredRowAt(mouseX, mouseY) : -1;
            return;
        }
        if (mouseButton == 0) {
            scrollCapture.release();
            captureLayer = topInputLayer();
        }
        scrollCapture.dispatch(() -> dispatchClick(mouseX, mouseY, mouseButton,
                this.playlistsPanel != null && this.playlistsPanel.suggestionLayerVisibleNow(),
                this.playlistsPanel == null ? -1
                        : this.playlistsPanel.suggestionHoveredRowAt(mouseX, mouseY)));
    }

    /**
     * 真正的点击分发：原 {@code mouseClicked} 的完整主体（模态浮层优先级、队列/联想前置
     * 消费、侧键导航、歌词搜索页的换轴换算）原样保留。「按下即分发」（功能关闭时的回滚
     * 路径）与「松手补发」共用这一段，保证两条路径的行为永远一致。
     *
     * @param suggestionVisible 联想遮挡层的可见性裁决：延迟分发路径传按下时拍的快照，
     *                          即时路径传现查值（按下即松手，两者等价）
     * @param suggestionRow     按下时悬停的联想行下标：面板内容在按压期间被异步结果
     *                          换茬时，松手的几何命中会落空，用它兜底选中
     */
    private void dispatchClick(double mouseX, double mouseY, int mouseButton,
                               boolean suggestionVisible, int suggestionRow) {
        if (this.downloadManagerOverlay != null) {
            this.downloadManagerOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }
        if (this.sponsorNoticeOverlay != null) {
            this.sponsorNoticeOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.modelInstallNoticeOverlay != null) {
            this.modelInstallNoticeOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.confirmationOverlay != null) {
            this.confirmationOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.playbackSpeedOverlay != null) {
            this.playbackSpeedOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.outputInfoOverlay != null) {
            this.outputInfoOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.themePaletteOverlay != null) {
            this.themePaletteOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.fontPickerOverlay != null) {
            this.fontPickerOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.settingsSheet != null) {
            this.settingsSheet.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.playlistImportOverlay != null) {
            this.playlistImportOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.playlistCreateSheet != null) {
            this.playlistCreateSheet.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        // 汽水云歌单建单页与本地建单页同层同形状。e90e748 把渲染与键盘都接上了，
        // 却漏了这条点击分支——点击全部落到下方主界面树（穿透、误播歌曲），而表单
        // 自己的按钮一颗都收不到。
        if (this.qishuiCloudPlaylistSheet != null) {
            this.qishuiCloudPlaylistSheet.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.musicSearchOverlay != null) {
            this.musicSearchOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.lyricSearchOverlay != null) {
            // 这一层画在弹窗自己那条轴上（见 {@link #drawScreen} 里那次换轴），命中坐标必须
            // 一起乘上去，否则点的是卡片、命中的是卡片左上角那一小块。
            final double unit = WindowAdaptiveScale.lyricSearchUnitsPerLayout();
            this.lyricSearchOverlay.onMouseClickReceived(mouseX * unit, mouseY * unit, mouseButton);
            return;
        }

        if (this.musicSourceOverlay != null) {
            this.musicSourceOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }
        if (this.spotifyConnectSheet != null) {
            this.spotifyConnectSheet.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }
        if (this.viperOverlay != null) {
            this.viperOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }
        if (this.listenTogetherOverlay != null) {
            this.listenTogetherOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }
        if (this.mpPartyOverlay != null) {
            this.mpPartyOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }
        if (this.accountManagerOverlay != null) {
            this.accountManagerOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        // 加入歌单弹窗优先捕获鼠标，阻止点击穿透到下层歌单/歌曲列表。
        if (this.addToPlaylistOverlay != null) {
            this.addToPlaylistOverlay.onMouseClickReceived(mouseX, mouseY, mouseButton);
            return;
        }

        if (musicLyricsPanel == null) {
            // 顶栏设置菜单开着的这一下先归它：header 在渲染顺序里画在联想面板与队列弹层之上
            // （drawPlayerContents 里 basePanel/内容页/队列 → header → 播放栏），而联想收起层
            // 铺满顶栏以下的整个面板，菜单条目几乎整块落在它里面。若让 consumeSuggestionClick
            // 先跑，菜单条目的每一次点击都会被吃成「关掉联想」：菜单画着不动、条目全无反应。
            // 只前置 consumeOpenMenuClick；header.onMouseClickReceived 留在原位 —— 联想行是
            // header 的子控件，提前派发会把「选中联想词」变成「收起联想」。
            if (this.isSPlayerLayout() && this.playlistsPanel != null
                    && this.playlistsPanel.getHeaderLayer().consumeOpenMenuClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            // 质量弹出窗在视觉上与歌曲列表重叠。在分发给列表之前
            //消费其完整边界，防止点击穿透。
            if (this.controlsBar.consumeQualityMenuClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            // 队列抽屉同样遮住了歌曲列表：它范围内的点击必须由它吃掉，否则会穿透触发播放。
            if (this.playQueuePanel != null && this.playQueuePanel.consumeClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            // 搜索联想下拉遮住了侧栏的歌单条目与音乐来源卡片，同样必须前置消费。
            // 光靠组件树内部「命中即 return」管不住：下面这三行是连续调用、没有早退，
            // 而 onMouseClickReceived 返回的是 void，谁也拿不到「已经被吃掉」这个信息。
            // 可见性用按下时拍的快照（dispatchClick 的入参），防「按下面板在、松手面板
            // 没了」的时间窗里点击从联想层漏下去。
            if (this.playlistsPanel != null
                    && this.playlistsPanel.consumeSuggestionClick(mouseX, mouseY, mouseButton,
                    suggestionVisible, suggestionRow)) {
                return;
            }
            // 顶栏与内容区、侧栏互不重叠，先交给它。菜单的模态消费已在上面先跑过，
            // 这里只负责按钮、搜索框与音源胶囊的组件树命中。
            if (this.isSPlayerLayout() && this.playlistsPanel != null) {
                this.playlistsPanel.getHeaderLayer().onMouseClickReceived(mouseX, mouseY, mouseButton);
            }
            // 播放栏的下拉菜单浮在内容区上方：开着时整颗先消费——点条目是动作、点外面只关闭。
            // 不前置这一刀的话，同一次点击会先落到菜单下面的歌曲行（currentPanel 段）、再落到
            // 菜单条目（controlsBar 段）上：三段派发没有消费跟踪，菜单下面的控件会被打穿。
            if (this.controlsBar != null
                    && this.controlsBar.consumeOpenMenuClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            this.basePanel.onMouseClickReceived(mouseX, mouseY, mouseButton);

            if (this.currentPanel != null && !this.contentHitStateStale)
                this.currentPanel.onMouseClickReceived(mouseX, mouseY, mouseButton);

            this.controlsBar.onMouseClickReceived(mouseX, mouseY, mouseButton);

            // 前进
            if (mouseButton == 4) {
                this.navigateForward();
            }
            /** 播放器主题的颜色语义；具体颜色由 {@link NCMTheme} 提供。 */
            else if (mouseButton == 3) {
                this.navigateBack();
            }

        } else {
            this.musicLyricsPanel.mouseClicked(mouseX, mouseY, mouseButton);
        }

    }

    /**
     * 松手沿：补发被扣住的点击，或把拖动整体吞掉。
     *
     * <p>左键问 {@link TouchGestures#consumeTap()} 结算——本轮按压从未超过拖动阈值才算
     * 点按；右键不参与拖动仲裁，一律补发。分发坐标用<b>按下时</b>记账的坐标：悬停命中
     * 本来就是按那一刻的布局算的，松手坐标在阈值（8 GUI 像素）内几乎同点。</p>
     *
     * <p>事件丢失的兜底：release 事件没到的话，下一帧 {@code TouchGestures.advance} 会
     * 自行结算按压，被扣的点击就此丢弃（拖动的收尾不依赖它，见各滚动容器的实现）。</p>
     */
    @Override
    public void mouseReleased(int mX, int mY, int state) {
        if (state == 0) {
            scrollCapture.release();
            captureLayer = null;
        }
        super.mouseReleased(mX, mY, state);
        if (state == 0 && this.musicLyricsPanel != null && this.musicLyricsPanel.hasLyricPointerPress()) {
            if (TouchSettings.ENABLED && !TouchGestures.get().consumeTap()) {
                this.musicLyricsPanel.cancelLyricPointerPress();
                return;
            }
            RenderSystem.refreshResolution();
            WindowAdaptiveScale.begin();
            double mouseX = mX / WindowAdaptiveScale.inputScaleX();
            double mouseY = mY / WindowAdaptiveScale.inputScaleY();
            WindowAdaptiveScale.end();
            this.musicLyricsPanel.releaseLyricPointer(mouseX, mouseY);
            return;
        }
        if (!TouchSettings.ENABLED || !this.pendingClickActive || state != this.pendingClickButton) {
            return;
        }
        this.pendingClickActive = false;
        SponsorNoticeOverlay clickOwner = this.pendingClickSponsorOwner;
        this.pendingClickSponsorOwner = null;
        if (state == 0 && !TouchGestures.get().consumeTap()) {
            return;
        }
        if (clickOwner != this.sponsorNoticeOverlay) return;
        // 可见性用按下时的快照，不是松手时的现值——那正是穿透的时间窗。
        dispatchClick(this.pendingClickX, this.pendingClickY, state,
                this.pendingClickSuggestionVisible, this.pendingClickSuggestionRow);
    }

    /** 播放器主题的颜色语义；具体颜色由 {@link NCMTheme} 提供。 */
    public enum ColorType {

        GENERIC_BACKGROUND("页面底色"),
        ELEMENT_BACKGROUND("控件底色"),
        ELEMENT_HOVER("控件悬停"),
        PRIMARY_TEXT("主要文字"),
        SECONDARY_TEXT("次要文字"),
        ACCENT("强调色"),
        ACCENT_HOVER("强调悬停"),
        INPUT_BACKGROUND("输入框底色"),
        NAVIGATION_BACKGROUND("导航底色"),
        BORDER("描边");

        private final String displayName;

        ColorType(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return this.displayName;
        }

    }

    public static int getColor(ColorType type) {
        return NCMTheme.getColor(type);
    }
}

package com.muoniumplayer.core.screens.ncm;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.screens.ncm.together.ListenTogetherOverlay;

import lombok.Getter;
import com.muoniumplayer.host.PlayerControls;
import com.muoniumplayer.host.PlayerWindow;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.core.settings.TouchSettings;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.automix.model.FoliaModelNotice;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.MusicServices;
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
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.rendering.ui.ScrollInput;
import com.muoniumplayer.core.rendering.ui.widgets.RectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.update.SponsorNotice;
import com.muoniumplayer.core.screens.ScreenInput;
import com.muoniumplayer.core.screens.ncm.PlayerPointer.Target;
import com.muoniumplayer.core.screens.ncm.panels.ControlsBar;
import com.muoniumplayer.core.screens.ncm.panels.DeferredPanel;
import com.muoniumplayer.core.screens.ncm.panels.FavoritePages;
import com.muoniumplayer.core.screens.ncm.panels.FavoritesPanel;
import com.muoniumplayer.core.screens.ncm.panels.HomePanel;
import com.muoniumplayer.core.screens.ncm.panels.NavigateBar;
import com.muoniumplayer.core.screens.ncm.panels.PlaylistPanel;
import com.muoniumplayer.core.screens.ncm.panels.PersonalFmPanel;
import com.muoniumplayer.core.screens.ncm.panels.QueuePopover;
import com.muoniumplayer.core.screens.ncm.panels.QueueSurface;
import com.muoniumplayer.core.screens.ncm.panels.StatisticsPanel;
import com.muoniumplayer.core.utils.IMBlockerCompat;
import com.muoniumplayer.core.utils.cursor.CursorUtils;

import com.muoniumplayer.party.ui.MpPartyOverlay;

import java.awt.Color;
import java.util.List;
import java.util.function.Supplier;
import com.muoniumplayer.core.ncm.music.StartupPerformance;
import com.muoniumplayer.render.skija.SkijaGfx;

/**
 */
public class NCMScreen extends ExtensionScreen implements SharedConstants, SharedRenderingConstants {

    /** 统一的播放器外框线宽；内容裁剪使用同一尺寸，避免模糊污染外框。 */
    public static final double PLAYER_BORDER_THICKNESS = .8;

    /** 空闲预热与真实打开使用同一进度。前四段依次为底板、侧栏、控制栏、队列。 */
    private static boolean layoutPrewarmed;

    private AbstractWidget<?> captureLayer;
    private final ScrollInput.Capture scrollCapture = ScreenInput.scrollCapture();
    private final ModalRouter layers = PlayerLayers.create(this);
    private final PlayerPointer pointer = new PlayerPointer();
    private boolean suppressHeldTouch;
    @Getter
    private static NCMScreen instance = new NCMScreen();

    float alpha = 0f;
    boolean closing = false;

    Panel basePanel = new Panel();

    @Getter
    NavigateBar playlistsPanel;

    RectWidget currentPanelBg = new RectWidget();

    /** 旧页透明到这个程度以后不再跑整棵控件树，避免为不可见内容付渲染成本。 */
    private static final double PANEL_OLD_PAGE_RENDER_CUTOFF = .045;

    /** 离场结束时释放上一页，随后接入新页。 */
    NCMPanel prevAnimatingPanel = null;
    NCMPanel currentPanel = null;
    private Runnable chatReturn;
    private NCMPanel chatPending, chatSaved;
    private boolean chatSnapshot, chatAnnouncement;
    public record ShareMenu(java.util.function.Supplier<String> label, Runnable open) {}
    private static volatile ShareMenu shareMenu;
    public static void bindShareMenu(ShareMenu entry) { shareMenu = entry; }
    public static ShareMenu shareMenu() { return shareMenu; }

    /** The embedded chat uses this contract if the player class was loaded after Mixin setup. */
    public void openFromChat(PlayList playlist, Runnable back) {
        chatReturn = java.util.Objects.requireNonNull(back);
        if (playlist == null) {
            openListenTogether();
            return;
        }
        if (playlist.isReadOnlySelection() && !chatSnapshot) {
            chatSaved = currentPanel;
            chatSnapshot = true;
        }
        NCMPanel panel = playlist.isReadOnlySelection()
                ? new PlaylistPanel(playlist, playlist.getName()) : new PlaylistPanel(playlist);
        if (initialLayoutStage == 0) setCurrentPanel(panel);
        else chatPending = panel;
    }

    private void finishChatVisit() {
        if (chatAnnouncement) return;
        chatReturn = null;
        chatPending = null;
        if (!chatSnapshot) return;
        finishDroppedPanel(currentPanel);
        currentPanel = chatSaved;
        chatSaved = null;
        chatSnapshot = false;
        history.reset(currentPanel);
        splayerRouteTransition.reset();
    }
    /** 旧页被换下去那一刻的不透明度。中途再切页时它小于 1，转场就从这里接着往下淡。 */
    float prevAnimatingPanelAlpha = 0f;
    /** 这次换页是「后退」。位移方向要镜像，否则返回键看起来像又前进了一页。 */
    private boolean panelTransitionBackward;
    /**
     * 下一次换页按后退播。
     *
     * <p>前进和后退复用同一个页面对象，方向由调用方先声明、换页时取走并清掉。</p>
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

    /** 仅向当前接力落点提供进度，旧页、普通切换和回退卡片不继承这条时间线。 */
    public static double playlistArrival(NCMPanel panel) {
        NCMScreen screen = instance;
        if (screen == null || screen.currentPanel != panel || !screen.splayerRouteTransition.isCoverHero()
                || !PlaylistCoverHero.coversYield(panel)) return 1.0;
        return screen.splayerRouteTransition.coverEased();
    }

    @Getter
    ControlsBar controlsBar;

    /** 待播弹层由宿主直接布局，播放栏只通过 QueueSurface 操作它。 */
    private QueuePopover playQueuePanel;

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

    /** 账号与音源中心，共用一个模态输入层。 */
    public AccountManagerOverlay accountManagerOverlay = null;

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

    LibraryPickerOverlay libraryPickerOverlay;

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
    private final ModelNoticeCheck modelCheck = new ModelNoticeCheck();

    /**
     * 表示是否需要重新布局, 当用户信息和用户歌单加载完设置为 true,
     * 然后会自动进行重新布局并设为 false
     */
    private boolean dirty = true;
    private boolean libraryDirty;

    public void markLibraryDirty() {
        libraryDirty = true;
        keepAliveFavorites = null;
        invalidateTransitionContent();
    }

    private void refreshNavigation() {
        int index = basePanel.getChildren().indexOf(playlistsPanel);
        if (index < 0) { dirty = true; return; }
        cancelPointer();
        NavigateBar replacement = new NavigateBar(playlistsPanel);
        replacement.setParent(basePanel);
        basePanel.getChildren().set(index, replacement);
        playlistsPanel = replacement;
        if (currentPanel != null) replacement.selectCurrentPanel(currentPanel);
        invalidateTransitionContent();
    }

    private boolean hostOpen;
    private long contentHostGeneration;
    private long transitionContentGeneration;
    /** 外框、侧栏、控制栏和队列分帧装配；主页最后接入，不挡住首个表面帧。 */
    private int initialLayoutStage;
    private int initialSurfaceFrames;
    private long headerOpening;
    private final PlayerOpeningReveal openingReveal = new PlayerOpeningReveal();
    private static int prewarmStage;
    private final PlayerTransitionMetrics transitionMetrics = new PlayerTransitionMetrics();
    private final PlayerTransitionContentCache transitionContent = PlayerTransitionContentCache.get();
    private boolean transitionWasRunning;
    private boolean contentHitStateStale;
    private double lastContentMouseX = Double.NaN, lastContentMouseY = Double.NaN;

    public NCMScreen() {}

    private static PlayerControls<ExtensionScreen> controls() {
        return api.playerControls();
    }

    @Override
    public void initGui() {
        cancelPointer();
        boolean reopening = !this.hostOpen;
        if (reopening) {
            StartupPerformance.player().open(System.nanoTime(), this.currentPanel == null);
            this.sponsorDeferredForHost = false;
            this.initialLayoutStage = PlayerOpeningReveal.nextStage(prewarmStage, this.currentPanel != null);
        }
        // resize 也会再次进入 initGui。收起方向由下一帧按新尺寸重定向，不重启展开。
        if (!reopening && this.closing && PlayerIslandTransition.isClosing()) {
            this.transitionContent.clear();
            PlayerBarCache.clearAll();
            return;
        }
        this.hostOpen = true;
        alpha = 0f;
        closing = false;
        settledAtNanos = 0L;
        if (reopening) this.initialSurfaceFrames = 0;
        if (reopening) {
            this.headerOpening++;
            this.openingReveal.reset(this.initialLayoutStage);
        }
        // 只复用同一次宿主生命周期内的画面；重开和 resize 不允许旧尺寸/旧输入状态穿透。
        this.transitionContent.clear();
        this.transitionMetrics.begin(true);
        PlayerIslandTransition.open(HudConfig.playerFadeSpeed);
        if (reopening && this.currentPanel instanceof HomePanel) {
            ((HomePanel) this.currentPanel).onHostOpened();
        }
        if (reopening && this.currentPanel != null) this.currentPanel.resumeContent();
        if (reopening && this.initialLayoutStage != 0) this.dirty = false;

        if (this.musicLyricsPanel != null)
            this.musicLyricsPanel.onInit();

        controls().repeatEvents(true);
        // IMBlocker 会在 setScreen 开头按「未知屏幕=游戏界面」把窗口 IME 摘掉；
        // 它的任务比这里早入队，主线程队列 FIFO，这里再挂回去即等价于屏幕白名单。
        IMBlockerCompat.keepIMEOn();
        CursorUtils.setCursor(CursorUtils.ARROW);
    }

    private HomePanel keepAliveHome;
    private StatisticsPanel keepAliveStats;
    private FavoritesPanel keepAliveFavorites;
    private long keepAliveHostGeneration = -1L;
    private MusicSourceIdentity keepAliveSourceKey;

    private void syncKeepAliveEpoch() {
        MusicSourceIdentity sourceKey = MusicSourceIdentity.current();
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

    public void markDirty() {
        this.dirty = true;
        if (!this.hostOpen) discardPreparedLayout();
        this.keepAliveFavorites = null;
        invalidateTransitionContent();
    }

    // Modern Screen hook. The legacy HostGuiScreen adapter has no native file-drop event.
    public void onFilesDrop(java.util.List<java.nio.file.Path> files) {
        if (files == null || files.isEmpty()) return;
        var dropped = java.util.List.copyOf(files);
        MultiThreadingUtil.runOnMainThread(() -> {
            if (!(currentPanel instanceof com.muoniumplayer.core.screens.ncm.panels.LibraryPanel library)
                    || !isContentPanelActive(library) || isModalOverlayActive() || musicLyricsPanel != null
                    || playQueuePanel != null && playQueuePanel.isOpen() || !library.acceptsDrop()) return;
            long generation = getContentHostGeneration();
            openConfirmation("添加到资料库？", "已拖入 " + dropped.size()
                    + " 项。文件夹将包含子目录，歌单只读取本地文件引用。", "导入", () -> {
                if (generation == getContentHostGeneration() && isContentPanelActive(library))
                    LibraryPicker.importPaths(dropped);
            });
        });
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

    public boolean isHostOpen() {
        return this.hostOpen;
    }

    public boolean isContentLayoutReady() {
        return this.hostOpen && !this.closing && this.initialLayoutStage == 0
                && this.openingReveal.isComplete()
                && !PlayerIslandTransition.needsFrameBudget() && settleGraceElapsed();
    }

    public void invalidateTransitionContent() {
        ++this.transitionContentGeneration;
        this.transitionContent.invalidateTiles();
    }

    private void discardPreparedLayout() {
        if (this.currentPanel != null) return;
        prewarmStage = 0;
        layoutPrewarmed = false;
    }

    /** 空闲客户端每次只准备一段，不阻挡用户随时打开。 */
    public static boolean isLayoutPrewarmComplete() {
        return layoutPrewarmed;
    }

    public static void prewarmLayout() {
        if (layoutPrewarmed) return;
        NCMScreen screen = getInstance();
        if (screen.hostOpen || screen.currentPanel != null) return;
        switch (prewarmStage) {
            case 0: screen.layoutSurface(); break;
            case 1: screen.layoutNavigation(); break;
            case 2: screen.layoutControls(); break;
            case 3: screen.layoutQueue(); break;
            case 4: HomePanel.prewarm(); break;
            case 5: PlayerIconAssets.prewarm(); break;
            case 6: PlayerMotionPaint.prepare(PlayerMotionPaint::prepareSurface); break;
            case 7: PlayerMotionPaint.prepare(screen.playlistsPanel::prepareArtwork); break;
            case 8: PlayerMotionPaint.prepare(screen.controlsBar::prepareArtwork); break;
            case 9: PlayerMotionPaint.prepare(PlayerMotionPaint::prepareHomeText); break;
            case 10: PlayerMotionPaint.prepare(PlayerMotionPaint::prepareClockText); break;
            default: return;
        }
        ++prewarmStage;
        layoutPrewarmed = prewarmStage >= 11;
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
        if ((this.dirty || libraryDirty) && (PlayerIslandTransition.isRunning() || !settled)) {
            return;
        }
        if (libraryDirty) {
            libraryDirty = false;
            if (!dirty) refreshNavigation();
        }
        if (this.dirty) {
            this.dirty = false;
            /*
             * 刷新帐号/歌单会重建侧栏和控制栏，但内容面板并不属于 basePanel，
             * 因此可以安全保留。此前这里无条件 new HomePanel()，导致用户在
             * 歌单详情、搜索结果等页面点击刷新后被强制送回主页。
             */
            NCMPanel panelBeforeLayout = this.currentPanel;
            this.layout();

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
        cancelPointer();
        this.hostOpen = false;
        if (controlsBar != null) controlsBar.clearQueueFlights();
        if (this.dirty) discardPreparedLayout();
        this.modelCheck.reset();
        PlayerBarCache.clearAll();
        PlayerMotionPaint.park(System.nanoTime());
        this.navigationRequests.invalidate();
        layers.closeHost();
        ++this.contentHostGeneration;
        if (this.currentPanel instanceof HomePanel) {
            ((HomePanel) this.currentPanel).onHostClosed();
        }
        this.transitionMetrics.end();
        StartupPerformance.player().close();
        this.transitionContent.clear();
        this.transitionWasRunning = false;
        this.contentHitStateStale = false;
        if (this.musicLyricsPanel != null) {
            this.musicLyricsPanel.dispose();
            this.musicLyricsPanel = null;
        }
        controls().repeatEvents(false);
        // closing 是「屏幕正在收尾」的标志：displayScreen(null) 之后屏幕生命周期已经结束，
        // 该标志必须随之清零。留着不清的后果是 PlayerIslandTransition.isBusy()（= 动画中
        // 或收尾中）永久为 true —— 灵动岛快捷搜索的 open 闸被整场拒绝、布局预热被永久顺延。
        // 此刻撞击脉冲已由转场 tick 在 t=0 时交给 beginPlayerAbsorbImpact 接管，不依赖本标志。
        this.closing = false;
        PlayerIslandTransition.abort();
        CoverHeroTransition.abort();
        // 切页中收起时，重开直接显示目标页，避免离场旧页和飞行中的卡片再闪一次。
        this.finishDroppedPanel(this.prevAnimatingPanel);
        this.prevAnimatingPanel = null;
        this.prevAnimatingPanelAlpha = 0f;
        this.panelSoloFadeActive = false;
        this.splayerRouteTransition.reset();
        PlaylistCoverHero.end();
        finishChatVisit();
    }

    public void layout() {
        cancelPointer();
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
            double headerHeight = this.getHeaderHeight();
            double controlsHeight = this.getControlsHeight();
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
        this.playQueuePanel = new QueuePopover();
        this.playQueuePanel.onInit();
        if (queueWasOpen) this.playQueuePanel.setOpen(true);
    }

    public void flyToQueue(double x, double y) {
        if (controlsBar != null && hostOpen && !closing) controlsBar.flyToQueue(x, y);
    }

    public QueueSurface queueSurface() {
        return this.playQueuePanel;
    }

    private void advanceInitialLayout() {
        if (this.initialLayoutStage == 0 || this.closing || !this.hostOpen) return;
        // 首个表面帧只画轮廓。装配留到后续帧，且不同时补多个阶段。
        if (++this.initialSurfaceFrames <= 1) {
            if (initialLayoutStage < 5) com.muoniumplayer.core.ncm.music.HomeRecommendations.beginOpening();
            return;
        }
        long started = this.transitionMetrics.start();
        switch (this.initialLayoutStage) {
            case 1: this.layoutSurface(); break;
            case 2: this.layoutNavigation(); break;
            case 3: this.layoutControls(); break;
            case 4: this.layoutQueue(); break;
            case 5:
                NCMPanel requested = chatPending;
                chatPending = null;
                this.setCurrentPanel(requested == null ? new HomePanel() : requested);
                this.initialLayoutStage = 0;
                invalidateTransitionContent();
                this.transitionMetrics.finish(PlayerTransitionMetrics.PREPARE, started);
                return;
            default: return;
        }
        // ESC 可中断装配；再打开从下一段继续，绝不重复追加同一批子控件。
        prewarmStage = Math.max(prewarmStage, this.initialLayoutStage);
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

    private static PlayerWindow.Borderless borderless() {
        return api != null && api.playerWindow() instanceof PlayerWindow.Borderless window ? window : null;
    }

    public double getSpacing() {
        return borderless() == null ? 16.0 : 0.0;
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
        if (borderless() != null) return 0.0;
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
        // A desktop window applies zoom to its content, not to the outer bounds.
        return borderless() == null ? NCMPlayerConfig.getPlayerScale() : 1.0;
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
        try {
            if (!drawScaledFrame(PlayerCoordinates.inLayout(mX, mY))) return;
        } finally {
            WindowAdaptiveScale.end();
        }
        this.advanceInitialLayout();
        if (this.isContentLayoutReady() && this.currentPanel != null && !this.dirty) {
            this.transitionContent.prepareEffect();
        }
        this.transitionMetrics.frameEnd(frameStarted);
    }

    private boolean drawScaledFrame(PlayerCoordinates coordinates) {
        // 手势必须在各列表查询拖动状态之前推进。
        // 手势层喂的是布局坐标，但 TouchSettings.DRAG_THRESHOLD_PX 的契约是 GUI 像素：
        // 先把「1 GUI 像素 = 多少布局单位」告诉它，否则 guiScale 3/4（correctionX<1）时
        // 点按容忍度会被压到 5.33/4.0 GUI 像素，手指的轻微漂移就判成拖动、整次点击被吞。
        TouchGestures.get().setLayoutUnitsPerGuiPixel(WindowAdaptiveScale.layoutUnitsPerGuiPixel());
        boolean held = controls().buttonDown(0);
        if (!held) suppressHeldTouch = false;
        checkPointerOwner();
        TouchGestures.get().advance(System.nanoTime(), coordinates.mouseX(), coordinates.mouseY(),
                held && !suppressHeldTouch);
        this.updatePanelScaleAnimation();
        // 两条时钟互不接管：外层从岛展开/收回，内部主页 -> 全屏歌词页。
        PlayerIslandTransition.tick();

        if (closing && PlayerIslandTransition.isFinished()) {
            Runnable callback = chatReturn;
            chatReturn = null;
            if (callback == null) api.displayScreen(null);
            else callback.run();
            return false;
        }

        if (!PlayerIslandTransition.isClosing()) {
            this.openingReveal.advance(this.initialLayoutStage, PlayerIslandTransition.lastFrameMillis());
        }
        alpha = (float) PlayerIslandTransition.contentAlpha() * this.initialContentReveal();
        float pageReveal = this.initialPageReveal();
        float controlsReveal = this.initialControlsReveal();

        CursorUtils.resetOverride();

        if (!shouldDrawPlayerContent() && this.currentPanel instanceof HomePanel && this.initialLayoutStage == 0) {
            ((HomePanel) this.currentPanel).pumpPendingUi();
        }
        this.checkDirty();
        if (!PlayerIslandTransition.needsFrameBudget()) {
            com.muoniumplayer.core.management.FontAssetDownload.pollFromRenderThread();
        }

        // 「本次启动第一次打开播放器」的模型提示。放在这里而不是 initGui：岛屿展开动画跑完
        // 才算真的「打开了播放器」，在动画中间糊一张卡片会跟展开过程打架。内部自带
        // 「本次启动只弹一次」「确实还缺组件」「没有别的模态占着」三道闸，条件不满足时
        // 只是一次布尔判断。
        if (!closing && musicLyricsPanel == null && !PlayerIslandTransition.isRunning() && settleGraceElapsed()
                && !isModalOverlayActive() && com.muoniumplayer.core.settings.MediaStorage.firstChoice()) {
            openSettings();
            settingsSheet.showStorage();
        }
        if (hasGameUi()) {
            this.maybeShowModelNotice();
            this.maybeShowSponsorNotice();
        }

        AbstractWidget<?> touchInputRoot = layers.beginFrame();
        checkPointerOwner();
        scrollCapture.beginFrame(controls().buttonDown(0) && !closing && (musicLyricsPanel == null || touchInputRoot != null)
                && touchInputRoot == captureLayer);
        try (ScrollPanel.TouchInputScope ignored = ScrollPanel.restrictTouchInputTo(touchInputRoot)) {
            SPlayerStyle.beginFrame(System.nanoTime());
            CoverHeroTransition.tick(this.musicLyricsPanel != null);
            drawPlayerContents(coordinates, pageReveal, controlsReveal, touchInputRoot);
        } finally {
            layers.endFrame();
            SPlayerStyle.endFrame();
            scrollCapture.endFrame();
            if (!scrollCapture.active()) captureLayer = null;
        }
        checkPointerOwner();
        return true;
    }

    private void renderCurrentPanelViewport(double mouseX, double mouseY, int dWheel, int baseDWheel,
                                            boolean motionRunning, boolean cachedViewport,
                                            float alpha, float currentAlpha) {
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

        // 运动期沿用转场采样。静止期仅复用完全不透明、命中状态与像素均稳定的歌单网格。
        boolean cacheFrame = motionRunning && this.transitionContent.isArmed();
        long contentStarted = this.transitionMetrics.start();
        boolean cached = cacheFrame && this.transitionContent.draw(this.currentPanel,
                this.transitionContentGeneration, this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), alpha);
        NCMPanel drawnPage = this.currentPanel;
        long drawnGeneration = this.transitionContentGeneration;
        boolean canCapture = !motionRunning && this.isContentLayoutReady() && alpha >= .999f
                && this.currentPanel instanceof HomePanel
                && ((HomePanel) this.currentPanel).isTransitionSnapshotReady()
                && !this.dirty && !isModalOverlayActive() && this.musicLyricsPanel == null
                && this.prevAnimatingPanel == null && !this.panelSoloFadeActive
                && !this.splayerRouteTransition.isRunning()
                && !this.themeTransitionRenderer.isActive()
                && (this.playQueuePanel == null || !this.playQueuePanel.isVisible())
                && !controls().buttonDown(0) && dWheel == 0;
        boolean staticGrid = canCapture && canReuseHome(currentAlpha);
        boolean idle = this.transitionContent.settled(this.transitionContentGeneration, staticGrid);
        boolean reused = idle && this.transitionContent.drawIdle(this.currentPanel,
                this.transitionContentGeneration, this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), nearContent(mouseX, mouseY));
        long animatedBefore = RoundedImageWidget.animatedDraws();
        boolean partial = false;
        if (!cached && !reused) {
            if (cachedViewport) {
                this.basePanel.renderWidget(mouseX, mouseY, 0);
            }
            if (staticGrid && this.currentPanel instanceof HomePanel home
                    && this.transitionContent.canReplayTiles(home, drawnGeneration, idle)) {
                home.renderWithTiles(this.transitionContent, mouseX, mouseY);
                partial = true;
            } else {
                this.currentPanel.renderWidget(mouseX, mouseY, baseDWheel);
            }
            this.contentHitStateStale = false;
        } else if (cached) {
            this.contentHitStateStale = true;
            this.transitionMetrics.cachedFrame();
        }
        this.transitionMetrics.finish(cached || reused ? PlayerTransitionMetrics.COMPOSITE
                : PlayerTransitionMetrics.CONTENT, contentStarted);

        if (canCapture && !reused && !partial && drawnPage == this.currentPanel && drawnGeneration == this.transitionContentGeneration
                && ((HomePanel) this.currentPanel).isTransitionSnapshotReady()) {
            if (animatedBefore != RoundedImageWidget.animatedDraws()) {
                this.transitionContent.settled(this.transitionContentGeneration, false);
                idle = false;
                staticGrid = false;
            }
            long captureStarted = this.transitionMetrics.start();
            this.transitionContent.capture(this.currentPanel, this.transitionContentGeneration,
                    this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                    this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), idle, staticGrid);
            this.transitionMetrics.finish(PlayerTransitionMetrics.CAPTURE, captureStarted);
        }
        StencilClipManager.endClip();
    }

    private boolean canReuseHome(float currentAlpha) {
        return currentAlpha == 1f && this.currentPanelBg.getAlpha() == 1f
                && !this.contentHitStateStale && !this.scrollCapture.active()
                && !controls().buttonDown(1) && !controls().buttonDown(2)
                && !CoverHeroTransition.isRunning() && !PlaylistCoverHero.isActive()
                && this.currentPanel.openContentMenu() == null
                && ((HomePanel) this.currentPanel).isIdleGrid()
                && NCMTheme.hasStableOpaqueBackground() && GlassLook.amount(GlassLook.Surface.PLAYER) == 0f;
    }

    private void drawPlayerContents(PlayerCoordinates coordinates, float pageReveal, float controlsReveal,
                                    AbstractWidget<?> modal) {
        int delta = controls().consumeWheel();
        int wheel = scrollCapture.active() ? 0 : delta;

        // —— GL 状态隔离（关键修复：播放器打开/关闭时半透明元素发白）——
        // 在界面边界压一层绘制状态与变换：内部有 push/pop 不配对的写法，
        // 压一层能把影响限制在这一屏之内。
        SkijaGfx.pushAttrib();
        SkijaGfx.pushMatrix();

        // 复位到已知的 2D 状态，避免继承上一段绘制留下的混合模式与当前颜色。
        SkijaGfx.setBlendMode(io.github.humbleui.skija.BlendMode.SRC_OVER);
        SkijaGfx.setColor(1.0F, 1.0F, 1.0F, 1.0F);

        api.getGLStateManager().pushMatrix();
        try {
            paintPlayer(coordinates, pageReveal, controlsReveal, modal, wheel);
        } finally {
            api.getGLStateManager().popMatrix();
            SkijaGfx.popMatrix();
            SkijaGfx.popAttrib();
        }
        CursorUtils.setOverride();
    }

    private boolean nearContent(double x, double y) {
        return PlayerTransitionCachePolicy.nearViewport(x, y, currentPanelBg.getX(), currentPanelBg.getY(),
                currentPanelBg.getWidth(), currentPanelBg.getHeight());
    }

    private boolean contentHoverChanged(double x, double y) {
        if (x == lastContentMouseX && y == lastContentMouseY) return false;
        if (!(currentPanel instanceof HomePanel home)) return true;
        if (!nearContent(x, y) && !nearContent(lastContentMouseX, lastContentMouseY)) return false;
        return !home.keepsCoverHover(lastContentMouseX, lastContentMouseY, x, y);
    }

    private void paintPlayer(PlayerCoordinates coordinates, float pageReveal, float controlsReveal,
                             AbstractWidget<?> modal, int wheel) {
        double mouseX = coordinates.mouseX();
        double mouseY = coordinates.mouseY();
        if (!PlayerIslandTransition.isRunning() && contentHoverChanged(mouseX, mouseY)) {
            // Hover changes invalidate the composite, but untouched cards still have valid pixels.
            ++this.transitionContentGeneration;
        }
        this.lastContentMouseX = mouseX;
        this.lastContentMouseY = mouseY;
        api.getGLStateManager().scale(coordinates.xScale(), coordinates.yScale(), 1);

        // 弹窗为模态：滚轮只应作用于弹窗自己的列表，不能穿透到下层的 basePanel/controlsBar/歌词页。
        // 弹窗是居中绘制在歌单之上的，鼠标停在弹窗列表上时同样落在下层列表里，不拦截就会两层一起滚。
        // 队列抽屉同理：它盖在内容页上，滚它的时候下面的歌单必须停住。
        boolean queueCapturesWheel = wheel != 0 && this.playQueuePanel != null
                && this.playQueuePanel.capturesWheel(mouseX, mouseY);
        boolean headerMenu = playlistsPanel != null
                && playlistsPanel.getHeaderLayer() != null && playlistsPanel.getHeaderLayer().isMenuOpen();
        boolean controlsCapture = wheel != 0 && controlsBar != null && controlsBar.capturesWheel(mouseX, mouseY);
        boolean menu = headerMenu || (currentPanel != null && currentPanel.openContentMenu() != null);
        if (controlsBar != null) {
            controlsBar.prepareInput(modal != null || musicLyricsPanel != null || menu || closing
                    || initialLayoutStage != 0 || scrollCapture.active(), ScreenInput.focusStamp());
        }
        PlayerWheel input = PlayerWheel.route(wheel, modal != null, musicLyricsPanel != null,
                menu, controlsCapture, queueCapturesWheel);
        boolean motionRunning = PlayerIslandTransition.isRunning();
        if (motionRunning && !this.transitionWasRunning) {
            this.transitionContent.arm(this.currentPanel, this.transitionContentGeneration);
        }
        this.transitionWasRunning = motionRunning;
        if (wheel != 0 || controls().buttonDown(0) || isModalOverlayActive()
                || this.musicLyricsPanel != null || this.prevAnimatingPanel != null
                || this.panelSoloFadeActive
                || this.themeTransitionRenderer.isActive()
                || (this.playQueuePanel != null && this.playQueuePanel.isVisible())) {
            this.transitionContent.clear();
        }
        this.basePanel.setBounds(this.getPanelWidth(), this.getPanelHeight());
        this.basePanel.setPosition(this.getPanelX(), this.getPanelY());
        final double cornerRadius = this.getPlayerCornerRadius();
        double pixelsPerUnit = SkijaGfx.guiScale() * coordinates.xScale();
        PlayerMotionPaint.begin(pixelsPerUnit, motionRunning);
        try {
            PlayerBarCache.begin(initialLayoutStage == 0 && shouldDrawPlayerContent()
                    && (motionRunning || openingReveal.isComplete()) && !dirty && modal == null
                    && musicLyricsPanel == null && !scrollCapture.active() && wheel == 0
                    && !controls().buttonDown(0) && !controls().buttonDown(1) && !controls().buttonDown(2)
                    && !themeTransitionRenderer.isActive() && !splayerRouteTransition.isRunning()
                    && !CoverHeroTransition.isRunning() && !PlaylistCoverHero.isActive(), motionRunning);
            // 模态层保留真实指针。底层控件仍推进收尾动画，不再用同一次点击点亮两层。
            boolean covered = modal != null || musicLyricsPanel != null;
            drawSurface(covered ? -1e6 : mouseX, covered ? -1e6 : mouseY,
                    pageReveal, controlsReveal, motionRunning, input);
        } finally {
            PlayerBarCache.end();
            PlayerMotionPaint.end(motionRunning);
        }
        if (!closing && alpha > .01f) {
            StartupPerformance.player().surface(System.nanoTime());
            if (initialLayoutStage == 0 && openingReveal.isComplete() && !motionRunning) {
                StartupPerformance.player().interactive(System.nanoTime());
                if (prevAnimatingPanel == null && !splayerRouteTransition.isRunning()) {
                    StartupPerformance.player().settled(System.nanoTime());
                }
            }
        }
        drawLyricsAndTheme(mouseX, mouseY, input.forTarget(Target.LYRICS), cornerRadius);
        layers.draw(input.forTarget(Target.MODAL),
                (panel, unit, delta) -> drawModal(panel, unit, mouseX, mouseY, delta, cornerRadius));
        if (borderless() == null) drawPlayerBorder(cornerRadius);
    }

    private void drawSurface(double mouseX, double mouseY, float pageReveal, float controlsReveal,
                             boolean motionRunning, PlayerWheel input) {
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
        PlayerIslandTransition.renderSurface();
        if (!shouldDrawPlayerContent()) {
            PlayerIslandTransition.renderSurfaceDetail();
            return;
        }
        // 裁剪必须在缩放矩阵外：surfaceBounds 已经是屏幕坐标；
        // 矩阵只负责把 target 面板内容压进这块 surface。
        StencilClipManager.beginClip(() -> roundedRect(surfaceX, surfaceY,
                surfaceWidth, surfaceHeight, surfaceRadius, -1));
        try {
            api.getGLStateManager().pushMatrix();
            try {
                if (contentScale != 1.0 || surfaceCenterX != targetCenterX || surfaceCenterY != targetCenterY) {
                    api.getGLStateManager().translate(surfaceCenterX, surfaceCenterY, 0);
                    api.getGLStateManager().scale(contentScale, contentScale, 1);
                    api.getGLStateManager().translate(-targetCenterX, -targetCenterY, 0);
                }
                if (this.musicLyricsPanel == null || CoverHeroTransition.scrimAlpha() < .999) {
                    drawPageStack(mouseX, mouseY, pageReveal, controlsReveal, motionRunning, input);
                }
            } finally {
                api.getGLStateManager().popMatrix();
            }
            PlayerIslandTransition.renderSurfaceDetail();
        } finally {
            StencilClipManager.endClip();
        }
    }

    private void drawPageStack(double mouseX, double mouseY, float pageReveal, float controlsReveal,
                               boolean motionRunning, PlayerWheel input) {
        boolean cachedViewport = motionRunning && this.transitionContent.canDraw(this.currentPanel,
                this.transitionContentGeneration, this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
        if (playlistsPanel != null) playlistsPanel.getHeaderLayer().beginOpening(headerOpening);
        this.basePanel.setAlpha(alpha);
        int baseDepth = SkijaGfx.saveDepth();
        try {
            if (cachedViewport) {
                SkijaGfx.pushMatrix();
                this.transitionContent.excludeViewport();
            }
            this.basePanel.renderWidget(mouseX, mouseY, 0);
        } finally {
            if (cachedViewport) SkijaGfx.restoreDepthTo(baseDepth);
        }
        PlayerWheel resolved = input.resolveBase(mouseX, mouseY, currentPanelBg.getX(), currentPanelBg.getY(),
                currentPanelBg.getWidth(), currentPanelBg.getHeight());
        int sidebar = resolved.forTarget(Target.SIDEBAR);
        if (sidebar != 0) this.basePanel.onDWheelReceived(mouseX, mouseY, sidebar);
        boolean overlay = (playlistsPanel != null && playlistsPanel.getHeaderLayer().isMenuOpen())
                || (playQueuePanel != null && playQueuePanel.capturesWheel(mouseX, mouseY))
                || (controlsBar != null && controlsBar.capturesWheel(mouseX, mouseY));
        drawPageTransition(overlay ? -1e6 : mouseX, overlay ? -1e6 : mouseY,
                pageReveal, motionRunning, cachedViewport, resolved);
        drawPageControls(mouseX, mouseY, pageReveal, controlsReveal, resolved);
    }

    private void drawPageTransition(double mouseX, double mouseY, float pageReveal,
                                    boolean motionRunning, boolean cachedViewport, PlayerWheel input) {
        // 先淡出旧页，再接入新页。封面接力与换源使用同一时钟。
        this.splayerRouteTransition.step(Math.min(40.0, SPlayerStyle.frameMillis()), HudConfig.playerUiSwitchSpeed);
        if (this.splayerRouteTransition.consumeCompletedLeave() && this.prevAnimatingPanel != null) {
            this.finishDroppedPanel(this.prevAnimatingPanel);
            this.prevAnimatingPanel = null;
        }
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
                try {
                    this.prevAnimatingPanel.renderWidget(-1000000.0, -1000000.0, 0);
                } finally {
                    StencilClipManager.endClip();
                }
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
            this.renderCurrentPanelViewport(mouseX, mouseY, input.delta(), input.forTarget(Target.PAGE),
                    motionRunning, cachedViewport, alpha, currentAlpha);
        }
        if (!this.splayerRouteTransition.isRunning()) {
            this.panelSoloFadeActive = false;
        }
        if (!PlaylistCoverHero.isActive()) return;
        final double heroProgress = this.splayerRouteTransition.coverEased();
        StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), -1));
        try {
            PlaylistCoverHero.render(heroProgress);
        } finally {
            StencilClipManager.endClip();
        }
    }

    private void drawPageControls(double mouseX, double mouseY, float pageReveal, float controlsReveal,
                                  PlayerWheel input) {
        // 待播弹层在内容区域内裁剪，顶栏和底栏保持可用。
        if (this.playQueuePanel != null && this.playQueuePanel.isVisible()) {
            QueuePopover queueSurface = this.playQueuePanel;
            queueSurface.setAlpha(alpha);
            queueSurface.setBounds(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                    this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight());
            StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX(), this.currentPanelBg.getY(),
                    this.currentPanelBg.getWidth(), this.currentPanelBg.getHeight(), -1));
            try {
                queueSurface.renderWidget(mouseX, mouseY, input.forTarget(Target.QUEUE));
            } finally {
                StencilClipManager.endClip();
            }
        }

        // 顶栏（后退/前进、搜索、音源、账号、设置）画在内容页与队列抽屉之上：
        // 搜索联想下拉要压住内容区，而不是被内容区盖住。
        if (this.playlistsPanel != null && alpha * pageReveal > 0f) {
            NavigateBar.HeaderLayer header = this.playlistsPanel.getHeaderLayer();
            header.setAlpha(alpha * pageReveal);
            var window = borderless();
            double sx = WindowAdaptiveScale.inputScaleX();
            double reserve = window == null ? 0 : window.captionWidth() / sx;
            header.setBounds(this.currentPanelBg.getX(), this.basePanel.getY(), Math.max(1, this.currentPanelBg.getWidth() - reserve),
                    Math.max(0.0, this.currentPanelBg.getY() - this.basePanel.getY()));
            header.setMenuRoom(getPanelHeight() - header.getHeight() - getControlsHeight());
            header.renderWidget(mouseX, mouseY, input.forTarget(Target.HEADER));
            if (window != null) {
                window.titleBar(header.gapLeft() * sx, header.gapRight() * sx,
                        header.getHeight() * WindowAdaptiveScale.inputScaleY());
            }
        }

        if (this.controlsBar != null && (this.initialLayoutStage == 0 || this.initialLayoutStage >= 4)) {
            this.controlsBar.setAlpha(alpha * controlsReveal);
            double controlsHeight = this.getControlsHeight();
            this.controlsBar.setBounds(this.basePanel.getX(),
                    this.basePanel.getY() + this.getPanelHeight() - controlsHeight,
                    this.getPanelWidth(), controlsHeight);
            this.controlsBar.renderWidget(mouseX, mouseY, input.forTarget(Target.CONTROLS));
        }
    }

    private void drawLyricsAndTheme(double mouseX, double mouseY, int lyricsDWheel, double cornerRadius) {
        if (this.musicLyricsPanel != null) {
            StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight(), cornerRadius, -1));
            try {
                // 压暗层读 scrimAlpha 而不是面板 alpha：它要领先内容一档（先把主页压下去，内容才好
                // 在暗底上浮现），面板 alpha 现在是 contentAlpha，比 scrim 晚一个时间窗。
                roundedRect(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(),
                        cornerRadius, getColor(ColorType.GENERIC_BACKGROUND)
                                | ((int) (CoverHeroTransition.scrimAlpha() * 255)) << 24);
                this.musicLyricsPanel.onRender(mouseX, mouseY, basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(), lyricsDWheel);
            } finally {
                StencilClipManager.endClip();
            }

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
            try {
                this.themeTransitionRenderer.renderWave(basePanel.getX(), basePanel.getY(),
                        basePanel.getWidth(), basePanel.getHeight(), alpha);
            } finally {
                StencilClipManager.endClip();
            }
        }
    }

    private void drawPlayerBorder(double cornerRadius) {
        // 这组边框使用最终 basePanel 坐标。岛屿展开/收回期间内容被压进移动中的 surface，
        // 如果这里照常绘制，屏幕上会出现一个提前停在最终播放器大小的静态落点边框。
        // 转场表面自己已有跟随几何的 outline；最终外框等动画完全停稳后再出现。
        if (this.initialLayoutStage == 0 && !PlayerIslandTransition.isRunning()) {
            float borderAlpha = alpha * (float) PlayerIslandTransition.surfaceHandoff();
            roundedOutline(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(),
                    cornerRadius, getPlayerBorderThickness(), new Color(255, 255, 255,
                            Math.max(0, Math.min(255, (int) (borderAlpha * 25)))));
            float glassAmount = NCMTheme.getLiquidGlassAmount()
                    * GlassLook.edgeGlow(GlassLook.Surface.PLAYER);
            if (glassAmount > 0.001f && GlassLook.amount(GlassLook.Surface.PLAYER) <= 0.001f) {
                int glassBorderAlpha = Math.max(0, Math.min(255, (int) (borderAlpha * glassAmount * 88)));
                roundedOutlineGradient(basePanel.getX(), basePanel.getY(), basePanel.getWidth(), basePanel.getHeight(),
                        cornerRadius, .72,
                        new Color(92, 138, 196, glassBorderAlpha / 3),
                        new Color(255, 255, 255, glassBorderAlpha),
                        new Color(115, 164, 230, glassBorderAlpha / 2),
                        new Color(225, 244, 255, glassBorderAlpha));
                roundedRect(basePanel.getX() + cornerRadius * 1.25, basePanel.getY() + .75,
                        Math.max(1.0, basePanel.getWidth() - cornerRadius * 2.5), .7, .35,
                        1.0f, 1.0f, 1.0f, borderAlpha * glassAmount * .30f);
            }
        }
    }

    /** 裁剪留在播放器坐标，歌词搜索的边界、鼠标和触摸起点一起换轴。 */
    private void drawModal(NCMPanel panel, double unit, double mouseX, double mouseY, int dWheel, double radius) {
        StencilClipManager.beginClip(() -> roundedRect(basePanel.getX(), basePanel.getY(),
                basePanel.getWidth(), basePanel.getHeight(), radius, -1));
        try {
            panel.setBounds(basePanel.getX() * unit, basePanel.getY() * unit,
                    basePanel.getWidth() * unit, basePanel.getHeight() * unit);
            panel.setAlpha(alpha);
            if (unit == 1) {
                panel.renderWidget(mouseX, mouseY, dWheel);
                return;
            }
            api.getGLStateManager().pushMatrix();
            try {
                api.getGLStateManager().scale(1.0 / unit, 1.0 / unit, 1);
                TouchGestures.get().withCoordinateSpace(0, 0, 1.0 / unit,
                        () -> panel.renderWidget(mouseX * unit, mouseY * unit, dWheel));
            } finally {
                api.getGLStateManager().popMatrix();
            }
        } finally {
            StencilClipManager.endClip();
        }
    }

    private boolean shouldDrawPlayerContent() {
        // 展开时尽早接入低透明度内容，避免整页到 7.5% 才突然出现。收起仍沿用原阈值。
        return alpha > (PlayerIslandTransition.isOpening() ? .012f : .075f);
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

    // 历史页包含已分页的结果与控件树，限制长时间连续浏览时的常驻数量。
    private final PanelHistory<NCMPanel> history = new PanelHistory<>(24);

    /** 管理侧栏入口与异步导航票据。已挂载页面的数据加载由页面按宿主代次校验。 */
    private final NavigationRequestGate navigationRequests = new NavigationRequestGate();

    /** 新搜索使旧请求失效；仅重建控件树不算离开当前内容页。 */
    public long beginContentRequest() {
        return this.navigationRequests.begin();
    }

    public boolean isContentRequestCurrent(long ticket) {
        return this.hostOpen && !this.closing && this.navigationRequests.isCurrent(ticket);
    }

    public void runSidebarAction(String key, Runnable action) {
        navigationRequests.runSidebarAction(key, action);
    }

    public void setCurrentPanel(NCMPanel panel) {
        this.setCurrentPanel(panel, true);
    }

    private void setCurrentPanel(NCMPanel panel, boolean initOnMount) {
        boolean repeated = panel == this.currentPanel;
        this.innerSetCurrentPanel(panel, initOnMount);
        if (panel == null || repeated || panel != this.currentPanel) return;
        history.push(panel);
    }

    /**
     * 换页但<b>不新增历史记录</b>，而是覆盖当前这一条。
     *
     * <p>给"中转页"用：一个页面加载完就把用户送到别处时，历史里不该留下它。留下来的后果是按返回
     * 会退回那个中转页，它的 {@code onInit} 又重新加载一次再把人送走 —— 返回键看起来失效。</p>
     */
    public void replaceCurrentPanel(NCMPanel panel) {
        if (panel != null && this.currentPanel != null
                && this.currentPanel.getClass() == panel.getClass()) {
            this.splayerQuietReplaceRequested = true;
        }
        this.innerSetCurrentPanel(panel, true);
        if (panel == this.currentPanel) history.replace(panel);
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
        this.setCurrentPanel(new DeferredPanel(label, loader));
    }

    /**
     * 同 {@link #navigateAsync(String, Supplier)}，但空状态的图标与文案由调用方指定
     * （例如「还没有播放记录」配一枚历史图标，而不是通用的「暂无数据」）。
     */
    public void navigateAsync(String label, String emptyIcon, String emptyMessage, Supplier<NCMPanel> loader) {
        if (loader == null) return;
        this.setCurrentPanel(new DeferredPanel(label, emptyIcon, emptyMessage, loader));
    }

    /** 当前内容页。侧栏用它判断「点的就是当前栏目」，避免把同一页重建一遍、多闪一次转场。 */
    public NCMPanel getCurrentPanel() {
        return this.currentPanel;
    }

    public void reloadCurrentPanel() {
        if (this.currentPanel instanceof PlaylistPanel playlist) {
            playlist.refreshTracks();
        } else if (this.currentPanel instanceof PersonalFmPanel) {
            this.currentPanel.onInit();
        }
    }

    /**
     * 音源切换后的视觉交接：内容区「清底淡入」，侧栏整列<b>整块交接</b>。
     *
     * <p>调用方（音源浮层）已经先改好 {@code MusicServices} 的当前平台。这里把两件事收成
     * 一个动作：</p>
     * <ul>
     *   <li>旧页直接收掉（不交叉淡入）—— 另一个平台的内容不该在本平台的新页淡入时还留在屏幕上；</li>
     *   <li>保留侧栏逐项差量动画（不变栏目静止、缺位上滑补齐、新增项分布式入场），仅刷新非搜索内容页；</li>
     *   <li>仍走正常换页时钟（默认约 200ms），新页从内容区底色里淡入，节奏与其它栏目一致。</li>
     * </ul>
     */
    public void switchSourcePanel(NCMPanel panel) {
        history.reset(panel == this.currentPanel ? panel : null);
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
        this.navigationRequests.invalidate();
        history.reset(current);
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
        if (panel instanceof FavoritesPanel) com.muoniumplayer.core.screens.ncm.panels.FavoriteCardCache.clear();
        if (panel instanceof HomePanel home) home.releasePromotion();
        panel.finishTransientAnimations();
        panel.setTransformations(null);
        panel.setAlpha(0f);
    }

    private void innerSetCurrentPanel(NCMPanel panel, boolean shouldCallInit) {
        this.transitionContent.clear();
        invalidateTransitionContent();
        String navigationKey = this.navigationRequests.beginMount();

        boolean quietReplace = this.splayerQuietReplaceRequested;
        this.splayerQuietReplaceRequested = false;

        // Do not turn the same page into both current and previous during a repeated click.
        if (panel == this.currentPanel) {
            this.pendingNavigationBackward = false;
            // 同页重复点击不该把「音源切换专场」的口子留给下一次真正的换页。
            this.panelSoloFadeRequested = false;
            return;
        }

        StartupPerformance.player().navigate(System.nanoTime());
        this.contentHitStateStale = true;
        cancelPointer();
        if (this.currentPanel != null) {
            var menu = this.currentPanel.openContentMenu();
            if (menu != null) menu.close();
        }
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
        if (panel != null) {
            if (navigationKey != null) panel.setNavigationKey(navigationKey);
            // 内容视口在顶栏与播放栏之间单独裁剪。提示等列表结束裁剪后再画，换页时重新计时。
            panel.enableTooltipLayer(() -> isContentPanelActive(panel) && !scrollCapture.active()
                    && !PlayerIslandTransition.isRunning() && !splayerRouteTransition.isRunning()
                    && panel.openContentMenu() == null);
            if (shouldCallInit) {
                this.currentPanel.onInit();
            } else {
                this.currentPanel.resumeContent();
            }
            this.currentPanel.setAlpha(this.splayerRouteTransition.isRunning()
                    ? this.splayerRouteTransition.newAlpha() : 1f);
        }
        if (this.playlistsPanel != null) {
            this.playlistsPanel.selectCurrentPanel(panel);
        }
    }

    public boolean canNavigateForward() {
        return history.canForward();
    }

    public boolean canNavigateBack() {
        return history.canBack() || (currentPanel != null
                && (!(currentPanel instanceof HomePanel home) || !home.isDefaultHomePage()));
    }

    /** 沿历史栈前进一页（顶栏「前进」按钮与鼠标侧键共用）。已经在最新一页时什么都不做。 */
    public void navigateForward() {
        NCMPanel next = history.forward();
        if (next != null) this.innerSetCurrentPanel(next, false);
    }

    public void navigateBack() {
        if (chatSnapshot) {
            keyTyped('\0', controls().escapeKey());
            return;
        }
        if (this.dismissTransientAction()) return;
        this.popPage();
    }

    private boolean dismissTransientAction() {
        if (this.controlsBar != null && this.controlsBar.dismissMenu()) return true;
        if (this.playlistsPanel != null
                && this.playlistsPanel.getHeaderLayer().onKeyTypedReceived('\0', controls().escapeKey())) return true;
        if (this.playQueuePanel != null && this.playQueuePanel.isOpen()) {
            this.playQueuePanel.setOpen(false);
            return true;
        }
        if (this.currentPanel == null) return false;
        var menu = this.currentPanel.openContentMenu();
        if (menu != null) {
            menu.close();
            return true;
        }
        return this.currentPanel.onKeyTypedReceived('\0', controls().escapeKey())
                || this.currentPanel.dismissLocalAction();
    }

    private void popPage() {
        // 两条出口（退历史、退回主页）都是后退。方向标志只能紧挨着真正那次换页设：
        // 它在 innerSetCurrentPanel 里被取走并清零，所以在「已经在主页、按了个空」这条
        // 什么都不做的分支上提前置位，会一路留到下一次前进，把该往右推的页推成往左。
        NCMPanel previous = history.back();
        if (previous != null) {
            NCMPanel from = this.currentPanel;
            this.pendingNavigationBackward = true;
            this.innerSetCurrentPanel(previous, false);
            this.handCoverBackIfNeeded(from);
            return;
        }

        if (canNavigateBack()) {
            NCMPanel from = this.currentPanel;
            // 历史最早一页不是主页时，在它之前补主页，保留「前进」且避免来回循环。
            this.syncKeepAliveEpoch();
            boolean initialize = this.keepAliveHome == null;
            if (initialize) this.keepAliveHome = new HomePanel();
            history.prepend(this.keepAliveHome);
            this.pendingNavigationBackward = true;
            this.innerSetCurrentPanel(this.keepAliveHome, initialize);
            this.handCoverBackIfNeeded(from);
        }
    }

    /** 主页按歌单认领，搜索、收藏和专辑网格按原始条目认领。 */
    private void handCoverBackIfNeeded(NCMPanel from) {
        if (from instanceof PlaylistPanel && this.currentPanel instanceof HomePanel) {
            ((PlaylistPanel) from).handCoverBack();
        } else if (from == null || !from.returnToCard()) {
            return;
        }
        if (!PlaylistCoverHero.isActive()) return;
        this.splayerRouteTransition.activateCoverHero();
        if (this.prevAnimatingPanel != null && this.prevAnimatingPanel != this.currentPanel) {
            this.finishDroppedPanel(this.prevAnimatingPanel);
        }
        this.prevAnimatingPanel = null;
        this.prevAnimatingPanelAlpha = 0f;
        if (this.currentPanel != null) {
            this.currentPanel.setAlpha(this.basePanel == null ? 1f : this.basePanel.getAlpha());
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

    /** 复用只读弹层的输入、滚动和退场，打开时固定这次阅读的快照。 */
    public void openRecentNotices(List<String> notices) {
        if (this.confirmationOverlay != null) return;
        this.confirmationOverlay = ConfirmationOverlay.notices(notices);
        this.confirmationOverlay.onInit();
    }

    public void openConfirmation(String title, String message, String confirmText, Runnable onConfirm) {
        if (this.confirmationOverlay != null) this.confirmationOverlay.cancel();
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
        if (this.playbackSpeedOverlay != null) this.playbackSpeedOverlay.onHostClosed();
        this.outputInfoOverlay = null;
        this.playbackSpeedOverlay = new PlaybackSpeedOverlay();
        this.playbackSpeedOverlay.onInit();
    }

    /**
     * 侧栏固定栏目「我喜欢的音乐」（SPlayer 的 {@code Liked} 页）。栏目与平台无关，行永远在；
     * 内容接入<b>当前音源</b>的能力：网易红心歌单、酷狗 {@code listid=2} 歌单、波点 fond 虚拟单、
     * 汽水账号里系统建的「我喜欢的音乐」歌单（认不出时退回收藏歌曲流）、YouTube {@code LM} 歌单；
     * 其余音源给不出列表，如实落到空态。
     * 取数与分发在 {@link FavoritePages#likedMusicPlaylist}。
     */
    public void openLikedMusic() {
        this.setCurrentPanel(PlaylistPanel.async(
                "我喜欢的音乐", SPlayerIcons.HEART,
                "当前音源暂不支持，或尚未登录 · 登录后这里会显示你喜欢的音乐",
                FavoritePages::likedMusicPlaylist));
    }

    public void openHome() {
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
        this.syncKeepAliveEpoch();
        if (this.keepAliveFavorites != null) {
            this.setCurrentPanel(this.keepAliveFavorites, false);
            return;
        }
        FavoritesPanel favorites = new FavoritesPanel();
        this.keepAliveFavorites = favorites;
        this.setCurrentPanel(favorites);
    }

    private void maybeShowModelNotice() {
        if (this.modelInstallNoticeOverlay != null || this.modelCheck.complete()) return;
        // 展开动画期间播放器表面还在动，这时弹一张居中卡片会跟着一起漂。
        if (PlayerIslandTransition.isRunning()) return;
        // 落定后的静默期同理：卡片 onInit（构造 + 类加载）不与材质交接的淡入同帧。
        if (!settleGraceElapsed()) return;
        // 正在关闭的播放器不需要再来一张新卡片。
        if (this.closing) return;
        // 全屏歌词页上不打断；与其它模态浮层同理，一次只让一层独占输入。
        if (this.musicLyricsPanel != null) return;
        if (isModalOverlayActive()) return;
        if (!this.modelCheck.poll(FoliaModelNotice::shouldShow, MultiThreadingUtil::runAsync)) return;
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
        if (!this.modelCheck.complete() || this.sponsorDeferredForHost || this.sponsorNoticeOverlay != null) return;
        if (!isContentLayoutReady() || this.dirty || this.closing) return;
        if (this.musicLyricsPanel != null || isModalOverlayActive()) return;
        if (this.prevAnimatingPanel != null || this.panelSoloFadeActive
                || this.splayerRouteTransition.isRunning()
                || this.isContentPageLoading() || this.themeTransitionRenderer.isActive()) return;
        if (this.playQueuePanel != null && this.playQueuePanel.isVisible()) return;
        // 不把用户按到一半的点击交给刚出现的弹窗。
        if (this.pendingClickActive || controls().buttonDown(0)) return;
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
     * 显式传入当前播放器作为返回目标。游戏中由宿主负责原生 Screen 转换。</p>
     */
    public void openAnnouncements() {
        chatAnnouncement = chatReturn != null;
        try { controls().openAnnouncements(this); }
        finally { chatAnnouncement = false; }
    }

    public void openDownloadManager() {
        if (!com.muoniumplayer.core.download.DownloadCatalog.shouldShowEntry()) return;
        if (this.downloadManagerOverlay != null) return;
        this.downloadManagerOverlay = new DownloadManagerOverlay();
        this.downloadManagerOverlay.onInit();
    }

    public void openAccountManager() {
        openAccountManager((SheetHeroRelay.Origin) null);
    }

    /** 打开账号管理并直接落到某个平台的账号页。 */
    public void openAccountManager(com.muoniumplayer.core.ncm.music.MusicPlatform landingPlatform) {
        openAccountManager();
        if (landingPlatform != null && MusicSourceOverlay.OFFICIAL.contains(landingPlatform)) accountForm().openPlatform(landingPlatform);
    }

    /** 两个侧栏入口都落到设置的同一页，表单关闭后保留滚动位置。 */
    public void openAccountManager(SheetHeroRelay.Origin heroFrom) {
        if (settingsSheet == null || settingsSheet.isDismissing()) openSettings();
        settingsSheet.claimHero(heroFrom);
        settingsSheet.showAccounts();
    }

    private AccountManagerOverlay accountForm() {
        if (accountManagerOverlay != null) accountManagerOverlay.dispose();
        accountManagerOverlay = new AccountManagerOverlay();
        return accountManagerOverlay;
    }

    public void openGdSelector() {
        openAccountManager();
        accountForm().openGdSelector();
    }

    public void openYoutubeProxy() {
        openAccountManager();
        accountForm().showYouTubeProxySettings();
    }

    public void openLxSources() {
        openAccountManager();
        accountForm().showLxSources();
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
        if (this.settingsSheet != null) {
            this.settingsSheet.flush();
            this.settingsSheet.dispose();
        }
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
        if (this.currentPanel instanceof com.muoniumplayer.core.screens.ncm.panels.MusicSearchResultsPanel search) {
            this.musicSearchOverlay.editSearch(search);
        }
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
        openAccountManager(heroFrom);
    }

    /** 音效工作台只在没有其他模态时拥有交互，画面遮挡和原始鼠标轮询使用同一个判断。 */
    private boolean effectsWorkbenchOwnsInput() {
        return !layers.hasOtherThan(ModalRouter.Id.EFFECTS);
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
        if (this.mpPartyOverlay != null) this.mpPartyOverlay.dispose();
        this.mpPartyOverlay = null;
        if (this.listenTogetherOverlay != null) this.listenTogetherOverlay.dispose();
        this.listenTogetherOverlay = new ListenTogetherOverlay();
        this.listenTogetherOverlay.onInit();
    }

    /** 打开服务器一起听（房间）面板；同样先回收上一次的实例。 */
    public void openMpParty() {
        if (!hasGameUi()) return;
        if (this.listenTogetherOverlay != null) this.listenTogetherOverlay.dispose();
        this.listenTogetherOverlay = null;
        if (this.mpPartyOverlay != null) this.mpPartyOverlay.dispose();
        this.mpPartyOverlay = new MpPartyOverlay();
        this.mpPartyOverlay.onInit();
    }

    /** 打开服务器一起听面板并直接落到「直连房间」页（二级菜单的直连卡片跳进来）。 */
    public void openMpDirect() {
        if (!hasGameUi()) return;
        openMpParty();
        this.mpPartyOverlay.openDirect();
    }

    /** 打开服务器一起听面板并直接落到「中继房间」页（二级菜单的中继卡片跳进来）。 */
    public void openMpRelay() {
        if (!hasGameUi()) return;
        openMpParty();
        this.mpPartyOverlay.openRelay();
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        if (this.closing) return;
        if (this.initialLayoutStage != 0) {
            if (keyCode == controls().escapeKey()) {
                this.closing = true;
                this.transitionMetrics.begin(false);
                PlayerIslandTransition.close();
            } else if (keyCode == controls().spaceKey()) {
                CloudMusic.togglePlayPause();
            }
            return;
        }
        if (keyCode != controls().escapeKey()) this.transitionContent.clear();

        if (layers.key(typedChar, keyCode, keyCode == controls().escapeKey())) return;

        if (this.musicLyricsPanel == null
                && controls().isFindShortcut(keyCode)) {
            this.openMusicSearch();
            return;
        }

        if (keyCode == controls().escapeKey() && this.musicLyricsPanel == null) {
            // 浏览历史只由导航按钮和鼠标侧键消费。收起播放器保留当前位置。
            if (this.dismissTransientAction()) return;
        } else if (this.playlistsPanel != null
                && this.playlistsPanel.getHeaderLayer().onKeyTypedReceived(typedChar, keyCode)) {
            return;
        }

        if (this.basePanel.onKeyTypedReceived(typedChar, keyCode)) {
            return;
        }

        if ((keyCode != controls().escapeKey() || this.musicLyricsPanel != null)
                && this.currentPanel != null && this.currentPanel.onKeyTypedReceived(typedChar, keyCode)) {
            return;
        }

        if (keyCode == controls().escapeKey()) {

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
                PlayerIslandTransition.close();
            }

        }

        // 与全局快捷键共用 CloudMusic.togglePlayPause()，两处的判空与暂停语义始终一致。
        if (keyCode == controls().spaceKey()) {
            CloudMusic.togglePlayPause();
        }

    }

    /**
     * 模态浮层是否压在界面上。点击链路（{@link #mouseClicked}）本来就是逐层 return 的模态处理，
     * 滚轮必须用同一套判断，否则弹窗里滚动会连带下层一起滚。
     *
     * <p>渲染循环里那些<b>不走</b> {@link #mouseClicked} 分发的原始鼠标轮询（底栏进度条 seek、
     * 音量条拖动、全屏页歌词行 seek 与进度条拖拽）也必须问这一句：浮层打开时它们照常读
     * {@code controls().buttonDown(0)} 的话，点一下遮罩就会同时拖动下面的进度条 / 音量——
     * 「打开歌词选择页会穿透控制」正是这个缝。</p>
     */
    public boolean isModalOverlayActive() {
        return layers.owner() != null;
    }

    /**
     * 被延迟分发的按压：按下时记下坐标与按钮，松手时（若不是拖动）由
     * {@link #mouseReleased} 补发。见 {@link #mouseClicked} 的类注释级说明。
     */
    private boolean pendingClickActive;
    private double pendingClickX;
    private double pendingClickY;
    private int pendingClickButton;

    private Object pointerOwner() {
        NCMPanel modal = layers.owner();
        if (modal != null) return modal;
        return musicLyricsPanel != null ? musicLyricsPanel : currentPanel;
    }

    private void checkPointerOwner() {
        if (pointer.changed(pointerOwner(), ScreenInput.focusStamp())) cancelPointer();
    }

    private void cancelPointer() {
        pointer.cancel();
        pendingClickActive = false;
        suppressHeldTouch = true;
        scrollCapture.release();
        captureLayer = null;
        if (musicLyricsPanel != null) musicLyricsPanel.cancelLyricPointerPress();
    }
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
     * {@code controls().buttonDown(0)}，按下即开始拖动）语义不变——它们与滚动的冲突由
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
        if (closing || this.initialLayoutStage != 0) return;
        PlayerCoordinates coordinates = PlayerCoordinates.forEvent(mX, mY);
        double mouseX = coordinates.mouseX();
        double mouseY = coordinates.mouseY();
        if (mouseButton == 0 || TouchSettings.ENABLED) {
            pointer.press(pointerOwner(), ScreenInput.focusStamp());
            suppressHeldTouch = false;
        }

        if (mouseButton == 0 && this.musicLyricsPanel != null && layers.owner() == null) {
            this.musicLyricsPanel.cancelLyricPointerPress();
            if (this.musicLyricsPanel.pressLyricPointer(mouseX, mouseY)) {
                this.pendingClickActive = false;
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
            this.pendingClickSuggestionVisible = this.playlistsPanel != null
                    && this.playlistsPanel.suggestionLayerVisibleNow();
            this.pendingClickSuggestionRow = this.pendingClickSuggestionVisible
                    ? this.playlistsPanel.suggestionHoveredRowAt(mouseX, mouseY) : -1;
            return;
        }
        if (mouseButton == 0) {
            scrollCapture.release();
            captureLayer = layers.owner();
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
        if (this.musicLyricsPanel == null && (mouseButton == 3 || mouseButton == 4)) {
            if (layers.owner() != null) {
                if (mouseButton == 3) this.keyTyped('\0', controls().escapeKey());
            } else if (mouseButton == 3) {
                this.navigateBack();
            } else if (!dismissTransientAction()) {
                this.navigateForward();
            }
            return;
        }
        if (layers.click(mouseX, mouseY, mouseButton)) return;

        if (musicLyricsPanel == null) {
            // 顶栏设置菜单开着的这一下先归它：header 在渲染顺序里画在联想面板与队列弹层之上
            // （drawPlayerContents 里 basePanel/内容页/队列 → header → 播放栏），而联想收起层
            // 铺满顶栏以下的整个面板，菜单条目几乎整块落在它里面。若让 consumeSuggestionClick
            // 先跑，菜单条目的每一次点击都会被吃成「关掉联想」：菜单画着不动、条目全无反应。
            // 只前置 consumeOpenMenuClick；header.onMouseClickReceived 留在原位 —— 联想行是
            // header 的子控件，提前派发会把「选中联想词」变成「收起联想」。
            if (this.playlistsPanel != null
                    && this.playlistsPanel.getHeaderLayer().consumeOpenMenuClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            // 播放栏菜单在进度条、音量、队列和内容之上。点外面只收起菜单。
            if (this.controlsBar != null
                    && this.controlsBar.consumeOpenMenuClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            if (this.controlsBar.consumeQualityMenuClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            // 队列抽屉同样遮住了歌曲列表：它范围内的点击必须由它吃掉，否则会穿透触发播放。
            if (this.playQueuePanel != null && this.playQueuePanel.consumeClick(mouseX, mouseY, mouseButton)) {
                return;
            }
            // 内容菜单先于滚动条捕获和侧栏动作。点外侧只收起，不触发背后的按钮。
            if (this.currentPanel != null) {
                var menu = this.currentPanel.openContentMenu();
                if (menu != null) {
                    menu.onMouseClicked(mouseX - menu.getX(), mouseY - menu.getY(), mouseButton);
                    return;
                }
            }
            // 联想下拉跨出顶栏。按下时可见便先交给它，避免松手时穿透新页面。
            if (this.playlistsPanel != null
                    && this.playlistsPanel.consumeSuggestionClick(mouseX, mouseY, mouseButton,
                    suggestionVisible, suggestionRow)) {
                return;
            }
            // 与滚轮共用实际布局。先选唯一根节点，回调即使同步换页也不会再点到新页面。
            if (!basePanel.isHovered(mouseX, mouseY, basePanel.getX(), basePanel.getY(),
                    basePanel.getWidth(), basePanel.getHeight())) return;
            switch (PlayerPointer.baseTarget(mouseX, mouseY, currentPanelBg.getX(), currentPanelBg.getY(),
                    currentPanelBg.getWidth(), currentPanelBg.getHeight())) {
                case HEADER -> {
                    if (this.playlistsPanel != null)
                        this.playlistsPanel.getHeaderLayer().onMouseClickReceived(mouseX, mouseY, mouseButton);
                }
                case SIDEBAR -> this.basePanel.onMouseClickReceived(mouseX, mouseY, mouseButton);
                case PAGE -> {
                    if (this.currentPanel != null && !this.contentHitStateStale)
                        this.currentPanel.onMouseClickReceived(mouseX, mouseY, mouseButton);
                }
                case CONTROLS -> this.controlsBar.onMouseClickReceived(mouseX, mouseY, mouseButton);
                default -> { }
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
        if (state != 0 && (!pendingClickActive || state != pendingClickButton)) return;
        boolean sameOwner = pointer.release(pointerOwner(), ScreenInput.focusStamp());
        if (!sameOwner || closing) {
            cancelPointer();
            return;
        }
        if (state == 0 && this.musicLyricsPanel != null && this.musicLyricsPanel.hasLyricPointerPress()) {
            if (TouchSettings.ENABLED && !TouchGestures.get().consumeTap()) {
                this.musicLyricsPanel.cancelLyricPointerPress();
                return;
            }
            PlayerCoordinates coordinates = PlayerCoordinates.forEvent(mX, mY);
            this.musicLyricsPanel.releaseLyricPointer(coordinates.mouseX(), coordinates.mouseY());
            return;
        }
        if (!TouchSettings.ENABLED || !this.pendingClickActive || state != this.pendingClickButton) {
            return;
        }
        this.pendingClickActive = false;
        if (state == 0 && !TouchGestures.get().consumeTap()) {
            return;
        }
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

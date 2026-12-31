package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.LoaderPromotionCard;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.music.HomeRecommendations;
import com.muoniumplayer.core.ncm.music.HomeRequests;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.screens.ncm.PlaylistCoverHero;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.PlayerTransitionContentCache;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.ncm.music.DailyRecommendService;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 */
public class HomePanel extends NCMPanel {

    private MusicPlatform platform;
    private String platformAccountId;
    /** 固定结果集由播放器内歌单搜索使用，而不触碰首页缓存。 */
    private List<PlayList> fixedPlaylists;
    private String fixedRecommendationTitle;
    private String searchPlaylistQuery;
    private final Map<Long, Runnable> fixedPlaylistActions;
    private final Supplier<AsyncCardsResult> asyncCardsLoader;
    private final String asyncEmptyIcon;
    private final String asyncEmptyMessage;
    private SPlayerContentSlot asyncContentSlot;
    private long asyncCardsGeneration;
    private volatile boolean asyncCardsLoading;
    private String asyncLoadedTitle;
    /** Only the client thread publishes/takes UI intent; workers retain a request ticket. */
    private final UiMailbox<PendingHomeData> pendingUi = new UiMailbox<>();
    private UiTicket requestTicket;
    private long layoutRequestGeneration = -1L;
    // 推荐缓存重发同一份只读列表，固定页则在换源后替换列表。只复用真正落地的那一份。
    private List<PlayList> laidOutPlaylists;
    private boolean hostClosed;
    private HomeRequests.Subscription retainedSource;
    private List<PlayList> pausedCards;
    private int pausedIndex;
    private List<Music> pausedTracks;
    private PlayList pausedTrackList;
    private int pausedTrackIndex;
    private long firstResultStarted;
    private boolean prewarming;
    /** The host pumps even when it draws a cached page; onRender must not spend a second batch. */
    private boolean pumpedBeforeRender;

    public HomePanel() {
        this(null, null, Collections.emptyMap());
    }

    /**
     * 构建一个只读的歌单卡片页，当前被网易云发现/搜索页使用。
     * 该结果不拥有全局缓存，因此返回首页总是恢复普通推荐页。
     */
    public HomePanel(List<PlayList> playlists, String recommendationTitle) {
        this(playlists, recommendationTitle, Collections.emptyMap());
    }

    /**允许数字专辑等发现卡片保持歌单卡片外观，而
     * 打开它们的提供方特定详情操作，而不是将专辑当作歌单处理。 */
    public HomePanel(List<PlayList> playlists, String recommendationTitle, Map<Long, Runnable> cardActions) {
        this(playlists, recommendationTitle, cardActions, null, null, null);
    }

    private HomePanel(List<PlayList> playlists, String recommendationTitle, Map<Long, Runnable> cardActions,
                      Supplier<AsyncCardsResult> asyncCardsLoader, String asyncEmptyIcon, String asyncEmptyMessage) {
        super();
        this.platform = MusicServices.getCurrentPlatform();
        this.platformAccountId = this.platform == MusicPlatform.BODIAN
                ? BodianMusicService.getAccountId() : "";
        this.fixedPlaylists = playlists == null ? null : new ArrayList<>(playlists);
        this.fixedRecommendationTitle = recommendationTitle;
        this.fixedPlaylistActions = cardActions == null ? Collections.emptyMap() : new LinkedHashMap<>(cardActions);
        this.asyncCardsLoader = asyncCardsLoader;
        this.asyncEmptyIcon = asyncEmptyIcon;
        this.asyncEmptyMessage = asyncEmptyMessage;
    }

    /** Async card-wall result (rankings, purchased albums, radio wall). */
    public static final class AsyncCardsResult {
        public final List<PlayList> playlists;
        public final String title;
        public final Map<Long, Runnable> cardActions;

        public AsyncCardsResult(List<PlayList> playlists, String title) {
            this(playlists, title, Collections.emptyMap());
        }

        public AsyncCardsResult(List<PlayList> playlists, String title, Map<Long, Runnable> cardActions) {
            this.playlists = playlists == null ? Collections.emptyList() : new ArrayList<>(playlists);
            this.title = title;
            this.cardActions = cardActions == null ? Collections.emptyMap() : new LinkedHashMap<>(cardActions);
        }
    }

    /** Distributed async card wall: mounts persistent header immediately and loads cards inside SPlayerContentSlot. */
    public static HomePanel asyncCards(String initialTitle, String emptyIcon, String emptyMessage,
                                     Supplier<AsyncCardsResult> loader) {
        return new HomePanel(Collections.emptyList(), initialTitle, Collections.emptyMap(),
                loader, emptyIcon, emptyMessage);
    }

    /** 构建带有搜索关键词标记的歌单搜索结果页，供切换音源后原位重搜同一关键词。 */
    public static HomePanel playlistSearch(List<PlayList> playlists, String title, String query) {
        HomePanel panel = new HomePanel(playlists, title, Collections.emptyMap(), null, null, null);
        panel.searchPlaylistQuery = query == null ? null : query.trim();
        return panel;
    }

    public boolean isPlaylistSearchPage() {
        return this.searchPlaylistQuery != null && !this.searchPlaylistQuery.isEmpty();
    }

    /** 切换音源后停留在歌单搜索结果页并按新音源自动重搜同一关键词。 */
    public void reloadPlaylistSearchForCurrentSource() {
        if (!this.isPlaylistSearchPage()) return;
        final String query = this.searchPlaylistQuery;
        final MusicPlatform targetPlatform = MusicServices.getCurrentPlatform();
        final String targetAccountId = targetPlatform == MusicPlatform.BODIAN ? BodianMusicService.getAccountId() : "";
        this.platform = targetPlatform;
        this.platformAccountId = targetAccountId;
        if (!UnifiedMusicSearchService.supportsPlaylistSearch(targetPlatform)) {
            this.fixedPlaylists = Collections.emptyList();
            this.fixedRecommendationTitle = targetPlatform.getDisplayName() + " 暂不支持歌单搜索 · " + query;
            this.onInit();
            return;
        }
        this.requestTicket = this.pendingUi.begin(NCMScreen.getInstance().getContentHostGeneration());
        this.layoutPlaceholder("正在从 " + targetPlatform.getDisplayName() + " 搜索歌单…", true, false);
        final UiTicket ticket = this.requestTicket;
        MultiThreadingUtil.runAsync(() -> {
            List<PlayList> results = UnifiedMusicSearchService.searchPlaylistsForPlatform(targetPlatform, query);
            String title = UnifiedMusicSearchService.playlistSearchTitle(targetPlatform, query, results.size());
            this.publishCallback(ticket, () -> {
                this.fixedPlaylists = new ArrayList<>(results);
                this.fixedRecommendationTitle = title;
                if (results.isEmpty()) {
                    this.layoutPlaceholder("未在 " + targetPlatform.getDisplayName() + " 找到相关歌单", false, false);
                } else {
                    this.requestLayout(this.fixedPlaylists, title);
                    this.applyPendingLayout();
                }
            });
        });
    }

    @Override
    public boolean isContentLoading() {
        return this.asyncCardsLoading;
    }

    /** True only for the platform recommendation home, not a fixed result/discovery page. */
    public boolean isDefaultHomePage() {
        return this.fixedPlaylists == null;
    }

    /** A short-lived visual snapshot is safe only after construction and scroll motion settle. */
    public boolean isTransitionSnapshotReady() {
        if (scrollPanel instanceof CardGrid grid && grid.liveSections()) return false;
        return greetingMotion.complete() && (actionsMotion == null || actionsMotion.complete())
                && this.pendingCards == null && this.pendingHomeTracks == null && this.pendingUi.pending == null
                && !this.revealQueue.isRevealing() && !this.reshape.isRunning() && this.scrollPanel != null
                && !this.scrollPanel.isScrollActive();
    }

    /** Only the regular card grid can be static. Track rows and async shells own live effects. */
    public boolean isIdleGrid() {
        return this.directFeedHeader == null && this.asyncContentSlot == null
                && !this.asyncCardsLoading && this.restoreScroll == 0 && isTransitionSnapshotReady()
                && this.scrollPanel.isViewportSettled();
    }

    /** A cover has one action and a fixed hover effect, independent of the pointer's local position. */
    public boolean keepsCoverHover(double previousX, double previousY, double x, double y) {
        return scrollPanel instanceof CardGrid grid && isIdleGrid()
                && grid.keepsHover(previousX, previousY, x, y);
    }

    public void rememberTiles(PlayerTransitionContentCache cache) {
        if (scrollPanel instanceof CardGrid grid) grid.remember(cache);
    }

    public void renderWithTiles(PlayerTransitionContentCache cache, double x, double y) {
        if (!(scrollPanel instanceof CardGrid grid)) {
            renderWidget(x, y, 0);
            return;
        }
        grid.tiles = cache;
        try {
            renderWidget(x, y, 0);
        } finally {
            grid.tiles = null;
            grid.replayed.clear();
        }
    }

    private static final class CardGrid extends ScrollPanel {
        private PlayerTransitionContentCache tiles;
        private final java.util.Set<AbstractWidget<?>> replayed =
                Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        boolean liveSections() {
            for (AbstractWidget<?> child : getRenderChildren()) {
                if (child instanceof PlaylistWidget) break;
                if (child.isHidden() || child.getY() + child.getHeight() <= getY()
                        || child.getY() >= getY() + getHeight()) continue;
                if (child instanceof HomeSections.QuickActions quick && !quick.neutral()) return true;
                if (child instanceof HomeSections.DailyHero hero && hero.available() && !hero.neutral()) return true;
            }
            return false;
        }

        private static boolean neutral(AbstractWidget<?> child) {
            if (child.isHidden() || child.hasTransformations()) return false;
            if (child instanceof PlaylistWidget card) return !card.isHovering() && card.neutral();
            return child instanceof HomeSections.Section section && section.neutral();
        }

        private static boolean needsPointer(AbstractWidget<?> child, double x, double y) {
            return child instanceof HomeSections.Section section ? section.needsPointer(x, y)
                    : child.isHovered(x, y, child.getX(), child.getY(), child.getWidth(), child.getHeight());
        }

        void remember(PlayerTransitionContentCache cache) {
            for (AbstractWidget<?> child : getRenderChildren()) {
                if (neutral(child)) cache.rememberTile(child);
            }
        }

        @Override
        protected void beforeRenderChildren(double x, double y) {
            // Captured pixels already include the scroll clip's edge coverage. Replay them once,
            // before clipping the live cards, or a fractional edge becomes fainter on every hit.
            if (tiles != null) {
                for (AbstractWidget<?> child : getRenderChildren()) {
                    if (neutral(child) && !needsPointer(child, x, y) && tiles.queueTile(child)) {
                        replayed.add(child);
                    } else {
                        tiles.flushTiles();
                    }
                }
                tiles.flushTiles();
            }
            super.beforeRenderChildren(x, y);
        }

        @Override
        protected boolean shouldRenderChildren(AbstractWidget<?> child, double x, double y) {
            return (tiles == null || !replayed.contains(child)) && super.shouldRenderChildren(child, x, y);
        }

        boolean keepsHover(double previousX, double previousY, double x, double y) {
            // A partially clipped card can report hover even under the header or controls.
            if (getWidth() <= 16 || getHeight() <= 16
                    || !testHovered(previousX, previousY, -8) || !testHovered(x, y, -8)) return false;
            for (AbstractWidget<?> child : getRenderChildren()) {
                if (child instanceof PlaylistWidget card && card.isHovering()) {
                    return card.keepsCoverHover(x, y);
                }
            }
            return false;
        }
    }

    private HomeRequests.Subscription recommendations;

    // ─────────────────────────── W2 主页网格几何 ───────────────────────────
    /** 页面左右内边距（SPlayer 主页 {@code px-6}）：页头与网格共用。 */
    static final double PAGE_MARGIN = SPlayerStyle.PAGE_INSET;
    /** 占位页（加载中/失败）里转子的起始 y：在页头标题之下。 */
    private static final double CONTENT_TOP = SPlayerStyle.px(8) + SPlayerStyle.px(36) + SPlayerStyle.px(24);
    /** 内容底部留白（{@code pb-10}）。 */
    private static final double CONTENT_BOTTOM_PADDING = SPlayerStyle.px(16);
    /** 卡片栅格间距（SPlayer CoverList {@code gap 16}；ScrollPanel 的横竖间距共用这一个值）。 */
    static final double GRID_GAP = SPlayerStyle.px(16);

    @Override
    public void onInit() {
        closeRecommendations();
        this.hostClosed = false;
        this.requestTicket = this.pendingUi.begin(NCMScreen.getInstance().getContentHostGeneration());
        if (this.asyncCardsLoader != null) {
            this.initAsyncCardsShell();
            return;
        }
        if (fixedPlaylists != null) {
            requestLayout(fixedPlaylists, fixedRecommendationTitle == null || fixedRecommendationTitle.trim().isEmpty()
                    ? "歌单搜索" : fixedRecommendationTitle);
            if (this.prewarming) {
                applyPendingLayout();
                buildPendingCards();
            } else {
                showInitialPlaceholder();
            }
            return;
        }
        loadRecommendations();
        showInitialPlaceholder();
    }

    private void showInitialPlaceholder() {
        if (!this.getChildren().isEmpty()) return;
        PendingHomeData data = this.pendingUi.pending;
        // 结果在建页之前就已经到了（而且是失败/空）时，沿用那条数据：文案、是否在转、是否失败。
        final boolean settled = data != null && data.playlists == null;
        layoutPlaceholder(settled ? data.title : "正在加载…",
                data == null || data.playlists != null || data.spinning,
                settled && data.failed);
    }

    /** End UI ownership without cancelling recommendation work that still populates shared caches. */
    public void onHostClosed() {
        releasePromotion();
        this.hostClosed = true;
        // Keep the cursor, never a rendered frame or an active UI callback.
        if (recommendations != null) retainedSource = recommendations;
        if (recommendations != null && this.pendingCards != null) {
            pausedCards = this.pendingCards;
            pausedIndex = this.pendingCardIndex;
        } else if (recommendations != null && pendingHomeTracks != null) {
            pausedTracks = pendingHomeTracks;
            pausedTrackList = pendingHomeTrackPlaylist;
            pausedTrackIndex = pendingHomeTrackIndex;
        } else if (this.pendingCards != null || this.pendingHomeTracks != null) {
            this.laidOutPlaylists = null;
        }
        closeRecommendations();
        this.pendingUi.close();
        this.pendingCards = null;
        this.pendingCardIndex = 0;
        this.pendingHomeTracks = null;
        this.pendingHomeTrackPlaylist = null;
        this.pendingHomeTrackIndex = 0;
        this.pendingCardActions = Collections.emptyMap();
        this.pumpedBeforeRender = false;
    }

    /** Only a real host reopen refreshes the retained page; history navigation does not re-request. */
    public void onHostOpened() {
        if (hostClosed && retainedSource != null) {
            boolean changed = retainedSource.invalidated() || platform != MusicServices.getCurrentPlatform()
                    || platform == MusicPlatform.BODIAN && !platformAccountId.equals(BodianMusicService.getAccountId());
            if (changed) {
                getChildren().clear();
                laidOutPlaylists = null;
                scrollPanel = cardsPanel = null;
                restoreScroll = 0;
            } else if (pausedCards != null) {
                pendingCards = pausedCards;
                pendingCardIndex = pausedIndex;
                pendingCardActions = fixedPlaylistActions;
            }
            if (!changed && pausedTracks != null) {
                pendingHomeTracks = pausedTracks;
                pendingHomeTrackPlaylist = pausedTrackList;
                pendingHomeTrackIndex = pausedTrackIndex;
            }
            pausedCards = null;
            pausedTracks = null;
            pausedTrackList = null;
            if (!changed && scrollPanel != null && retainedSource.ownsComplete(laidOutPlaylists)) {
                requestTicket = pendingUi.begin(NCMScreen.getInstance().getContentHostGeneration());
                layoutRequestGeneration = requestTicket.generation;
                hostClosed = false;
                recommendations = retainedSource;
                if (dailyHero != null) DailyRecommendService.ensureLoaded(platform,
                        () -> NCMScreen.getInstance().invalidateTransitionContent());
            }
            retainedSource = null;
        }
        if (this.hostClosed) this.onInit();
    }

    private void publishCallback(UiTicket ticket, Runnable callback) {
        MultiThreadingUtil.runOnMainThread(() -> {
            if (this.hostClosed || !this.pendingUi.isCurrent(ticket,
                    NCMScreen.getInstance().getContentHostGeneration())) return;
            if (MusicServices.getCurrentPlatform() != this.platform) return;
            if (this.platform == MusicPlatform.BODIAN
                    && !this.platformAccountId.equals(BodianMusicService.getAccountId())) return;
            // Publishing data while navigated away is safe. Only the active page pump builds UI.
            callback.run();
        });
    }

    private void requestLayout(List<PlayList> playlists, String title) {
        queueHomeData(new PendingHomeData(playlists, title, false, false, false));
    }

    /** 请求仍在进行：页头 + 居中的转子。 */
    private void requestPlaceholder(String message, boolean spinning) {
        queueHomeData(new PendingHomeData(null, message, spinning, false, false));
    }

    /**
     * 请求失败：页头 + 错误态（警示三角 + 原因 + 重试）。
     *
     * <p>和「空」分开记，不靠文案里有没有「失败」二字去猜 —— 那样改一句提示就会把错误态变成空状态。</p>
     */
    private void requestFailure(String message) {
        queueHomeData(new PendingHomeData(null, message, false, false, true));
    }

    private void requestQishuiProgress(List<PlayList> playlists) {
        if (!playlists.isEmpty()) queueHomeData(new PendingHomeData(
                playlists, qishuiRecommendationTitle(playlists.size()), false, true, false));
    }

    private void queueHomeData(PendingHomeData data) {
        if (this.pendingUi.publish(this.requestTicket,
                NCMScreen.getInstance().getContentHostGeneration(), data)) {
            NCMScreen.getInstance().invalidateTransitionContent();
        }
    }

    private void applyPendingLayout() {
        PendingHomeData data = this.pendingUi.take(this.requestTicket,
                NCMScreen.getInstance().getContentHostGeneration());
        if (data == null) return;
        if (data.playlists == null) {
            if (data.spinning && scrollPanel != null && !scrollPanel.getChildren().isEmpty()) return;
            layoutPlaceholder(data.title, data.spinning, data.failed);
            this.layoutRequestGeneration = -1L;
        } else if (this.scrollPanel != null && this.laidOutPlaylists == data.playlists
                && java.util.Objects.equals(this.recommendationsText, data.title)) {
            // 保留已显示的网格、滚动位置及入场进度，同时让新订阅继续接收增量。
            this.layoutRequestGeneration = this.requestTicket.generation;
            if (this.dailyHero != null) {
                DailyRecommendService.ensureLoaded(platform, () -> NCMScreen.getInstance().invalidateTransitionContent());
            }
            return;
        } else if (cardsPanel != null && directFeedHeader == null && fixedPlaylists == null
                && (data.progressive && this.layoutRequestGeneration == this.requestTicket.generation
                    || extendsGrid(laidOutPlaylists, data.playlists))) {
            appendQishuiCards(data.playlists);
            this.recommendationsText = data.title;
            this.layoutRequestGeneration = requestTicket.generation;
            this.laidOutPlaylists = data.playlists;
        } else {
            layout(data.playlists, data.title);
            this.laidOutPlaylists = data.playlists;
            this.layoutRequestGeneration = this.requestTicket.generation;
        }
        NCMScreen.getInstance().invalidateTransitionContent();
    }

    /**
     * Client-thread update point, called once by the host even when motion draws cached content.
     * Motion/handoff/settle grace retain the old shell; existing cards still use the one-item budget.
     */
    public void pumpPendingUi() {
        pumpPendingUiInternal();
        this.pumpedBeforeRender = true;
    }

    private void pumpPendingUiInternal() {
        NCMScreen screen = NCMScreen.getInstance();
        if (!screen.isContentPanelActive(this)) return;
        if (this.requestTicket != null
                && this.requestTicket.hostGeneration != screen.getContentHostGeneration()) {
            // A historical page may not have been current when the previous host closed.
            this.onHostClosed();
        }
        this.onHostOpened();
        if (this.hostClosed) return;
        if (recommendations != null && recommendations.invalidated()) {
            if (scrollPanel != null) restoreScroll = scrollPanel.actualScrollOffset;
            this.getChildren().clear();
            this.scrollPanel = null;
            this.onHostClosed();
            this.onInit();
        }
        if (screen.isContentLayoutReady()) applyPendingLayout();
        else if (laidOutPlaylists == null && pendingUi.pending != null && pendingUi.pending.playlists != null
                && screen.isOpeningSurfaceReady() && !com.muoniumplayer.core.screens.ncm.PlayerIslandTransition.isBusy()
                && !com.muoniumplayer.core.screens.ncm.PlayerIslandTransition.needsFrameBudget()) {
            applyPendingLayout();
        }
        this.refreshGridLayout();
        this.reshape.tick();
        buildPendingCards();
        if (restoreScroll > 0 && scrollPanel != null) {
            if (scrollPanel.isScrollActive()) restoreScroll = 0;
            else {
                scrollPanel.actualScrollOffset = scrollPanel.targetScrollOffset = restoreScroll;
                if (pendingCards == null && pendingHomeTracks == null) restoreScroll = 0;
            }
        }
    }

    private static final class UiTicket {
        private final long generation;
        private final long hostGeneration;

        private UiTicket(long generation, long hostGeneration) {
            this.generation = generation;
            this.hostGeneration = hostGeneration;
        }
    }

    /** A single latest-data dirty slot, owned exclusively by the client thread. */
    private static final class UiMailbox<T> {
        private long generation;
        private boolean closed;
        private T pending;

        private UiTicket begin(long hostGeneration) {
            this.closed = false;
            this.pending = null;
            return new UiTicket(++this.generation, hostGeneration);
        }

        private boolean isCurrent(UiTicket ticket, long hostGeneration) {
            return !this.closed && ticket != null && ticket.generation == this.generation
                    && ticket.hostGeneration == hostGeneration;
        }

        private boolean publish(UiTicket ticket, long hostGeneration, T data) {
            if (!isCurrent(ticket, hostGeneration)) return false;
            this.pending = data;
            return true;
        }

        private T take(UiTicket ticket, long hostGeneration) {
            if (!isCurrent(ticket, hostGeneration)) return null;
            T data = this.pending;
            this.pending = null;
            return data;
        }

        private void close() {
            this.closed = true;
            ++this.generation;
            this.pending = null;
        }
    }

    private static final class PendingHomeData {
        private final List<PlayList> playlists;
        private final String title;
        private final boolean spinning;
        private final boolean progressive;
        /** 这是一次失败（而不是「还没好」或「没内容」）；见 {@link #requestFailure}。 */
        private final boolean failed;

        private PendingHomeData(List<PlayList> playlists, String title, boolean spinning, boolean progressive,
                                boolean failed) {
            this.playlists = playlists;
            this.title = title;
            this.spinning = spinning;
            this.progressive = progressive;
            this.failed = failed;
        }
    }

    /**
     * 无副作用地预热主页这条内容页链路的类与控件构造。
     *
     * <p>首次打开播放器时 {@code new HomePanel()} 加载的是一整棵<b>只在首开才碰到</b>的类树
     * （卡片、标题控件、滚动网格、加载转子），类加载加首次构造全落在换页动画的帧预算里，
     * 是「第一次打开会卡一下」的主要来源之一。这里在 HUD 空闲期（紧跟
     * {@code NCMScreen#prewarmLayout}）用一张<b>假卡片</b>把同样的构造跑一遍：</p>
     *
     * <ul>
     *   <li>走 {@code fixedPlaylists != null} 的固定结果页分支——{@link #onInit} 只做布局，
     *       <b>不发任何网络请求</b>（推荐页的请求只在 {@code fixedPlaylists == null} 时发出）；</li>
     *   <li>封面下载只挂在封面控件的 beforeRenderCallback 上，本实例永不渲染，不会触发；</li>
     *   <li>{@link #layoutPlaceholder} 也走一遍：冷缓存首开先看到的就是那个转子，
     *       {@code PanelLoadingWidget} 同样是首开才加载的类；</li>
     *   <li>实例用完即弃，不进任何缓存，也不挂到 {@code NCMScreen} 上。</li>
     * </ul>
     */
    public static void prewarm() {
        try {
            HomePanel dummy = new HomePanel(Collections.singletonList(
                    new PlayList(-1L, "prewarm", "", 0, 0L, null, null, 0L)), "prewarm");
            dummy.prewarming = true;
            dummy.layoutPlaceholder("prewarm", true, false);
            dummy.onInit();
        } catch (Throwable t) {
            // 预热只买「首开不卡」这一份收益；失败时完整路径在真正打开时照常执行。
            System.err.println("[MuoniumPlayer] 主页预热失败: " + t);
        }
    }

    /**
     * 首页问候语。
     *
     * <p>抽成一处是因为占位布局与正式布局都要用它，而两处如果不一致，加载中和加载完的标题会跳一下。</p>
     */
    private static String welcomeTextFor(MusicPlatform platform) {
        if (platform == MusicPlatform.QQ) return "欢迎使用 QQ 音乐!";
        if (platform == MusicPlatform.KUGOU) return "欢迎使用 酷狗音乐!";
        if (platform == MusicPlatform.YOUTUBE) return "欢迎使用 YouTube Music!";
        if (platform == MusicPlatform.BILIBILI) return "欢迎使用 哔哩哔哩!";
        if (platform == MusicPlatform.QISHUI) return "欢迎使用 汽水音乐!";
        if (platform == MusicPlatform.BODIAN) return "欢迎使用 波点音乐!";
        return "欢迎来到 MuoniumPlayer!";
    }

    /**
     * 首页只有<b>标题 + 一枚转子</b>的过渡布局。
     *
     * <p>冷启动时推荐歌单缓存是空的，原来这段等待里 {@code getChildren()} 也是空的 ——
     * 页面整片空白，看不出是在加载还是坏了。{@link #layout} 开头就 {@code getChildren().clear()}，
     * 所以数据回来时这份占位会被自然覆盖，不需要额外清理。</p>
     *
     * <h3>三种状态按 SPlayer 的规格画</h3>
     * <p>加载中是标准的圆弧转子 +「加载中」；获取失败是警示三角 +「加载失败」+ 带图标的「重试」；
     * 没有内容是图标 + 一行字。页头（问候语）三种状态下都在，位置与正式页头一致。</p>
     *
     * <p>说明：SPlayer 的首页本身没有整页的加载/失败状态 —— 它是页头立刻画出来、各区块数据到了
     * 才出现。本仓的首页是一整面推荐卡片墙，做不到逐区块渐进，所以这里对齐的是它<b>状态</b>的
     * 规格（转子、错误态、空态长什么样），而不是它首页的版式。</p>
     *
     * @param message 状态文案：失败时是原因，空状态时是提示；加载中不用它
     * @param failed   {@code true} = 获取失败（带重试）；{@code false} 时由 {@code spinning} 决定加载中还是空
     */
    private void layoutPlaceholder(String message, boolean spinning, boolean failed) {
        this.laidOutPlaylists = null;
        this.actionsMotion = null;
        this.getChildren().clear();
        this.scrollPanel = null;
        this.trackMenu = null;
        // 占位布局把网格整个丢掉，还没建完的那些卡片也就没有落点了：一起清掉，
        // 否则它们会在下一次 layout 时被追加到新网格上（连的是上一份数据）。
        this.cardsPanel = null;
        this.pendingCards = null;
        this.pendingHomeTracks = null;
        this.pendingHomeTrackPlaylist = null;
        this.pendingHomeTrackIndex = 0;
        this.pendingCardActions = Collections.emptyMap();
        this.recommendationsText = null;
        this.directFeedHeader = null;
        this.displayedCardIds.clear();
        this.layoutGeneration++;
        final String welcomeText = this.fixedPlaylists == null ? HomeSections.greeting(platform)
                : welcomeTextFor(platform);

        // 加载中的标题与正式页头使用同一位置和字阶。
        Panel lblWelcome = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                this.setBounds(PAGE_MARGIN, 0, Math.max(1.0, HomePanel.this.getWidth() - PAGE_MARGIN * 2.0),
                        CONTENT_TOP);
                greetingMotion.heading(SPlayerStyle.pageTitle(), welcomeText, getX(),
                        getY() + SPlayerStyle.TITLE_CENTER, getWidth(), getAlpha(), 0, .62);
            }
        };
        lblWelcome.setClickable(false);
        this.addChild(lblWelcome);

        // 占位内容与正式网格从同一个 y 起排：数据回来换成网格时页面不会跳一下。
        final PanelStateWidget state = new PanelStateWidget();
        state.setClickable(false);
        state.setBeforeRenderCallback(() -> state.setBounds(PAGE_MARGIN, CONTENT_TOP,
                Math.max(1.0, this.getWidth() - PAGE_MARGIN * 2.0),
                Math.max(1.0, this.getHeight() - CONTENT_TOP - 30.0)));
        this.addChild(state);
        if (failed) {
            // 重试统一走 onInit：它按当前平台重新分发到对应的加载入口，并发新票根让旧请求作废
            //（onHostOpened 已经这么用）。各平台的三十多处失败点不必各带一个重试动作。
            state.error(message, this::onInit);
        } else if (spinning) {
            state.loading(null);
        } else {
            state.empty(SPlayerIcons.MUSIC, message);
        }
    }

    private void loadRecommendations() {
        UiTicket ticket = requestTicket;
        if (platform == MusicPlatform.BODIAN) platformAccountId = BodianMusicService.getAccountId();
        firstResultStarted = System.nanoTime();
        if (laidOutPlaylists == null) requestPlaceholder("正在获取" + platform.getDisplayName() + "推荐…", true);
        recommendations = HomeRecommendations.subscribe(platform,
                task -> publishCallback(ticket, task), page -> {
                    if (firstResultStarted != 0 && !page.playlists().isEmpty()) {
                        com.muoniumplayer.core.ncm.music.PlaybackPerformance.elapsed(
                                com.muoniumplayer.core.ncm.music.PlaybackPerformance.Metric.HOME, firstResultStarted);
                        firstResultStarted = 0;
                    }
                    if (page.failed()) requestFailure(page.title());
                    else if (platform == MusicPlatform.QISHUI) requestQishuiProgress(page.playlists());
                    else if (page.placeholder()) requestPlaceholder(page.title(), false);
                    else requestLayout(page.playlists(), page.title());
                });
    }

    private void closeRecommendations() {
        if (recommendations != null) recommendations.close();
        recommendations = null;
    }

    /**
     * 把新到的歌单追加进现有网格。
     *
     * <p>只补新卡片，<b>不 clear、不重建、不重播入场</b>：首屏已经在屏幕上了，重建会让用户
     * 看到整屏闪一下，而这里要表达的只是「又多了一批」。新增的部分同样走分批队列 ——
     * 一次追加一百来张也不该在一帧里建完。</p>
     */
    private void appendQishuiCards(List<PlayList> cards) {
        // 卡片必须直接挂在网格 ScrollPanel 下：封面接力拿 getParent() 当裁剪视口，
        // 挂在中间层上它就不再是「谁裁住我」的那一层了（见 PlaylistCoverHero）。
        if (this.cardsPanel == null || this.cardsPanel != this.scrollPanel) return;
        List<PlayList> fresh = new ArrayList<>();
        for (PlayList playlist : cards) {
            if (playlist == null) continue;
            // 按歌单 id 判重：渐进发布是累积快照，前后两批必然重叠。
            if (this.displayedCardIds.add(playlist.getId())) fresh.add(playlist);
        }
        if (fresh.isEmpty()) return;
        this.recommendationsText = qishuiRecommendationTitle(this.displayedCardIds.size());
        this.pendingCardActions = this.fixedPlaylistActions;
        if (this.pendingCards != null) {
            this.pendingCards.addAll(fresh);
        } else {
            this.pendingCards = new ArrayList<>(fresh);
            this.pendingCardIndex = 0;
        }
    }

    static boolean extendsGrid(List<PlayList> old, List<PlayList> next) {
        if (old == null || old.isEmpty() || next.size() < old.size()) return false;
        for (int i = 0; i < old.size(); i++) if (old.get(i) != next.get(i)) return false;
        return true;
    }

    private static String qishuiRecommendationTitle(int count) {
        return count > 0 ? "汽水音乐 · 推荐歌单 · " + count : "汽水音乐 · 推荐歌单";
    }
    public ScrollPanel scrollPanel;
    private double restoreScroll;

    /** 主页网格几何（列宽/封面边长）：每帧 O(1) 刷新，所有卡片共享同一份。 */
    private final GridMetrics grid = new GridMetrics();
    /** 尺寸变化时卡片重排的补间：全网格共享一条时钟（见 {@link GridReshape}）。 */
    private final GridReshape reshape = new GridReshape();
    /**
     * 触发重排补间所需的最小几何跳变（布局单位，按卡片宽变化量算）。
     *
     * <p>1.5L 的意义：内置「播放器大小」缩放时，面板在十几帧里从 100% 平滑逼近 90%，
     * 每帧卡片宽的变化通常只有零点几 L，远低于这个阈值 —— 那种情况卡片直接跟随网格，
     * 观感才连贯。而窗口 resize / 切换 GUI Scale 是一步到位的大跳变（往往几十 L），
     * 这时才值得用补间把「瞬移」抹平成「滑过去」。</p>
     */
    private static final double RESHAPE_MIN_STEP = 1.5;
    /**
     * 「几何刚变过」标记：宽度停止变化的第一帧给在跑的重排补间一个快速收尾，
     * 不让 240ms 的尾巴拖在已经静止的画面上（见 {@link #refreshGridLayout}）。
     */
    private boolean reshapeAwaitingSettle;

    /**
     * 把当前网格几何立刻推给所有已构建卡片（绕过「等卡片自己 onRender 时再套用」的旧时序）。
     *
     * <p>只在列宽/封面边长变化的那几帧被调；卡片侧 {@code applyGridGeometry} 有 revision
     * 快速路径，几何没变的卡片在这里只是一次 long 比较。</p>
     */
    private void applyGridGeometryToCards() {
        if (this.scrollPanel == null) return;
        for (AbstractWidget<?> child : this.scrollPanel.getChildren()) {
            if (child instanceof PlaylistWidget) {
                ((PlaylistWidget) child).applyGridGeometryNow();
            }
        }
    }

    private void layout(List<PlayList> displayedPlayLists, String recommendationsText) {
        if (scrollPanel != null) restoreScroll = scrollPanel.actualScrollOffset;
        this.getChildren().clear();
        // 首页曲目行右键菜单的宿主：随这棵树一起重建，onRender 每帧把它放回最上层。
        this.trackMenu = new DropdownMenu();
        this.addChild(this.trackMenu);
        final String welcomeText = welcomeTextFor(platform);
        final PlayList trackFeed = singleTrackFeed(displayedPlayLists);
        final boolean directTrackFeed = trackFeed != null;

        // 页头几何改成固定 token：欢迎语 (12,12)、副标题 (12,39)、内容从 60 起。
        // 以前副标题的 y 是由字体量出来的，字体图集没就绪时的负高度会让它上下跳；
        // 固定值之后占位布局与正式布局共用同一个 contentTop，数据到达时网格不再整体跳一下。
        scrollPanel = directTrackFeed ? new ScrollPanel() : new CardGrid();
        this.addChild(scrollPanel);

        scrollPanel.setScrollStrength(44);
        if (directTrackFeed) {
            scrollPanel.setSpacing(0)
                    .setUniformVerticalItemHeight(30.0)
                    .setAlignment(ScrollPanel.Alignment.VERTICAL);
        } else {
            scrollPanel.setSpacing(GRID_GAP)
                    .setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL)
                    .setIndexedVerticalLayout();
        }
        // 网格视口的 bounds 不在这里挂 beforeRender：几何由 HomePanel#onRender 每帧 O(1) 刷新，
        // 那里跑在子控件之前，本帧新补的卡片在构造时就能拿到当帧列宽。
        // 账号身份已经挪到侧栏的账号行（那里本来就有头像和昵称），主页下方不再需要给它留位置。

        // SPlayer 主页整页滚动：页头与各板块是网格里占满一整行的子项，和歌单卡片一起滚。
        // 直接曲目流（YouTube/Spotify/Apple 的个人推荐）是等高行的快速列表，塞不进不等高的板块，
        // 那时页头钉在列表上方（directFeedHeader），列表从它下面开始。
        this.recommendationsText = recommendationsText;
        final boolean defaultHome = this.fixedPlaylists == null;
        if (defaultHome) {
            if (promotion == null) promotion = new LoaderPromotionCard(true);
            this.addChild(promotion);
        }
        HomeSections.Greeting greeting = new HomeSections.Greeting(scrollPanel, greetingMotion,
                () -> defaultHome ? HomeSections.greeting(platform) : this.recommendationsText,
                defaultHome ? () -> "音乐已就绪，挑一首开始吧" : null, defaultHome);
        if (directTrackFeed || !defaultHome) actionsMotion = null;
        if (directTrackFeed) {
            this.directFeedHeader = greeting;
            this.addChild(greeting);
            greeting.primeSize();
        } else {
            this.directFeedHeader = null;
            List<AbstractWidget<?>> sections = new ArrayList<>();
            sections.add(greeting.primeSize());
            if (defaultHome) {
                DailyRecommendService.ensureLoaded(platform, () -> NCMScreen.getInstance().invalidateTransitionContent());
                this.dailyHero = new HomeSections.DailyHero(scrollPanel, platform);
                sections.add(this.dailyHero.primeSize());
                if (actionsMotion == null) actionsMotion = new PlayerEntrance();
                sections.add(new HomeSections.QuickActions(scrollPanel, platform, actionsMotion).primeSize());
                sections.add(new HomeSections.RepeatListening(scrollPanel, actionsMotion).primeSize());
                sections.add(new HomeSections.GridTitle(scrollPanel, actionsMotion, () -> this.recommendationsText,
                        () -> "为你量身定制的歌单精选").primeSize());
            } else {
                this.dailyHero = null;
            }
            scrollPanel.addChild(sections);
        }

        //
        // 卡片按网格顺序错峰落进来，和歌单页的曲目行用的是同一套动作（PanelItemEntrance）：
        // 主页以前完全没有进场，切回主页就是整屏内容凭空出现，和旁边那些有动画的页面比很突兀。
        // 号是卡片第一次被渲染时领的（网格同样是 ScrollPanel，视口外的卡片不渲染），所以往下滚
        // 露出来的那几行也会补一次进场，而不是只有首屏有动画。
        this.revealQueue.restart();
        // 卡片不在这里一口气建完：整张网格最多 240 张卡（每张封面 + 标题 + 若干回调），
        // 一次性构造会把换页/数据到达那一帧撑长成一次可见的顿挫。交给 onRender 每帧补一批，
        // 首屏先出来，其余在随后几帧内到齐（见 buildPendingCards）。
        // 不逐张 addChild 的理由不变：CopyOnWriteArrayList 逐张 add 会为每张卡复制整个数组，
        // 一批一次 addAll 只发布一个快照。这些 card 仍直接挂在网格 ScrollPanel 下，
        // 所以接力的视口认领关系不变。
        this.cardsPanel = scrollPanel;
        this.pendingCards = directTrackFeed ? null : new ArrayList<>(displayedPlayLists);
        this.pendingCardIndex = 0;
        this.pendingCardActions = fixedPlaylistActions;
        this.pendingHomeTracks = directTrackFeed
                ? new ArrayList<>(trackFeed.musics == null ? Collections.emptyList() : trackFeed.musics)
                : null;
        this.pendingHomeTrackPlaylist = directTrackFeed ? trackFeed : null;
        this.pendingHomeTrackIndex = 0;
        // 记下这一代网格上面有哪些卡片，并给这一代布局一个新号码：之后到的追加批
        // 只在这一代还活着时落笔（用户中途换来源/重排，号码就对不上了）。
        this.displayedCardIds.clear();
        for (PlayList playlist : displayedPlayLists) {
            if (playlist != null) this.displayedCardIds.add(playlist.getId());
        }
        this.layoutGeneration++;
        // The shell is small; expensive card construction has one budget at the host pump.
        // Do not spend another batch here on a callback/layout turn.

    }

    /**
     * 每帧 O(1) 地刷新网格几何与滚动视口 bounds。
     *
     * <p>放在 {@link #onRender} 里而不是卡片里：onRender 跑在所有子控件之前，
     * 本帧新补的卡片在构造时就能拿到当帧列宽；列宽没变时 {@link GridMetrics#update}
     * 只是一次 double 比较，连除法都不做。</p>
     */
    private void refreshGridLayout() {
        // update 只在几何真的变了才返回 true（宽度没变时连列数除法都不做）。
        if (this.grid.update(this.getWidth())) {
            // 关键时序：先把新卡宽推给所有已构建卡片，再失效容器布局。
            //
            // 顺序反了的话（先失效、卡片在自己的 onRender 里才改宽），ScrollPanel 的
            // alignChildren 会用「上一帧的旧卡宽」摆位 —— 本帧排出来就是错的；下一帧
            // 宽度不再变、失效不再发生，布局签名命中，这份错位摆位被冻结，直到一滚动
            // （偏移入签）才重排。表现正是「缩放堆叠抽搐 / 切到排行榜间隙错位，滚动自愈」。
            // 卡片侧有 revision 快速路径，非本代的卡片在这里只是一次 long 比较，240 张可忽略。
            this.applyGridGeometryToCards();
            // 卡片宽变了 = 子项尺寸变了，网格容器必须重排。显式失效比让容器每帧
            // 遍历 240 个子项求和便宜得多。
            if (this.scrollPanel != null) this.scrollPanel.invalidateLayout();
            // 连续缩放（内置「播放器大小」）与离散跳变（窗口 resize）必须分开对待：
            // 前者面板本身正在十几帧里平滑逼近目标，卡片只要老老实实跟着网格走就是顺的；
            // 再叠一层补间会和面板运动打架，表现成抽搐与闪烁。
            // 判据是「这一步卡片宽变了多少」——连续缩放每步通常远小于 1L。
            // 例外是跨列：那一步的宽度变化可能很小，但整行卡片会换行，必须补一次。
            if (this.grid.lastStepDelta >= RESHAPE_MIN_STEP || this.grid.columnsChanged) {
                this.reshape.restart();
            } else {
                // 小步跟随：立刻收掉任何在跑的补间，卡片直接落在网格算好的位置上。
                this.reshape.finishImmediately();
            }
            // 记下「几何刚变过」：宽度停止变化的第一帧（下一行）要给在跑的补间一个快速收尾。
            this.reshapeAwaitingSettle = true;
        } else if (this.reshapeAwaitingSettle) {
            // resize 结束帧：几何不再变，若补间还在跑，把行程砍到只剩 30% 立刻收拢 ——
            // 否则 240ms 的尾巴会拖在已经静止的画面上，像卡片慢半拍才想起来归位。
            this.reshapeAwaitingSettle = false;
            this.reshape.settleSoon();
        }
        if (this.asyncContentSlot == null && this.scrollPanel != null) {
            double top = 0.0;
            if (this.directFeedHeader != null) {
                this.directFeedHeader.setPosition(PAGE_MARGIN, 0);
                top = this.directFeedHeader.getHeight();
            }
            if (promotion != null && fixedPlaylists == null) {
                top += promotion.place(PAGE_MARGIN, top, getWidth() - 2 * PAGE_MARGIN, getHeight() - top);
            }
            this.scrollPanel.setBounds(
                    PAGE_MARGIN,
                    top,
                    Math.max(1.0, this.getWidth() - PAGE_MARGIN * 2.0),
                    Math.max(1.0, this.getHeight() - top - CONTENT_BOTTOM_PADDING));
            // 每日推荐没到（或这个音源没有）时整块隐藏：隐藏的子项不进网格排版，也就不留一行空白。
            // 显隐由这里驱动 —— 被隐藏的控件自己的回调不再执行，没法把自己显示回来。
            if (this.dailyHero != null) {
                if (dailyHero.refresh()) NCMScreen.getInstance().invalidateTransitionContent();
                boolean hidden = !dailyHero.available();
                if (this.dailyHero.isHidden() != hidden) {
                    this.dailyHero.setHidden(hidden);
                    this.scrollPanel.invalidateLayout();
                }
            }
        }
    }

    private void initAsyncCardsShell() {
        this.getChildren().clear();
        this.cardsPanel = null;
        this.scrollPanel = null;
        this.pendingCards = null;
        this.pendingCardIndex = 0;
        this.directFeedHeader = null;
        this.dailyHero = null;
        this.trackMenu = new DropdownMenu();
        this.addChild(this.trackMenu);

        ScrollPanel gridScroll = new ScrollPanel();
        this.scrollPanel = gridScroll;
        this.cardsPanel = gridScroll;
        gridScroll.setScrollStrength(44);
        gridScroll.setSpacing(GRID_GAP)
                .setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL)
                .setIndexedVerticalLayout();
        gridScroll.setBeforeRenderCallback(() -> gridScroll.setMargin(0));

        HomeSections.Greeting header = new HomeSections.Greeting(
                gridScroll, greetingMotion,
                () -> this.asyncLoadedTitle != null ? this.asyncLoadedTitle : this.fixedRecommendationTitle,
                () -> this.asyncCardsLoading ? "正在获取…" : "",
                false);
        this.addChild(header);
        header.primeSize();

        this.asyncContentSlot = new SPlayerContentSlot();
        this.asyncContentSlot.stateWidget().deferSpinner();
        this.addChild(this.asyncContentSlot);
        this.asyncContentSlot.contentHost().addChild(gridScroll);
        this.asyncContentSlot.setBeforeRenderCallback(() -> {
            header.setPosition(PAGE_MARGIN, 0);
            double top = header.getHeight();
            this.asyncContentSlot.setBounds(
                    PAGE_MARGIN,
                    top,
                    Math.max(1.0, this.getWidth() - PAGE_MARGIN * 2.0),
                    Math.max(1.0, this.getHeight() - top - CONTENT_BOTTOM_PADDING));
        });

        this.startAsyncCardsLoad();
    }

    private void startAsyncCardsLoad() {
        if (this.asyncCardsLoader == null || this.asyncContentSlot == null) return;
        final long generation = ++this.asyncCardsGeneration;
        final long hostGeneration = NCMScreen.getInstance().getContentHostGeneration();
        this.asyncCardsLoading = true;
        this.asyncContentSlot.showLoading(null);
        MultiThreadingUtil.runAsync(() -> {
            AsyncCardsResult loaded = null;
            Throwable failure = null;
            try {
                loaded = this.asyncCardsLoader.get();
            } catch (Throwable throwable) {
                failure = throwable;
                System.err.println("[Music] 卡片页异步加载失败: " + throwable);
            }
            final AsyncCardsResult result = loaded;
            final Throwable error = failure;
            MultiThreadingUtil.runOnMainThread(() -> {
                NCMScreen screen = NCMScreen.getInstance();
                if (generation != this.asyncCardsGeneration
                        || hostGeneration != screen.getContentHostGeneration()
                        || !screen.isContentPanelActive(this)) {
                    if (generation == this.asyncCardsGeneration) resumeLoadOnReturn(() -> {
                        if (generation == this.asyncCardsGeneration) startAsyncCardsLoad();
                    });
                    return;
                }
                this.asyncCardsLoading = false;
                if (error != null) {
                    String detail = error.getMessage() == null || error.getMessage().trim().isEmpty()
                            ? error.getClass().getSimpleName() : error.getMessage().trim();
                    this.asyncContentSlot.showError(detail, this::startAsyncCardsLoad);
                    return;
                }
                if (result == null || result.playlists.isEmpty()) {
                    this.asyncContentSlot.showEmpty(this.asyncEmptyIcon, this.asyncEmptyMessage);
                    return;
                }
                this.asyncLoadedTitle = result.title;
                this.scrollPanel.getChildren().clear();
                this.displayedCardIds.clear();
                for (PlayList p : result.playlists) {
                    if (p != null) this.displayedCardIds.add(p.getId());
                }
                this.pendingCards = new ArrayList<>(result.playlists);
                this.pendingCardIndex = 0;
                this.pendingCardActions = result.cardActions;
                this.buildPendingCards();
                this.asyncContentSlot.showContent();
            });
        });
    }

    /** 攒着还没建完的卡片源（{@link #buildPendingCards} 每帧消耗一批）。 */
    private List<PlayList> pendingCards;
    /** 首页曲目行右键菜单的宿主；随 {@link #layout} 重建，占位布局里为 {@code null}。 */
    private DropdownMenu trackMenu;
    private int pendingCardIndex;
    private List<Music> pendingHomeTracks;
    private PlayList pendingHomeTrackPlaylist;
    private int pendingHomeTrackIndex;
    private Map<Long, Runnable> pendingCardActions = Collections.emptyMap();
    /** 这一批卡片最终挂到哪个网格上。网格本身在 {@link #layout} 里换新，所以每帧读它。 */
    private ScrollPanel cardsPanel;
    /**
     * 每次 {@link #layout} 递增。渐进发布用它认出「我铺的那一代布局还在不在」——
     * 中间用户换了来源、或数据重排过一次，旧的一批追加就该作废。
     */
    private volatile long layoutGeneration;
    /** 网格上现有卡片的歌单 id。追加时据此判重：渐进发布是累积快照，前后必然重叠。 */
    private final java.util.Set<Long> displayedCardIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 「推荐歌单 · N」那一行的文字。渐进追加后就地改数字，而不是重建整页。 */
    private volatile String recommendationsText;
    /** 直接曲目流时钉在列表上方的页头（网格模式下页头在网格里，这里是 null）。 */
    private LoaderPromotionCard promotion;

    public void releasePromotion() {
        if (promotion != null) promotion.release();
    }

    private HomeSections.Greeting directFeedHeader;
    private final PlayerEntrance greetingMotion = pageEntrance;

    @Override
    protected void restartHeading() {
        super.restartHeading();
        if (actionsMotion != null) actionsMotion.restart();
    }
    private PlayerEntrance actionsMotion;
    /** 每日推荐大卡：没有数据时从网格里隐藏，不留一行空白。 */
    private HomeSections.DailyHero dailyHero;

    /**
     * 每帧只构建一小批卡片。
     *
     * <p>与歌单页的 {@code PlaylistPanel#buildPendingMusicWidgets} 同一形状：真正昂贵的是
     * {@link PlaylistWidget} 及其子控件树的创建与首次布局，把它摊到渲染帧之间，避免首开、
     * 换源、数据到达这些时刻出现长帧。分批不影响入场观感 —— 进场号是卡片第一次被渲染时
     * 才向 {@link #revealQueue} 领的，分批只是让它们晚一两帧领号。</p>
     */
    private void buildPendingCards() {
        if (this.cardsPanel == null) return;
        if (this.pendingHomeTracks != null) {
            buildPendingRecommendationRows();
            return;
        }
        if (this.pendingCards == null) return;

        int total = this.pendingCards.size();
        int batchSize = com.muoniumplayer.core.screens.ncm.PlayerIslandTransition.needsFrameBudget()
                || !NCMScreen.getInstance().isContentLayoutReady() ? 1 : CARD_BUILD_BATCH;
        int end = Math.min(total, this.pendingCardIndex + batchSize);
        if (this.pendingCardIndex < end) {
            long startedAt = System.nanoTime();
            List<AbstractWidget<?>> batch = new ArrayList<>(end - this.pendingCardIndex);
            while (this.pendingCardIndex < end) {
                PlayList playList = this.pendingCards.get(this.pendingCardIndex++);
                if (playList == null) continue;
                PlaylistWidget card = new PlaylistWidget(playList,
                        this.pendingCardActions.get(playList.getId()), this.grid, this.reshape,
                        this.cardsPanel);
                card.setShouldOverrideMouseCursor(true);
                card.setEntranceAnimation(this.revealQueue);
                card.followHeading(actionsMotion);
                batch.add(card);
                if (System.nanoTime() - startedAt >= CARD_BUILD_BUDGET_NANOS) break;
            }
            this.cardsPanel.addChild(batch);
            // 子项数量变了，排版签名必须失效：否则容器会以为上一帧的排布仍然有效。
            this.cardsPanel.invalidateLayout();
            if (!batch.isEmpty()) NCMScreen.getInstance().invalidateTransitionContent();
        }

        if (this.pendingCardIndex >= total) {
            this.pendingCards = null;
            this.pendingCardActions = Collections.emptyMap();
        }
    }

    private void buildPendingRecommendationRows() {
        int total = this.pendingHomeTracks.size();
        int batchSize = com.muoniumplayer.core.screens.ncm.PlayerIslandTransition.needsFrameBudget()
                || !NCMScreen.getInstance().isContentLayoutReady() ? 1 : MUSIC_ROW_BUILD_BATCH;
        int end = Math.min(total, this.pendingHomeTrackIndex + batchSize);
        if (this.pendingHomeTrackIndex < end) {
            long startedAt = System.nanoTime();
            List<AbstractWidget<?>> batch = new ArrayList<>(end - this.pendingHomeTrackIndex);
            while (this.pendingHomeTrackIndex < end) {
                int index = this.pendingHomeTrackIndex++;
                MusicWidget row = new MusicWidget(this.pendingHomeTracks.get(index),
                        this.pendingHomeTrackPlaylist, index);
                row.setShouldOverrideMouseCursor(true);
                row.setEntranceAnimation(this.revealQueue);
                row.setContextMenuHost(this.trackMenu);
                batch.add(row);
                if (System.nanoTime() - startedAt >= MUSIC_ROW_BUILD_BUDGET_NANOS) break;
            }
            this.cardsPanel.addChild(batch);
            this.cardsPanel.invalidateLayout();
            if (!batch.isEmpty()) NCMScreen.getInstance().invalidateTransitionContent();
        }
        if (this.pendingHomeTrackIndex >= total) {
            this.pendingHomeTracks = null;
            this.pendingHomeTrackPlaylist = null;
        }
    }

    private static final int MUSIC_ROW_BUILD_BATCH = 16;
    private static final long MUSIC_ROW_BUILD_BUDGET_NANOS = 750_000L;

    private static PlayList singleTrackFeed(List<PlayList> playlists) {
        if (playlists == null || playlists.size() != 1) return null;
        PlayList candidate = playlists.get(0);
        if (candidate == null || candidate.musics == null || candidate.musics.isEmpty()) return null;
        String id = candidate.getPlatformPlaylistId();
        return "youtube-home-personal-fm".equals(id)
                || "spotify-for-you".equals(id)
                || "apple-home-personalized".equals(id)
                || "apple-home-chart".equals(id) ? candidate : null;
    }

    /** 数量与耗时双上限：冷字体/低配设备构建一张慢卡片后不继续挤占这一帧。 */
    private static final int CARD_BUILD_BATCH = 32;
    private static final long CARD_BUILD_BUDGET_NANOS = 750_000L;

    /** 卡片进场的错峰发号器，见 {@link PanelItemEntrance.RevealQueue}。 */
    private final PanelItemEntrance.RevealQueue revealQueue = PanelItemEntrance.RevealQueue.progressive();

    @Override
    public void onRender(double mouseX, double mouseY) {
        // No frame API is needed: the host calls the public pump, then may draw a cached page.
        if (!this.pumpedBeforeRender) pumpPendingUiInternal();
        this.pumpedBeforeRender = false;
        if (this.trackMenu != null) this.trackMenu.toFront(this);
        greetingMotion.advance();
        if (actionsMotion != null) actionsMotion.advance();
        this.revealQueue.beginFrame();
        this.revealQueue.setAnimationsSuppressed(this.scrollPanel != null && this.scrollPanel.isScrollActive());
        super.onRender(mouseX, mouseY);
    }
}

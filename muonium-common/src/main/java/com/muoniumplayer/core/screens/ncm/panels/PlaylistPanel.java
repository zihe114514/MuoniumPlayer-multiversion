package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.PlaybackPresentation;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.dto.User;
import com.muoniumplayer.core.ncm.netease.NeteaseLibrary;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.FontelloIcons;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.svg.AnimatedIcons;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.*;
import com.muoniumplayer.core.screens.ncm.CoverflowOverlay;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.PlaylistCoverHero;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.party.MpPartyClient;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * 歌单详情页。SPlayer 的 {@code Collection.vue}：页头（封面、标题、简介、操作栏 —— 往下滚会收起）
 * 固定在滚动区外面，下面是曲目列表。曲目行自己是本仓既定的一套样式，不随页头变。
 */
public class PlaylistPanel extends NCMPanel {

    public PlayList playList;
    /** 简洁页头（播放历史那一类「一列歌」的页面）的标题；{@code null} 表示带封面的歌单页头。 */
    private final String plainTitle;
    private final Supplier<PlayList> asyncPlaylistLoader;
    private final String asyncEmptyIcon;
    private final String asyncEmptyMessage;
    private long asyncLoadGeneration;
    private boolean asyncFailed;
    private String asyncErrorDetail;
    private SPlayerContentSlot contentSlot;
    private String searchQuery;

    public PlaylistPanel(PlayList playlist) {
        this(playlist, (String) null);
    }

    public PlaylistPanel setSearchQuery(String searchQuery) {
        this.searchQuery = searchQuery == null ? null : searchQuery.trim();
        return this;
    }

    public boolean isSearchResultsPage() {
        return this.searchQuery != null && !this.searchQuery.isEmpty()
                && this.playList != null && this.playList.isSearchResultList();
    }

    /** 切换音源后保留歌曲搜索结果页，并按新音源自动重新搜索同一关键词。 */
    public void reloadSearchForCurrentSource() {
        if (!this.isSearchResultsPage()) return;
        final String query = this.searchQuery;
        final NCMScreen screen = NCMScreen.getInstance();
        final MusicPlatform targetPlatform = MusicServices.getCurrentPlatform();
        if (this.playList.musics == null) {
            this.playList.musics = new CopyOnWriteArrayList<>();
        } else {
            this.playList.musics.clear();
        }
        this.playList.setPlatform(targetPlatform);
        this.playList.musicsQueried = true;
        this.playList.musicsLoaded = false;
        if (this.musicsPanel != null) {
            this.musicsPanel.replace(this.playList, List.of());
            this.musicsPanel.scrollToOffsetImmediately(0);
        }
        this.pendingMusicBuild = null;
        this.emptyMusicMessageAdded = false;
        this.musicsLoading = true;
        if (this.contentSlot != null) {
            this.contentSlot.showLoading(null);
        }
        final long generation = ++this.asyncLoadGeneration;
        final long hostGeneration = screen.getContentHostGeneration();
        final long ticket = screen.beginContentRequest();
        var identity = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.capture(targetPlatform);
        MultiThreadingUtil.runAsync(() -> {
            List<Music> search;
            try {
                search = CloudMusic.search(identity, query);
            } catch (RuntimeException failure) {
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (generation != asyncLoadGeneration || hostGeneration != screen.getContentHostGeneration()
                            || !screen.isContentPanelActive(this) || !screen.isContentRequestCurrent(ticket)) return;
                    musicsLoading = false;
                    contentSlot.showSearchError("搜索失败，请重试", this::reloadSearchForCurrentSource);
                });
                return;
            }
            MultiThreadingUtil.runOnMainThread(() -> {
                if (generation != this.asyncLoadGeneration
                        || hostGeneration != screen.getContentHostGeneration()
                        || !screen.isContentPanelActive(this)
                        || !screen.isContentRequestCurrent(ticket)
                        || MusicServices.getCurrentPlatform() != targetPlatform) {
                    if (generation == this.asyncLoadGeneration && !screen.isContentPanelActive(this)) {
                        resumeLoadOnReturn(() -> {
                            if (generation == this.asyncLoadGeneration) reloadSearchForCurrentSource();
                        });
                    }
                    return;
                }
                if (identity.invalidated()) {
                    reloadSearchForCurrentSource();
                    return;
                }
                this.playList.musics.clear();
                if (search != null) {
                    for (Music song : search) {
                        if (song != null && song.getSource() == null) song.setSource(targetPlatform);
                    }
                    this.playList.musics.addAll(search);
                }
                this.playList.musicsLoaded = true;
                this.deliverLoadedTracks(this.playList.musics, false);
            });
        });
    }

    /**
     * 兼容既有调用方。页面上原来右上角那枚「返回」已经随页头重做一起去掉：顶栏那枚后退键做的是
     * 同一件事，封面接力（{@link #handCoverBack}）走的也是它，所以这个开关不再影响画面。
     */
    public PlaylistPanel(PlayList playlist, boolean showBackButton) {
        this(playlist, (String) null);
    }

    /**
     * 供最近播放、每日推荐这类纯歌曲列表页使用：页头是 SPlayer {@code History.vue} 的两行简洁样式
     * （标题 + 歌曲数 / 操作栏），没有封面，也不随滚动折叠。
     */
    public PlaylistPanel(PlayList playlist, String plainTitle) {
        this(playlist, plainTitle, null, null, null);
    }

    private PlaylistPanel(PlayList playlist, String plainTitle,
                          Supplier<PlayList> asyncPlaylistLoader,
                          String asyncEmptyIcon, String asyncEmptyMessage) {
        this.playList = playlist;
        this.plainTitle = plainTitle;
        this.asyncPlaylistLoader = asyncPlaylistLoader;
        this.asyncEmptyIcon = asyncEmptyIcon;
        this.asyncEmptyMessage = asyncEmptyMessage;
    }

    /**
     * Distributed SPlayer async playlist shell: mounts the persistent header immediately on frame 0
     * and loads track data inside {@link SPlayerContentSlot} with a lightweight 150ms out-in fade.
     */
    public static PlaylistPanel async(String plainTitle, String emptyIcon, String emptyMessage,
                                      Supplier<PlayList> loader) {
        return new PlaylistPanel(emptyShellPlaylist(plainTitle), plainTitle, loader, emptyIcon, emptyMessage);
    }

    /** Immediate detail shell from an already known cover/title preview while tracks load async. */
    public static PlaylistPanel asyncPreview(PlayList previewPlaylist, String emptyIcon, String emptyMessage,
                                             Supplier<PlayList> loader) {
        return new PlaylistPanel(previewPlaylist, null, loader, emptyIcon, emptyMessage);
    }

    private static PlayList emptyShellPlaylist(String title) {
        PlayList shell = new PlayList(0L, title == null ? "" : title, "", 0, 0L, null, "", 0L);
        shell.setSearchMode(true);
        shell.setSearchResultList(true);
        return shell;
    }

    /**
     * 曲目行的进场错峰号。
     *
     * <p>号是在行<b>第一次被渲染</b>时领的，不是建页时发好的：{@code ScrollPanel} 不渲染视口外的行，
     * 建页就发号等于只有首屏那几行有动画，往下滚什么也看不见。这里只负责每帧把头一批重新计数，
     * 见 {@link PanelItemEntrance.RevealQueue}。</p>
     */
    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();

    private static final double TRACK_LIST_SIDE_INSET = MusicWidget.TRACK_LIST_SIDE_INSET;
    /** 批量操作栏的高度（SPlayer {@code h-10}）。 */
    private static final double BATCH_BAR_HEIGHT = SPlayerStyle.px(40);

    /** 页头操作栏按钮上的图标档（SPlayer {@code SButton} medium：{@code size-4.5}）。 */
    private static final double HEADER_BUTTON_ICON = SPlayerStyle.px(18);

    /** 左上角那张大封面。返回时要问它现在在屏幕上的哪儿，好把接力交回主页卡片。 */
    private RoundedImageWidget heroCover;
    /** 页头「…」的下拉菜单。它是本面板的<b>最后一个</b>子控件：打开时画在一切之上、也最先吃到点击。 */
    private DropdownMenu menu;
    /** 页头；批量操作栏要贴在它的下沿，所以不能只是 onInit 里的局部变量。 */
    private DetailHeader playlistHeader;
    /** 批量选择会话（页头「… → 批量管理」进入）；未激活时行按常规画。 */
    private TrackBatch trackBatch;
    /**
     * 批量操作栏。它的显隐由<b>本面板</b>每帧同步，不能写在它自己的渲染前回调里：
     * 框架对隐藏的子控件整段跳过（连渲染前回调也不跑），操作栏一旦把自己设成隐藏，
     * 就再也没有机会把自己翻回来 —— 点「批量管理」后它永远不出现。
     */
    private BatchBar batchBar;
    private float batchProgress;
    private float listReveal = 1f;
    private SPlayerSearchField playlistSearch;

    @Override
    public boolean dismissLocalAction() {
        if (trackBatch == null || !trackBatch.isActive()) return false;
        trackBatch.exit();
        return true;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (pendingMusicBuild != null && playList.staleAccount()) {
            asyncLoadGeneration++;
            pendingMusicBuild = null;
            musicsLoading = false;
            if (menu != null) menu.close();
            if (trackBatch != null) trackBatch.exit();
            if (musicsPanel != null) musicsPanel.replace(playList, List.of());
            if (contentSlot != null) contentSlot.showEmpty(SPlayerIcons.MUSIC, "账号已切换，请重新打开歌单");
        } else if (pendingMusicBuild != null && (playList.isLocalPlaylist() || playList.isMusicsLoaded() && !musicsLoading)
                && pendingMusicBuild.size() != loadedMusics().size()) refreshTracks();
        // 空状态是行建完之后才挂上来的，会排到菜单后面；每帧把菜单放回最后，它才永远盖在最上层。
        if (this.menu != null) this.menu.toFront(this);
        // 操作栏的显隐在这里同步（此刻在它的渲染之前）：它自己的渲染前回调对隐藏控件不会执行。
        if (this.playlistHeader != null && this.heroCover != null) {
            double arrival = NCMScreen.playlistArrival(this);
            this.playlistHeader.followCover(arrival);
            listReveal = DetailHeader.reveal(arrival, .16, .96);
        }
        if (this.batchBar != null) {
            boolean active = this.trackBatch != null && this.trackBatch.isActive();
            batchProgress = SPlayerStyle.approach(batchProgress, active ? 1f : 0f);
            this.batchBar.setHidden(!active);
            if (active) this.batchBar.setAlpha(DetailHeader.reveal(batchProgress, .65, 1));
        }
        this.revealQueue.beginFrame();
        this.revealQueue.setAnimationsSuppressed(this.musicsPanel != null && this.musicsPanel.isScrollActive());
        if (playlistSearch != null && playlistSearch.isFocused() && musicsPanel != null) musicsPanel.prepareSearch();
        this.autoScrollToPlayingIfNeeded();
        super.onRender(mouseX, mouseY);
    }

    /**
     * 返回时把这张大封面交给接力：起点就是它此刻在屏幕上的矩形，落点是主页里同一个歌单的那张卡片。
     *
     * <p>只在目标确实是主页时调用 —— 主页可能把这张卡片滚在视口外，那样没人认领落点，
     * {@code PlaylistCoverHero} 会在第一帧自己收手，退化成纯交叉位移。</p>
     */
    public void handCoverBack() {
        if (this.heroCover == null) return;
        // 视口传 null：详情页这张大封面直接挂在面板上，不在任何滚动容器里，永远全须全尾。
        PlaylistCoverHero.begin(this, null, this.playList, this.playList.getCoverLocation(),
                this.heroCover.getX(), this.heroCover.getY(),
                this.heroCover.getWidth(), this.heroCover.getRadius(), null);
    }

    private volatile boolean musicsLoading = true;

    @Override
    public boolean isContentLoading() {
        return this.musicsLoading;
    }

    private PlaylistViewport musicsPanel;
    /** Page snapshot used by the viewport factory, never a list of widget instances. */
    private List<Music> pendingMusicBuild;
    private String musicFilterText = "";
    private PlaylistSearchIndex.Sort sortOrder = PlaylistSearchIndex.Sort.ORIGINAL;
    private double restoreOffset = -1;
    private boolean emptyMusicMessageAdded;

    /**
     * 「定位到正在播放」：头部一枚 locate 按钮 + 打开页面时的一次自动滚。
     *
     * <p>按钮只在当前歌真的属于这张歌单时可见（按 {@link CloudMusic#playbackPresentation()} 的
     * 展示键比对，跨源替身也认）；点击把列表滚到那一行，行上本来就有 EQ 条与主题高亮，
     * 这里不再另做选中动画。</p>
     *
     * <p>视口高度就绪后按原始位置映射到当前筛选结果，页面生命周期只自动定位一次。</p>
     */
    private boolean autoScrolledToPlaying;

    @Override
    public void onInit() {
        // onInit 也会在账户元数据（包括云盘 ID）
        // 异步到达时被调用。使其具备幂等性，以便刷新时替换
        // 旧行，而不是在第一份之上再叠加第二份。
        this.getChildren().clear();
        this.asyncLoadGeneration++;
        this.asyncFailed = false;
        this.asyncErrorDetail = null;
        this.musicsLoading = true;
        this.musicsPanel = null;
        this.playlistSearch = null;
        this.playlistHeader = null;
        this.heroCover = null;
        batchProgress = 0f;
        listReveal = 1f;
        this.contentSlot = null;
        this.pendingMusicBuild = null;
        this.emptyMusicMessageAdded = false;

        final boolean searchLayout = this.playList.isSearchResultList() && this.plainTitle == null
                && this.asyncPlaylistLoader == null;
        // 搜索结果那一版布局没有页头（它是别的页面带进来的一列结果），列表从 18 起步。
        final DetailHeader header = searchLayout ? null : this.buildHeader();
        this.playlistHeader = header;

        Panel rwMusicsContainer = new Panel();
        final double bottomSafeInset = 8.0;

        this.addChild(rwMusicsContainer);

        rwMusicsContainer.setBeforeRenderCallback(() -> {
            // 让最后一个可见行与控制栏保持间距。嵌套的 ScrollPanel
            // 将歌曲行裁剪到这个缩小后的视口，而不是让文字贴边。
            // 带页头时读页头此刻的高度：它随折叠在两个档位之间连续变化，列表跟着让位。
            double offsetY = searchLayout ? 18.0 : header.height();
            // 批量模式的操作栏挤在页头与列表之间（SPlayer 把它做成列表的固定表头），列表跟着让位。
            offsetY += BATCH_BAR_HEIGHT * batchProgress;
            if (rwMusicsContainer.getWidgetAlpha() != listReveal) rwMusicsContainer.setAlpha(listReveal);
            rwMusicsContainer.setBounds(
                    Math.max(0.0, this.getWidth() - TRACK_LIST_SIDE_INSET * 2),
                    Math.max(0.0, this.getHeight() - offsetY - bottomSafeInset)
            );
            rwMusicsContainer.setPosition(TRACK_LIST_SIDE_INSET, offsetY);
        });

        this.contentSlot = new SPlayerContentSlot();
        this.contentSlot.stateWidget().deferSpinner();
        this.contentSlot.setBeforeRenderCallback(() -> this.contentSlot.setBounds(
                0, 0, Math.max(1.0, rwMusicsContainer.getWidth()), Math.max(1.0, rwMusicsContainer.getHeight())));
        rwMusicsContainer.addChild(this.contentSlot);

        final PlaylistViewport musicsPanel = new PlaylistViewport(revealQueue, this::createMusicRow);
        this.musicsPanel = musicsPanel;

        this.contentSlot.contentHost().addChild(musicsPanel);
        musicsPanel.setSpacing(0)
                .setUniformVerticalItemHeight(30.0);
        // 行与行挨着，就按<em>一块</em>玻璃收尾：这一组里每行登记自己的轮廓，画完子控件之后
        // 由一趟着色器按整张距离场画边（设置里「玻璃融合半径」推到十几才看得见变化，0 就是
        // 原来那样每行一圈）。为什么点名的这个容器而不是那一排行：融合必须括在<em>同一层裁剪</em>
        // 里，ScrollPanel 的 begin/endClip 正好就是那一层（见 AbstractWidget#renderWidget）。
        musicsPanel.setGlassFusion(GlassLook.Surface.PLAYER);

        musicsPanel.setBeforeRenderCallback(() -> musicsPanel.setMargin(0));
        if (header != null) header.watch(musicsPanel);

        // 列表右下角的浮动按钮（SPlayer SongList：回到顶部 + 定位到正在播放）。挂在内容槽内、
        // 排在滚动区之后，所以浮在行之上、随内容区一起淡入淡出。
        final FloatingListActions floating = new FloatingListActions(
                () -> {
                    if (this.musicsPanel != null) this.musicsPanel.scrollToOffsetImmediately(0);
                },
                this::scrollToPlayingTrack);
        this.contentSlot.contentHost().addChild(floating);
        floating.setBeforeRenderCallback(() -> {
            floating.setBounds(this.contentSlot.getWidth(), this.contentSlot.getHeight());
            floating.state(
                    this.musicsPanel != null
                            && this.musicsPanel.actualScrollOffset > FloatingListActions.SCROLL_TOP_THRESHOLD,
                    this.playlistContainsCurrentTrack());
        });

        // 菜单与批量会话必须在第一次建行之前就存在：行在构造时认领它们（setContextMenuHost /
        // setBatch），拿到 null 的行右键会退回「直接换源」、批量模式下点击会变成播放而不是勾选。
        // loadMusicsWithCallback 在有缓存时会在返回前就同步建行，所以这两个创建不能放在它后面。
        // 加入控件树的那一步仍留在 onInit 最后。
        this.menu = new DropdownMenu();
        this.trackBatch = new TrackBatch(this.playList);

        if (isSearchResultsPage() && !playList.isMusicsLoaded()) {
            this.contentSlot.showLoading(null);
            reloadSearchForCurrentSource();
        } else if (this.asyncPlaylistLoader != null) {
            this.contentSlot.showLoading(null);
            this.startAsyncPlaylistLoad();
        } else {
            final boolean cachedSync = this.playList.isMusicsLoaded();
            if (!cachedSync) {
                this.contentSlot.showLoading(null);
            }
            bindTracks(this.playList, cachedSync, this.asyncLoadGeneration);
        }

        // 批量操作栏在 onInit 里一次建好（进 / 出批量模式只切它的显隐），否则每次进入都要重建子控件。
        this.batchBar = new BatchBar(this.trackBatch);
        this.addChild(this.batchBar);

        // 菜单最后加：后加的子控件画在上层、也先收到点击。（实例在上面、建行之前就建好了。）
        this.addChild(this.menu);
    }

    private void startAsyncPlaylistLoad() {
        var source = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.current();
        final long generation = ++this.asyncLoadGeneration;
        final long hostGeneration = NCMScreen.getInstance().getContentHostGeneration();
        this.musicsLoading = true;
        this.asyncFailed = false;
        this.asyncErrorDetail = null;
        this.contentSlot.showLoading(null);
        MultiThreadingUtil.runAsync(() -> {
            PlayList loaded = null;
            Throwable error = null;
            try {
                loaded = this.asyncPlaylistLoader.get();
            } catch (Throwable throwable) {
                error = throwable;
                System.err.println("[Music] 歌单页异步加载失败: " + throwable);
            }
            final PlayList resolved = loaded;
            final Throwable failure = error;
            MultiThreadingUtil.runOnMainThread(() -> {
                NCMScreen screen = NCMScreen.getInstance();
                if (generation != this.asyncLoadGeneration
                        || hostGeneration != screen.getContentHostGeneration()
                        || !screen.isContentPanelActive(this)) {
                    if (generation == this.asyncLoadGeneration) resumeLoadOnReturn(() -> {
                        if (generation == this.asyncLoadGeneration) startAsyncPlaylistLoad();
                    });
                    return;
                }
                if (source.invalidated()) {
                    this.musicsLoading = false;
                    this.contentSlot.showEmpty(SPlayerIcons.MUSIC, "账号已切换，请重新打开歌单");
                    return;
                }
                if (failure != null) {
                    this.musicsLoading = false;
                    this.asyncFailed = true;
                    this.asyncErrorDetail = failure.getMessage() == null || failure.getMessage().trim().isEmpty()
                            ? failure.getClass().getSimpleName() : failure.getMessage().trim();
                    this.contentSlot.showError(this.asyncErrorDetail, this::startAsyncPlaylistLoad);
                    return;
                }
                if (resolved == null) {
                    this.musicsLoading = false;
                    this.contentSlot.showEmpty(this.asyncEmptyIcon, this.asyncEmptyMessage);
                    return;
                }
                this.playList = resolved;
                this.trackBatch.bindPlaylist(resolved);
                bindTracks(resolved, false, generation);
            });
        });
    }

    private void bindTracks(PlayList source, boolean snapImmediately, long generation) {
        NCMScreen screen = NCMScreen.getInstance();
        PageRequest request = new PageRequest(generation, screen.getContentHostGeneration());
        source.loadMusicsWithCallback(musics -> {
            if (source != this.playList) return;
            // 已缓存的同步首屏在挂入宿主前完成，异步返回必须还在当前页。
            switch (request.action(this.asyncLoadGeneration, screen.getContentHostGeneration(),
                    snapImmediately || screen.isContentPanelActive(this))) {
                case DROP -> { }
                case RELOAD -> resumeLoadOnReturn(() -> {
                    if (generation == this.asyncLoadGeneration && source == this.playList) {
                        bindTracks(source, false, generation);
                    }
                });
                case APPLY -> {
                    if (!source.isMusicsLoaded() && !source.isSearchMode() && !source.isLocalPlaylist()) {
                        musicsLoading = false;
                        if (source.hasPreview()) {
                            contentSlot.showContent();
                            DownloadDynamicIsland.showModelOperationResult("歌单",
                                    "其余曲目加载中断，可在更多菜单中重试", false);
                            return;
                        }
                        contentSlot.showError("歌单加载中断，请重试", () -> {
                            contentSlot.showLoading(null);
                            musicsLoading = true;
                            bindTracks(source, false, ++asyncLoadGeneration);
                        });
                    } else if (pendingMusicBuild != null && !pendingMusicBuild.isEmpty()
                            && musics.size() >= pendingMusicBuild.size() && musicsPanel != null) {
                        finishPreview(musics);
                    } else this.deliverLoadedTracks(musics, snapImmediately);
                }
            }
        }, preview -> {
            if (source == playList && request.action(asyncLoadGeneration, screen.getContentHostGeneration(),
                    screen.isContentPanelActive(this)) == PageRequest.Action.APPLY) {
                if (pendingMusicBuild == null) deliverLoadedTracks(preview, false);
            }
        });
    }

    private void finishPreview(List<Music> musics) {
        List<Music> next = new ArrayList<>(musics);
        int initial = pendingMusicBuild.size();
        if (next.size() < initial) {
            deliverLoadedTracks(musics, false);
            return;
        }
        for (int i = 0; i < initial; i++) {
            Music previous = pendingMusicBuild.get(i);
            if (!java.util.Objects.equals(previous.getStableKey(), next.get(i).getStableKey())) {
                deliverLoadedTracks(musics, false);
                return;
            }
            next.set(i, previous);
        }
        pendingMusicBuild = next;
        playingRowMusicCount = -1;
        musicsPanel.extend(next, sortOrder, musicFilterText);
        musicsLoading = false;
        contentSlot.showContent();
    }

    public void refreshTracks() {
        if ((!playList.isLocalPlaylist() && !playList.isMusicsLoaded()) || musicsPanel == null || pendingMusicBuild == null) {
            if (musicsPanel != null && pendingMusicBuild != null) restoreOffset = musicsPanel.actualScrollOffset;
            onInit();
            return;
        }
        menu.close();
        pendingMusicBuild = new ArrayList<>(loadedMusics());
        playingRowMusicCount = -1;
        musicsPanel.updateLocal(pendingMusicBuild, sortOrder, musicFilterText);
        emptyMusicMessageAdded = false;
        if (pendingMusicBuild.isEmpty()) addEmptyMusicMessage();
        else contentSlot.showContent();
    }

    private void deliverLoadedTracks(List<Music> musics, boolean snapImmediately) {
        this.emptyMusicMessageAdded = false;
        this.pendingMusicBuild = musics == null ? new ArrayList<>() : new ArrayList<>(musics);
        this.playingRowMusicCount = -1;
        this.revealQueue.restart();
        this.musicsLoading = false;
        this.buildPendingMusicWidgets();
        if (restoreOffset >= 0) {
            musicsPanel.actualScrollOffset = musicsPanel.targetScrollOffset = restoreOffset;
            restoreOffset = -1;
        }
        if (this.contentSlot == null || this.emptyMusicMessageAdded) return;
        if (snapImmediately) {
            this.contentSlot.snapToContent();
        } else {
            this.contentSlot.showContent();
        }
    }

    /**
     * SPlayer 的页头：{@link DetailHeader} 管布局与折叠，这里只把内容填进去。
     * 歌单是「封面 + 标题 + 简介 + 元信息 + 操作栏」那一档；纯歌曲列表（{@link #plainTitle} 非空）
     * 是没有封面的两行简洁档。操作栏（播放全部、收藏、「…」、搜索框）两档共用。
     */
    private DetailHeader buildHeader() {
        DetailHeader header = new DetailHeader().enterWith(pageEntrance);
        // 页头先于封面、按钮加进面板：它的布局每帧先跑，那些控件随后渲染时读到的就是这一帧的新位置。
        this.addChild(header);
        final boolean plain = this.plainTitle != null;

        if (plain) {
            header.title(() -> this.plainTitle)
                    .titleNote(() -> this.songCount() == 0 ? "" : "共 " + this.songCount() + " 首", SPlayerIcons.MUSIC);
        } else {
            RoundedImageWidget cover = new RoundedImageWidget(this.playList.getCoverLocation(), 0, 0, 0, 0);
            cover.fadeOnArrival(alpha -> SPlayerStyle.approach((float) alpha, 1f));
            cover.setLinearFilter(true);
            this.addChild(cover);
            this.heroCover = cover;
            this.bindDetailArtwork(cover);
            if (cardArtwork == null) this.loadCover();
            header.cover(cover, false)
                    .title(this.playList::getName)
                    .titleIcons(this.sourceIcon(), this.typeIcon())
                    .collapsible(new PlaylistFacts(() -> this.playList), PlaylistFacts.HEIGHT);
            cover.setBeforeRenderCallback(() -> {
                if (PlaylistCoverHero.consumeHandoff(this)) {
                    cover.setAlpha(1.0f);
                }
                // 每帧回报落点：接力封面要朝这里飞，而这一帧封面本身让位（纹理供给换成 null，
                // 控件照常跑回调），所以屏幕上任何时刻只有一张封面。页头每帧重设封面的位置与尺寸
                // （折叠动画里一直在变），落点跟着每帧走。
                PlaylistCoverHero.setTarget(this, this.playList, cover.getX(), cover.getY(),
                        cover.getWidth(), cover.getRadius(), null);
            });
            cover.setLocImg(() -> PlaylistCoverHero.coversYield(this) ? null
                    : cardArtwork != null ? cardArtwork : this.playList.getCoverLocation());
        }

        SPlayerButton btnPlay = SPlayerButton.pill(SPlayerIcons.PLAY, "播放全部", SPlayerButton.Variant.SECONDARY)
                .primaryTint(true)
                .iconSize(HEADER_BUTTON_ICON)
                .disabled(() -> this.songCount() == 0);
        this.addChild(btnPlay);
        header.action(btnPlay);
        btnPlay.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton == 0) {
                PlayList selected = this.playList;
                CloudMusic.currentPlaylistContext = selected.isSearchMode() ? null : selected;
                if (selected.hasPreview()) CloudMusic.playPlaylist(selected, 0);
                else selected.loadMusicsWithCallback(musics -> CloudMusic.play(musics, 0));
            }
            return true;
        });

        if (!plain) {
            SPlayerButton btnSubscribe = new SPlayerButton(() -> SPlayerIcons.HEART,
                    () -> this.playList.isSubscribed() ? "取消收藏" : "收藏", SPlayerButton.Variant.SECONDARY)
                    .iconSize(HEADER_BUTTON_ICON)
                    .solidIcon(this.playList::isSubscribed);
            // 没有可收藏的上游（本地单、别家平台的单子、自己的账号单）时整颗不出现，也不占位。
            btnSubscribe.setHidden(!this.canToggleSubscription());
            this.addChild(btnSubscribe);
            header.action(btnSubscribe);
            btnSubscribe.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                if (mouseButton != 0 || !this.canToggleSubscription()) {
                    return false;
                }
                if (!this.playList.isSubscribed()) {
                    setSubscription(true);
                    return true;
                }
                PlayList target = playList;
                var owner = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.capture(target.getPlatform());
                NCMScreen.getInstance().openConfirmation(
                        "取消收藏歌单？",
                        "取消后，该歌单将从“我的账号歌单”中移除。",
                        "取消收藏",
                        () -> { if (playList == target && !owner.invalidated()) setSubscription(false); }
                );
                return true;
            });
        }

        // 「…」：排进房间、Coverflow、重命名、删除歌单都收在这里。SPlayer 的页头只把「播放全部」
        // 「收藏」放在明面上，其余都在这颗按钮后面 —— 页头因此只有一排，窄窗口也放得下。
        SPlayerButton more = SPlayerButton.icon(SPlayerIcons.ELLIPSIS, SPlayerButton.Variant.SECONDARY)
                .iconSize(HEADER_BUTTON_ICON);
        if (playList != null && playList.isReadOnlySelection()) more.setHidden(true);
        this.addChild(more);
        header.action(more);
        more.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0) return true;
            this.menu.show(this::moreMenuItems, more);
            return true;
        });

        SPlayerSearchField search = new SPlayerSearchField();
        this.playlistSearch = search;
        search.setText(musicFilterText);
        this.addChild(search);
        header.search(search);
        search.setTextChangedCallback(text -> {
            this.musicFilterText = text == null ? "" : text;
            this.applyMusicFilter();
        });
        this.setOnKeyTypedCallback((character, keyCode) -> {
            if (KeyboardUtils.isKeyComboCtrl(keyCode, Keyboard.KEY_G)) {
                search.requestFocusSelectAll();
                return true;
            }
            return false;
        });
        return header;
    }

    /**
     * 页头「…」里的项，每次打开时现取：带条件的（排进房间、重命名、删除）此刻成立才列出来。
     * SPlayer 的 {@code moreMenuItems} 是一个随状态重算的 computed，这里是同一回事。
     */
    private List<DropdownMenu.Item> moreMenuItems() {
        List<DropdownMenu.Item> items = new ArrayList<>();
        if (playList.hasPreview() && !playList.musicsQueried) {
            items.add(DropdownMenu.Item.item(SPlayerIcons.REFRESH, "重试加载其余曲目",
                    () -> bindTracks(playList, false, ++asyncLoadGeneration)));
        }
        // SPlayer 的「批量管理」：进入后行首变成复选框，列表上方长出一条操作栏。
        items.add(DropdownMenu.Item.item(SPlayerIcons.CHECK_SQUARE, "批量管理", () -> {
            this.trackBatch.enter();
            this.menu.close();
        }));
        if (pendingMusicBuild != null && pendingMusicBuild.size() > 1) {
            var orders = PlaylistSearchIndex.Sort.values();
            DropdownMenu.Item[] options = new DropdownMenu.Item[orders.length];
            for (int i = 0; i < orders.length; i++) {
                var order = orders[i];
                String icon = switch (order) {
                    case ORIGINAL -> SPlayerIcons.SORT_ORIGINAL;
                    case REVERSE -> SPlayerIcons.SORT_REVERSE;
                    case NAME -> SPlayerIcons.SORT_NAME;
                    case DURATION -> SPlayerIcons.CLOCK;
                };
                options[i] = DropdownMenu.Item.item(order == sortOrder ? SPlayerIcons.CHECK : icon,
                        order.label, () -> {
                            if (sortOrder == order) return;
                            sortOrder = order;
                            musicsPanel.query(order, musicFilterText, true, () -> {});
                        });
            }
            items.add(DropdownMenu.Item.submenu(SPlayerIcons.LIST_MUSIC, "显示排序", options));
        }
        // 「排进房间」= 把这一整张单子挂到一起听的队列后面。它只在<b>真的在一间房间里、
        // 而且这台服务端认识这个功能</b>时才出现（频道里不出现：全服共用的房间不该被一个人
        // 倒进一百首）。
        //
        // 菜单项文字用「排进」而不是「播放」是有意的：它不会动正在播的那首歌，也不会插到别人
        // 前面 —— 说「播放」会让人以为按下去立刻换歌，而实际要到队列排空才听得见。
        if (MpPartyClient.playlistSupported()) {
            items.add(DropdownMenu.Item.item(SPlayerIcons.USERS, "排进房间", () -> {
                // 曲目没在手上的单子（导入单、没点开过的账号单）由 requestPlaylist 内部先去加载，
                // 加载回来再分帧发；这里不需要照抄「播放歌单」那一段 loadMusicsWithCallback。
                MpPartyClient.requestPlaylist(this.playList);
            }));
        }
        items.add(DropdownMenu.Item.item(SPlayerIcons.ALBUM, "Coverflow",
                () -> api.displayScreen(CoverflowOverlay.byPlaylist(this.playList))));
        boolean renamable = this.playList != null
                && (this.playList.isLocalPlaylist() || this.ownQishuiCloudPlaylist()
                || this.ownQQPlaylist() || this.ownBodianCloudPlaylist() || this.ownNeteasePlaylist());
        if (renamable) {
            // 本地单与汽水自建云歌单才配改名：名字是这张单在本机（或账号里）唯一的标识，
            // 收藏来的单子和虚拟单没有「自己的名字」可改。
            items.add(DropdownMenu.Item.item(SPlayerIcons.PENCIL, "重命名", () -> {
                if (this.ownQishuiCloudPlaylist()) {
                    NCMScreen.getInstance().openQishuiCloudPlaylistRename(this.playList);
                } else {
                    NCMScreen.getInstance().openPlaylistRename(this.playList);
                }
            }));
        }
        // 云端自建歌单才有删除：虚拟单、收藏单与别家歌单不配。
        if (this.ownNeteasePlaylist()) {
            // SPlayer 的「编辑歌单」= 改名 + 改简介。改名走同一张表单；简介单独一项，因为
            // 本项目的重命名表单只有一个输入框，硬塞第二个会让它在窄窗口下挤成一团。
            items.add(DropdownMenu.Item.item(SPlayerIcons.TYPE, "编辑简介",
                    () -> NCMScreen.getInstance().openPlaylistDescription(this.playList)));
        }
        if (this.ownQishuiCloudPlaylist() || this.ownQQPlaylist() || this.ownBodianCloudPlaylist()
                || this.ownNeteasePlaylist()) {
            items.add(DropdownMenu.Item.separated(SPlayerIcons.TRASH, "删除歌单", () ->
                    NCMScreen.getInstance().openConfirmation(
                            "删除云歌单？",
                            "「" + this.playList.getName() + "」将从你的账号中删除，客户端同步消失，不可恢复。",
                            "删除",
                            () -> MultiThreadingUtil.runAsync(() -> {
                                final boolean netease = this.ownNeteasePlaylist();
                                boolean qq = this.ownQQPlaylist();
                                boolean bodian = this.ownBodianCloudPlaylist();
                                boolean ok = netease
                                        ? NeteaseLibrary.deleteNeteasePlaylist(this.playList.getId()).isEmpty()
                                        : bodian
                                        ? com.muoniumplayer.core.ncm.bodian.BodianMusicService.deletePlaylist(
                                        this.playList.getPlatformPlaylistId())
                                        : qq ? MusicServices.QQ.deleteQQPlaylist(this.playList.getPlatformPlaylistId())
                                        : QishuiMusicService.deleteCloudPlaylist(this.playList.getPlatformPlaylistId());
                                MultiThreadingUtil.runOnMainThread(() -> {
                                    DownloadDynamicIsland.showModelOperationResult(netease ? "网易云歌单"
                                                    : bodian ? "波点音乐歌单"
                                                    : qq ? "QQ 音乐歌单" : "汽水云歌单",
                                            ok ? "已删除「" + this.playList.getName() + "」"
                                                    : "删除失败：上游未确认写入",
                                            ok);
                                    if (ok) {
                                        NCMScreen.getInstance().markDirty();
                                        NCMScreen.getInstance().setCurrentPanel(new HomePanel());
                                    }
                                });
                            }))));
        }
        return items;
    }

    /**
     * 批量操作栏（SPlayer {@code SongList} 批量模式表头的那一条）：
     * {@code [全选复选框] 已选 N 首 ┃ 反选 · 添加到播放列表 · 从歌单移除 ┃ 退出}。
     *
     * <p>规格照 SPlayer：{@code h-10 mx-3 pl-3 pr-3 text-sm}；全选是一枚复选框（全选 / 半选 / 全不选
     * 三态），动作按钮全是 {@code variant="ghost" size="small"}，没选中任何歌时 {@code opacity-40}。
     * 栏自己压一条与页面同色的底，把列表和页头隔开。</p>
     *
     * <p>SPlayer 这一条上还有「批量下载」与「添加到歌单」，本仓都做不了，所以不出：下载没有可接的
     * 单曲入口；「添加到歌单」的弹层只收单曲，没有批量入口。不留点了没反应的按钮。</p>
     *
     * <p>按钮每次点击时现读状态，不缓存：选择集每点一行就变，缓存的话按钮的可用态会慢一拍。</p>
     */
    private final class BatchBar extends Panel {
        private int lastCount = -1;
        private String countLabel;
        private float countReveal;
        private final TrackBatch batch;
        private final SPlayerButton invert;
        private final SPlayerButton playNext;
        private final SPlayerButton remove;
        private final SPlayerButton exit;
        /** 全选复选框的命中区：整块可点，比 16px 的方框本身大，才好点中。 */
        private final Panel selectAllBox = new Panel();
        private final SPlayerButton[] trailing;

        @Override
        protected boolean shouldClickChildren(double mouseX, double mouseY) {
            return batch.isActive() && getWidgetAlpha() > 0f && testHovered(mouseX, mouseY);
        }

        BatchBar(TrackBatch batch) {
            this.batch = batch;
            this.setClickable(false);
            this.invert = SPlayerButton.pill(SPlayerIcons.REFRESH, "反选", SPlayerButton.Variant.GHOST)
                    .iconSize(SPlayerStyle.px(14));
            this.playNext = SPlayerButton.pill(SPlayerIcons.LIST_MUSIC, "添加到播放列表", SPlayerButton.Variant.GHOST)
                    .iconSize(SPlayerStyle.px(14));
            this.remove = SPlayerButton.pill(SPlayerIcons.MINUS, "从歌单移除", SPlayerButton.Variant.GHOST)
                    .iconSize(SPlayerStyle.px(14));
            this.exit = SPlayerButton.pill(SPlayerIcons.CLOSE, "退出", SPlayerButton.Variant.GHOST)
                    .iconSize(SPlayerStyle.px(14));
            trailing = new SPlayerButton[]{remove, playNext, invert};
            // 复选框最后加：画在按钮之上，点击也最先归它。
            this.addChild(this.invert, this.playNext, this.remove, this.exit, this.selectAllBox);
            this.selectAllBox.setShouldOverrideMouseCursor(true);

            this.selectAllBox.setOnClickCallback((x, y, button) -> {
                if (button != 0) return true;
                this.batch.toggleAll(musicsPanel.visibleSongs());
                return true;
            });
            this.invert.setOnClickCallback((x, y, button) -> {
                if (button != 0) return true;
                this.batch.invert(musicsPanel.visibleSongs());
                return true;
            });
            this.playNext.setOnClickCallback((x, y, button) -> {
                if (button != 0) return true;
                this.batch.playNext(PlaylistPanel.this.loadedMusics());
                return true;
            });
            this.remove.setOnClickCallback((x, y, button) -> {
                if (button != 0 || !this.batch.canRemove()) return true;
                NCMScreen.getInstance().openConfirmation("从歌单移除？",
                        "将把选中的 " + this.batch.size() + " 首从「" + PlaylistPanel.this.playList.getName() + "」移除。",
                        "移除", () -> this.batch.remove(PlaylistPanel.this.loadedMusics(),
                                (message, success) -> DownloadDynamicIsland.showModelOperationResult(
                                        "批量操作", message, success)));
                return true;
            });
            this.exit.setOnClickCallback((x, y, button) -> {
                if (button != 0) return true;
                this.batch.exit();
                return true;
            });

            this.setBeforeRenderCallback(() -> {
                // 显隐由 PlaylistPanel#onRender 每帧同步（隐藏控件的这个回调不会被框架执行，
                // 在这里 setHidden 会把自己锁死在隐藏态）。走到这里说明操作栏此刻可见。
                // 贴在页头下沿（搜索结果页没有页头，从 18 起），与列表容器让出的位置是同一个数。
                double top = PlaylistPanel.this.playlistHeader == null ? 18.0 : PlaylistPanel.this.playlistHeader.height();
                this.setBounds(PlaylistPanel.this.getWidth(), BATCH_BAR_HEIGHT * batchProgress);
                this.setPosition(0, top);
                int total = musicsPanel.uniformRowCount();
                boolean any = !this.batch.isEmpty();
                // 全选与逐行复选框共用列中心，点击区比方框更宽。
                double hitSize = SPlayerStyle.px(28);
                double inset = TRACK_LIST_SIDE_INSET + MusicWidget.TRACK_INDEX_CENTER - hitSize * .5;
                this.selectAllBox.setBounds(inset, (this.getHeight() - hitSize) * .5, hitSize, hitSize);
                this.selectAllBox.setHidden(total == 0);
                double buttonHeight = SPlayerStyle.px(28);
                double buttonY = (this.getHeight() - buttonHeight) * .5;
                // 这张单不能删歌（收藏来的单子、虚拟单）时整颗不出现，不留一个点了没反应的入口。
                this.remove.setHidden(!this.batch.canRemove());
                this.invert.setHidden(total == 0);
                this.playNext.setHidden(total == 0);
                this.invert.disabled(() -> musicsPanel.uniformRowCount() == 0);
                this.playNext.disabled(() -> !any);
                this.remove.disabled(() -> !any);
                // 右侧动作从右往左排；「退出」与前面那组之间留一条竖线的位置（SDivider）。
                double right = this.getWidth() - TRACK_LIST_SIDE_INSET - SPlayerStyle.px(12);
                this.exit.setBounds(right - this.exit.preferredWidth(buttonHeight), buttonY,
                        this.exit.preferredWidth(buttonHeight), buttonHeight);
                right = this.exit.getRelativeX() - SPlayerStyle.px(8) - SPlayerStyle.px(1) - SPlayerStyle.px(8);
                for (SPlayerButton button : trailing) {
                    if (button.isHidden()) continue;
                    double width = button.preferredWidth(buttonHeight);
                    button.setBounds(right - width, buttonY, width, buttonHeight);
                    right = button.getRelativeX() - SPlayerStyle.px(4);
                }
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            // 铺一条与页面同色的底：把页头和列表隔开，第一行不再读起来像压在操作栏上。
            SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), 0,
                    SPlayerStyle.a(SPlayerStyle.surface(), 1.0, alpha));
            int total = musicsPanel.uniformRowCount();
            if (total == 0) return;
            int selected = this.batch.size();
            double centerY = this.getY() + this.getHeight() * .5;
            double centerX = this.selectAllBox.getX() + this.selectAllBox.getWidth() * .5;
            // SCheckbox small：16px、rounded-[5px]；选中或半选时主色实心，否则 on-surface/35 描边。
            double box = SPlayerStyle.px(16);
            double left = centerX - box * .5;
            double top = centerY - box * .5;
            if (selected > 0) {
                SPlayerStyle.fill(left, top, box, box, SPlayerStyle.px(5),
                        SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
                SPlayerIcons.draw(selected >= total ? SPlayerIcons.CHECK : SPlayerIcons.MINUS, centerX, centerY,
                        SPlayerStyle.px(12), SPlayerStyle.a(SPlayerStyle.onPrimary(), 1.0, alpha));
            } else {
                SPlayerStyle.stroke(left, top, box, box, SPlayerStyle.px(5), SPlayerStyle.px(1),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .35, alpha));
            }
            // 「已选 N 首」：text-on-surface-variant；可用宽度到最左边那颗动作按钮为止，放不下就截断。
            double textX = this.getX() + TRACK_LIST_SIDE_INSET + MusicWidget.TRACK_ROW_COVER_LEFT_INSET;
            if (selected != lastCount) {
                countReveal = lastCount < 0 ? 1f : .55f;
                lastCount = selected;
                countLabel = selected > 0 ? "已选 " + selected + " 首" : "未选择";
            }
            countReveal = SPlayerStyle.approach(countReveal, 1f);
            SPlayerStyle.text(SPlayerStyle.textSm(false), countLabel, textX, centerY,
                    Math.max(1.0, this.invert.getX() - SPlayerStyle.px(8) - textX),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), countReveal, alpha));
        }
    }

    /** 此刻这张单手上的全部曲目；还没到手上时为空列表。批量操作的对象就是它。 */
    private List<Music> loadedMusics() {
        // 直接读字段而不是 getMusics()：后者在未加载时会顺带发起一次网络请求，不能放进每帧的布局里。
        if (playList == null || playList.staleAccount()) return List.of();
        List<Music> loaded = playList.musics;
        return loaded == null ? List.of() : loaded;
    }

    /** 标题旁那组小图标的第一枚：这张单来自本地盘还是在线音源（SPlayer：hard-drive / globe-2）。 */
    private String sourceIcon() {
        return this.playList.isLocalPlaylist() ? SPlayerIcons.HARD_DRIVE : SPlayerIcons.GLOBE_2;
    }

    /** 第二枚：它是哪一类（SPlayer：碟片 / 列表 / 电台 / 云）。 */
    private String typeIcon() {
        if (this.playList.isLocalPlaylist()) return SPlayerIcons.FOLDER;
        String platformId = this.playList.getPlatformPlaylistId();
        if (this.playList.isPersonalFm() || (platformId != null && platformId.startsWith("radio:"))) {
            return SPlayerIcons.RADIO;
        }
        return SPlayerIcons.LIST_MUSIC;
    }

    /** 这张单此刻手上有几首歌。曲目还没到手上就是 0（SPlayer：{@code tracks.length}）。 */
    private int songCount() {
        List<Music> musics = this.playList == null ? null : this.playList.playableTracks();
        return musics == null ? 0 : musics.size();
    }

    /**
     * 列表末尾补一行空白：给右下角那两枚浮动按钮让位（SPlayer 给列表留了 80px 的底边距），
     * 否则滚到底时最后一行右端的时长和操作图标会被钮压住。它不是歌曲行，筛选、定位、行号都不认它。
     */
    private void addListTailSpacer() {
        this.musicsPanel.reserveTail();
    }

    /** Publish the entire scroll range now. Only layout requests actual row widgets. */
    private void buildPendingMusicWidgets() {
        if (musicsPanel == null || pendingMusicBuild == null) return;
        musicsPanel.replace(playList, pendingMusicBuild);
        int total = pendingMusicBuild.size();
        if (total == 0 && isSearchResultsPage()) {
            emptyMusicMessageAdded = true;
            contentSlot.showSearchEmpty();
        } else if (total == 0 && (playList.isLocalPlaylist() || asyncPlaylistLoader != null)) {
            addEmptyMusicMessage();
        } else if (total > 0) {
            addListTailSpacer();
            if (sortOrder != PlaylistSearchIndex.Sort.ORIGINAL) musicsPanel.query(sortOrder, musicFilterText, true, () -> {});
            else applyMusicFilter();
        } else {
            emptyMusicMessageAdded = true;
            contentSlot.showEmpty(SPlayerIcons.MUSIC, "这张歌单暂时没有可用曲目");
        }
    }

    private MusicWidget createMusicRow(int index) {
        MusicWidget row = new MusicWidget(this.pendingMusicBuild.get(index), this.playList, index,
                MusicWidget.RowLayout.COMPACT);
        row.setShouldOverrideMouseCursor(true);
        row.setContextMenuHost(menu);
        row.setBatch(trackBatch);
        return row;
    }

    private void addEmptyMusicMessage() {
        if (this.emptyMusicMessageAdded || this.musicsPanel == null) return;
        this.emptyMusicMessageAdded = true;
        if (this.contentSlot != null) {
            if (this.asyncPlaylistLoader != null && !this.playList.isLocalPlaylist()) {
                this.contentSlot.showEmpty(this.asyncEmptyIcon, this.asyncEmptyMessage);
            } else {
                this.contentSlot.showEmpty(SPlayerIcons.MUSIC,
                        "这张单还是空的 · 到任意列表点歌曲行右侧的「＋」，选它就能收进来");
            }
            return;
        }
        PanelStateWidget empty = PanelStateWidget.cover(this, this.musicsPanel);
        empty.empty(SPlayerIcons.MUSIC, "这张单还是空的 · 到任意列表点歌曲行右侧的「＋」，选它就能收进来");
    }

    private void applyMusicFilter() {
        PlaylistViewport viewport = musicsPanel;
        if (viewport != null) viewport.query(sortOrder, musicFilterText, false, () -> {
            if (viewport == musicsPanel && trackBatch != null && trackBatch.isActive() && !trackBatch.isEmpty())
                trackBatch.retainVisible(viewport.visibleSongs());
        });
    }

    static boolean matchesMusicFilter(Music music, String filter) {
        if (music == null || filter == null || filter.isEmpty()) return true;
        String name = music.getName() == null ? "" : music.getName().toLowerCase();
        String translated = music.getTranslatedNames() == null ? "" : music.getTranslatedNames().toLowerCase();
        if (name.contains(filter) || translated.contains(filter)) return true;
        if (music.getArtists() != null && music.getArtists().stream()
                .anyMatch(artist -> artist != null && artist.getName() != null
                        && artist.getName().toLowerCase().contains(filter))) {
            return true;
        }
        return music.getAlbum() != null && music.getAlbum().getName() != null
                && music.getAlbum().getName().toLowerCase().contains(filter);
    }

    /**
     * 仅外部网易云歌单支持订阅/取消订阅开关。
     * 当前账号创建的歌单本身已属于“我的歌单”，
     * 因此在那里显示“取消收藏”既具误导性又无实际作用。
     */
    private void setSubscription(boolean desired) {
        PlayList target = playList;
        if (!canToggleSubscription() || target.isSubscribed() == desired) return;
        var change = com.muoniumplayer.core.ncm.music.library.PlaylistChanges.begin(target, null);
        if (change == null) return;
        target.setSubscribed(desired);
        MultiThreadingUtil.runAsync(() -> {
            boolean saved = false;
            try {
                saved = change.current() && com.muoniumplayer.core.ncm.music.library.PlaylistService
                        .changeSubscription(target, desired);
            } finally {
                boolean confirmed = saved;
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!change.finish(confirmed, desired)) return;
                    if (confirmed) CloudMusic.notifyLibraryChanged();
                    else {
                        target.setSubscribed(!desired);
                        if (NCMScreen.getInstance().getCurrentPanel() == this) {
                            com.muoniumplayer.core.rendering.DownloadDynamicIsland.showModelOperationResult(
                                    "收藏歌单", "服务端未确认变更，已恢复原状态", false);
                        }
                    }
                });
            }
        });
    }

    private boolean canToggleSubscription() {
        if (playList == null || playList.staleAccount()) return false;
        // 本地单没有「收藏」这个动作可以对上游做：它的 platform 字段顶着 NETEASE（那只是它被造出来时
        // 所处的世界），拿一个负数 id 去调 /weapi/playlist/subscribe 是一次发给网易云的垃圾写请求。
        if (playList.isLocalPlaylist()) return false;
        if (playList.getPlatform() == MusicPlatform.KUGOU) {
            // 酷狗要登录才能收藏；而且「自己的歌单」不该显示收藏按钮——那边收藏会复制一份新歌单，
            // 点自己的歌单复制它没有意义。用户歌单在 platformPlaylistId 里带 #listid，用这个区分。
            return KuGouMusicService.isLoggedIn()
                    && KuGouMusicService.listIdOf(playList.getPlatformPlaylistId()).isEmpty();
        }
        if (playList.getPlatform() == MusicPlatform.BODIAN) {
            return MusicServices.isLoggedIn(MusicPlatform.BODIAN)
                    && !ownBodianCloudPlaylist();
        }
        if (playList.getPlatform() != MusicPlatform.NETEASE) {
            return false;
        }
        User creator = playList.getCreator();
        User currentUser = CloudMusic.profile;
        return creator == null || currentUser == null || creator.getId() != currentUser.getId();
    }

    /**
     * 打开的这张是不是<b>汽水自建云歌单</b>（acct: 前缀）：只有这类单子能改名、能删除、
     * 行内能移除歌曲。每日推荐（qsdaily:）与电台（radio:）是虚拟单，收藏歌单来自别人，
     * 都没有这些写权限。
     */
    private boolean ownQishuiCloudPlaylist() {
        return playList != null
                && playList.getPlatform() == MusicPlatform.QISHUI
                && playList.getPlatformPlaylistId() != null
                && playList.getPlatformPlaylistId().startsWith("acct:");
    }

    private boolean ownQQPlaylist() {
        return playList != null
                && playList.getPlatform() == MusicPlatform.QQ
                && playList.getPlatformPlaylistId() != null
                && playList.getPlatformPlaylistId().matches("[1-9][0-9]{0,18}")
                && MusicServices.isLoggedIn(MusicPlatform.QQ);
    }

    private boolean ownBodianCloudPlaylist() {
        return playList != null
                && playList.getPlatform() == MusicPlatform.BODIAN
                && playList.getPlatformPlaylistId() != null
                && playList.getPlatformPlaylistId().startsWith("pl-5-")
                && !BodianMusicService.isVirtualPlaylistId(playList.getPlatformPlaylistId())
                && MusicServices.isLoggedIn(MusicPlatform.BODIAN);
    }

    /**
     * 这是不是当前网易云账号<b>自己建的、且不是「我喜欢的音乐」</b>的歌单。
     *
     * <p>红心歌单是账号歌单里第一张自建单（接口约定，侧栏与心动模式都按这个认）。它不能改名或
     * 删除——删了它红心就没了地方落，SPlayer 同样把它排除在歌单管理之外（{@code isCreated && !isLiked}）。</p>
     */
    private boolean ownNeteasePlaylist() {
        PlayList list = this.playList;
        if (list == null || list.isLocalPlaylist() || list.getPlatform() != MusicPlatform.NETEASE
                || list.isSubscribed()) {
            return false;
        }
        if (CloudMusic.profile == null || list.getCreator() == null
                || list.getCreator().getId() != CloudMusic.profile.getId()) {
            return false;
        }
        // 红心单的识别口径只有一份，在 MusicServices 里（侧栏固定栏目、心动模式用的也是它）。
        return list.getId() != NeteaseLibrary.likedNeteasePlaylistId();
    }

    private void loadCover() {
        String coverUrl = this.playList.getCoverUrl();
        if (coverUrl == null || coverUrl.trim().isEmpty()) {
            return;
        }

        TextureManager textureManager = TextureManager.getInstance();
        Location coverLoc = this.playList.getCoverLocation();
        if (textureManager.getTexture(coverLoc) != null) {
            return;
        }

        String secureUrl = coverUrl.replace("http://", "https://");
        String requestUrl = this.playList.getPlatform() == MusicPlatform.QQ
                ? secureUrl
                : secureUrl + "?param=256y256";
        Textures.downloadTextureAndLoadAsync(requestUrl, coverLoc);
    }

    // ─────────────────────────── 定位到正在播放 ───────────────────────────

    /**
     * 当前展示曲目是否属于这张歌单。判据与行高亮完全同一条：
     * {@link CloudMusic#playbackPresentation()} 的展示键（含跨源替身），保证「按钮出现了」
     * 与「滚过去真的有一行在亮」永远一致——按钮消失而 EQ 条还亮着（或反过来）都是骗局。
     */
    private List<Music> playingRowMusics;
    private int playingRowMusicCount = -1;
    private String playingRowDisplayKey = "";
    private String playingRowPeerKey = "";
    private int cachedPlayingRow = -1;

    private boolean playlistContainsCurrentTrack() {
        return musicsPanel != null && musicsPanel.rowOf(playingRowOffset()) >= 0;
    }

    /** 定位按钮：把当前播放那行滚进视口并多留一点余量，让它不被列表上下沿贴边裁掉。 */
    private void scrollToPlayingTrack() {
        if (this.musicsPanel == null) return;
        int row = musicsPanel.rowOf(playingRowOffset());
        if (row < 0) return;
        double offset = row * 30.0;
        double viewport = this.musicsPanel.getHeight();
        if (viewport > 0) {
            offset = Math.max(0.0, offset - viewport * .5 + 15.0);
        }
        this.musicsPanel.scrollToOffsetImmediately(offset);
    }

    /** 当前展示曲目在本歌单里的行号；不在本单返回 -1。 */
    private int playingRowOffset() {
        PlaybackPresentation presentation = CloudMusic.playbackPresentation();
        String displayKey = presentation.displayKey();
        String peerKey = presentation.displayTrack == null ? "" : presentation.displayTrack.getCrossSourcePeerKey();
        List<Music> musics = playList.playableTracks();
        int count = musics == null ? 0 : musics.size();
        boolean unchanged = this.playingRowMusics == musics && this.playingRowMusicCount == count
                && this.playingRowDisplayKey.equals(displayKey) && this.playingRowPeerKey.equals(peerKey);
        if (unchanged && (this.cachedPlayingRow < 0
                || (this.cachedPlayingRow < count && presentation.isSelected(musics.get(this.cachedPlayingRow))))) {
            return this.cachedPlayingRow;
        }
        this.playingRowMusics = musics;
        this.playingRowMusicCount = count;
        this.playingRowDisplayKey = displayKey;
        this.playingRowPeerKey = peerKey;
        this.cachedPlayingRow = -1;
        if (displayKey.isEmpty()) return -1;
        for (int i = 0; i < count; i++) {
            if (presentation.isSelected(musics.get(i))) {
                this.cachedPlayingRow = i;
                break;
            }
        }
        return this.cachedPlayingRow;
    }

    /**
     * 视口尺寸和歌曲数据就绪后自动定位一次，不等待目标行实例化。
     */
    private void autoScrollToPlayingIfNeeded() {
        if (this.autoScrolledToPlaying || pendingMusicBuild == null || pendingMusicBuild.isEmpty()) return;
        if (this.musicsPanel == null || this.musicsPanel.getHeight() <= 1.0) return;
        // 只认「这张单就是当前队列的来源」：正在放的是搜索队列/别的歌单时，打开这张单不滚。
        PlayList context = CloudMusic.currentPlaylistContext;
        boolean fromThisList = context != null && context == this.playList;
        this.autoScrolledToPlaying = true;   // 无论结论如何都只判一次，别每帧白扫
        if (!fromThisList) return;
        if (playingRowOffset() < 0) return;
        scrollToPlayingTrack();
    }

}

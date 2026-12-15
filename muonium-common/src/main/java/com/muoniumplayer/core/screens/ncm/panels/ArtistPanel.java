package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.ArtistCatalogService.ArtistAlbum;
import com.muoniumplayer.core.ncm.music.ArtistCatalogService.ArtistPage;
import com.muoniumplayer.core.ncm.music.ArtistCatalogService.ArtistRef;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.PlaybackPresentation;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.PlaylistCoverHero;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.render.skija.SkijaClip;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 歌手详情页。SPlayer 的 {@code Artist.vue}：圆形头像的页头（名字、一行带图标的统计、操作栏、
 * 「歌曲 / 专辑」两栏 Tab），往下滚页头收起；下面是歌曲列表，或者一张专辑网格。
 *
 * <p>页头是 {@link DetailHeader}（与歌单详情同一套，只是头像换成圆形、多一排 Tab、信息列多 4px 内边距）。
 * 头像、名字、歌曲数在数据回来之前就先用搜索结果带来的那一份画出来，列表区同时显示加载态 ——
 * 不用等接口回包才看见页面。</p>
 *
 * <p>歌曲行是本仓既定的一套 {@link MusicWidget}，不随页头变。往下滚到底自动接下一页
 * （SPlayer 的 {@code @reach-bottom}），底部一行页脚是「加载中」或「没有更多了 ~」。</p>
 *
 * <p>「收藏歌手」与「…」里的「批量管理」没有接：数据层没有对应接口，也就不放这两颗按钮。</p>
 */
public final class ArtistPanel extends NCMPanel {
    /** 列表与页面两边的距离；专辑网格的 {@code padding-x}（20px）由行容器再各让 8px 凑出来。 */
    private static final double LIST_SIDE = SPlayerStyle.px(12);
    private static final double GRID_EXTRA_SIDE = SPlayerStyle.px(8);
    /** SPlayer {@code CoverList}：{@code minSize 140}、{@code gap 20}、信息区预算 {@code INFO_HEIGHT 76}。 */
    private static final double GRID_MIN_CARD = SPlayerStyle.px(140);
    private static final double GRID_GAP = SPlayerStyle.px(20);
    private static final double GRID_INFO_HEIGHT = SPlayerStyle.px(76);
    /** 列表末尾的留白：容得下右下角的浮动按钮（40px）加它离底边的 20px。 */
    private static final double TAIL_PADDING = SPlayerStyle.px(72);
    /** 歌曲行之间 {@code 3px}（沿用本仓这一列原有的间距）。 */
    private static final double SONG_GAP = SPlayerStyle.px(3);
    private static final double SONG_ROW_HEIGHT = 30.0;
    /** 页头操作栏按钮上的图标档（SPlayer {@code SButton} medium：{@code size-4.5}）。 */
    private static final double HEADER_BUTTON_ICON = SPlayerStyle.px(18);

    private final ArtistRef requestedArtist;
    private DetailHeader header;
    private SPlayerTabs tabs;
    private SPlayerButton playAll;
    private SPlayerSearchField search;
    private Panel listHost;
    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();
    private ScrollPanel list;
    private FloatingListActions floating;
    private PanelStateWidget state;
    private FooterRow footer;
    private Panel tailSpacer;
    /** 歌曲行右键菜单的宿主；是本面板最后一个子控件，所以盖在列表之上、最先吃到点击。 */
    private DropdownMenu trackMenu;

    private ArtistPage page;
    /** 给歌曲行用的虚拟歌单：歌曲追加进来时跟着换，行的序号与点击都认它。 */
    private PlayList songList;
    private String filterText = "";
    private boolean showAlbums;
    private boolean loading;
    private boolean loadingMore;
    /** 触底加载失败过一次：不再自动重试，等用户滚离底部再给机会。 */
    private boolean loadMoreFailed;
    private long requestGeneration;
    private String failure;
    /** 上次排专辑网格时用的视口宽；变了就重排（列数跟着变）。 */
    private double gridViewport = -1.0;

    public ArtistPanel(ArtistRef artist) {
        this.requestedArtist = artist;
    }

    @Override
    public void onInit() {
        if (this.requestedArtist == null) return;
        this.getChildren().clear();
        this.page = null;
        this.songList = null;
        this.filterText = "";
        this.showAlbums = false;
        this.loading = false;
        this.loadingMore = false;
        this.loadMoreFailed = false;
        songsOffset = albumsOffset = 0;
        this.failure = null;
        this.gridViewport = -1.0;
        this.footer = null;
        this.tailSpacer = null;
        this.trackMenu = new DropdownMenu();

        this.header = new DetailHeader().artistStyle();
        this.addChild(this.header);

        // 头像先用搜索结果带来的那一张：数据回来之前页头就是齐的。
        Location avatarLocation = cardArtwork != null ? cardArtwork : imageLocation(this.requestedArtist.platform, this.requestedArtist.id,
                this.requestedArtist.cover);
        RoundedImageWidget avatar = new RoundedImageWidget(() -> PlaylistCoverHero.coversYield(this)
                ? null : avatarLocation, 0, 0, 0, 0);
        bindDetailArtwork(avatar);
        avatar.setBeforeRenderCallback(() -> {
            if (PlaylistCoverHero.consumeHandoff(this)) avatar.setAlpha(1f);
            PlaylistCoverHero.setTarget(this, requestedArtist, avatar.getX(), avatar.getY(), avatar.getWidth(),
                    avatar.getRadius(), null);
        });
        avatar.fadeIn();
        avatar.setLinearFilter(true);
        this.addChild(avatar);
        this.header.cover(avatar, true)
                .title(() -> this.artist().name)
                .collapsible(new ArtistFacts(), ArtistFacts.HEIGHT);

        this.playAll = SPlayerButton.pill(SPlayerIcons.PLAY, "播放全部", SPlayerButton.Variant.SECONDARY)
                .primaryTint(true)
                .iconSize(HEADER_BUTTON_ICON)
                .disabled(() -> this.showAlbums || this.songCount() == 0);
        this.addChild(this.playAll);
        this.header.action(this.playAll);
        this.playAll.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0 || this.showAlbums || this.songCount() == 0) return true;
            CloudMusic.currentPlaylistContext = null;
            CloudMusic.play(new ArrayList<>(this.page.songs), 0);
            return true;
        });

        this.search = new SPlayerSearchField();
        this.addChild(this.search);
        this.header.search(this.search);
        this.search.setTextChangedCallback(text -> {
            this.filterText = text == null ? "" : text.trim().toLowerCase();
            this.applyFilter();
        });

        this.tabs = new SPlayerTabs().onSelect(index -> this.switchTab(index == 1));
        this.addChild(this.tabs);
        this.header.tabs(this.tabs);
        // 菜单最后加：后加的子控件画在上层、也先收到点击（onRender 每帧再确认它仍在最上）。
        this.addChild(this.trackMenu);

        this.listHost = new Panel();
        this.addChild(this.listHost);
        this.listHost.setBeforeRenderCallback(() -> {
            double top = this.header.height();
            this.listHost.setBounds(0, top, this.getWidth(), Math.max(0.0, this.getHeight() - top));
            // 加载/失败/空的那一整块状态盖在列表区上时，右下角的浮动按钮不该从它底下露出来。
            // 由这里每帧驱动：浮动按钮自己的回藏在它被隐藏之后就不再跑了。
            this.floating.setHidden(this.state.isVisible());
        });

        this.list = new ScrollPanel();
        this.listHost.addChild(this.list);
        this.list.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.list.setSpacing(SONG_GAP);
        this.list.setBeforeRenderCallback(() -> {
            this.list.setBounds(LIST_SIDE, 0,
                    Math.max(1.0, this.listHost.getWidth() - LIST_SIDE * 2), this.listHost.getHeight());
            this.list.setMargin(0);
            if (this.showAlbums) this.relayoutGrid();
        });
        this.header.watch(this.list);

        this.floating = new FloatingListActions(
                () -> this.list.scrollToOffsetImmediately(0), this::scrollToPlaying);
        this.listHost.addChild(this.floating);
        this.floating.setBeforeRenderCallback(() -> {
            this.floating.setBounds(this.listHost.getWidth(), this.listHost.getHeight());
            this.floating.state(this.list.actualScrollOffset > FloatingListActions.SCROLL_TOP_THRESHOLD,
                    !this.showAlbums && this.playingRow() >= 0);
        });

        this.state = PanelStateWidget.cover(this, this.listHost);

        this.renderTabs();
        this.list.getChildren().clear();
        this.syncState();
        this.loadPage(0, true);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.revealQueue.beginFrame();
        this.revealQueue.setAnimationsSuppressed(this.list != null && this.list.isScrollActive());
        if (this.trackMenu != null) this.trackMenu.toFront(this);
        super.onRender(mouseX, mouseY);
        // 放在 super 之后：滚动区在这一帧里刚更新过位置，此刻判断「是否到底」才准。
        this.maybeLoadMore();
    }

    // ------------------------------------------------------------------
    // 页头里的几段内容
    // ------------------------------------------------------------------

    private ArtistRef artist() {
        return this.page == null ? this.requestedArtist : this.page.artist;
    }

    private int songCount() {
        return this.page == null || this.page.songs == null ? 0 : this.page.songs.size();
    }

    /**
     * 页头里会随折叠收起的那一行统计（SPlayer 的 {@code Artist.vue}）：
     * {@code text-sm leading-none text-on-surface-variant/50}，每项「图标 + 文字」。
     */
    private final class ArtistFacts extends Panel {
        static final double HEIGHT = SPlayerStyle.px(14);

        ArtistFacts() {
            this.setClickable(false);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            CFontRenderer font = SPlayerStyle.textSm(false);
            int color = SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, this.getAlpha());
            double centerY = this.getY() + HEIGHT * .5;
            double limit = this.getX() + this.getWidth();
            double cursor = fact(this.getX(), centerY, SPlayerIcons.LIST_MUSIC,
                    "共 " + artist().songCount + " 首", font, color, limit);
            if (artist().albumCount > 0) {
                cursor = fact(cursor, centerY, SPlayerIcons.DISC,
                        "共 " + artist().albumCount + " 张专辑", font, color, limit);
            }
            long total = 0L;
            if (ArtistPanel.this.page != null) {
                for (Music music : ArtistPanel.this.page.songs) total += music.getDuration();
            }
            if (total > 0L) {
                fact(cursor, centerY, SPlayerIcons.HOURGLASS, "约 " + formatClock(total), font, color, limit);
            }
        }
    }

    /** 「图标 + 文字」一项：项内 {@code gap-1}，项与项之间 {@code gap-3}。返回下一项的起点。 */
    private static double fact(double x, double centerY, String icon, String text, CFontRenderer font, int color,
                               double limit) {
        double iconSize = SPlayerStyle.px(14);
        SPlayerIcons.draw(icon, x + iconSize * .5, centerY, iconSize, color);
        double textX = x + iconSize + SPlayerStyle.px(4);
        String shown = SPlayerStyle.truncate(font, text, limit - textX);
        font.drawString(shown, textX, SPlayerStyle.centeredTextY(font, centerY), color);
        return textX + font.getStringWidthD(shown) + SPlayerStyle.px(12);
    }

    /** SPlayer 的 {@code formatTime}：不足一小时 {@code m:ss}，够一小时 {@code h:mm:ss}。 */
    private static String formatClock(long totalMillis) {
        long totalSeconds = totalMillis / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format("%d:%02d:%02d", hours, minutes, seconds)
                : String.format("%d:%02d", minutes, seconds);
    }

    // ------------------------------------------------------------------
    // 两个标签栏
    // ------------------------------------------------------------------

    /** 「专辑」这一栏只在确实有专辑时出现（SPlayer：{@code tabs} 里按 {@code albums.length} 过滤）。 */
    private void renderTabs() {
        boolean hasAlbums = this.page != null && !this.page.albums.isEmpty();
        if (this.showAlbums && !hasAlbums) this.showAlbums = false;
        this.tabs.tabs(hasAlbums ? new String[]{"歌曲", "专辑"} : new String[]{"歌曲"})
                .selected(this.showAlbums ? 1 : 0);
    }

    private double songsOffset;
    private double albumsOffset;

    private void switchTab(boolean albums) {
        if (albums == this.showAlbums) return;
        if (this.showAlbums) albumsOffset = this.list.actualScrollOffset;
        else songsOffset = this.list.actualScrollOffset;
        this.showAlbums = albums;
        this.header.forceCollapse(albums);
        this.search.setEnabled(!albums);
        this.tabs.selected(albums ? 1 : 0);
        this.list.getChildren().clear();
        this.list.actualScrollOffset = this.list.targetScrollOffset = albums ? albumsOffset : songsOffset;
        this.footer = null;
        this.tailSpacer = null;
        this.renderList();
        this.syncState();
    }

    // ------------------------------------------------------------------
    // 列表：歌曲行 / 专辑网格
    // ------------------------------------------------------------------

    private void renderList() {
        this.revealQueue.restart();
        this.list.getChildren().clear();
        this.footer = null;
        this.tailSpacer = null;
        if (this.page == null) return;
        if (this.showAlbums) {
            this.list.setSpacing(GRID_GAP);
            this.gridViewport = -1.0;   // 下一帧按当前视口宽重排
        } else {
            this.list.setSpacing(SONG_GAP);
            this.songList = playlistForSongs(this.page.artist, this.page.songs, this.page.artist.name,
                    this.page.artist.cover);
            for (int index = 0; index < this.page.songs.size(); index++) {
                this.list.addChild(this.row(index));
            }
            this.addFooter();
        }
        this.list.invalidateLayout();
    }

    private MusicWidget row(int index) {
        MusicWidget row = new MusicWidget(this.page.songs.get(index), this.songList, index);
        row.setEntranceAnimation(this.revealQueue);
        row.setContextMenuHost(this.trackMenu);
        if (!this.filterText.isEmpty()) {
            row.setHidden(!PlaylistPanel.matchesMusicFilter(row.music, this.filterText));
        }
        return row;
    }

    /** 列表尾部的页脚（SPlayer 的 {@code #footer} 插槽）与给浮动按钮让位的空白行。 */
    private void addFooter() {
        this.footer = new FooterRow();
        this.footer.setBeforeRenderCallback(() -> {
            this.footer.setBounds(this.list.getWidth(), FooterRow.HEIGHT);
            boolean more = this.page != null && this.page.moreSongs;
            this.footer.mode = this.loadingMore ? FooterRow.SPINNER
                    : this.loadMoreFailed ? FooterRow.FAILED
                    : more ? FooterRow.NONE : FooterRow.NO_MORE;
            this.footer.setHidden(this.footer.mode == FooterRow.NONE);
        });
        this.list.addChild(this.footer);
        this.tailSpacer = tailSpacer(TAIL_PADDING);
        this.list.addChild(this.tailSpacer);
    }

    /**
     * 列表末尾的空白（SPlayer 的 {@code padding-bottom}）：给右下角那两枚浮动按钮让位，
     * 否则滚到底时最后一行的右端会被钮压住。
     */
    private static Panel tailSpacer(double height) {
        Panel spacer = new Panel();
        spacer.setClickable(false);
        spacer.setBeforeRenderCallback(() -> spacer.setBounds(spacer.getParentWidth(), Math.max(0.0, height)));
        return spacer;
    }

    /**
     * 触底就接下一页（SPlayer 的 {@code @reach-bottom}）。三个条件缺一不可：还有下一页、
     * 此刻没有请求在途、确实滚到了底。内容不满一屏时「到底」恒成立，所以会自己接着加载到填满。
     */
    private void maybeLoadMore() {
        if (this.page == null || this.showAlbums || this.loading || this.loadingMore) return;
        if (this.loadMoreFailed) {
            // 滚离底部之后清掉失败标记：再滚回来就算一次重试。
            if (!this.list.isScrolledToEnd()) this.loadMoreFailed = false;
            return;
        }
        if (!this.page.moreSongs || this.page.songs.isEmpty()) return;
        if (!this.list.isScrolledToEnd()) return;
        this.loadPage(this.page.songs.size(), false);
    }

    /**
     * 专辑网格（SPlayer 的 {@code CoverList}）：纵向自动填充 —— 列数 {@code floor((宽 + gap) / (minSize + gap))}，
     * 卡片宽把这一行铺满，一行是一张卡宽加 76px 的信息区，行间与卡间都是 20px。
     * 每帧比对视口宽，变了才重排，所以拖动窗口时列数会自己跟着变。
     */
    private void relayoutGrid() {
        if (this.page == null) return;
        double viewport = this.list.getWidth() - GRID_EXTRA_SIDE * 2;
        if (viewport <= 1.0 || viewport == this.gridViewport) return;
        this.gridViewport = viewport;
        List<ArtistAlbum> albums = this.page.albums;
        this.list.getChildren().clear();
        this.footer = null;
        int columns = Math.max(1, (int) Math.floor((viewport + GRID_GAP) / (GRID_MIN_CARD + GRID_GAP)));
        double cardWidth = (viewport - (columns - 1) * GRID_GAP) / columns;
        double cardHeight = cardWidth + GRID_INFO_HEIGHT;
        for (int start = 0; start < albums.size(); start += columns) {
            Panel row = new Panel();
            row.setClickable(false);
            double rowWidth = viewport;
            row.setBeforeRenderCallback(() -> row.setBounds((this.list.getWidth() - rowWidth) * .5, row.getRelativeY(),
                    rowWidth, cardHeight));
            for (int column = 0; column < columns && start + column < albums.size(); column++) {
                AlbumCard card = new AlbumCard(albums.get(start + column), cardWidth, cardHeight);
                card.revealWith(this.revealQueue);
                card.setPosition(column * (cardWidth + GRID_GAP), 0);
                row.addChild(card);
            }
            this.list.addChild(row);
        }
        Panel bottom = tailSpacer(TAIL_PADDING);
        this.tailSpacer = bottom;
        this.list.addChild(bottom);
        this.list.invalidateLayout();
    }

    private void applyFilter() {
        playingKey = "";
        for (AbstractWidget<?> child : this.list.getChildren()) {
            if (child instanceof MusicWidget) {
                MusicWidget row = (MusicWidget) child;
                row.setHidden(!PlaylistPanel.matchesMusicFilter(row.music, this.filterText));
            }
        }
    }

    // ------------------------------------------------------------------
    // 三种整页状态
    // ------------------------------------------------------------------

    private void syncState() {
        if (this.page == null) {
            if (this.loading) {
                this.state.loading(null);
            } else {
                this.state.error(PanelStateWidget.failureDetail(this.failure), this::retry);
            }
        } else if (!this.showAlbums && this.page.songs.isEmpty()) {
            this.state.empty(SPlayerIcons.MUSIC, "暂无歌曲");
        } else {
            this.state.clear();
        }
    }

    private void retry() {
        this.loadPage(0, true);
    }

    // ------------------------------------------------------------------
    // 数据
    // ------------------------------------------------------------------

    private void loadPage(int offset, boolean replace) {
        if (this.loading || (!replace && this.loadingMore)) return;
        if (replace) this.loading = true;
        else this.loadingMore = true;
        final long generation = ++this.requestGeneration;
        final int start = replace ? 0 : this.page == null ? 0 : this.page.songs.size();
        ArtistRef ref = this.page == null ? this.requestedArtist : this.page.artist;
        if (replace) {
            this.failure = null;
            this.syncState();
        }
        MultiThreadingUtil.runAsync(() -> {
            ArtistPage loaded = null;
            String error = null;
            try {
                loaded = ArtistCatalogService.load(ref, start, 50);
            } catch (Throwable failure) {
                error = failure.getMessage();
                System.err.println("[Music] artist detail failed: " + failure);
            }
            ArtistPage result = loaded;
            String failureText = error;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (generation != this.requestGeneration) return;
                this.loading = false;
                this.loadingMore = false;
                if (!NCMScreen.getInstance().isContentPanelActive(this)) {
                    resumeLoadOnReturn(() -> {
                        if (generation == this.requestGeneration && (replace || !showAlbums)) loadPage(start, replace);
                    });
                    return;
                }
                if (result == null) {
                    if (replace) {
                        this.page = null;
                        this.failure = failureText == null || failureText.isEmpty() ? "歌手信息加载失败" : failureText;
                    } else {
                        this.loadMoreFailed = true;
                    }
                    this.syncState();
                    return;
                }
                ArtistPage next = result;
                if (!replace && this.page != null) {
                    List<Music> merged = new ArrayList<>(this.page.songs);
                    merged.addAll(next.songs);
                    next = new ArtistPage(next.artist, merged, next.albums, next.moreSongs);
                }
                boolean appended = !replace && this.page != null;
                this.page = next;
                playingKey = "";
                if (appended && !this.showAlbums) {
                    this.appendSongs(start);
                } else if (!appended) {
                    this.renderTabs();
                    this.renderList();
                }
                this.syncState();
            });
        });
    }

    /** 往后接一页：只追加新的行，不整表重建 —— 否则滚动位置会被弹回顶部。 */
    private void appendSongs(int fromIndex) {
        this.revealQueue.restart();
        if (this.footer != null) this.list.getChildren().remove(this.footer);
        if (this.tailSpacer != null) this.list.getChildren().remove(this.tailSpacer);
        this.songList.setMusics(new CopyOnWriteArrayList<>(this.page.songs));
        for (int index = fromIndex; index < this.page.songs.size(); index++) {
            this.list.addChild(this.row(index));
        }
        this.addFooter();
        this.list.invalidateLayout();
    }

    private static PlayList playlistForSongs(ArtistRef artist, List<Music> songs, String title, String cover) {
        PlayList playlist = new PlayList(0L, title, cover, songs.size(), 0L, null, "歌手/专辑歌曲", 0L);
        playlist.setPlatform(artist.platform);
        playlist.setPlatformPlaylistId(artist.id);
        playlist.setSearchMode(true);
        playlist.setSearchResultList(true);
        playlist.setMusics(new CopyOnWriteArrayList<>(songs));
        playlist.setMusicsQueried(true);
        playlist.setMusicsLoaded(true);
        return playlist;
    }

    private static PlaylistPanel albumPage(ArtistRef artist, ArtistAlbum album) {
        PlayList preview = playlistForSongs(artist, List.of(), album.name, album.cover);
        return PlaylistPanel.asyncPreview(preview, SPlayerIcons.MUSIC, "专辑暂无歌曲", () -> {
            List<Music> tracks = ArtistCatalogService.loadAlbumSongs(artist.platform, album.id, 300);
            return tracks == null || tracks.isEmpty() ? null : playlistForSongs(artist, tracks, album.name, album.cover);
        });
    }

    // ------------------------------------------------------------------
    // 定位到正在播放
    // ------------------------------------------------------------------

    private String playingKey = "";
    private int playingRowIndex = -1;

    /** 当前展示曲目在这一列里的行号；不在返回 -1。判据与行高亮同一条：{@link CloudMusic#playbackPresentation()}。 */
    private int playingRow() {
        PlaybackPresentation presentation = CloudMusic.playbackPresentation();
        String key = presentation.displayKey();
        if (key.isEmpty() || this.page == null) {
            this.playingKey = "";
            this.playingRowIndex = -1;
            return -1;
        }
        if (!key.equals(this.playingKey)) {
            this.playingKey = key;
            this.playingRowIndex = -1;
            List<Music> songs = this.page.songs;
            int visible = 0;
            for (int index = 0; index < songs.size(); index++) {
                if (!filterText.isEmpty() && !PlaylistPanel.matchesMusicFilter(songs.get(index), filterText)) continue;
                if (presentation.isSelected(songs.get(index))) {
                    this.playingRowIndex = visible;
                    break;
                }
                visible++;
            }
        }
        return this.playingRowIndex;
    }

    private void scrollToPlaying() {
        int row = this.playingRow();
        if (row < 0) return;
        double offset = row * (SONG_ROW_HEIGHT + SONG_GAP);
        double viewport = this.list.getHeight();
        if (viewport > 0) offset = Math.max(0.0, offset - viewport * .5 + SONG_ROW_HEIGHT * .5);
        this.list.scrollToOffsetImmediately(offset);
    }

    static Location imageLocation(MusicPlatform platform, String id, String url) {
        if (url == null || url.isEmpty()) return null;
        Location location = Location.of("muonium/artist/" + platform.name().toLowerCase(java.util.Locale.ROOT)
                + "/" + Integer.toHexString(id.hashCode()) + ".png");
        if (TextureManager.getInstance().getTexture(location) == null) {
            Textures.downloadTextureAndLoadAsync(url, location);
        }
        return location;
    }

    // ------------------------------------------------------------------
    // 列表底部的页脚
    // ------------------------------------------------------------------

    /**
     * SPlayer {@code SongList} 的页脚：{@code py-3}，要么是「转子 + 加载中」
     * （{@code text-sm text-on-surface-variant/50}），要么是一句居中的「没有更多了 ~」（{@code /40}）。
     */
    private static final class FooterRow extends Panel {
        static final int NONE = 0;
        static final int SPINNER = 1;
        static final int NO_MORE = 2;
        static final int FAILED = 3;
        /** {@code py-3}（12px）加 {@code text-sm} 行高（20px）。 */
        static final double HEIGHT = SPlayerStyle.px(44);

        /** 只借它的横排画法（转子 + 文字），不挂进树：本行自己决定这一帧画不画。 */
        private final PanelLoadingWidget spinner = new PanelLoadingWidget(PanelStateWidget.LOADING_LABEL);
        private int mode = NONE;

        FooterRow() {
            this.setClickable(false);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            if (this.mode == SPINNER) {
                this.spinner.paintInline(this.getX(), this.getY(), this.getWidth(), this.getHeight(), this.getAlpha());
            } else if (this.mode == NO_MORE) {
                SPlayerStyle.textCentered(SPlayerStyle.textSm(false), "没有更多了 ~", this.getX(),
                        this.getY() + this.getHeight() * .5, this.getWidth(),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .40, this.getAlpha()));
            } else if (this.mode == FAILED) {
                SPlayerStyle.textCentered(SPlayerStyle.textSm(false), "加载失败，滚离底部再回来可重试", this.getX(),
                        this.getY() + this.getHeight() * .5, this.getWidth(),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, this.getAlpha()));
            }
        }
    }

    // ------------------------------------------------------------------
    // 专辑卡片
    // ------------------------------------------------------------------

    /**
     * SPlayer 的 {@code CoverCard}：方形圆角封面，悬停时封面放大 6%、压暗，右下角浮出一枚播放键；
     * 下面 {@code px-2.5 py-2.5} 的信息区是两行标题（{@code text-sm line-clamp-2 leading-snug}）
     * 加一行副标题（{@code text-xs on-surface-variant/50}，这张专辑共几首）。整卡悬停时底色
     * {@code bg-primary/10}。
     */
    private final class AlbumCard extends PanelItemEntrance.Card {
        /** {@code group-hover:scale-108}。 */
        private static final double HOVER_SCALE = 1.08;
        private static final double INFO_PADDING = SPlayerStyle.px(10);
        private static final double TITLE_LINE = SPlayerStyle.px(19.25);
        private static final double SUBTITLE_LINE = SPlayerStyle.px(16);
        private static final double PLAY_SIZE = SPlayerStyle.px(36);

        private final ArtistAlbum album;
        private final double coverSize;
        private final RoundedImageWidget cover;
        private float hover;
        private boolean clipped;

        AlbumCard(ArtistAlbum album, double width, double height) {
            this.album = album;
            this.coverSize = width;
            this.setShouldOverrideMouseCursor(true);
            Location location = imageLocation(requestedArtist.platform, album.id, album.cover);
            this.cover = new RoundedImageWidget(() -> PlaylistCoverHero.coversYield(this) ? null : location, 0, 0, 0, 0);
            this.cover.fadeIn();
            this.cover.setLinearFilter(true);
            this.cover.setClickable(false);
            this.addChild(this.cover);
            this.setBounds(0, 0, width, height);
            this.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                if (mouseButton != 0) return false;
                albumPage(artist(), album).openFromCard(this, album, location, cover, list);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover, this.isHovering() ? 1f : 0f);
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            // hover:bg-primary/10：整卡一圈圆角底。
            SPlayerStyle.fill(x, y, this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_XL,
                    SPlayerStyle.a(SPlayerStyle.primary(), .10 * this.hover, alpha));
            // 封面放大 6%：从中心向四周长出去，超出原框的部分裁掉（overflow-hidden）。
            double grown = this.coverSize * (HOVER_SCALE - 1.0) * this.hover;
            this.cover.setBounds(-grown * .5, -grown * .5, this.coverSize + grown, this.coverSize + grown);
            this.cover.setRadius(SPlayerStyle.RADIUS_XL);
            if (PlaylistCoverHero.consumeHandoff(this)) cover.setAlpha(1f);
            PlaylistCoverHero.setTarget(this, album, getX(), getY(), coverSize, cover.getRadius(), list);
        }

        @Override
        protected void beforeRenderChildren(double mouseX, double mouseY) {
            if (this.hover > .01f) {
                SkijaClip.scissorBegin(this.getX(), this.getY(), this.coverSize, this.coverSize);
                this.clipped = true;
            }
        }

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            if (this.clipped) {
                SkijaClip.scissorEnd();
                this.clipped = false;
            }
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            // group-hover:brightness-80：封面上压一层两成黑。
            if (this.hover > .01f) {
                SPlayerStyle.fill(x, y, this.coverSize, this.coverSize, SPlayerStyle.RADIUS_XL,
                        SPlayerStyle.a(0x000000, .20 * this.hover, alpha));
            }
            // 播放键：右下角，悬停时从下方 6px 处浮起。
            double lift = SPlayerStyle.px(6) * (1.0 - this.hover);
            double playX = x + this.coverSize - SPlayerStyle.px(8) - PLAY_SIZE;
            double playY = y + this.coverSize - SPlayerStyle.px(8) - PLAY_SIZE + lift;
            SPlayerStyle.circle(playX + PLAY_SIZE * .5, playY + PLAY_SIZE * .5, PLAY_SIZE * .5,
                    SPlayerStyle.a(0xFFFFFF, .50 * this.hover, alpha));
            SPlayerIcons.draw(SPlayerIcons.PLAY, playX + PLAY_SIZE * .5, playY + PLAY_SIZE * .5,
                    SPlayerStyle.px(18), SPlayerStyle.a(0xFFFFFF, 1.0 * this.hover, alpha));

            // 信息区
            double textX = x + INFO_PADDING;
            double textWidth = Math.max(1.0, this.getWidth() - INFO_PADDING * 2);
            double top = y + this.coverSize + INFO_PADDING;
            int titleColor = SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha);
            CFontRenderer titleFont = SPlayerStyle.textSm(false);
            String[] lines = clampLines(titleFont, this.album.name, textWidth, 2);
            int lineCount = lines.length;
            for (int index = 0; index < lineCount; index++) {
                SPlayerStyle.text(titleFont, lines[index], textX, top + TITLE_LINE * (index + .5), textWidth, titleColor);
            }
            String subtitle = "共 " + this.album.trackCount + " 首";
            SPlayerStyle.text(SPlayerStyle.textXs(false), subtitle, textX,
                    top + TITLE_LINE * lineCount + SPlayerStyle.px(2) + SUBTITLE_LINE * .5, textWidth,
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, alpha));
        }
    }

    /**
     * {@code line-clamp-2}：按宽度折行，最多留两行，第二行放不下就截断加省略号。
     */
    private static String[] clampLines(CFontRenderer font, String text, double width, int maxLines) {
        String[] wrapped = font.fitWidth(text, width);
        if (wrapped == null || wrapped.length == 0) return new String[0];
        int count = Math.min(maxLines, wrapped.length);
        String[] lines = new String[count];
        for (int index = 0; index < count; index++) lines[index] = wrapped[index];
        if (wrapped.length > maxLines) lines[count - 1] = SPlayerStyle.truncate(font, lines[count - 1] + "…", width);
        return lines;
    }
}

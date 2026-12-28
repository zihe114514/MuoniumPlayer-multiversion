package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.PlaylistCoverHero;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 侧栏固定栏目「我的收藏」（SPlayer 的 {@code Favorites} 页）：歌单 / 专辑 / 歌手三个 tab 的封面网格。
 *
 * <p>数据由打开方按<b>当前音源此刻的能力</b>取好传进来（{@link FavoritePages}）—— 面板只管展示与
 * 跳转，不自己挑平台；某一栏拿不到数据时如实给空态，不拼假数据。页头只有标题、计数与三个 tab：
 * SPlayer 的这一页没有搜索框，也不放操作按钮。</p>
 *
 * <p>网格与主页是同一套机制（固定高度行按可见窗口创建，行内按列定位）：卡片宽度按 1/64 L 量化，避免浮点残差把每行最后一格挤到下一行；几何或数据变化时
 * 显式 {@code invalidateLayout()}，容器才会重排。卡片规格照 SPlayer {@code CoverCard}：悬停
 * {@code bg-primary/10}、封面圆角内放大并压暗、右下角 36px 播放钮（歌手卡是居中头像）。</p>
 */
public class FavoritesPanel extends NCMPanel {

    /** SPlayer {@code CoverList}：{@code minSize 140}、{@code gap 20}；信息区按两行副标题加高。 */
    private static final double GRID_MIN_CARD = SPlayerStyle.px(140);
    private static final double GRID_GAP = SPlayerStyle.px(20);
    private static final double GRID_INFO_HEIGHT = SPlayerStyle.px(78);
    /** 网格两侧留白（SPlayer CoverList 的 {@code paddingX 20}）。 */
    private static final double GRID_PADDING_X = SPlayerStyle.px(20);
    private static final double INFO_PADDING = SPlayerStyle.px(10);
    private static final double TITLE_LINE = SPlayerStyle.px(19.25);
    private static final double SUBTITLE_LINE = SPlayerStyle.px(16);
    private static final double PLAY_SIZE = SPlayerStyle.px(36);
    /** 卡片宽的量化步长（1/64 L）：与主页网格同一把尺。 */
    private static final double GRID_QUANTUM = 64.0;

    private final List<PlayList> playlists;
    private final List<ArtistCatalogService.ArtistAlbum> albums;
    private final List<ArtistCatalogService.ArtistRef> artists;

    private DetailHeader header;
    private SPlayerTabs tabs;
    private SPlayerContentSlot contentSlot;
    private Panel listHost;
    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();
    private FavoriteGrid grid;
    private String note;
    private int notedTab = -1, notedCount;
    /** 0 = 歌单，1 = 专辑，2 = 歌手。 */
    private int selectedTab;
    private int renderedTab;
    private final double[] tabOffsets = new double[3];
    private double gridViewport = -1.0;
    private final boolean asyncLoad;
    private volatile boolean loading;
    private boolean signedOut;
    private long asyncGeneration;
    private com.muoniumplayer.core.ncm.music.MusicSourceIdentity owner;
    private final boolean[] loadedTabs = new boolean[3];

    /** Distributed self-loading SPlayer Favorites page (mounts header immediately, loads data in slot). */
    public FavoritesPanel() {
        this.playlists = new ArrayList<>();
        this.albums = new ArrayList<>();
        this.artists = new ArrayList<>();
        this.asyncLoad = true;
        this.setNavigationKey("nav:favorites");
    }

    public FavoritesPanel(List<PlayList> playlists, List<ArtistCatalogService.ArtistAlbum> albums,
                          List<ArtistCatalogService.ArtistRef> artists) {
        this.playlists = playlists == null ? new ArrayList<>() : new ArrayList<>(playlists);
        this.albums = albums == null ? new ArrayList<>() : new ArrayList<>(albums);
        this.artists = artists == null ? new ArrayList<>() : new ArrayList<>(artists);
        this.asyncLoad = false;
        this.setNavigationKey("nav:favorites");
    }

    @Override
    public boolean isContentLoading() {
        return this.loading;
    }

    @Override
    public void onInit() {
        this.renderedTab = 0;
        this.revealQueue.restart();
        this.getChildren().clear();
        this.selectedTab = 0;
        this.gridViewport = -1.0;
        this.asyncGeneration++;

        this.header = new DetailHeader().enterWith(pageEntrance);
        this.addChild(this.header);
        this.header.title(() -> "我的收藏")
                .titleNote(this::countNote, SPlayerIcons.LIST_MUSIC);

        this.tabs = new SPlayerTabs();
        this.addChild(this.tabs);
        this.header.tabs(this.tabs);
        this.tabs.tabs("歌单", "专辑", "歌手").selected(0)
                .onSelect(index -> this.switchTab(index));

        this.contentSlot = new SPlayerContentSlot();
        this.addChild(this.contentSlot);
        this.contentSlot.setBeforeRenderCallback(() -> {
            double top = this.header.height();
            this.contentSlot.setBounds(0, top, this.getWidth(), Math.max(0.0, this.getHeight() - top));
        });
        this.listHost = this.contentSlot.contentHost();

        this.grid = new FavoriteGrid();
        this.listHost.addChild(this.grid);
        this.grid.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.grid.setSpacing(GRID_GAP);
        this.grid.setBeforeRenderCallback(() -> {
            double width = Math.max(1.0, this.listHost.getWidth() - GRID_PADDING_X * 2);
            this.grid.setBounds(GRID_PADDING_X, 0, width, this.listHost.getHeight());
            if (!this.loading && renderedTab == selectedTab) {
                this.relayoutGrid();
            }
        });

        if (this.asyncLoad) {
            java.util.Arrays.fill(loadedTabs, false);
            this.startAsyncLoad();
        } else {
            this.loading = false;
            if (currentCount() == 0) showEmptyTab();
            else this.contentSlot.snapToContent();
        }
    }

    private void startAsyncLoad() {
        var account = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.current();
        if (!account.equals(owner)) {
            owner = account;
            signedOut = false;
            FavoriteCardCache.clear();
            grid.configure(1, 1, 1, selectedTab, 0);
            grid.getChildren().clear();
            grid.invalidateLayout();
            playlists.clear();
            albums.clear();
            artists.clear();
            java.util.Arrays.fill(loadedTabs, false);
            java.util.Arrays.fill(tabOffsets, 0);
            this.gridViewport = -1;
        }
        final int tab = selectedTab;
        final long generation = ++this.asyncGeneration;
        final long hostGeneration = NCMScreen.getInstance().getContentHostGeneration();
        this.loading = true;
        this.contentSlot.showLoading(null);
        MultiThreadingUtil.runAsync(() -> {
            FavoritePages.FavoritesData loaded = null;
            Throwable failure = null;
            try {
                loaded = FavoritePages.loadTab(account, tab);
            } catch (Throwable throwable) {
                failure = throwable;
                System.err.println("[Music/Favorites] async load failed: " + throwable);
            }
            final FavoritePages.FavoritesData result = loaded;
            final Throwable error = failure;
            MultiThreadingUtil.runOnMainThread(() -> {
                NCMScreen screen = NCMScreen.getInstance();
                if (generation != this.asyncGeneration || account.invalidated()
                        || account.platform() != MusicServices.getCurrentPlatform()
                        || hostGeneration != screen.getContentHostGeneration()
                        || !screen.isContentPanelActive(this)) {
                    if (generation == this.asyncGeneration) resumeLoadOnReturn(() -> {
                        if (generation == this.asyncGeneration) startAsyncLoad();
                    });
                    return;
                }
                this.loading = false;
                if (error != null || result == null) {
                    String detail = error == null ? "网络请求失败"
                            : (error.getMessage() == null || error.getMessage().trim().isEmpty()
                            ? error.getClass().getSimpleName() : error.getMessage().trim());
                    this.contentSlot.showError(detail, this::startAsyncLoad);
                    return;
                }
                signedOut = result == FavoritePages.FavoritesData.SIGNED_OUT;
                loadedTabs[tab] = !signedOut;
                if (tab == 0) {
                    playlists.clear();
                    playlists.addAll(result.playlists);
                } else if (tab == 1) {
                    albums.clear();
                    albums.addAll(result.albums);
                } else {
                    artists.clear();
                    artists.addAll(result.artists);
                }
                this.gridViewport = -1.0;
                this.syncSlotAfterTabChange();
            });
        });
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (asyncLoad && owner != null && (owner.invalidated()
                || owner.platform() != MusicServices.getCurrentPlatform())) startAsyncLoad();
        this.revealQueue.beginFrame();
        this.revealQueue.setAnimationsSuppressed(this.grid != null && this.grid.isScrollActive());
        super.onRender(mouseX, mouseY);
    }

    /** 页头的计数行：与 SPlayer 的 {@code common.total*} 同一套词，按当前 tab 换。 */
    private String countNote() {
        if (this.loading) return "加载中";
        if (signedOut) return "未登录";
        int count = this.currentCount();
        if (notedTab == selectedTab && notedCount == count) return note;
        notedTab = selectedTab;
        notedCount = count;
        return note = this.selectedTab == 0 ? "共 " + count + " 个歌单"
                : this.selectedTab == 1 ? "共 " + count + " 张专辑" : "共 " + count + " 位歌手";
    }

    private void switchTab(int index) {
        if (index == this.selectedTab) return;
        if (renderedTab == selectedTab) tabOffsets[selectedTab] = grid.actualScrollOffset;
        this.selectedTab = Math.max(0, Math.min(2, index));
        // SPlayerTabs 的回调只通知不改选中：指示条与主色由调用方同步（歌手页在 renderTabs 里做同一步）。
        this.tabs.selected(this.selectedTab);
        if (asyncLoad && !loadedTabs[selectedTab]) {
            startAsyncLoad();
            return;
        }
        if (this.loading) {
            asyncGeneration++;
            this.loading = false;
        }
        this.syncSlotAfterTabChange();
    }

    private void syncSlotAfterTabChange() {
        if (this.currentCount() == 0) {
            showEmptyTab();
            return;
        }
        this.contentSlot.swapContent(() -> {
            this.revealQueue.restart();
            this.gridViewport = -1.0;
            renderedTab = selectedTab;
            this.grid.actualScrollOffset = this.grid.targetScrollOffset = tabOffsets[selectedTab];
            this.relayoutGrid();
        });
    }

    /** 当前 tab 的条目数（计数行报的是总量）。 */
    private int currentCount() {
        if (this.selectedTab == 0) return this.playlists.size();
        if (this.selectedTab == 1) return this.albums.size();
        return this.artists.size();
    }

    /**
     * 重建网格。视口宽度没变时直接跳过；进 tab / 视口变化时整组重建并
     * {@code invalidateLayout()} —— 索引排版按卡片<b>声明高度</b>堆叠，所以宽度与高度都在
     * 建卡时就定死，不再走每帧回调。
     */
    private void relayoutGrid() {
        if (this.grid == null || this.listHost == null) return;
        double viewport = this.grid.getWidth();
        if (viewport <= 1.0 || viewport == this.gridViewport) return;
        FavoriteCardCache.clear();
        this.gridViewport = viewport;
        this.grid.getChildren().clear();

        int columns = Math.max(1, (int) Math.floor((viewport + GRID_GAP) / (GRID_MIN_CARD + GRID_GAP)));
        // 以 1/64 L 量化卡片宽：cols*cardW + (cols-1)*gap ≤ 视口宽，且容器内的累加是精确的。
        long viewportUnits = (long) Math.floor(viewport * GRID_QUANTUM);
        long gapUnits = Math.round(GRID_GAP * GRID_QUANTUM);
        long cardUnits = Math.max(1L, (viewportUnits - (columns - 1L) * gapUnits) / columns);
        double cardWidth = Math.max(1.0, cardUnits / GRID_QUANTUM);
        double cardHeight = cardWidth + (selectedTab == 2 ? SPlayerStyle.px(42) : GRID_INFO_HEIGHT);

        this.grid.configure(columns, cardWidth, cardHeight, selectedTab, currentCount());
        this.grid.invalidateLayout();
    }

    private void showEmptyTab() {
        FavoriteCardCache.clear();
        if (signedOut) {
            contentSlot.showEmpty(SPlayerIcons.STAR, "登录网易云后查看我的收藏");
        } else if (selectedTab == 0) {
            contentSlot.showEmpty(SPlayerIcons.STAR, playlistsHint());
        } else if (selectedTab == 1) {
            contentSlot.showEmpty(SPlayerIcons.DISC, MusicServices.getCurrentPlatform() == MusicPlatform.NETEASE
                    ? "还没有收藏的专辑" : "当前音源暂不支持收藏的专辑");
        } else {
            contentSlot.showEmpty(SPlayerIcons.USER, MusicServices.getCurrentPlatform() == MusicPlatform.NETEASE
                    ? "还没有收藏的歌手" : "当前音源暂不支持收藏的歌手");
        }
    }

    /** 歌单栏的空态文案：按平台有没有「收藏歌单」这个概念分两种说法。 */
    private String playlistsHint() {
        MusicPlatform platform = MusicServices.getCurrentPlatform();
        if (platform == MusicPlatform.KUWO || platform == MusicPlatform.MIGU
                || platform == MusicPlatform.GD) {
            return "当前音源没有可读取的收藏歌单";
        }
        return "还没有收藏的歌单";
    }

    /** 歌单卡片的创建者行：没有创建者时退到平台名（与 {@code PlaylistPanel#creatorName} 同一口径）。 */
    private static String playlistCreatorName(PlayList playlist) {
        if (playlist.isLocalPlaylist()) return "Mu本地";
        com.muoniumplayer.core.ncm.music.dto.User creator = playlist.getCreator();
        String name = creator == null ? "" : creator.getName();
        return name == null || name.trim().isEmpty()
                ? playlist.getPlatform().getDisplayName() : name;
    }

    // ------------------------------------------------------------------
    // 卡片（SPlayer CoverCard：方形 = 歌单/专辑，圆形 = 歌手）
    // ------------------------------------------------------------------

    /** Rows are created only for the viewport. Freeze the tab until the outgoing fade completes. */
    private final class FavoriteGrid extends ScrollPanel {
        private final java.util.Map<Integer, Panel> visible = new java.util.HashMap<>();
        private int columns = 1, count, tab, first = -1;
        private double width, height;

        void configure(int columns, double width, double height, int tab, int count) {
            this.columns = columns;
            this.count = count;
            this.tab = tab;
            this.width = width;
            this.height = height;
            first = -1;
            visible.clear();
            setUniformVerticalItemHeight(height);
        }

        @Override public void onRender(double mouseX, double mouseY) {
            super.onRender(mouseX, mouseY);
            FavoriteCardCache.begin();
        }

        @Override protected int uniformRowCount() { return (count + columns - 1) / columns; }

        @Override protected int prepareUniformWindow(int start, int end) {
            if (first == start && getChildren().size() == end - start) return start;
            first = start;
            // 只额外保留相邻行，短距离反向滚动复用原卡片及封面。
            visible.keySet().removeIf(slot -> slot < start - 1 || slot > end);
            getChildren().clear();
            for (int slot = start; slot < end; slot++) addChild(visible.computeIfAbsent(slot, this::row));
            return start;
        }

        private Panel row(int slot) {
            Panel row = new Panel() {
                @Override public void onViewportExit() {
                    for (AbstractWidget<?> child : getChildren()) child.onViewportExit();
                }
            };
            row.setClickable(false);
            row.setBounds(getWidth(), height);
            for (int col = 0; col < columns; col++) {
                int index = slot * columns + col;
                if (index >= count) break;
                FavCard card = switch (tab) {
                    case 0 -> FavCard.forPlaylist(playlists.get(index), width, height);
                    case 1 -> FavCard.forAlbum(albums.get(index), width, height);
                    default -> FavCard.forArtist(artists.get(index), width, height);
                };
                card.setPosition(col * (width + GRID_GAP), 0);
                card.revealWith(revealQueue);
                row.addChild(card);
            }
            return row;
        }
    }

    private static abstract class FavCard extends PanelItemEntrance.Card implements FavoriteCardCache.Card {
        private Object identity;
        private final Location artwork;
        private final double coverSize;
        private final boolean round;
        private final RoundedImageWidget cover;
        private float hover;
        private boolean clipped, cached, requested;
        private final ActionFeedback feedback = new ActionFeedback();
        private CFontRenderer heading, caption;
        private long headingRevision, captionRevision;
        private int count;
        private String[] lines;
        private String note;

        @Override public void onViewportExit() {
            feedback.reset();
            hover = 0;
            super.onViewportExit();
        }

        FavCard(Location coverLocation, double width, double height, boolean round) {
            this.coverSize = width;
            this.round = round;
            this.setShouldOverrideMouseCursor(true);
            this.artwork = coverLocation;
            this.cover = new RoundedImageWidget(() -> PlaylistCoverHero.coversYield(this) ? null : coverLocation, 0, 0, 0, 0);
            useClickBounds();
            this.cover.fadeOnArrival(alpha -> SPlayerStyle.approach((float) alpha, 1f));
            this.cover.setLinearFilter(true);
            this.cover.setClickable(false);
            this.addChild(this.cover);
            // 卡片自己的宽高在建卡时定死（索引排版按声明尺寸堆叠换行），这里不再每帧重设。
            this.setBounds(0, 0, width, height);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            if (!requested && identity instanceof PlayList playlist) {
                PlaylistWidget.requestCover(playlist, artwork);
                requested = true;
            }
            var viewport = getParent().getParent();
            feedback.update(isHovered(mouseX, mouseY, viewport.getX(), viewport.getY(), viewport.getWidth(), viewport.getHeight())
                    && testHovered(mouseX, mouseY));
            this.hover = feedback.hover();
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            prepareLabels();
            cached = FavoriteCardCache.draw(this, artwork, round ? coverSize * .5 : SPlayerStyle.RADIUS_XL,
                    hover == 0 && !feedback.moving() && alpha == 1 && !hasTransformations()
                            && cover.getWidgetAlpha() == 1 && !PlaylistCoverHero.isActive());
            if (cached) return;
            // hover:bg-primary/10：整卡一圈圆角底。
            SPlayerStyle.fill(x, y, this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_XL,
                    SPlayerStyle.a(SPlayerStyle.primary(), .10 * this.hover, alpha));
            // 放大只改变取景，圆角和点击范围保持稳定。
            double grown = this.coverSize * (.045 * this.hover - .024 * feedback.press());
            this.cover.setBounds(-grown * .5, -grown * .5, this.coverSize + grown, this.coverSize + grown);
            this.cover.setRadius(this.round ? this.coverSize * .5 : SPlayerStyle.RADIUS_XL);
            if (artwork == null || TextureManager.getInstance().getTexture(artwork) == null) {
                SPlayerStyle.fill(x, y, coverSize, coverSize, cover.getRadius(),
                        SPlayerStyle.a(SPlayerStyle.primary(), .08, alpha));
                SPlayerIcons.draw(round ? SPlayerIcons.USER : SPlayerIcons.DISC,
                        x + coverSize * .5, y + coverSize * .5, coverSize * .25,
                        SPlayerStyle.a(SPlayerStyle.primary(), .42, alpha));
            }
            if (PlaylistCoverHero.consumeHandoff(this)) cover.setAlpha(1f);
            PlaylistCoverHero.setTarget(this, identity, getX(), getY(), coverSize, cover.getRadius(), viewport);
        }

        @Override
        protected boolean shouldRenderChildren(AbstractWidget<?> child, double x, double y) {
            return !cached && super.shouldRenderChildren(child, x, y);
        }

        @Override
        protected void beforeRenderChildren(double mouseX, double mouseY) {
            if (this.hover > .01f) {
                SkijaClip.beginClip(() -> SkijaClip.record(getX(), getY(), coverSize, coverSize, cover.getRadius()));
                this.clipped = true;
            }
        }

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            if (cached) return;
            if (this.clipped) {
                SkijaClip.endClip();
                this.clipped = false;
            }
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            double coverRadius = this.round ? this.coverSize * .5 : SPlayerStyle.RADIUS_XL;
            // group-hover:brightness-80：封面上压一层两成黑。
            if (this.hover > .01f) {
                SPlayerStyle.fill(x, y, this.coverSize, this.coverSize, coverRadius,
                        SPlayerStyle.a(0x000000, .20 * this.hover, alpha));
            }
            if (hover <= .01f) {
                paintLabels(SkijaGfx.canvas(), x, y, alpha);
                return;
            }
            if (this.round) {
                // 歌手卡：居中一枚头像（SPlayer 用 IconLucideUser size-8 白色）。
                SPlayerIcons.draw(SPlayerIcons.USER, x + this.coverSize * .5, y + this.coverSize * .5,
                        SPlayerStyle.px(32), SPlayerStyle.a(0xFFFFFF, 1.0 * this.hover, alpha));
            } else {
                // 播放键：右下角，悬停时从下方 6px 处浮起。
                double lift = SPlayerStyle.px(6) * (1.0 - this.hover);
                double playX = x + this.coverSize - SPlayerStyle.px(8) - PLAY_SIZE;
                double playY = y + this.coverSize - SPlayerStyle.px(8) - PLAY_SIZE + lift;
                SPlayerStyle.circle(playX + PLAY_SIZE * .5, playY + PLAY_SIZE * .5, PLAY_SIZE * .5,
                        SPlayerStyle.a(SPlayerStyle.primary(), .95 * this.hover, alpha));
                SPlayerIcons.draw(SPlayerIcons.PLAY, playX + PLAY_SIZE * .5, playY + PLAY_SIZE * .5,
                        SPlayerStyle.px(18), SPlayerStyle.a(SPlayerStyle.onPrimary(), this.hover, alpha), true);
            }
            paintLabels(SkijaGfx.canvas(), x, y, alpha);
        }

        private void prepareLabels() {
            CFontRenderer titleFont = SPlayerStyle.textSm(false), detail = SPlayerStyle.textXs(false);
            int current = identity instanceof PlayList playlist ? playlist.getCount() : 0;
            if (lines != null && current == count && heading == titleFont && caption == detail
                    && headingRevision == heading.metricsRevision() && captionRevision == caption.metricsRevision()) return;
            FavoriteCardCache.discard(this);
            count = current;
            heading = titleFont;
            caption = detail;
            headingRevision = heading.metricsRevision();
            captionRevision = caption.metricsRevision();
            double width = Math.max(1, coverSize - 2 * INFO_PADDING);
            lines = clampLines(heading, title(), width, round ? 1 : 2);
            for (int i = 0; i < lines.length; ++i) lines[i] = SPlayerStyle.fitTitle(heading, lines[i], width);
            List<String> parts = subtitles();
            note = "";
            if (!parts.isEmpty()) {
                String last = parts.get(parts.size() - 1);
                note = SPlayerStyle.cardByline(caption, parts.size() > 1 ? parts.get(0) : "", last, width);
            }
        }

        @Override public void paintLabels(Canvas canvas, double x, double y, float alpha) {
            if (canvas == null || alpha <= 0) return;
            double left = x + INFO_PADDING;
            double top = y + coverSize + INFO_PADDING;
            int ink = SPlayerStyle.a(SPlayerStyle.onSurface(), 1, alpha);
            int muted = SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .78, alpha);
            for (int i = 0; i < lines.length; i++) {
                double pen = round ? x + (coverSize - heading.getStringWidthD(lines[i])) * .5 : left;
                heading.drawGlyphsOn(canvas, lines[i], pen, SPlayerStyle.centeredTextY(heading,
                        top + TITLE_LINE * (i + .5)), ink, ink >>> 24, 0, null);
            }
            if (!note.isEmpty()) {
                top += TITLE_LINE * lines.length + SPlayerStyle.px(4);
                caption.drawGlyphsOn(canvas, note, left, SPlayerStyle.centeredTextY(caption,
                        top + SUBTITLE_LINE * .5), muted, muted >>> 24, 0, null);
            }
        }

        protected abstract String title();

        /** 方形卡的副标题行（创建者 / 歌手、共 N 首）；空串的行跳过。 */
        protected List<String> subtitles() {
            return List.of();
        }

        /** {@code line-clamp-n}：按宽度折行，超出截断加省略号（歌手页专辑卡同款）。 */
        private static String[] clampLines(CFontRenderer font, String text, double width, int maxLines) {
            String[] wrapped = font.fitWidth(text, width);
            if (wrapped == null || wrapped.length == 0) return new String[]{""};
            int count = Math.min(maxLines, wrapped.length);
            String[] lines = new String[count];
            for (int index = 0; index < count; index++) lines[index] = wrapped[index];
            if (wrapped.length > maxLines) {
                lines[count - 1] = SPlayerStyle.fitTitle(font, lines[count - 1] + "…", width);
            }
            return lines;
        }

        static FavCard forPlaylist(PlayList playlist, double width, double height) {
            return new FavCard(playlist.getCoverLocation(), width, height, false) {
                @Override
                protected String title() {
                    return playlist.getName();
                }

                @Override
                protected List<String> subtitles() {
                    List<String> lines = new ArrayList<>();
                    String creator = playlistCreatorName(playlist);
                    if (creator != null && !creator.trim().isEmpty()) lines.add(creator);
                    lines.add("共 " + Math.max(0, playlist.getCount()) + " 首");
                    return lines;
                }
            }.onOpen(playlist, () -> new PlaylistPanel(playlist));
        }

        static FavCard forAlbum(ArtistCatalogService.ArtistAlbum album, double width, double height) {
            return new FavCard(ArtistPanel.imageLocation(MusicPlatform.NETEASE, album.id, album.cover),
                    width, height, false) {
                @Override
                protected String title() {
                    return album.name;
                }

                @Override
                protected List<String> subtitles() {
                    List<String> lines = new ArrayList<>();
                    if (album.artist != null && !album.artist.trim().isEmpty()) lines.add(album.artist);
                    lines.add(album.trackCount > 0 ? "共 " + album.trackCount + " 首" : "专辑");
                    return lines;
                }
            }.onOpen(album, () -> albumPage(album));
        }

        static FavCard forArtist(ArtistCatalogService.ArtistRef artist, double width, double height) {
            return new FavCard(ArtistPanel.imageLocation(artist.platform, artist.id, artist.cover),
                    width, height, true) {
                @Override
                protected String title() {
                    return artist.name;
                }
            }.onOpen(artist, () -> new ArtistPanel(artist));
        }

        /** 点开整卡的动作；构造完立刻挂上。包内可见：匿名子类的实例上解析不到私有方法。 */
        FavCard onOpen(Object item, java.util.function.Supplier<NCMPanel> page) {
            identity = item;
            this.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                if (mouseButton != 0) return false;
                feedback.click();
                page.get().openFromCard(this, item, artwork, cover, getParent().getParent());
                return true;
            });
            return this;
        }
    }

    /**
     * 收藏的专辑 → 曲目页（SPlayer：{@code /collection/netease/album/{id}}）。
     * 后台取全专辑曲目（{@code loadAlbumSongs} 只支持酷狗 / QQ / 网易，本页只出网易的收藏专辑），
     * 组成一张接「最近播放」的虚拟单再进 {@code PlaylistPanel} —— 与歌手页开专辑同一条路。
     */
    private static PlaylistPanel albumPage(ArtistCatalogService.ArtistAlbum album) {
        PlayList shell = new PlayList(-920_000_000L, album.name, album.cover, album.trackCount,
                0L, null, album.artist, 0L);
        shell.setPlatform(MusicPlatform.NETEASE);
        shell.setPlatformPlaylistId(album.id);
        return PlaylistPanel.asyncPreview(
                shell, SPlayerIcons.MUSIC, "专辑曲目加载失败或暂无歌曲", () -> {
                    List<Music> loaded = ArtistCatalogService.loadAlbumSongs(MusicPlatform.NETEASE, album.id, 300);
                    if (loaded == null || loaded.isEmpty()) return null;
                    PlayList playlist = new PlayList(-920_000_000L, album.name, album.cover, loaded.size(),
                            0L, null, album.artist, 0L);
                    playlist.setPlatform(MusicPlatform.NETEASE);
                    playlist.setPlatformPlaylistId(album.id);
                    playlist.setSearchMode(true);
                    playlist.setMusics(new CopyOnWriteArrayList<>(loaded));
                    playlist.setMusicsQueried(true);
                    playlist.setMusicsLoaded(true);
                    return playlist;
                });
    }
}

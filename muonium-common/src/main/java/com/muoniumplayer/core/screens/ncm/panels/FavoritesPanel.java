package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.render.skija.SkijaClip;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 侧栏固定栏目「我的收藏」（SPlayer 的 {@code Favorites} 页）：歌单 / 专辑 / 歌手三个 tab 的封面网格。
 *
 * <p>数据由打开方按<b>当前音源此刻的能力</b>取好传进来 —— 面板只管展示、搜索与跳转，不自己挑平台。
 * 能力边界（哪一栏哪个音源有数据）见 {@code NCMScreen#openFavorites} 与实现约定文档；某一栏拿不到
 * 数据时这里如实给空态，不拼假数据。</p>
 *
 * <p>卡片与网格按 SPlayer {@code CoverCard}/{@code CoverList}：悬停 {@code bg-primary/10}、
 * 封面放大 1.08 并压暗、右下角 36px 播放钮（歌手卡是居中头像）、信息区标题两行 + 副标题。
 * 信息区比 SPlayer 的估算值高一档：本页歌单卡是「创建者 + 共 N 首」两行副标题（对照验收截图），
 * {@code 76px} 只够一行。</p>
 */
public class FavoritesPanel extends NCMPanel {

    /** SPlayer {@code CoverList}：{@code minSize 140}、{@code gap 20}；信息区按两行副标题加高。 */
    private static final double GRID_MIN_CARD = SPlayerStyle.px(140);
    private static final double GRID_GAP = SPlayerStyle.px(20);
    private static final double GRID_INFO_HEIGHT = SPlayerStyle.px(92);
    private static final double LIST_SIDE = SPlayerStyle.px(20);
    private static final double INFO_PADDING = SPlayerStyle.px(10);
    private static final double TITLE_LINE = SPlayerStyle.px(19.25);
    private static final double SUBTITLE_LINE = SPlayerStyle.px(16);
    private static final double PLAY_SIZE = SPlayerStyle.px(36);

    private final List<PlayList> playlists;
    private final List<ArtistCatalogService.ArtistAlbum> albums;
    private final List<ArtistCatalogService.ArtistRef> artists;

    private DetailHeader header;
    private SPlayerTabs tabs;
    private SPlayerSearchField search;
    private ScrollPanel grid;
    private PanelStateWidget state;
    /** 0 = 歌单，1 = 专辑，2 = 歌手。 */
    private int selectedTab;
    private String filterText = "";
    private double gridViewport = -1.0;

    public FavoritesPanel(List<PlayList> playlists, List<ArtistCatalogService.ArtistAlbum> albums,
                          List<ArtistCatalogService.ArtistRef> artists) {
        this.playlists = playlists == null ? new ArrayList<>() : new ArrayList<>(playlists);
        this.albums = albums == null ? new ArrayList<>() : new ArrayList<>(albums);
        this.artists = artists == null ? new ArrayList<>() : new ArrayList<>(artists);
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.selectedTab = 0;
        this.filterText = "";
        this.gridViewport = -1.0;

        this.header = new DetailHeader();
        this.addChild(this.header);
        this.header.title(() -> "我的收藏")
                .titleNote(this::countNote, SPlayerIcons.LIST_MUSIC);

        this.tabs = new SPlayerTabs();
        this.addChild(this.tabs);
        this.header.tabs(this.tabs);
        this.tabs.tabs("歌单", "专辑", "歌手").selected(0)
                .onSelect(index -> this.switchTab(index));

        this.search = new SPlayerSearchField();
        this.addChild(this.search);
        this.header.search(this.search);
        this.search.setTextChangedCallback(text -> {
            this.filterText = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            this.relayoutGrid();
        });

        this.grid = new ScrollPanel();
        this.addChild(this.grid);
        this.grid.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.grid.setSpacing(GRID_GAP);
        this.grid.setBeforeRenderCallback(() -> {
            this.grid.setBounds(LIST_SIDE, 0,
                    Math.max(1.0, this.getWidth() - LIST_SIDE * 2), Math.max(0.0, this.getHeight() - this.header.height()));
            this.grid.setMargin(0);
            this.relayoutGrid();
        });
        this.header.watch(this.grid);

        this.state = PanelStateWidget.cover(this, this.grid);
        this.relayoutGrid();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        super.onRender(mouseX, mouseY);
    }

    /** 页头的计数行：与 SPlayer 的 {@code common.total*} 同一套词，按当前 tab 换。 */
    private String countNote() {
        int count = this.currentCount();
        return this.selectedTab == 0 ? "共 " + count + " 个歌单"
                : this.selectedTab == 1 ? "共 " + count + " 张专辑" : "共 " + count + " 位歌手";
    }

    private void switchTab(int index) {
        if (index == this.selectedTab) return;
        this.selectedTab = Math.max(0, Math.min(2, index));
        this.gridViewport = -1.0;
        this.grid.scrollToOffsetImmediately(0);
        this.relayoutGrid();
    }

    /** 当前 tab 的条目数（不含筛选 —— 计数行报的是总量）。 */
    private int currentCount() {
        if (this.selectedTab == 0) return this.playlists.size();
        if (this.selectedTab == 1) return this.albums.size();
        return this.artists.size();
    }

    /** 当前 tab 去掉搜索词之后还剩的条目数。 */
    private int filteredCount() {
        if (this.filterText.isEmpty()) return this.currentCount();
        int matched = 0;
        for (String haystack : this.currentHaystacks()) {
            if (haystack.contains(this.filterText)) matched++;
        }
        return matched;
    }

    /** 当前 tab 每个条目的搜索串（标题 + 副标题，小写）。 */
    private List<String> currentHaystacks() {
        List<String> haystacks = new ArrayList<>();
        if (this.selectedTab == 0) {
            for (PlayList playlist : this.playlists) {
                haystacks.add(lower(playlist.getName() + " " + playlistCreatorName(playlist)));
            }
        } else if (this.selectedTab == 1) {
            for (ArtistCatalogService.ArtistAlbum album : this.albums) {
                haystacks.add(lower(album.name + " " + album.artist));
            }
        } else {
            for (ArtistCatalogService.ArtistRef artist : this.artists) {
                haystacks.add(lower(artist.name + " " + artist.description));
            }
        }
        return haystacks;
    }

    private static String lower(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }

    /** 歌单卡片的创建者行：没有创建者时退到平台名（与 {@code PlaylistPanel#creatorName} 同一口径）。 */
    private static String playlistCreatorName(PlayList playlist) {
        if (playlist.isLocalPlaylist()) return "Mu本地";
        com.muoniumplayer.core.ncm.music.dto.User creator = playlist.getCreator();
        String name = creator == null ? "" : creator.getName();
        return name == null || name.trim().isEmpty()
                ? playlist.getPlatform().getDisplayName() : name;
    }

    /**
     * 重建网格。视口宽度没变时直接跳过（拖窗口才会换列数）；数据与筛选在每次进 tab / 输入时强制
     * 重排一次（{@code gridViewport} 置 -1）。
     */
    private void relayoutGrid() {
        if (this.grid == null) return;
        double viewport = this.grid.getWidth() - LIST_SIDE * 2;
        if (viewport <= 1.0 || viewport == this.gridViewport) {
            this.syncState();
            return;
        }
        this.gridViewport = viewport;
        this.grid.getChildren().clear();

        int columns = Math.max(1, (int) Math.floor((viewport + GRID_GAP) / (GRID_MIN_CARD + GRID_GAP)));
        double cardWidth = (viewport - (columns - 1) * GRID_GAP) / columns;
        double cardHeight = cardWidth + GRID_INFO_HEIGHT;
        String needle = this.filterText;

        if (this.selectedTab == 0) {
            List<PlayList> visible = new ArrayList<>();
            for (PlayList playlist : this.playlists) {
                if (needle.isEmpty() || lower(playlist.getName() + " " + playlistCreatorName(playlist)).contains(needle)) {
                    visible.add(playlist);
                }
            }
            this.buildRows(visible.size(), columns, cardWidth, cardHeight, (row, column) -> {
                PlayList playlist = visible.get(row * columns + column);
                FavCard card = FavCard.forPlaylist(playlist, cardWidth, cardHeight);
                card.setPosition(column * (cardWidth + GRID_GAP), 0);
                return card;
            });
        } else if (this.selectedTab == 1) {
            List<ArtistCatalogService.ArtistAlbum> visible = new ArrayList<>();
            for (ArtistCatalogService.ArtistAlbum album : this.albums) {
                if (needle.isEmpty() || lower(album.name + " " + album.artist).contains(needle)) {
                    visible.add(album);
                }
            }
            this.buildRows(visible.size(), columns, cardWidth, cardHeight, (row, column) -> {
                ArtistCatalogService.ArtistAlbum album = visible.get(row * columns + column);
                FavCard card = FavCard.forAlbum(album, cardWidth, cardHeight);
                card.setPosition(column * (cardWidth + GRID_GAP), 0);
                return card;
            });
        } else {
            List<ArtistCatalogService.ArtistRef> visible = new ArrayList<>();
            for (ArtistCatalogService.ArtistRef artist : this.artists) {
                if (needle.isEmpty() || lower(artist.name + " " + artist.description).contains(needle)) {
                    visible.add(artist);
                }
            }
            this.buildRows(visible.size(), columns, cardWidth, cardHeight, (row, column) -> {
                ArtistCatalogService.ArtistRef artist = visible.get(row * columns + column);
                FavCard card = FavCard.forArtist(artist, cardWidth, cardHeight);
                card.setPosition(column * (cardWidth + GRID_GAP), 0);
                return card;
            });
        }
        this.syncState();
    }

    /** 按 SPlayer {@code CoverList} 的行 × 列摆卡片；{@code cardAt} 负责按行列取数据建卡。 */
    private void buildRows(int count, int columns, double cardWidth, double cardHeight, CardFactory cardAt) {
        for (int start = 0; start < count; start += columns) {
            int row = start / columns;
            Panel rowPanel = new Panel();
            rowPanel.setClickable(false);
            double rowWidth = viewportWidth();
            rowPanel.setBeforeRenderCallback(() -> rowPanel.setBounds(
                    (this.grid.getWidth() - rowWidth) * .5, rowPanel.getRelativeY(), rowWidth, cardHeight));
            for (int column = 0; column < columns && start + column < count; column++) {
                FavCard card = cardAt.at(row, column);
                rowPanel.addChild(card);
            }
            this.grid.addChild(rowPanel);
        }
    }

    private double viewportWidth() {
        return Math.max(1.0, this.grid.getWidth() - LIST_SIDE * 2);
    }

    /** 按行列建一张卡。 */
    private interface CardFactory {
        FavCard at(int row, int column);
    }

    /** 当前 tab 没有任何条目（或被搜索滤空）时给一行空态；能看的条目存在就清掉。 */
    private void syncState() {
        if (this.state == null) return;
        if (this.filteredCount() == 0) {
            if (this.selectedTab == 0) {
                this.state.empty(SPlayerIcons.STAR, this.playlistsHint());
            } else if (this.selectedTab == 1) {
                this.state.empty(SPlayerIcons.DISC, NeteaseMusicService.getCurrentPlatform() == MusicPlatform.NETEASE
                        ? "还没有收藏的专辑" : "当前音源暂不支持收藏的专辑");
            } else {
                this.state.empty(SPlayerIcons.USER, NeteaseMusicService.getCurrentPlatform() == MusicPlatform.NETEASE
                        ? "还没有收藏的歌手" : "当前音源暂不支持收藏的歌手");
            }
            return;
        }
        this.state.clear();
    }

    /** 歌单栏的空态文案：按平台有没有「收藏歌单」这个概念分两种说法。 */
    private String playlistsHint() {
        MusicPlatform platform = NeteaseMusicService.getCurrentPlatform();
        if (platform == MusicPlatform.KUWO || platform == MusicPlatform.MIGU
                || platform == MusicPlatform.GD) {
            return "当前音源没有可读取的收藏歌单";
        }
        return "还没有收藏的歌单";
    }

    // ------------------------------------------------------------------
    // 卡片（SPlayer CoverCard：方形 = 歌单/专辑，圆形 = 歌手）
    // ------------------------------------------------------------------

    private static abstract class FavCard extends Panel {
        private final double coverSize;
        private final boolean round;
        private final RoundedImageWidget cover;
        private float hover;
        private boolean clipped;

        FavCard(Location coverLocation, double width, double height, boolean round) {
            this.coverSize = width;
            this.round = round;
            this.setShouldOverrideMouseCursor(true);
            this.cover = new RoundedImageWidget(() -> coverLocation, 0, 0, 0, 0);
            this.cover.fadeIn();
            this.cover.setLinearFilter(true);
            this.cover.setClickable(false);
            this.addChild(this.cover);
            this.setBounds(0, 0, width, height);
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
            double grown = this.coverSize * (1.08 - 1.0) * this.hover;
            this.cover.setBounds(-grown * .5, -grown * .5, this.coverSize + grown, this.coverSize + grown);
            this.cover.setRadius(this.round ? this.coverSize * .5 : SPlayerStyle.RADIUS_XL);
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
            double coverRadius = this.round ? this.coverSize * .5 : SPlayerStyle.RADIUS_XL;
            // group-hover:brightness-80：封面上压一层两成黑。
            if (this.hover > .01f) {
                SPlayerStyle.fill(x, y, this.coverSize, this.coverSize, coverRadius,
                        SPlayerStyle.a(0x000000, .20 * this.hover, alpha));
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
                        SPlayerStyle.a(0xFFFFFF, .50 * this.hover, alpha));
                SPlayerIcons.draw(SPlayerIcons.PLAY, playX + PLAY_SIZE * .5, playY + PLAY_SIZE * .5,
                        SPlayerStyle.px(18), SPlayerStyle.a(0xFFFFFF, 1.0 * this.hover, alpha));
            }
            this.drawInfo(x, y, alpha);
        }

        /** 信息区：标题最多两行；副标题行数与内容由子类决定。 */
        private void drawInfo(double x, double y, float alpha) {
            double textX = x + INFO_PADDING;
            double textWidth = Math.max(1.0, this.getWidth() - INFO_PADDING * 2);
            double top = y + this.coverSize + INFO_PADDING;
            CFontRenderer titleFont = SPlayerStyle.textSm(false);
            String[] lines = clampLines(titleFont, this.title(), textWidth, this.round ? 1 : 2);
            int titleColor = SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha);
            int subtitleColor = SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, alpha);
            if (this.round) {
                // 歌手卡居中（SPlayer：type artist 时 items-center text-center）。
                CFontRenderer font = SPlayerStyle.textSm(false);
                for (int index = 0; index < lines.length; index++) {
                    String line = lines[index];
                    double textLeft = textX + Math.max(0.0, (textWidth - font.getStringWidthD(line)) * .5);
                    SPlayerStyle.text(font, line, textLeft,
                            top + TITLE_LINE * (index + .5), textWidth, titleColor);
                }
                return;
            }
            for (int index = 0; index < lines.length; index++) {
                SPlayerStyle.text(titleFont, lines[index], textX, top + TITLE_LINE * (index + .5), textWidth, titleColor);
            }
            int lineCount = Math.max(1, lines.length);
            List<String> subtitles = this.subtitles();
            for (int index = 0; index < subtitles.size(); index++) {
                SPlayerStyle.text(SPlayerStyle.textXs(false), subtitles.get(index), textX,
                        top + TITLE_LINE * lineCount + SPlayerStyle.px(2) + SUBTITLE_LINE * (index + .5),
                        textWidth, subtitleColor);
            }
        }

        protected abstract String title();

        /** 方形卡的副标题行（创建者 / 歌手、共 N 首）；空串的行跳过。 */
        protected List<String> subtitles() {
            return new ArrayList<>();
        }

        /** {@code line-clamp-n}：按宽度折行，超出截断加省略号（ArtistPanel 同款）。 */
        private static String[] clampLines(CFontRenderer font, String text, double width, int maxLines) {
            String[] wrapped = font.fitWidth(text, width);
            if (wrapped == null || wrapped.length == 0) return new String[]{""};
            int count = Math.min(maxLines, wrapped.length);
            String[] lines = new String[count];
            for (int index = 0; index < count; index++) lines[index] = wrapped[index];
            if (wrapped.length > maxLines) {
                lines[count - 1] = SPlayerStyle.truncate(font, lines[count - 1] + "…", width);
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
            }.onOpen(() -> NCMScreen.getInstance().setCurrentPanel(new PlaylistPanel(playlist)));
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
            }.onOpen(() -> openAlbum(album));
        }

        static FavCard forArtist(ArtistCatalogService.ArtistRef artist, double width, double height) {
            return new FavCard(ArtistPanel.imageLocation(artist.platform, artist.id, artist.cover),
                    width, height, true) {
                @Override
                protected String title() {
                    return artist.name;
                }
            }.onOpen(() -> NCMScreen.getInstance().setCurrentPanel(new ArtistPanel(artist)));
        }

        /** 点开整卡的动作；构造完立刻挂上。包内可见：匿名子类的实例上解析不到私有方法。 */
        FavCard onOpen(Runnable open) {
            this.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                if (mouseButton != 0) return false;
                open.run();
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
    private static void openAlbum(ArtistCatalogService.ArtistAlbum album) {
        MultiThreadingUtil.runAsync(() -> {
            List<Music> tracks = new ArrayList<>();
            try {
                tracks = ArtistCatalogService.loadAlbumSongs(MusicPlatform.NETEASE, album.id, 300);
            } catch (Throwable failure) {
                System.err.println("[Music] favorite album detail failed: " + failure);
            }
            List<Music> loaded = tracks;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (loaded.isEmpty()) return;
                PlayList playlist = new PlayList(-920_000_000L, album.name, album.cover, loaded.size(),
                        0L, null, album.artist, 0L);
                playlist.setPlatform(MusicPlatform.NETEASE);
                playlist.setPlatformPlaylistId(album.id);
                playlist.setSearchMode(true);
                playlist.setSearchResultList(true);
                playlist.setMusics(new CopyOnWriteArrayList<>(loaded));
                playlist.setMusicsQueried(true);
                playlist.setMusicsLoaded(true);
                NCMScreen.getInstance().setCurrentPanel(new PlaylistPanel(playlist, album.name));
            });
        });
    }
}

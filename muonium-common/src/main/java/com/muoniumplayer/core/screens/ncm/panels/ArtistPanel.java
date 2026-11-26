package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Provider-backed artist page. Only verified artist APIs create ArtistRef instances. */
public final class ArtistPanel extends NCMPanel {
    private static final double MARGIN = SPlayerStyle.px(18);
    private final ArtistCatalogService.ArtistRef requestedArtist;
    private final ScrollPanel list = new ScrollPanel();
    private ArtistCatalogService.ArtistPage page;
    private boolean loading;
    private boolean loadingMore;
    private boolean showAlbums;
    private long requestGeneration;
    private String status = "正在加载歌手…";

    public ArtistPanel(ArtistCatalogService.ArtistRef artist) {
        this.requestedArtist = artist;
    }

    @Override
    public void onInit() {
        if (this.requestedArtist == null) return;
        this.getChildren().clear();
        this.addChild(this.list);
        this.list.setSpacing(SPlayerStyle.px(3));
        this.list.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.list.setBeforeRenderCallback(() -> this.list.setBounds(MARGIN, SPlayerStyle.px(150),
                Math.max(1.0, this.getWidth() - MARGIN * 2), Math.max(1.0, this.getHeight() - SPlayerStyle.px(162))));
        this.renderHeader();
        this.renderList();
        this.loadPage(0, true);
    }

    private void renderHeader() {
        Location avatarLocation = imageLocation(this.requestedArtist.platform, this.requestedArtist.id,
                this.requestedArtist.cover);
        RoundedImageWidget avatar = new RoundedImageWidget(() -> avatarLocation, 0, 0, 0, 0);
        avatar.fadeIn();
        avatar.setLinearFilter(true);
        avatar.setClickable(false);
        this.addChild(avatar);
        avatar.setBeforeRenderCallback(() -> {
            double size = this.getWidth() < SPlayerStyle.px(500) ? SPlayerStyle.px(76) : SPlayerStyle.px(112);
            avatar.setBounds(size, size);
            avatar.setRadius(size * .5);
            avatar.setPosition(MARGIN, SPlayerStyle.px(14));
        });
        Label name = new Label(() -> page == null ? requestedArtist.name : page.artist.name, true);
        this.addChild(name);
        name.setBeforeRenderCallback(() -> {
            double avatarSize = this.getWidth() < SPlayerStyle.px(500) ? SPlayerStyle.px(76) : SPlayerStyle.px(112);
            name.setBounds(Math.max(1.0, this.getWidth() - avatarSize - MARGIN * 2 - SPlayerStyle.px(18)),
                    SPlayerStyle.px(36));
            name.setPosition(MARGIN + avatarSize + SPlayerStyle.px(18), SPlayerStyle.px(33));
        });
        Label details = new Label(() -> {
            if (page == null) return "";
            String counts = page.artist.songCount + " 首歌曲  ·  " + page.artist.albumCount + " 张专辑";
            String description = page.artist.description == null ? "" : page.artist.description.trim();
            return description.isEmpty() ? counts : counts + "  ·  " + description;
        }, false);
        this.addChild(details);
        details.setBeforeRenderCallback(() -> {
            double avatarSize = this.getWidth() < SPlayerStyle.px(500) ? SPlayerStyle.px(76) : SPlayerStyle.px(112);
            details.setBounds(Math.max(1.0, this.getWidth() - avatarSize - MARGIN * 2 - SPlayerStyle.px(18)),
                    SPlayerStyle.px(20));
            details.setPosition(MARGIN + avatarSize + SPlayerStyle.px(18), SPlayerStyle.px(69));
        });
        Tab songs = new Tab("歌曲", () -> this.switchTab(false));
        Tab albums = new Tab("专辑", () -> this.switchTab(true));
        this.addChild(songs, albums);
        songs.setBeforeRenderCallback(() -> {
            songs.setBounds(SPlayerStyle.px(68), SPlayerStyle.px(30));
            songs.setPosition(MARGIN, SPlayerStyle.px(112));
            songs.setSelected(!showAlbums);
        });
        albums.setBeforeRenderCallback(() -> {
            albums.setBounds(SPlayerStyle.px(68), SPlayerStyle.px(30));
            albums.setPosition(MARGIN + SPlayerStyle.px(74), SPlayerStyle.px(112));
            albums.setSelected(showAlbums);
        });
    }

    private void switchTab(boolean albums) {
        this.showAlbums = albums;
        this.renderList();
    }

    private void loadPage(int offset, boolean replace) {
        if (this.loading || (!replace && this.loadingMore)) return;
        if (replace) this.loading = true; else this.loadingMore = true;
        final long generation = ++this.requestGeneration;
        final int start = replace ? 0 : this.page == null ? 0 : this.page.songs.size();
        ArtistCatalogService.ArtistRef ref = this.page == null ? this.requestedArtist : this.page.artist;
        this.status = replace ? "正在加载歌手…" : "正在加载更多歌曲…";
        if (replace) this.renderList();
        MultiThreadingUtil.runAsync(() -> {
            ArtistCatalogService.ArtistPage loaded = null;
            String error = null;
            try {
                loaded = ArtistCatalogService.load(ref, start, 50);
            } catch (Throwable failure) {
                error = failure.getMessage();
                System.err.println("[Music] artist detail failed: " + failure);
            }
            ArtistCatalogService.ArtistPage result = loaded;
            String failureText = error;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (generation != requestGeneration || NCMScreen.getInstance().getCurrentPanel() != this) return;
                loading = false;
                loadingMore = false;
                if (result == null) {
                    status = failureText == null || failureText.isEmpty() ? "歌手信息加载失败" : "加载失败：" + failureText;
                    renderList();
                    return;
                }
                ArtistCatalogService.ArtistPage next = result;
                if (!replace && page != null) {
                    List<Music> merged = new ArrayList<>(page.songs);
                    merged.addAll(next.songs);
                    next = new ArtistCatalogService.ArtistPage(next.artist, merged, next.albums, next.moreSongs);
                }
                page = next;
                status = "";
                renderList();
            });
        });
    }

    private void renderList() {
        this.list.getChildren().clear();
        if (this.page == null) {
            Label empty = new Label(status, false);
            this.list.addChild(empty);
            empty.setClickable(false);
            empty.setBeforeRenderCallback(() -> {
                empty.setBounds(this.list.getWidth(), SPlayerStyle.px(42));
                empty.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            });
            return;
        }
        if (this.showAlbums) {
            for (ArtistCatalogService.ArtistAlbum album : this.page.albums) this.list.addChild(new AlbumRow(album));
            if (this.page.albums.isEmpty()) this.addEmpty("暂无专辑");
        } else {
            PlayList playlist = playlistForSongs(page.artist, page.songs, page.artist.name, page.artist.cover);
            for (int index = 0; index < this.page.songs.size(); index++) {
                this.list.addChild(new MusicWidget(this.page.songs.get(index), playlist, index));
            }
            if (this.page.songs.isEmpty()) this.addEmpty("暂无歌曲");
            if (this.page.moreSongs) this.list.addChild(new MoreRow());
        }
    }

    private void addEmpty(String message) {
        Label empty = new Label(message, false);
        this.list.addChild(empty);
        empty.setClickable(false);
        empty.setBeforeRenderCallback(() -> {
            empty.setBounds(this.list.getWidth(), SPlayerStyle.px(40));
            empty.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        });
    }

    private static PlayList playlistForSongs(ArtistCatalogService.ArtistRef artist, List<Music> songs,
                                             String title, String cover) {
        PlayList playlist = new PlayList(0L, title, cover, songs.size(), 0L, null,
                "歌手/专辑歌曲", 0L);
        playlist.setPlatform(artist.platform);
        playlist.setPlatformPlaylistId(artist.id);
        playlist.setSearchMode(true);
        playlist.setSearchResultList(true);
        playlist.setMusics(new CopyOnWriteArrayList<>(songs));
        playlist.setMusicsQueried(true);
        playlist.setMusicsLoaded(true);
        return playlist;
    }

    private void openAlbum(ArtistCatalogService.ArtistAlbum album) {
        final long generation = ++this.requestGeneration;
        this.loading = true;
        this.status = "正在加载专辑…";
        this.list.getChildren().clear();
        MultiThreadingUtil.runAsync(() -> {
            List<Music> tracks = ArtistCatalogService.loadAlbumSongs(requestedArtist.platform, album.id, 300);
            MultiThreadingUtil.runOnMainThread(() -> {
                if (generation != requestGeneration || NCMScreen.getInstance().getCurrentPanel() != this) return;
                loading = false;
                if (tracks.isEmpty()) {
                    status = "专辑曲目暂不可用";
                    renderList();
                    return;
                }
                PlayList playlist = playlistForSongs(page.artist, tracks, album.name, album.cover);
                NCMScreen.getInstance().setCurrentPanel(new PlaylistPanel(playlist));
            });
        });
    }

    private final class AlbumRow extends Panel {
        private final ArtistCatalogService.ArtistAlbum album;
        private final RoundedImageWidget cover;
        private float hover;

        AlbumRow(ArtistCatalogService.ArtistAlbum album) {
            this.album = album;
            this.setShouldOverrideMouseCursor(true);
            Location location = imageLocation(requestedArtist.platform, album.id, album.cover);
            this.cover = new RoundedImageWidget(() -> location, 0, 0, 0, 0);
            this.cover.fadeIn();
            this.cover.setClickable(false);
            this.addChild(this.cover);
            this.setBounds(0, 0, 1, SPlayerStyle.px(54));
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), SPlayerStyle.px(54)));
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                openAlbum(album);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover, this.isHovering() ? 1f : 0f);
            SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_LG,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .05 * this.hover, this.getAlpha()));
            double size = SPlayerStyle.px(44);
            this.cover.setBounds(SPlayerStyle.px(8), SPlayerStyle.px(4), size, size);
            this.cover.setRadius(SPlayerStyle.RADIUS_MD);
            double textX = SPlayerStyle.px(64);
            SPlayerStyle.text(SPlayerStyle.textSm(true), album.name, this.getX() + textX,
                    this.getY() + SPlayerStyle.px(17), this.getWidth() - textX - SPlayerStyle.px(28),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
            SPlayerStyle.text(SPlayerStyle.textXs(false), album.trackCount + " 首歌曲",
                    this.getX() + textX, this.getY() + SPlayerStyle.px(34), this.getWidth() - textX - SPlayerStyle.px(28),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .60, this.getAlpha()));
            SPlayerIcons.draw(SPlayerIcons.CHEVRON_RIGHT, this.getX() + this.getWidth() - SPlayerStyle.px(14),
                    this.getY() + this.getHeight() * .5, SPlayerStyle.px(14),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .5, this.getAlpha()));
        }
    }

    private final class MoreRow extends Panel {
        MoreRow() {
            this.setShouldOverrideMouseCursor(true);
            this.setBounds(0, 0, 1, SPlayerStyle.px(36));
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), SPlayerStyle.px(36)));
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                loadPage(page.songs.size(), false);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_LG,
                    SPlayerStyle.a(SPlayerStyle.primary(), this.isHovering() ? .12 : .06, this.getAlpha()));
            SPlayerStyle.text(SPlayerStyle.textSm(true), loadingMore ? "正在加载…" : "加载更多歌曲",
                    this.getX(), this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, this.getAlpha()));
        }
    }

    private static final class Label extends Panel {
        private final java.util.function.Supplier<String> text;
        private final boolean large;

        Label(String text, boolean large) { this(() -> text, large); }
        Label(java.util.function.Supplier<String> text, boolean large) { this.text = text; this.large = large; }

        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.text(this.large ? SPlayerStyle.text2xl() : SPlayerStyle.textSm(false), this.text.get(),
                    this.getX(), this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
        }
    }

    private static final class Tab extends Panel {
        private final String title;
        private final Runnable action;
        private boolean selected;

        Tab(String title, Runnable action) {
            this.title = title;
            this.action = action;
            this.setShouldOverrideMouseCursor(true);
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                this.action.run();
                return true;
            });
        }

        void setSelected(boolean selected) { this.selected = selected; }

        @Override
        public void onRender(double mouseX, double mouseY) {
            if (this.selected || this.isHovering()) {
                SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.a(SPlayerStyle.primary(), this.selected ? .12 : .05, this.getAlpha()));
            }
            SPlayerStyle.text(SPlayerStyle.textSm(this.selected), this.title,
                    this.getX(), this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.a(this.selected ? SPlayerStyle.primary() : SPlayerStyle.onSurfaceVariant(),
                            1.0, this.getAlpha()));
        }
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
}

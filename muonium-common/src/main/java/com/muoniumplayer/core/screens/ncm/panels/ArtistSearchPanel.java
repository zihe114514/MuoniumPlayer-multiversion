package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.List;

/** Search and disambiguate artist names before opening a provider-backed artist profile. */
public final class ArtistSearchPanel extends NCMPanel {
    private static final double MARGIN = SPlayerStyle.PAGE_INSET;
    private MusicPlatform platform;
    private final String keyword;
    private final ScrollPanel results = new ScrollPanel();
    private List<ArtistCatalogService.ArtistRef> artists = new ArrayList<>();
    private boolean loading = true;
    private String status = "正在搜索歌手…";
    private long requestTicket;

    public ArtistSearchPanel(MusicPlatform platform, String keyword) {
        this.platform = platform == null ? MusicPlatform.NETEASE : platform;
        this.keyword = keyword == null ? "" : keyword.trim();
    }

    /** 切换音源后停留在歌手搜索页并按当前音源自动重新搜索（不支持的平台明确提示空态）。 */
    public void reloadForCurrentSource() {
        this.platform = MusicServices.getCurrentPlatform();
        if (!UnifiedMusicSearchService.supports(this.platform)) {
            ++this.requestTicket;
            this.artists = new ArrayList<>();
            this.loading = false;
            this.status = this.platform.getDisplayName() + " 暂不支持歌手搜索";
            this.renderResults();
            return;
        }
        this.results.scrollToOffsetImmediately(0);
        this.load();
    }

    /** History DTO artist IDs may be name hashes, so resolve every provider route through search. */
    public static boolean openFromHistory(Music music, String artistName) {
        if (music == null) return false;
        MusicPlatform platform = music.getSource();
        if (platform != MusicPlatform.NETEASE && platform != MusicPlatform.QQ && platform != MusicPlatform.KUGOU) {
            return false;
        }
        NCMScreen.getInstance().setCurrentPanel(new ArtistSearchPanel(platform, artistName));
        return true;
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.addChild(this.results);
        Label title = new Label("歌手搜索 · " + this.keyword, true);
        this.addChild(title);
        title.setBeforeRenderCallback(() -> {
            title.setBounds(Math.max(1.0, this.getWidth() - MARGIN * 2), SPlayerStyle.px(30));
            title.setPosition(MARGIN, SPlayerStyle.px(12));
            title.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
        });
        Label subtitle = new Label(() -> this.status, false);
        this.addChild(subtitle);
        subtitle.setBeforeRenderCallback(() -> {
            subtitle.setBounds(Math.max(1.0, this.getWidth() - MARGIN * 2), SPlayerStyle.px(20));
            subtitle.setPosition(MARGIN, SPlayerStyle.px(43));
            subtitle.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        });
        this.results.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.results.setSpacing(SPlayerStyle.px(6));
        this.results.setBeforeRenderCallback(() -> this.results.setBounds(MARGIN, SPlayerStyle.px(72),
                Math.max(1.0, this.getWidth() - MARGIN * 2), Math.max(1.0, this.getHeight() - SPlayerStyle.px(84))));
        this.load();
    }

    private void load() {
        final long ticket = ++this.requestTicket;
        this.loading = true;
        this.status = "正在搜索歌手…";
        MultiThreadingUtil.runAsync(() -> {
            List<ArtistCatalogService.ArtistRef> found = new ArrayList<>();
            String failure = null;
            try {
                found = ArtistCatalogService.search(this.platform, this.keyword, 0, 50);
            } catch (Throwable throwable) {
                failure = throwable.getMessage();
                System.err.println("[Music] artist search failed: " + throwable);
            }
            List<ArtistCatalogService.ArtistRef> result = found;
            String error = failure;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (ticket != this.requestTicket) return;
                if (!NCMScreen.getInstance().isContentPanelActive(this)) {
                    resumeLoadOnReturn(() -> {
                        if (ticket == this.requestTicket) load();
                    });
                    return;
                }
                this.artists = result;
                this.loading = false;
                this.status = error == null || error.isEmpty()
                        ? result.isEmpty() ? "没有找到匹配的歌手" : "找到 " + result.size() + " 位歌手"
                        : "歌手搜索失败：" + error;
                this.renderResults();
            });
        });
    }

    private void renderResults() {
        this.results.getChildren().clear();
        if (this.loading) return;
        if (this.artists.isEmpty()) {
            Label empty = new Label(this.status, false);
            this.results.addChild(empty);
            empty.setClickable(false);
            empty.setBeforeRenderCallback(() -> {
                empty.setBounds(this.results.getWidth(), SPlayerStyle.px(44));
                empty.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            });
            return;
        }
        for (ArtistCatalogService.ArtistRef artist : this.artists) this.results.addChild(new ArtistRow(artist));
    }

    private final class Label extends Panel {
        private final java.util.function.Supplier<String> text;
        private final boolean bold;

        Label(String text, boolean bold) { this(() -> text, bold); }
        Label(java.util.function.Supplier<String> text, boolean bold) { this.text = text; this.bold = bold; }

        @Override
        public void onRender(double mouseX, double mouseY) {
            pageEntrance.advance();
            pageEntrance.line(this.bold ? SPlayerStyle.pageTitle() : SPlayerStyle.pageMeta(), this.text.get(),
                    this.getX(), this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.onSurface(), getAlpha(), bold ? 0 : .2, bold ? .68 : .95);
        }
    }

    private static final class ArtistRow extends Panel {
        private final ArtistCatalogService.ArtistRef artist;
        private final RoundedImageWidget cover;
        private final ActionFeedback feedback = new ActionFeedback();

        ArtistRow(ArtistCatalogService.ArtistRef artist) {
            this.artist = artist;
            useClickBounds();
            this.setShouldOverrideMouseCursor(true);
            Location location = ArtistPanel.imageLocation(artist.platform, artist.id, artist.cover);
            this.cover = new RoundedImageWidget(() -> location, 0, 0, 0, 0);
            this.cover.fadeIn();
            this.cover.setLinearFilter(true);
            this.cover.setClickable(false);
            this.addChild(this.cover);
            this.setBounds(0, 0, 1, SPlayerStyle.px(58));
            this.setBeforeRenderCallback(() -> this.setBounds(this.getParentWidth(), SPlayerStyle.px(58)));
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                feedback.click();
                NCMScreen.getInstance().setCurrentPanel(new ArtistPanel(artist));
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            feedback.update(testHovered(mouseX, mouseY));
            SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), SPlayerStyle.RADIUS_LG,
                    SPlayerStyle.a(SPlayerStyle.primary(), .08 * feedback.hover() + .12 * feedback.press(), getAlpha()));
            double size = SPlayerStyle.px(42);
            double left = SPlayerStyle.px(10);
            this.cover.setBounds(left, (this.getHeight() - size) * .5, size, size);
            this.cover.setRadius(size * .5);
            CFontRenderer title = SPlayerStyle.textSm(true);
            CFontRenderer meta = SPlayerStyle.textXs(false);
            double textX = left + size + SPlayerStyle.px(12);
            double maxWidth = Math.max(1, this.getWidth() - textX - SPlayerStyle.px(56));
            SPlayerStyle.text(title, this.artist.name, textX, this.getHeight() * .5 - SPlayerStyle.px(7), maxWidth,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
            SPlayerStyle.text(meta, "歌曲 " + this.artist.songCount + "  ·  专辑 " + this.artist.albumCount,
                    textX, this.getHeight() * .5 + SPlayerStyle.px(9), maxWidth,
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .65, this.getAlpha()));
            SPlayerIcons.draw(SPlayerIcons.CHEVRON_RIGHT, this.getX() + this.getWidth() - SPlayerStyle.px(16 - 3 * feedback.hover()),
                    this.getY() + this.getHeight() * .5, SPlayerStyle.px(14) * feedback.scale(),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .55, this.getAlpha()));
        }
    }
}

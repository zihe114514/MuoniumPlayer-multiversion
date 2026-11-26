package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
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

/** Search results grouped by provider and SPlayer's four result categories. */
public final class MusicSearchResultsPanel extends NCMPanel {
    private static final double MARGIN = SPlayerStyle.px(18);
    private static final double GRID_GAP = SPlayerStyle.px(16);
    private static final double MIN_CARD_WIDTH = SPlayerStyle.px(140);
    private static final MusicPlatform[] PROVIDERS = {
            MusicPlatform.NETEASE, MusicPlatform.QQ, MusicPlatform.KUGOU
    };
    private static final UnifiedMusicSearchService.Category[] CATEGORIES =
            UnifiedMusicSearchService.Category.values();

    private final String keyword;
    private final ScrollPanel results = new ScrollPanel();
    private MusicPlatform platform;
    private UnifiedMusicSearchService.Category category;
    private final List<UnifiedMusicSearchService.Item> items = new ArrayList<>();
    private final List<CatalogCard> catalogCards = new ArrayList<>();
    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();
    private boolean catalogLayout;
    private double lastViewportWidth = -1.0;
    private double cardWidth = MIN_CARD_WIDTH;
    private boolean loading;
    private boolean hasMore;
    private int total;
    private long requestTicket;
    private String status = "";

    public MusicSearchResultsPanel(String keyword, MusicPlatform platform,
                                   UnifiedMusicSearchService.Category category) {
        this.keyword = keyword == null ? "" : keyword.trim();
        this.platform = UnifiedMusicSearchService.supports(platform) ? platform : MusicPlatform.NETEASE;
        this.category = category == null ? UnifiedMusicSearchService.Category.SONG : category;
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.addChild(this.results);
        this.results.setSpacing(GRID_GAP);
        this.results.setBeforeRenderCallback(() -> {
            this.results.setBounds(MARGIN, SPlayerStyle.px(112),
                    Math.max(1.0, this.getWidth() - MARGIN * 2),
                    Math.max(1.0, this.getHeight() - SPlayerStyle.px(126)));
            if (this.catalogLayout) this.updateCatalogGeometry();
        });
        this.addChild(new SearchTitle());
        for (UnifiedMusicSearchService.Category tab : CATEGORIES) this.addChild(new CategoryTab(tab));
        for (MusicPlatform provider : PROVIDERS) this.addChild(new ProviderTab(provider));
        this.load(true);
    }

    private void selectCategory(UnifiedMusicSearchService.Category selected) {
        if (selected == this.category) return;
        this.category = selected;
        this.load(true);
    }

    private void selectPlatform(MusicPlatform selected) {
        if (selected == this.platform) return;
        this.platform = selected;
        this.load(true);
    }

    private void load(boolean replace) {
        if (!replace && this.loading) return;
        this.loading = true;
        this.status = replace ? "正在搜索…" : "正在加载更多…";
        if (replace) {
            this.items.clear();
            this.total = 0;
            this.hasMore = false;
        }
        this.renderResults();
        final long ticket = ++this.requestTicket;
        final int offset = replace ? 0 : this.items.size();
        final MusicPlatform requestedPlatform = this.platform;
        final UnifiedMusicSearchService.Category requestedCategory = this.category;
        MultiThreadingUtil.runAsync(() -> {
            UnifiedMusicSearchService.Page page = null;
            String failure = null;
            try {
                page = UnifiedMusicSearchService.search(requestedPlatform, requestedCategory,
                        this.keyword, offset, UnifiedMusicSearchService.DEFAULT_PAGE_SIZE);
            } catch (Throwable throwable) {
                failure = throwable.getMessage();
                System.err.println("[Music/Search] search failed: " + throwable);
            }
            UnifiedMusicSearchService.Page result = page;
            String error = failure;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (ticket != this.requestTicket || NCMScreen.getInstance().getCurrentPanel() != this) return;
                this.loading = false;
                if (result == null) {
                    this.status = error == null || error.isEmpty() ? "搜索失败，请重试" : "搜索失败：" + error;
                    this.renderResults();
                    return;
                }
                if (replace) this.items.clear();
                this.items.addAll(result.items);
                this.total = Math.max(this.total, result.total);
                this.hasMore = result.hasMore;
                this.status = this.items.isEmpty() ? "没有找到相关内容" : "共 " + this.total + " 项";
                this.renderResults();
            });
        });
    }

    private void renderResults() {
        this.results.getChildren().clear();
        this.catalogCards.clear();
        this.catalogLayout = this.category != UnifiedMusicSearchService.Category.SONG;
        if (this.catalogLayout) {
            this.results.setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);
            this.results.setSpacing(GRID_GAP);
            this.results.setIndexedVerticalLayout();
        } else {
            this.results.setAlignment(ScrollPanel.Alignment.VERTICAL);
            this.results.clearIndexedVerticalLayout();
            this.results.setSpacing(SPlayerStyle.px(5));
        }
        if (this.loading && this.items.isEmpty()) {
            this.addMessage(this.status);
            return;
        }
        if (this.items.isEmpty()) {
            this.addMessage(this.status.isEmpty() ? "没有找到相关内容" : this.status);
            return;
        }
        if (this.category == UnifiedMusicSearchService.Category.SONG) {
            PlayList searchPlaylist = new PlayList(0L, this.keyword, "", this.items.size(), 0L,
                    null, "搜索结果", 0L);
            searchPlaylist.setPlatform(this.platform);
            searchPlaylist.setSearchMode(true);
            searchPlaylist.setSearchResultList(true);
            searchPlaylist.musics = new CopyOnWriteArrayList<>();
            for (UnifiedMusicSearchService.Item item : this.items) {
                if (item.song != null) searchPlaylist.musics.add(item.song);
            }
            searchPlaylist.musicsQueried = true;
            searchPlaylist.musicsLoaded = true;
            for (int index = 0; index < searchPlaylist.musics.size(); index++) {
                this.results.addChild(new MusicWidget(searchPlaylist.musics.get(index), searchPlaylist, index));
            }
        } else {
            this.revealQueue.restart();
            for (UnifiedMusicSearchService.Item item : this.items) {
                CatalogCard card = new CatalogCard(item);
                card.setEntranceAnimation(this.revealQueue);
                this.catalogCards.add(card);
                this.results.addChild(card);
            }
        }
        if (this.loading) this.addMessage(this.status);
        else if (this.hasMore) this.results.addChild(new MoreRow(this.results, () -> this.load(false)));
        this.results.invalidateLayout();
    }

    private void addMessage(String message) {
        MessageRow row = new MessageRow(message, this.results);
        this.results.addChild(row);
    }

    private void updateCatalogGeometry() {
        double viewport = Math.max(1.0, this.results.getWidth());
        boolean changed = viewport != this.lastViewportWidth;
        if (changed) {
            this.lastViewportWidth = viewport;
            int columns = Math.max(1, (int) Math.floor((viewport + GRID_GAP) / (MIN_CARD_WIDTH + GRID_GAP)));
            long units = (long) Math.floor(viewport * 64.0);
            long gapUnits = Math.round(GRID_GAP * 64.0);
            this.cardWidth = Math.max(1.0, ((units - (columns - 1L) * gapUnits) / columns) / 64.0);
            for (CatalogCard card : this.catalogCards) card.setCardWidth(this.cardWidth);
        }
        for (com.muoniumplayer.core.rendering.ui.AbstractWidget<?> child : this.results.getChildren()) {
            if (child instanceof MoreRow) ((MoreRow) child).setRowWidth(viewport);
            else if (child instanceof MessageRow) ((MessageRow) child).setRowWidth(viewport);
        }
        if (changed) this.results.invalidateLayout();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.revealQueue.beginFrame();
        this.revealQueue.setAnimationsSuppressed(this.results.isScrollActive());
        super.onRender(mouseX, mouseY);
    }

    private final class SearchTitle extends Panel {
        SearchTitle() {
            this.setClickable(false);
            this.setBeforeRenderCallback(() -> this.setBounds(MusicSearchResultsPanel.this.getWidth(), SPlayerStyle.px(44)));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            CFontRenderer title = SPlayerStyle.textXl();
            double rightInset = SPlayerStyle.px(360);
            SPlayerStyle.text(title, keyword, this.getX() + MARGIN,
                    this.getY() + SPlayerStyle.px(13), Math.max(1, this.getWidth() - rightInset),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
            String suffix = "的搜索结果  ·  " + status;
            SPlayerStyle.text(SPlayerStyle.textSm(false), suffix,
                    this.getX() + MARGIN + title.getStringWidthD(keyword) + SPlayerStyle.px(10),
                    this.getY() + SPlayerStyle.px(15), Math.max(1, this.getWidth() - rightInset),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .72, this.getAlpha()));
        }
    }

    private final class CategoryTab extends Panel {
        private final UnifiedMusicSearchService.Category tab;
        private float hover;

        CategoryTab(UnifiedMusicSearchService.Category tab) {
            this.tab = tab;
            this.setShouldOverrideMouseCursor(true);
            this.setBeforeRenderCallback(() -> {
                int index = tab.ordinal();
                this.setBounds(SPlayerStyle.px(64), SPlayerStyle.px(34));
                this.setPosition(MARGIN + index * SPlayerStyle.px(72), SPlayerStyle.px(48));
            });
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                selectCategory(tab);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean selected = tab == category;
            this.hover = SPlayerStyle.approach(this.hover, this.isHovering() ? 1f : 0f);
            CFontRenderer font = SPlayerStyle.textSm(selected);
            SPlayerStyle.text(font, tab.label, this.getX() + SPlayerStyle.px(8), this.getY() + this.getHeight() * .5,
                    this.getWidth() - SPlayerStyle.px(16), SPlayerStyle.a(SPlayerStyle.onSurface(),
                            selected ? 1.0 : .65 + .12 * this.hover, this.getAlpha()));
            if (selected) {
                SPlayerStyle.fill(this.getX() + SPlayerStyle.px(8), this.getY() + this.getHeight() - SPlayerStyle.px(2),
                        this.getWidth() - SPlayerStyle.px(16), SPlayerStyle.px(2), SPlayerStyle.px(1),
                        SPlayerStyle.a(SPlayerStyle.primary(), 1.0, this.getAlpha()));
            }
        }
    }

    private final class ProviderTab extends Panel {
        private final MusicPlatform provider;
        private float hover;

        ProviderTab(MusicPlatform provider) {
            this.provider = provider;
            this.setShouldOverrideMouseCursor(true);
            this.setBeforeRenderCallback(() -> {
                int index = provider == MusicPlatform.NETEASE ? 0 : provider == MusicPlatform.QQ ? 1 : 2;
                double width = SPlayerStyle.px(54);
                double gap = SPlayerStyle.px(4);
                this.setBounds(width, SPlayerStyle.px(30));
                this.setPosition(MusicSearchResultsPanel.this.getWidth() - MARGIN - (3 - index) * (width + gap),
                        SPlayerStyle.px(4));
            });
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                selectPlatform(provider);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover, this.isHovering() ? 1f : 0f);
            boolean selected = this.provider == platform;
            double radius = this.getHeight() * .5;
            SPlayerStyle.fill(this.getX(), this.getY(), this.getWidth(), this.getHeight(), radius,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), selected ? .12 : .04 + .04 * this.hover, this.getAlpha()));
            SPlayerStyle.stroke(this.getX(), this.getY(), this.getWidth(), this.getHeight(), radius,
                    SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), selected ? .28 : .13, this.getAlpha()));
            String label = this.provider == MusicPlatform.NETEASE ? "NCM"
                    : this.provider == MusicPlatform.QQ ? "QM" : "KG";
            SPlayerStyle.text(SPlayerStyle.textSm(selected), label, this.getX(), this.getY() + this.getHeight() * .5,
                    this.getWidth(), SPlayerStyle.a(SPlayerStyle.onSurface(), selected ? 1.0 : .68, this.getAlpha()));
        }
    }

    private final class CatalogCard extends Panel {
        private static final double COVER_RADIUS = SPlayerStyle.px(4);
        private static final double TEXT_GAP = SPlayerStyle.px(7);
        private final UnifiedMusicSearchService.Item item;
        private final RoundedImageWidget cover;
        private final Location coverLocation;
        private final PanelItemEntrance entrance = new PanelItemEntrance();
        private PanelItemEntrance.RevealQueue entranceQueue;
        private double entranceEased = 1.0;
        private double width = MIN_CARD_WIDTH;
        private double hover;
        private boolean coverRequested;

        CatalogCard(UnifiedMusicSearchService.Item item) {
            this.item = item;
            this.coverLocation = searchImageLocation(item);
            this.cover = new RoundedImageWidget(() -> this.coverLocation, 0, 0, 1, 1);
            this.cover.setClickable(false).fadeIn().setLinearFilter(true);
            this.addChild(this.cover);
            this.setShouldOverrideMouseCursor(true);
            this.setBounds(this.width, this.cardHeight());
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                if (this.item.artist != null) {
                    NCMScreen.getInstance().setCurrentPanel(new ArtistPanel(this.item.artist));
                } else {
                    String label = (this.item.category == UnifiedMusicSearchService.Category.ALBUM ? "专辑 · " : "歌单 · ")
                            + this.item.title;
                    NCMScreen.getInstance().navigateAsync(label,
                            () -> new PlaylistPanel(UnifiedMusicSearchService.openCollection(this.item)));
                }
                return true;
            });
        }

        void setEntranceAnimation(PanelItemEntrance.RevealQueue queue) {
            this.entranceQueue = queue;
            this.entranceEased = 0.0;
            this.setAlpha(0f);
            this.setTransformations(() -> PanelItemEntrance.applyTransform(this.entranceEased,
                    this.getX() + this.getWidth() * .5, this.getY() + this.getHeight() * .5));
        }

        void setCardWidth(double width) {
            double next = Math.max(1.0, width);
            if (this.width == next && this.getWidth() == next) return;
            this.width = next;
            this.setBounds(next, this.cardHeight());
        }

        private double cardHeight() {
            return this.width + SPlayerStyle.px(76);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            if (!this.entrance.isStarted() && this.entranceQueue != null) {
                this.entrance.begin(System.currentTimeMillis(), this.entranceQueue.nextDelayMillis());
            }
            if (!this.entrance.isFinished()) {
                this.entranceEased = this.entrance.tick();
                this.setAlpha((float) this.entranceEased);
                if (this.entrance.isFinished()) this.setTransformations(null);
            }
            this.loadCover();
            double targetHover = this.isHovering() ? 1.0 : 0.0;
            this.hover += (targetHover - this.hover) * .24;
            if (Math.abs(this.hover - targetHover) < .004) this.hover = targetHover;

            double inset = 0.0;
            double coverSize = this.width;
            this.cover.setBounds(inset, inset, coverSize, coverSize);
            this.cover.setRadius(this.item.category == UnifiedMusicSearchService.Category.ARTIST
                    ? coverSize * .5 : COVER_RADIUS);
            if (this.hover > .002) {
                SPlayerStyle.card(this.getX(), this.getY(), this.getWidth(), this.getHeight(),
                        SPlayerStyle.RADIUS_MD, (float) this.hover, this.getAlpha());
                SPlayerStyle.fill(this.getX(), this.getY(), coverSize, coverSize,
                        this.item.category == UnifiedMusicSearchService.Category.ARTIST ? coverSize * .5 : COVER_RADIUS,
                        SPlayerStyle.a(0x000000, .24 * this.hover, this.getAlpha()));
                double button = SPlayerStyle.px(38);
                double cx = this.getX() + coverSize * .5;
                double cy = this.getY() + coverSize * .5 + SPlayerStyle.px(5) * (1.0 - this.hover);
                SPlayerStyle.circle(cx, cy, button * .5, SPlayerStyle.a(0xFFFFFF, .72 * this.hover, this.getAlpha()));
                SPlayerIcons.draw(SPlayerIcons.PLAY, cx + SPlayerStyle.px(1), cy,
                        SPlayerStyle.px(17), SPlayerStyle.a(0xFFFFFF, this.hover, this.getAlpha()), true);
            }

            CFontRenderer titleFont = SPlayerStyle.textXs(true);
            CFontRenderer detailFont = SPlayerStyle.textXs(false);
            double textX = this.getX() + SPlayerStyle.px(2);
            double maxWidth = Math.max(1.0, this.width - SPlayerStyle.px(4));
            double lineHeight = SPlayerStyle.px(17);
            double textTop = this.getY() + coverSize + TEXT_GAP;
            String[] lines = wrapTitle(this.item.title, titleFont, maxWidth);
            for (int index = 0; index < lines.length; index++) {
                SPlayerStyle.text(titleFont, lines[index], textX, textTop + lineHeight * (index + .5), maxWidth,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
            }
            String detail = this.detailText();
            SPlayerStyle.text(detailFont, detail, textX,
                    this.getY() + this.getHeight() - SPlayerStyle.px(9), maxWidth,
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .72, this.getAlpha()));
        }

        @Override
        public void onViewportExit() {
            this.finishEntrance();
        }

        @Override
        public void finishTransientAnimations() {
            this.finishEntrance();
            this.entranceQueue = null;
            super.finishTransientAnimations();
        }

        private void finishEntrance() {
            this.entrance.finishImmediately();
            this.entranceEased = 1.0;
            this.setAlpha(1f);
            this.setTransformations(null);
        }

        private String detailText() {
            if (this.item.category == UnifiedMusicSearchService.Category.ARTIST) {
                return this.item.artist.songCount + " 首 · " + this.item.artist.albumCount + " 张专辑";
            }
            if (this.item.category == UnifiedMusicSearchService.Category.ALBUM) {
                String tracks = this.item.itemCount > 0 ? this.item.itemCount + " 首单曲" : "专辑";
                return this.item.subtitle.isEmpty() ? tracks : this.item.subtitle + " · " + tracks;
            }
            StringBuilder detail = new StringBuilder();
            if (!this.item.subtitle.isEmpty()) detail.append(this.item.subtitle);
            if (this.item.itemCount > 0) {
                if (detail.length() > 0) detail.append(" · ");
                detail.append(this.item.itemCount).append(" 首");
            }
            if (this.item.playCount > 0) {
                if (detail.length() > 0) detail.append(" · ");
                detail.append(formatCount(this.item.playCount)).append(" 次播放");
            }
            return detail.length() == 0 ? "歌单" : detail.toString();
        }

        private void loadCover() {
            if (this.coverRequested || this.coverLocation == null || this.item.coverUrl.isEmpty()) return;
            if (TextureManager.getInstance().getTexture(this.coverLocation) != null) {
                this.coverRequested = true;
                return;
            }
            String url = this.item.coverUrl.trim();
            if (url.startsWith("http://")) url = "https://" + url.substring(7);
            if (this.item.category != UnifiedMusicSearchService.Category.ARTIST
                    && MusicSearchResultsPanel.this.platform == MusicPlatform.NETEASE && !url.contains("param=")) {
                url += (url.contains("?") ? "&" : "?") + "param=300y300";
            }
            Textures.downloadTextureAndLoadAsync(url, this.coverLocation);
            this.coverRequested = true;
        }
    }

    private Location searchImageLocation(UnifiedMusicSearchService.Item item) {
        if (item.coverUrl.isEmpty()) return null;
        String kind = item.category.name().toLowerCase(java.util.Locale.ROOT);
        String id = Integer.toHexString((item.id == null ? "" : item.id).hashCode());
        return Location.of("muonium/textures/search/" + this.platform.name().toLowerCase(java.util.Locale.ROOT)
                + "/" + kind + "/" + id + ".png");
    }

    private static String[] wrapTitle(String text, CFontRenderer font, double maxWidth) {
        if (text == null || text.isEmpty()) return new String[]{""};
        List<String> lines = new ArrayList<>(2);
        String remaining = text.trim();
        for (int line = 0; line < 2 && !remaining.isEmpty(); line++) {
            if (font.getStringWidthD(remaining) <= maxWidth) {
                lines.add(remaining);
                break;
            }
            int cut = 0;
            for (int end = 1; end <= remaining.length(); end++) {
                if (font.getStringWidthD(remaining.substring(0, end)) > maxWidth) break;
                cut = end;
            }
            if (cut <= 0) cut = 1;
            if (line == 1) {
                lines.add(SPlayerStyle.truncate(font, remaining, maxWidth));
                remaining = "";
            } else {
                int split = remaining.lastIndexOf(' ', cut - 1);
                if (split > cut / 2) cut = split;
                lines.add(remaining.substring(0, cut).trim());
                remaining = remaining.substring(cut).trim();
            }
        }
        return lines.toArray(new String[0]);
    }

    private static final class MoreRow extends Panel {
        private final Runnable action;
        private float hover;
        private double rowWidth = 1.0;

        MoreRow(ScrollPanel viewport, Runnable action) {
            this.action = action;
            this.setShouldOverrideMouseCursor(true);
            this.setBeforeRenderCallback(() -> this.setRowWidth(viewport.getWidth()));
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                this.action.run();
                return true;
            });
        }

        void setRowWidth(double width) {
            double next = Math.max(1.0, width);
            if (this.rowWidth == next && this.getWidth() == next) return;
            this.rowWidth = next;
            this.setBounds(this.rowWidth, SPlayerStyle.px(40));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover, this.isHovering() ? 1f : 0f);
            SPlayerStyle.text(SPlayerStyle.textSm(false), "加载更多", this.getX(), this.getY() + this.getHeight() * .5,
                    this.getWidth(), SPlayerStyle.a(SPlayerStyle.primary(), .65 + .3 * this.hover, this.getAlpha()));
        }
    }

    private static final class MessageRow extends Panel {
        private final String message;
        private double rowWidth = 1.0;

        MessageRow(String message, ScrollPanel viewport) {
            this.message = message == null ? "" : message;
            this.setClickable(false);
            this.setBeforeRenderCallback(() -> this.setRowWidth(viewport.getWidth()));
        }

        void setRowWidth(double width) {
            double next = Math.max(1.0, width);
            if (this.rowWidth == next && this.getWidth() == next) return;
            this.rowWidth = next;
            this.setBounds(this.rowWidth, SPlayerStyle.px(44));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.text(SPlayerStyle.textSm(false), message, this.getX() + SPlayerStyle.px(10),
                    this.getY() + this.getHeight() * .5, this.getWidth() - SPlayerStyle.px(20),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .68, this.getAlpha()));
        }
    }

    private static String formatCount(long count) {
        if (count >= 10_000L) return String.format(java.util.Locale.ROOT, "%.1f万", count / 10_000.0);
        return String.valueOf(count);
    }
}

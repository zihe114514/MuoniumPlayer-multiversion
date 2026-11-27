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
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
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
    /**
     * 整页状态：首次加载 / 失败 / 无结果，对应 SPlayer 搜索页正文那一块居中的转子、警示与空结果。
     * 只在「还没有任何结果可显示」时出现；列表已经在屏幕上之后，加载走底部的行内页脚。
     */
    private final PanelStateWidget state = new PanelStateWidget();
    private final PanelLoadingWidget footerSpinner = new PanelLoadingWidget(PanelStateWidget.LOADING_LABEL);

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
        this.addChild(new TabIndicator());
        for (MusicPlatform provider : PROVIDERS) this.addChild(new ProviderTab(provider));
        // 整页状态盖在结果区之上、与它同尺寸：有结果时它是透明的，什么都不画。
        this.addChild(this.state);
        this.state.setBeforeRenderCallback(() -> this.state.setBounds(this.results.getRelativeX(),
                this.results.getRelativeY(), Math.max(1.0, this.results.getWidth()),
                Math.max(1.0, this.results.getHeight())));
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
        if (replace) {
            this.items.clear();
            this.total = 0;
            this.hasMore = false;
            // SPlayer 搜索页的首次加载：正文整块居中的转子 +「加载中」。
            // 这里用 searchLoading 而不是「正在搜索…」：SPlayer 的文案就是 common.loading。
            this.status = "";
            this.state.searchLoading();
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
                    // SPlayer 搜索页的错误态：标题「搜索失败」+ 异常信息 + 带图标的「重试」。
                    // 没有异常信息时不编一句「请重试」占位 —— 标题和重试按钮已经把话说完了。
                    this.status = "";
                    this.state.searchError(error, () -> this.load(true));
                    this.renderResults();
                    return;
                }
                if (replace) this.items.clear();
                this.items.addAll(result.items);
                this.total = Math.max(this.total, result.total);
                this.hasMore = result.hasMore;
                if (this.items.isEmpty()) {
                    this.status = "";
                    // SPlayer 搜索页的无结果：search-x 图标 +「没有找到匹配内容」+「换个关键词或切换音源试试」。
                    this.state.searchEmpty();
                } else {
                    this.status = "共 " + this.total + " 项";
                    this.state.clear();
                }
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
        // 还没有任何结果可显示：整页状态（转子 / 失败 / 无结果）由 state 画在结果区正中，列表留空。
        if (this.items.isEmpty()) return;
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
                // SPlayer SongList：pl-3 + w-8 序号列（居中）+ gap-3 + 封面。
                this.results.addChild(new MusicWidget(searchPlaylist.musics.get(index), searchPlaylist, index,
                        MusicWidget.SPLAYER_COVER_LEFT_INSET, MusicWidget.SPLAYER_INDEX_COLUMN));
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
        // 列表底部，对应 SPlayer SongList / CoverList 的 footer：
        // 正在往后翻 → 行内小转子 +「加载中」；没有更多 →「没有更多了 ~」。
        // 还有一页可翻时保留「加载更多」这一行：本仓的搜索是点按翻页，不是 SPlayer 的滚到底自动加载，
        // 这里只对齐外观，不改翻页行为。
        if (this.loading) this.results.addChild(new FooterRow(this.results, this.footerSpinner));
        else if (this.hasMore) this.results.addChild(new MoreRow(this.results, () -> this.load(false)));
        else this.results.addChild(new FooterRow(this.results, "没有更多了 ~"));
        this.results.invalidateLayout();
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
            else if (child instanceof FooterRow) ((FooterRow) child).setRowWidth(viewport);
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
        private double activated;
        private long activatedStamp;

        CategoryTab(UnifiedMusicSearchService.Category tab) {
            this.tab = tab;
            this.setShouldOverrideMouseCursor(true);
            this.setBeforeRenderCallback(() -> {
                // STabs type="bar"：inline-flex gap-3，每项 h-8 px-3 text-sm，宽度由文字决定。
                CFontRenderer font = SPlayerStyle.textSm(true);
                double width = SPlayerStyle.px(24) + font.getStringWidthD(tab.label);
                double gap = SPlayerStyle.px(12);
                this.setBounds(width, SPlayerStyle.px(32));
                double x = MARGIN;
                for (UnifiedMusicSearchService.Category previous : CATEGORIES) {
                    if (previous == tab) break;
                    x += SPlayerStyle.px(24) + font.getStringWidthD(previous.label) + gap;
                }
                this.setPosition(x, SPlayerStyle.px(48));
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
            // STabs：transition-colors duration-200，未激活 on-surface-variant，激活 primary + medium。
            long now = System.nanoTime();
            double frameMs = activatedStamp == 0L ? 0 : Math.min(50.0, (now - activatedStamp) / 1_000_000.0);
            activatedStamp = now;
            double target = selected ? 1 : 0;
            double step = frameMs / 200.0;
            activated = activated < target ? Math.min(target, activated + step)
                    : Math.max(target, activated - step);
            int ink = SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), SPlayerStyle.primary(), activated);
            CFontRenderer font = SPlayerStyle.textSm(activated > .5);
            SPlayerStyle.text(font, tab.label, this.getX() + SPlayerStyle.px(12), this.getY() + this.getHeight() * .5,
                    this.getWidth() - SPlayerStyle.px(24),
                    SPlayerStyle.a(ink, 1.0, this.getAlpha()));
        }
    }

    /**
     * {@code STabs type="bar"} 的高亮条：固定 24×3 的圆角胶囊，落在当前项的<b>水平中心</b>，
     * {@code transition-[left,width] duration-320 ease-[cubic-bezier(0.4,0,0.2,1)]}。
     *
     * <p>画在所有 tab 之后：它是独立的 widget，不挂在任何一个 tab 下面，所以切 tab 时不用
     * 「旧的淡出、新的淡入」，而是一条连续滑过去 —— 这正是 SPlayer 那种顺滑感的来源。</p>
     */
    private final class TabIndicator extends Panel {
        private static final double BAR_WIDTH = 24.0;
        private static final double BAR_HEIGHT = 3.0;
        private static final double DURATION_MS = 320.0;
        /** 指示条中心的当前值与补间起点；宽度固定，所以只有中心在动。 */
        private double center = Double.NaN;
        private double from;
        private double target = Double.NaN;
        private long stamp;

        TabIndicator() {
            this.setClickable(false);
            this.setBeforeRenderCallback(() -> this.setBounds(1, 1));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            CategoryTab active = null;
            for (com.muoniumplayer.core.rendering.ui.AbstractWidget<?> child
                    : MusicSearchResultsPanel.this.getChildren()) {
                if (child instanceof CategoryTab tab && tab.tab == category) active = tab;
            }
            if (active == null) return;
            double next = active.getX() + active.getWidth() * .5;
            long now = System.nanoTime();
            // 首次（或窗口重排导致目标跳变）直接落位：入场不该从 0 滑过来。
            if (Double.isNaN(center) || Double.isNaN(target)) {
                center = next;
                target = next;
                from = next;
                stamp = now;
            } else if (next != target) {
                from = center;
                target = next;
                stamp = now;
            }
            double t = (now - stamp) / 1_000_000.0 / DURATION_MS;
            center = from + (target - from) * TransitionCurveCache.MOTION_LAGGING.at(Math.max(0.0, Math.min(1.0, t)));
            double w = SPlayerStyle.px(BAR_WIDTH), h = SPlayerStyle.px(BAR_HEIGHT);
            // bottom-0.5：容器 pb-1（4px）再往上 2px，条自己的 3px 居中在这段里。
            double y = active.getY() + active.getHeight() + SPlayerStyle.px(4) - SPlayerStyle.px(2) - h;
            SPlayerStyle.fill(center - w * .5, y, w, h, h * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, this.getAlpha()));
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

    /**
     * 列表底部的一行，对应 SPlayer {@code SongList} / {@code CoverList} 的 footer。
     *
     * <p>两种形态：正在往后翻时是行内小转子 +「加载中」；没有更多时是居中的一行
     * 「没有更多了 ~」（{@code py-3 text-center text-sm text-on-surface-variant/40}）。</p>
     */
    private static final class FooterRow extends Panel {
        /** 非空时画行内转子；为空时只画 {@link #text}。 */
        private final PanelLoadingWidget spinner;
        private final String text;
        private double rowWidth = 1.0;

        private FooterRow(ScrollPanel viewport, PanelLoadingWidget spinner, String text) {
            this.spinner = spinner;
            this.text = text == null ? "" : text;
            this.setClickable(false);
            // 宽度跟视口走，必须在渲染回调里每帧取：updateCatalogGeometry 只在卡片布局下才跑，
            // 歌曲布局下没人替这一行设宽度。
            this.setBeforeRenderCallback(() -> this.setRowWidth(viewport.getWidth()));
        }

        FooterRow(ScrollPanel viewport, PanelLoadingWidget spinner) {
            this(viewport, spinner, PanelStateWidget.LOADING_LABEL);
        }

        FooterRow(ScrollPanel viewport, String text) {
            this(viewport, null, text);
        }

        void setRowWidth(double width) {
            double next = Math.max(1.0, width);
            if (this.rowWidth == next && this.getWidth() == next) return;
            this.rowWidth = next;
            this.setBounds(this.rowWidth, PanelLoadingWidget.INLINE_HEIGHT);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            if (this.spinner != null) {
                this.spinner.paintInline(this.getX(), this.getY(), this.getWidth(), this.getHeight(), alpha);
                return;
            }
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.text, this.getX(), this.getY() + this.getHeight() * .5,
                    this.getWidth(), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .40, alpha));
        }
    }

    private static String formatCount(long count) {
        if (count >= 10_000L) return String.format(java.util.Locale.ROOT, "%.1f万", count / 10_000.0);
        return String.valueOf(count);
    }
}

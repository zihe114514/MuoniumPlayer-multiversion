package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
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
import com.muoniumplayer.core.screens.ncm.PlaylistCoverHero;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.core.utils.Location;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/**
 * 搜索结果页，按 SPlayer 的四个分类分组。切换音源时保留本页并按新音源自动重新搜索，
 * 本页不再重复放置平台开关。
 */
public final class MusicSearchResultsPanel extends NCMPanel {
    private static final double MARGIN = SPlayerStyle.PAGE_INSET;
    private static final double GRID_GAP = SPlayerStyle.px(16);
    private static final double MIN_CARD_WIDTH = SPlayerStyle.px(140);
    private static final UnifiedMusicSearchService.Category[] CATEGORIES =
            UnifiedMusicSearchService.Category.values();

    private final String keyword;
    private final SongResultsWindow results = new SongResultsWindow() {
        @Override
        protected boolean acceptsTouchInput() {
            return isClickable() && super.acceptsTouchInput();
        }
    };
    /** 歌曲行右键菜单的宿主；是本面板最后一个子控件，所以盖在结果区之上、最先吃到点击。 */
    private DropdownMenu trackMenu;
    private MusicPlatform platform;
    private MusicSourceIdentity sourceIdentity;
    private UnifiedMusicSearchService.Category category;
    private final List<UnifiedMusicSearchService.Item> items = new ArrayList<>();
    private record SavedTab(List<UnifiedMusicSearchService.Item> items, int total, boolean more, double offset) {}
    private final EnumMap<UnifiedMusicSearchService.Category, SavedTab> saved =
            new EnumMap<>(UnifiedMusicSearchService.Category.class);
    private double restoreOffset;

    public String keyword() { return keyword; }
    public UnifiedMusicSearchService.Category category() { return category; }
    private final List<CatalogCard> catalogCards = new ArrayList<>();
    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();
    private boolean catalogLayout;
    private double lastViewportWidth = -1.0;
    private double cardWidth = MIN_CARD_WIDTH;
    private boolean loading;
    private boolean hasMore;
    /** 往后翻那一页失败了：列表还在，页脚显示一行提示，滚到底会再试一次。 */
    private boolean loadMoreFailed;
    private boolean retryOnReturn;
    private int total;
    private volatile long requestTicket;
    private String status = "";
    /**
     * 整页状态：首次加载 / 失败 / 无结果，对应 SPlayer 搜索页正文那一块居中的转子、警示与空结果。
     * 只在「还没有任何结果可显示」时出现；列表已经在屏幕上之后，加载走底部的行内页脚。
     */
    private SPlayerContentSlot contentSlot;
    private PanelStateWidget state;
    private final PanelLoadingWidget footerSpinner = new PanelLoadingWidget(PanelStateWidget.LOADING_LABEL);
    /**
     * 歌曲分类下所有歌曲行共用的那张「搜索结果」歌单。行点击播放时读的是它的 {@code musics}，
     * 所以往后翻页必须往<b>这一个</b>列表里追加 —— 那样已经建好的行不用重建，
     * 「播放全部」也会包含后来加载的几页。
     */
    private PlayList songList;

    public MusicSearchResultsPanel(String keyword, MusicPlatform platform,
                                   UnifiedMusicSearchService.Category category) {
        this.keyword = keyword == null ? "" : keyword.trim();
        this.platform = platform == null ? MusicPlatform.NETEASE : platform;
        this.sourceIdentity = MusicSourceIdentity.capture(this.platform);
        UnifiedMusicSearchService.Category resolved = category == null
                ? UnifiedMusicSearchService.Category.SONG : category;
        this.category = SearchQuery.supportsCategory(this.platform, resolved)
                ? resolved : UnifiedMusicSearchService.Category.SONG;
    }

    private static MusicSourceIdentity currentSourceIdentity() {
        return MusicSourceIdentity.current();
    }

    private String platformLabel() {
        if (this.platform == MusicPlatform.GD) {
            return this.platform.getDisplayName() + " · " + GdStudioSourceSettings.getPlatform();
        }
        return this.platform.getDisplayName();
    }

    @Override
    public boolean isContentLoading() {
        return this.loading && this.items.isEmpty();
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.contentSlot = new SPlayerContentSlot();
        this.state = this.contentSlot.stateWidget();
        this.addChild(this.contentSlot);
        this.contentSlot.setBeforeRenderCallback(() -> this.contentSlot.setBounds(
                0, SPlayerStyle.px(92),
                Math.max(1.0, this.getWidth()),
                Math.max(1.0, this.getHeight() - SPlayerStyle.px(106))));
        this.contentSlot.contentHost().addChild(this.results);
        this.results.setSpacing(GRID_GAP);
        this.results.setBeforeRenderCallback(() -> {
            // 按仍在显示的内容排版，切换分类时旧列表淡出前不横移。
            double inset = this.catalogLayout ? MARGIN : MusicWidget.TRACK_LIST_SIDE_INSET;
            this.results.setMargin(inset, 0, inset, 0);
            if (this.catalogLayout) this.updateCatalogGeometry();
        });
        this.addChild(new SearchTitle());
        for (UnifiedMusicSearchService.Category tab : CATEGORIES) this.addChild(new CategoryTab(tab));
        this.addChild(new TabIndicator());
        // 菜单最后加：后加的子控件画在上层、也先收到点击（onRender 每帧再确认它仍在最上）。
        this.trackMenu = new DropdownMenu();
        this.addChild(this.trackMenu);
        this.load(true);
    }

    /** 切换音源后保持搜索页在屏，按新音源重发同一关键词搜索；若当前分类在新音源上不可用，自动切回单曲。 */
    public void reloadForCurrentSource() {
        saved.clear();
        restoreOffset = 0;
        this.platform = MusicServices.getCurrentPlatform();
        this.sourceIdentity = MusicSourceIdentity.capture(this.platform);
        if (!SearchQuery.supportsCategory(this.platform, this.category)) {
            this.category = UnifiedMusicSearchService.Category.SONG;
        }
        this.loadMoreFailed = false;
        this.load(true);
    }

    private void selectCategory(UnifiedMusicSearchService.Category selected) {
        if (selected == this.category) return;
        if (!items.isEmpty()) {
            // 快速连续切换时屏幕上还可能是上一个分类，不能把它的位移记到尚未排版的新分类。
            double offset = results.isClickable() ? results.actualScrollOffset : restoreOffset;
            saved.put(category, new SavedTab(List.copyOf(items), total, hasMore, offset));
        }
        this.category = selected;
        SavedTab tab = saved.remove(selected);
        restoreOffset = tab == null ? 0 : tab.offset();
        if (tab == null) {
            this.load(true);
            return;
        }
        ++requestTicket;
        trackMenu.close();
        results.setClickable(false);
        loading = loadMoreFailed = false;
        items.clear();
        items.addAll(tab.items());
        total = tab.total();
        hasMore = tab.more();
        status = "共 " + total + " 项";
        contentSlot.swapContent(this::renderResults);
    }

    private void load(boolean replace) {
        if (!replace && this.loading) return;
        if (replace) {
            this.trackMenu.close();
            this.results.setClickable(false);
            this.items.clear();
            this.total = 0;
            this.hasMore = false;
            this.loadMoreFailed = false;
        }
        final MusicPlatform requestedPlatform = this.platform;
        final MusicSourceIdentity requestedSourceIdentity = this.sourceIdentity;
        final UnifiedMusicSearchService.Category requestedCategory = this.category;
        if (!SearchQuery.supportsCategory(requestedPlatform, requestedCategory)) {
            ++this.requestTicket;
            this.loading = false;
            this.status = requestedPlatform.getDisplayName() + " 暂不支持「" + requestedCategory.label + "」搜索";
            this.contentSlot.showSearchEmpty();
            return;
        }
        this.loading = true;
        if (replace) {
            this.status = "正在搜索…";
            this.state.searchPlaceholder(requestedCategory == UnifiedMusicSearchService.Category.SONG
                    ? MusicSearchResultsPanel::drawSongPlaceholder
                    : (x, y, w, h, alpha) -> drawGridPlaceholder(x, y, w, h, alpha,
                            requestedCategory == UnifiedMusicSearchService.Category.ARTIST));
            this.contentSlot.showSearchLoading();
        } else {
            this.renderFooter();
        }
        PageRequest request = new PageRequest(++this.requestTicket, NCMScreen.getInstance().getContentHostGeneration());
        final int offset = replace ? 0 : this.items.size();
        new SearchQuery(requestedPlatform, requestedCategory, keyword, offset).execute(
                () -> request.generation() == requestTicket, (result, error) -> {
            NCMScreen screen = NCMScreen.getInstance();
            PageRequest.Action action = request.action(requestTicket, screen.getContentHostGeneration(),
                    screen.isContentPanelActive(this));
            if (action == PageRequest.Action.DROP) return;
            if (action == PageRequest.Action.RELOAD || !currentSourceIdentity().equals(requestedSourceIdentity)) {
                resumeLoadOnReturn(() -> {
                    if (request.generation() != requestTicket) return;
                    loading = false;
                    if (!currentSourceIdentity().equals(requestedSourceIdentity)) reloadForCurrentSource();
                    else load(replace);
                });
                return;
            }
            this.loading = false;
            if (result == null) {
                // 首次加载失败：整页错误态 + 重试。
                // 往后翻失败：列表还在，只把页脚换成一行提示 —— 不能把已经加载出来的结果清掉。
                if (replace) {
                    this.status = "";
                    this.contentSlot.showSearchError(error, () -> this.load(true));
                } else {
                    this.loadMoreFailed = true;
                    this.retryOnReturn = false;
                    this.renderFooter();
                }
                return;
            }
            if (replace) this.items.clear();
            int added = result.items.size();
            this.items.addAll(result.items);
            this.total = Math.max(this.total, result.total);
            this.hasMore = added > 0 && result.hasMore;
            if (this.items.isEmpty()) {
                this.status = "";
                this.contentSlot.showSearchEmpty();
                return;
            }
            this.status = "共 " + this.total + " 项";
            this.loadMoreFailed = false;
            if (replace) {
                this.contentSlot.swapContent(this::renderResults);
            } else {
                // 追加：已有的行原样留着，只把新到的接到后面。整表重建会让滚动位置跳回顶部，
                // 自动加载时用户正在列表底部等着，那样会被弹回去。
                this.appendRows(added);
                this.renderFooter();
            }
        });
    }

    /** 歌曲分类下所有行共用的歌单：已标记为「曲目已加载」，播放时不必再去查。 */
    private void buildSongList() {
        if (this.songList == null) {
            PlayList list = new PlayList(0L, this.keyword, "", 0, 0L, null, "搜索结果", 0L);
            list.setSearchMode(true);
            list.setSearchResultList(true);
            // Owned by this panel. playFromSearchSelection takes its own snapshot before dispatch.
            list.musics = new ArrayList<>();
            list.musicsQueried = true;
            list.musicsLoaded = true;
            this.songList = list;
        }
        // 每次从头建表都按当前音源重新记一遍，并从空的曲目表开始（追加走 appendRows，不经过这里）：
        // 换了音源之后，行点击播放要按新的那个平台去取流。
        this.songList.setPlatform(this.platform);
        this.songList.musics.clear();
    }

    /**
     * 把一条结果接到列表尾部（歌曲行或卡片）。
     *
     * <p>歌曲行的序号用的是<b>这首歌在 {@code songList.musics} 里的位置</b>，不是它在 {@code items}
     * 里的下标 —— 两者只在「每条结果都有歌」时才相等。行点击播放是拿这个序号去 {@code musics}
     * 里取歌的，所以必须用前一个：没有歌的结果（拿不到播放地址的那类）直接不建行，也不占号。</p>
     */
    private void addRow(UnifiedMusicSearchService.Item item) {
        if (this.catalogLayout) {
            CatalogCard card = new CatalogCard(item);
            card.setCardWidth(this.cardWidth);
            card.setEntranceAnimation(this.revealQueue);
            this.catalogCards.add(card);
            this.results.addChild(card);
            return;
        }
        if (item.song == null) return;
        this.songList.musics.add(item.song);
    }

    private MusicWidget songRow(int songIndex) {
        MusicWidget row = new MusicWidget(this.songList.musics.get(songIndex), this.songList, songIndex,
                MusicWidget.RowLayout.COMPACT);
        row.setContextMenuHost(this.trackMenu);
        row.setEntranceAnimation(this.revealQueue);
        return row;
    }

    /** 首次加载，或换了分类 / 音源之后：整表从头建。 */
    private void renderResults() {
        // 此时旧网格还未卸下，下一帧由新布局按真实内容高度夹取。
        this.results.actualScrollOffset = this.results.targetScrollOffset = restoreOffset;
        this.results.setClickable(true);
        this.results.resetRows();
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
            this.results.setSpacing(SPlayerStyle.px(2));
        }
        // 还没有任何结果可显示：整页状态（转子 / 失败 / 无结果）由 state 画在结果区正中，列表留空。
        if (this.items.isEmpty()) return;
        if (!this.catalogLayout) this.buildSongList();
        this.revealQueue.restart();
        for (UnifiedMusicSearchService.Item item : this.items) addRow(item);
        this.renderFooter();
    }

    /**
     * 往后翻回来一页：已有的行原样留着，只把新到的接到尾部。
     *
     * <p>不能整表重建 —— 那会把滚动位置弹回顶部，而自动加载时用户正停在列表底部等着。</p>
     *
     * @param added 这一页新到的条数
     */
    private void appendRows(int added) {
        if (added <= 0) return;
        // 末尾的页脚先摘掉，新行要接在真正的最后一行后面。
        this.results.getChildren().removeIf(child -> child instanceof FooterRow);
        this.revealQueue.restart();
        int first = this.items.size() - added;
        for (int index = first; index < this.items.size(); index++) addRow(this.items.get(index));
    }

    /**
     * 列表底部，对应 SPlayer {@code SongList} / {@code CoverList} 的 footer：
     * 正在往后翻 → 行内小转子 +「加载中」；往后翻失败 → 一行提示，滚到底会再试；
     * 没有更多 →「没有更多了 ~」；还有下一页 → 什么都不画，滚到底自动加载下一页。
     */
    private void footerRow(FooterRow row) {
        if (catalogLayout) results.addChild(row);
        else results.footer(row, PanelLoadingWidget.INLINE_HEIGHT, 0);
    }

    private void renderFooter() {
        this.results.getChildren().removeIf(child -> child instanceof FooterRow);
        if (!catalogLayout) results.songs(songList, this::songRow, "");
        if (this.loading) footerRow(new FooterRow(this.results, this.footerSpinner));
        else if (this.loadMoreFailed) {
            FooterRow retry = new FooterRow(this.results, "加载失败，点击或滚回底部重试");
            retry.setClickable(true);
            retry.setShouldOverrideMouseCursor(true);
            retry.setOnClickCallback((x, y, button) -> {
                if (button != 0 || !this.loadMoreFailed || this.loading) return false;
                this.load(false);
                return true;
            });
            footerRow(retry);
        }
        else if (!this.hasMore) footerRow(new FooterRow(this.results, "没有更多了 ~"));
        else if (!catalogLayout) results.footer(null, 0, 0);
        this.results.invalidateLayout();
    }

    /**
     * 滚到底就自动加载下一页，对应 SPlayer 列表的 {@code @reach-bottom}。
     * 每帧看一次：有下一页、此刻没有请求在途、而且已经到底了，就发下一页。
     *
     * <p>内容不满一屏时 {@code isScrolledToEnd()} 本来就为真，所以一页装不满会自己接着往下加载，
     * 直到填满或者没有更多为止 —— 和 SPlayer 的表现一致。两个条件缺一个都不行：
     * 只有 {@code hasMore} 会在加载中重复发请求，只有「到底」会在没有下一页时白跑一趟。</p>
     */
    private void maybeLoadMore() {
        if (this.loading || !this.hasMore || this.items.isEmpty()) return;
        if (!this.results.isScrolledToEnd()) {
            this.retryOnReturn = true;
            return;
        }
        if (this.loadMoreFailed && !this.retryOnReturn) return;
        this.load(false);
    }

    private static int placeholderInk(long now, int index, float alpha) {
        double phase = now % 1_600_000_000L * (Math.PI * 2 / 1_600_000_000L);
        return SPlayerStyle.a(SPlayerStyle.onSurface(), .082 + .031 * Math.sin(phase - index * .58), alpha);
    }

    private static void drawSongPlaceholder(double x, double y, double width, double height, float alpha) {
        long now = SPlayerStyle.frameNanos();
        double cover = x + MusicWidget.TRACK_LIST_SIDE_INSET + MusicWidget.TRACK_ROW_COVER_LEFT_INSET;
        double left = cover + 24 + 4;
        double budget = x + width - MusicWidget.TRACK_LIST_SIDE_INSET - left;
        if (budget < 12) return;
        double stride = 30 + SPlayerStyle.px(2);
        for (int i = 0; i * stride + 30 <= height; i++) {
            double top = y + i * stride;
            int ink = placeholderInk(now, i, alpha);
            SPlayerStyle.fill(cover, top + 3, 24, 24, SPlayerStyle.RADIUS_MD, ink);
            SPlayerStyle.fill(left, top + 7, budget * (.27 + .06 * (i % 4)), 6, 3, ink);
            SPlayerStyle.fill(left, top + 18, budget * (.14 + .03 * (i % 3)), 4, 2, ink);
        }
    }

    private static double gridCardWidth(double viewport) {
        int columns = Math.max(1, (int) Math.floor((viewport + GRID_GAP) / (MIN_CARD_WIDTH + GRID_GAP)));
        return GridMetrics.fitWidth(viewport, GRID_GAP, columns);
    }

    private static void drawGridPlaceholder(double x, double y, double width, double height, float alpha,
                                            boolean artist) {
        x += MARGIN;
        width -= MARGIN * 2;
        long now = SPlayerStyle.frameNanos();
        double size = gridCardWidth(width);
        int index = 0;
        for (double top = 0; top < height; top += size + SPlayerStyle.px(72) + GRID_GAP) {
            for (double left = 0; left + size <= width + .01; left += size + GRID_GAP) {
                int ink = placeholderInk(now, index++, alpha);
                if (artist && top + size > height && top > 0) return;
                SPlayerStyle.fill(x + left, y + top, size, Math.min(size, height - top),
                        artist ? size * .5 : SPlayerStyle.RADIUS_XL, ink);
                if (top + size + 13 <= height) SPlayerStyle.fill(x + left + size * .08,
                        y + top + size + 7, size * .65, 6, 3, ink);
            }
        }
    }

    private void updateCatalogGeometry() {
        double viewport = Math.max(1.0, this.results.getWidth());
        boolean changed = viewport != this.lastViewportWidth;
        if (changed) {
            this.lastViewportWidth = viewport;
            this.cardWidth = gridCardWidth(viewport);
            for (CatalogCard card : this.catalogCards) card.setCardWidth(this.cardWidth);
        }
        for (com.muoniumplayer.core.rendering.ui.AbstractWidget<?> child : this.results.getChildren()) {
            if (child instanceof FooterRow) ((FooterRow) child).setRowWidth(viewport);
        }
        if (changed) this.results.invalidateLayout();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        // 已经加载完的分类也可能留在历史中，账号变化时连同旧分类缓存一起清掉。
        if (sourceIdentity.invalidated() && NCMScreen.getInstance().isContentPanelActive(this)) {
            reloadForCurrentSource();
        }
        if (this.trackMenu != null) this.trackMenu.toFront(this);
        this.revealQueue.beginFrame();
        this.revealQueue.setAnimationsSuppressed(this.results.isScrollActive());
        super.onRender(mouseX, mouseY);
    }

    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        super.afterRenderChildren(mouseX, mouseY);
        // 保留原视口直到淡出结束。状态页不持有旧控件，快速返回的结果由 swapContent 接手。
        if (this.contentSlot.contentHost().isHidden()) {
            if (this.items.isEmpty() && !this.results.getChildren().isEmpty()) {
                this.results.resetRows();
                this.results.getChildren().clear();
                this.catalogCards.clear();
                this.results.clearIndexedVerticalLayout();
                this.results.invalidateLayout();
            }
            return;
        }
        if (this.results.isClickable()) this.maybeLoadMore();
    }

    private final class SearchTitle extends Panel {
        private final PlayerEntrance entrance = new PlayerEntrance();
        private String shown;
        private double lastBudget;
        private long revision;

        SearchTitle() {
            this.setClickable(false);
            this.setBeforeRenderCallback(() -> this.setBounds(MusicSearchResultsPanel.this.getWidth(), SPlayerStyle.px(44)));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            entrance.advance();
            float heading = entrance.reveal(0, 2);
            float meta = entrance.reveal(1, 2);
            CFontRenderer title = SPlayerStyle.pageTitle();
            // 右上角原本是平台开关（NCM/QM/KG）的位置；它已交给统一音源系统，标题可以用满整行。
            double available = Math.max(1, getWidth() - MARGIN * 2);
            String suffix = "搜索结果  ·  " + MusicSearchResultsPanel.this.platformLabel()
                    + (status == null || status.isEmpty() ? "" : "  ·  " + status);
            CFontRenderer detail = SPlayerStyle.pageMeta();
            double gap = SPlayerStyle.px(10);
            double reserve = Math.min(available * .45, detail.getStringWidthD(suffix) + gap);
            if (shown == null || lastBudget != available - reserve || revision != title.metricsRevision()) {
                lastBudget = available - reserve;
                revision = title.metricsRevision();
                shown = SPlayerStyle.fitTitle(title, keyword, lastBudget);
            }
            double used = title.getStringWidthD(shown) + gap;
            SPlayerStyle.text(title, shown, getX() + MARGIN, getY() + SPlayerStyle.TITLE_CENTER + PlayerEntrance.lift(heading),
                    available, SPlayerStyle.a(SPlayerStyle.onSurface(), heading, getAlpha()));
            SPlayerStyle.text(detail, suffix, getX() + MARGIN + used, getY() + SPlayerStyle.TITLE_CENTER + SPlayerStyle.px(3) + PlayerEntrance.lift(meta),
                    Math.max(1, available - used), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .88 * meta, getAlpha()));
        }
    }

    private final class CategoryTab extends Panel {
        private final UnifiedMusicSearchService.Category tab;
        private double activated;
        private float hover;
        private long activatedStamp;
        private final ActionFeedback feedback = new ActionFeedback();

        CategoryTab(UnifiedMusicSearchService.Category tab) {
            this.tab = tab;
            useClickBounds();
            this.activated = tab == category ? 1 : 0;
            this.setShouldOverrideMouseCursor(true);
            this.setBeforeRenderCallback(() -> {
                // STabs type="bar"：inline-flex gap-3，每项 h-8 px-3 text-sm，宽度由文字决定。
                CFontRenderer font = SPlayerStyle.textBase(true);
                double width = SPlayerStyle.px(24) + font.getStringWidthD(tab.label);
                double gap = SPlayerStyle.px(12);
                this.setBounds(width, SPlayerStyle.px(32));
                double x = MARGIN;
                for (UnifiedMusicSearchService.Category previous : CATEGORIES) {
                    if (previous == tab) break;
                    x += SPlayerStyle.px(24) + font.getStringWidthD(previous.label) + gap;
                }
                this.setPosition(x, SPlayerStyle.px(44));
            });
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                feedback.click();
                selectCategory(tab);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean selected = tab == category;
            // STabs：transition-colors duration-200，未激活 on-surface-variant，激活 primary + medium。
            long now = SPlayerStyle.frameNanos();
            double frameMs = activatedStamp == 0L ? 0 : Math.min(50.0, (now - activatedStamp) / 1_000_000.0);
            activatedStamp = now;
            double target = selected ? 1 : 0;
            activated += (target - activated) * (1 - Math.exp(-frameMs / 54));
            if (Math.abs(target - activated) < .004) activated = target;
            feedback.update(testHovered(mouseX, mouseY));
            hover = feedback.hover();
            if (hover > .01f || feedback.press() > 0) {
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.primary(), .075 * hover + .12 * feedback.press(), getAlpha()));
            }
            int ink = SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), SPlayerStyle.primary(), activated);
            CFontRenderer font = SPlayerStyle.textBase(activated > .5);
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
            double next = active.getX() - MusicSearchResultsPanel.this.getX() + active.getWidth() * .5;
            long now = SPlayerStyle.frameNanos();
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
            double w = SPlayerTabs.movingWidth(SPlayerStyle.px(BAR_WIDTH), center, from, target);
            double h = SPlayerStyle.px(BAR_HEIGHT);
            // bottom-0.5：容器 pb-1（4px）再往上 2px，条自己的 3px 居中在这段里。
            double y = active.getY() + active.getHeight() + SPlayerStyle.px(4) - SPlayerStyle.px(2) - h;
            SPlayerStyle.fill(MusicSearchResultsPanel.this.getX() + center - w * .5, y, w, h, h * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, this.getAlpha()));
        }
    }

    private final class CatalogCard extends Panel {
        private static final double COVER_RADIUS = SPlayerStyle.RADIUS_XL;
        private static final double TEXT_GAP = SPlayerStyle.px(10);
        private final UnifiedMusicSearchService.Item item;
        private final RoundedImageWidget cover;
        private final Location coverLocation;
        private final PanelItemEntrance entrance = new PanelItemEntrance();
        private PanelItemEntrance.RevealQueue entranceQueue;
        private double entranceEased = 1.0;
        private double width = MIN_CARD_WIDTH;
        private double hover;
        private boolean coverRequested;
        private final ActionFeedback feedback = new ActionFeedback();
        private String[] titleLines;
        private long titleRevision;
        private double titleBudget;
        private final String detail;
        private String shownDetail;
        private long detailRevision;
        private CFontRenderer titleFace, detailFace;

        CatalogCard(UnifiedMusicSearchService.Item item) {
            this.item = item;
            useClickBounds();
            this.detail = detailText();
            this.coverLocation = searchImageLocation(item);
            this.cover = new RoundedImageWidget(() -> PlaylistCoverHero.coversYield(this) ? null : this.coverLocation, 0, 0, 1, 1);
            this.cover.setClickable(false).fadeIn().setLinearFilter(true);
            this.addChild(this.cover);
            this.setShouldOverrideMouseCursor(true);
            this.setBounds(this.width, this.cardHeight());
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                feedback.click();
                if (this.item.artist != null) {
                    new ArtistPanel(this.item.artist).openFromCard(this, item, coverLocation, cover, results);
                } else {
                    PlayList preview = this.item.collection != null ? this.item.collection
                            : new PlayList(0L, this.item.title, this.item.coverUrl, this.item.itemCount,
                            0L, null, this.item.subtitle, 0L);
                    preview.setPlatform(MusicSearchResultsPanel.this.platform);
                    preview.setPlatformPlaylistId(this.item.id);
                    PlaylistPanel.asyncPreview(
                            preview, SPlayerIcons.MUSIC, "暂未获取到曲目",
                            () -> UnifiedMusicSearchService.openCollection(item))
                            .openFromCard(this, item, coverLocation, cover, results);
                }
                return true;
            });
        }

        void setEntranceAnimation(PanelItemEntrance.RevealQueue queue) {
            this.entranceQueue = queue;
            this.entranceEased = 0.0;
            this.setAlpha(0f);
            this.setTransformations(() -> {
                this.updateEntrance();
                PanelItemEntrance.applyTransform(this.entranceEased);
            });
        }

        private void updateEntrance() {
            if (!this.entrance.isStarted() && this.entranceQueue != null) {
                this.entrance.begin(this.entranceQueue, this.entranceQueue.nextDelayMillis());
            }
            if (!this.entrance.isFinished()) {
                this.entranceEased = this.entrance.tick();
                this.setAlpha((float) this.entranceEased);
                if (this.entrance.isFinished()) this.setTransformations(null);
            }
        }

        void setCardWidth(double width) {
            double next = Math.max(1.0, width);
            if (this.width == next && this.getWidth() == next) return;
            this.width = next;
            this.setBounds(next, this.cardHeight());
        }

        private double cardHeight() {
            return this.width + SPlayerStyle.px(72);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.loadCover();
            boolean over = testHovered(mouseX, mouseY) && isHovered(mouseX, mouseY,
                    results.getX(), results.getY(), results.getWidth(), results.getHeight());
            feedback.update(over);
            hover = feedback.hover();
            double inset = -Math.min(2, this.width * .015) * hover
                    + this.width * (.018 * feedback.press() - .006 * feedback.rebound());
            double coverSize = this.width;
            this.cover.setBounds(inset, inset, coverSize - inset * 2, coverSize - inset * 2);
            this.cover.setRadius(this.item.category == UnifiedMusicSearchService.Category.ARTIST
                    ? this.cover.getWidth() * .5 : COVER_RADIUS);
            if (PlaylistCoverHero.consumeHandoff(this)) cover.setAlpha(1f);
            PlaylistCoverHero.setTarget(this, item, cover.getX(), cover.getY(), cover.getWidth(),
                    cover.getRadius(), results);
            if (this.cover.getWidgetAlpha() < .99f) {
                SPlayerStyle.fill(getX(), getY(), coverSize, coverSize, this.cover.getRadius(),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .065, getAlpha()));
                SPlayerIcons.draw(SPlayerIcons.MUSIC, getX() + coverSize * .5, getY() + coverSize * .5,
                        coverSize * .24, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .42, getAlpha()));
            }
            if (this.hover > .002) {
                SPlayerStyle.card(this.getX(), this.getY(), this.getWidth(), this.getHeight(),
                        SPlayerStyle.RADIUS_MD, (float) this.hover, (float) (getAlpha() * hover));
            }

            CFontRenderer titleFont = SPlayerStyle.textSm(false);
            CFontRenderer detailFont = SPlayerStyle.textXs(false);
            double textX = this.getX() + SPlayerStyle.px(10);
            double maxWidth = Math.max(1.0, Math.floor(this.width - SPlayerStyle.px(20)));
            double lineHeight = SPlayerStyle.px(20);
            double textTop = this.getY() + coverSize + TEXT_GAP;
            if (titleLines == null || titleBudget != maxWidth || titleRevision != titleFont.metricsRevision()
                    || detailRevision != detailFont.metricsRevision() || titleFace != titleFont || detailFace != detailFont) {
                titleBudget = maxWidth;
                titleFace = titleFont;
                detailFace = detailFont;
                titleRevision = titleFont.metricsRevision();
                detailRevision = detailFont.metricsRevision();
                titleLines = wrapTitle(this.item.title, titleFont, maxWidth);
                shownDetail = compactDetail(detailFont, maxWidth);
            }
            String[] lines = titleLines;
            for (int index = 0; index < lines.length; index++) {
                SPlayerStyle.text(titleFont, lines[index], textX, textTop + lineHeight * (index + .5), maxWidth,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
            }
            SPlayerStyle.text(detailFont, shownDetail, textX,
                    textTop + lineHeight * lines.length + SPlayerStyle.px(10), maxWidth,
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .86, this.getAlpha()));
        }

        private String compactDetail(CFontRenderer font, double width) {
            if (font.getStringWidthD(detail) <= width) return detail;
            if (item.category == UnifiedMusicSearchService.Category.ARTIST || item.itemCount <= 0)
                return SPlayerStyle.fitTitle(font, detail, width);
            return SPlayerStyle.cardByline(font, item.subtitle, item.itemCount + " 首", width);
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

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            if (hover <= .002 || PlaylistCoverHero.coversYield(this)) return;
            // 封面子控件最后才画，在它上面叠加悬停反馈，避免图片加载后遮住反馈。
            SPlayerStyle.fill(cover.getX(), cover.getY(), cover.getWidth(), cover.getHeight(), cover.getRadius(),
                    SPlayerStyle.a(0x000000, .18 * hover, getAlpha()));
            double cx = getX() + width * .5;
            double cy = getY() + width * .5 + SPlayerStyle.px(5) * (1 - hover);
            double size = SPlayerStyle.px(19) * (.78 + .22 * hover - .1 * feedback.press());
            SPlayerStyle.circle(cx, cy, size, SPlayerStyle.a(SPlayerStyle.primary(), .95 * hover, getAlpha()));
            SPlayerIcons.draw(SPlayerIcons.MUSIC, cx, cy, size,
                    SPlayerStyle.a(SPlayerStyle.onPrimary(), hover, getAlpha()));
        }

        private void finishEntrance() {
            feedback.reset();
            hover = 0;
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
        String remaining = text.replace('\n', ' ').replace('\r', ' ').trim();
        for (int line = 0; line < 2 && !remaining.isEmpty(); line++) {
            if (font.getStringWidthD(remaining) <= maxWidth) {
                lines.add(remaining);
                break;
            }
            int cut = 0;
            for (int end = 0; end < remaining.length();) {
                end = remaining.offsetByCodePoints(end, 1);
                if (font.getStringWidthD(remaining.substring(0, end)) > maxWidth) break;
                cut = end;
            }
            if (cut <= 0) break;
            if (line == 1) {
                lines.add(SPlayerStyle.fitTitle(font, remaining, maxWidth));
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

    /**
     * 列表底部的一行，对应 SPlayer {@code SongList} / {@code CoverList} 的 footer。
     *
     * <p>三种形态：正在往后翻时是行内小转子 +「加载中」；往后翻失败、没有更多时是居中的一行字
     * （{@code py-3 text-center text-sm text-on-surface-variant/40}）。</p>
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
            this.setRowWidth(Math.max(1, viewport.getWidth()));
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
            SPlayerStyle.textCentered(SPlayerStyle.textSm(false), this.text, this.getX(), this.getY() + this.getHeight() * .5,
                    this.getWidth(), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .40, alpha));
        }
    }

    private static String formatCount(long count) {
        if (count >= 10_000L) return String.format(java.util.Locale.ROOT, "%.1f万", count / 10_000.0);
        return String.valueOf(count);
    }
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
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

/**
 * 搜索结果页，按 SPlayer 的四个分类分组。切换音源时保留本页并按新音源自动重新搜索，
 * 本页不再重复放置平台开关。
 */
public final class MusicSearchResultsPanel extends NCMPanel {
    private static final double MARGIN = SPlayerStyle.px(18);
    private static final double GRID_GAP = SPlayerStyle.px(16);
    private static final double MIN_CARD_WIDTH = SPlayerStyle.px(140);
    private static final UnifiedMusicSearchService.Category[] CATEGORIES =
            UnifiedMusicSearchService.Category.values();

    private final String keyword;
    private final ScrollPanel results = new ScrollPanel();
    /** 歌曲行右键菜单的宿主；是本面板最后一个子控件，所以盖在结果区之上、最先吃到点击。 */
    private DropdownMenu trackMenu;
    private MusicPlatform platform;
    private String sourceIdentity;
    private UnifiedMusicSearchService.Category category;
    private final List<UnifiedMusicSearchService.Item> items = new ArrayList<>();
    private final List<CatalogCard> catalogCards = new ArrayList<>();
    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();
    private boolean catalogLayout;
    private double lastViewportWidth = -1.0;
    private double cardWidth = MIN_CARD_WIDTH;
    private boolean loading;
    private boolean hasMore;
    /** 往后翻那一页失败了：列表还在，页脚显示一行提示，滚到底会再试一次。 */
    private boolean loadMoreFailed;
    private int total;
    private long requestTicket;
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
        this.sourceIdentity = sourceIdentityFor(this.platform);
        UnifiedMusicSearchService.Category resolved = category == null
                ? UnifiedMusicSearchService.Category.SONG : category;
        this.category = supportsCategory(this.platform, resolved)
                ? resolved : UnifiedMusicSearchService.Category.SONG;
    }

    private static String currentSourceIdentity() {
        return sourceIdentityFor(NeteaseMusicService.getCurrentPlatform());
    }

    private static String sourceIdentityFor(MusicPlatform platform) {
        MusicPlatform resolved = platform == null ? MusicPlatform.NETEASE : platform;
        return resolved.name() + (resolved == MusicPlatform.GD ? ":" + GdStudioSourceSettings.getPlatform() : "");
    }

    private static boolean supportsCategory(MusicPlatform platform, UnifiedMusicSearchService.Category category) {
        if (UnifiedMusicSearchService.supports(platform)) return true;
        if (category == UnifiedMusicSearchService.Category.SONG) return true;
        return category == UnifiedMusicSearchService.Category.PLAYLIST
                && UnifiedMusicSearchService.supportsPlaylistSearch(platform);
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
                MARGIN, SPlayerStyle.px(92),
                Math.max(1.0, this.getWidth() - MARGIN * 2),
                Math.max(1.0, this.getHeight() - SPlayerStyle.px(106))));
        this.contentSlot.contentHost().addChild(this.results);
        this.results.setSpacing(GRID_GAP);
        this.results.setBeforeRenderCallback(() -> {
            this.results.setMargin(0);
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
        this.platform = NeteaseMusicService.getCurrentPlatform();
        this.sourceIdentity = sourceIdentityFor(this.platform);
        if (!supportsCategory(this.platform, this.category)) {
            this.category = UnifiedMusicSearchService.Category.SONG;
        }
        this.loadMoreFailed = false;
        this.results.scrollToOffsetImmediately(0);
        this.load(true);
    }

    private void selectCategory(UnifiedMusicSearchService.Category selected) {
        if (selected == this.category) return;
        this.category = selected;
        this.results.scrollToOffsetImmediately(0);
        this.load(true);
    }

    private void load(boolean replace) {
        if (!replace && this.loading) return;
        if (replace) {
            this.items.clear();
            this.total = 0;
            this.hasMore = false;
            this.loadMoreFailed = false;
        }
        final MusicPlatform requestedPlatform = this.platform;
        final String requestedSourceIdentity = this.sourceIdentity;
        final UnifiedMusicSearchService.Category requestedCategory = this.category;
        if (!supportsCategory(requestedPlatform, requestedCategory)) {
            ++this.requestTicket;
            this.loading = false;
            this.status = requestedPlatform.getDisplayName() + " 暂不支持「" + requestedCategory.label + "」搜索";
            this.contentSlot.showSearchEmpty();
            this.renderResults();
            return;
        }
        this.loading = true;
        if (replace) {
            this.status = "正在搜索…";
            this.contentSlot.showSearchLoading();
        }
        this.renderResults();
        final long ticket = ++this.requestTicket;
        final int offset = replace ? 0 : this.items.size();
        MultiThreadingUtil.runAsync(() -> {
            UnifiedMusicSearchService.Page page = null;
            String failure = null;
            try {
                page = UnifiedMusicSearchService.supports(requestedPlatform)
                        ? UnifiedMusicSearchService.search(requestedPlatform, requestedCategory,
                                this.keyword, offset, UnifiedMusicSearchService.DEFAULT_PAGE_SIZE)
                        : UnifiedMusicSearchService.searchFallback(requestedPlatform, requestedCategory,
                                this.keyword);
            } catch (Throwable throwable) {
                failure = throwable.getMessage();
                System.err.println("[Music/Search] search failed: " + throwable);
            }
            UnifiedMusicSearchService.Page result = page;
            String error = failure;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (ticket != this.requestTicket
                        || !currentSourceIdentity().equals(requestedSourceIdentity)
                        || NCMScreen.getInstance().getCurrentPanel() != this) {
                    return;
                }
                this.loading = false;
                if (result == null) {
                    // 首次加载失败：整页错误态 + 重试。
                    // 往后翻失败：列表还在，只把页脚换成一行提示 —— 不能把已经加载出来的结果清掉。
                    if (replace) {
                        this.status = "";
                        this.contentSlot.showSearchError(error, () -> this.load(true));
                        this.renderResults();
                    } else {
                        this.loadMoreFailed = true;
                        this.renderFooter();
                    }
                    return;
                }
                if (replace) this.items.clear();
                int added = result.items.size();
                this.items.addAll(result.items);
                this.total = Math.max(this.total, result.total);
                this.hasMore = result.hasMore;
                if (this.items.isEmpty()) {
                    this.status = "";
                    this.contentSlot.showSearchEmpty();
                    this.renderResults();
                    return;
                }
                this.status = "共 " + this.total + " 项";
                this.loadMoreFailed = false;
                if (replace) {
                    this.renderResults();
                    this.contentSlot.showContent();
                } else {
                    // 追加：已有的行原样留着，只把新到的接到后面。整表重建会让滚动位置跳回顶部，
                    // 自动加载时用户正在列表底部等着，那样会被弹回去。
                    this.appendRows(added);
                    this.renderFooter();
                }
            });
        });
    }

    /** 歌曲分类下所有行共用的歌单：已标记为「曲目已加载」，播放时不必再去查。 */
    private void buildSongList() {
        if (this.songList == null) {
            PlayList list = new PlayList(0L, this.keyword, "", 0, 0L, null, "搜索结果", 0L);
            list.setSearchMode(true);
            list.setSearchResultList(true);
            list.musics = new CopyOnWriteArrayList<>();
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
        // CopyOnWriteArrayList 没有下标写入，add 之后的号就是 size - 1。
        int songIndex = this.songList.musics.size() - 1;
        MusicWidget row = new MusicWidget(item.song, this.songList, songIndex,
                MusicWidget.SPLAYER_COVER_LEFT_INSET, MusicWidget.SPLAYER_INDEX_COLUMN);
        row.setContextMenuHost(this.trackMenu);
        row.setEntranceAnimation(this.revealQueue);
        this.results.addChild(row);
    }

    /** 首次加载，或换了分类 / 音源之后：整表从头建。 */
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
            this.results.setSpacing(SPlayerStyle.px(2));
        }
        // 还没有任何结果可显示：整页状态（转子 / 失败 / 无结果）由 state 画在结果区正中，列表留空。
        if (this.items.isEmpty()) return;
        this.buildSongList();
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
    private void renderFooter() {
        this.results.getChildren().removeIf(child -> child instanceof FooterRow);
        if (this.loading) this.results.addChild(new FooterRow(this.results, this.footerSpinner));
        else if (this.loadMoreFailed) this.results.addChild(new FooterRow(this.results, "加载失败，滚到底部重试"));
        else if (!this.hasMore) this.results.addChild(new FooterRow(this.results, "没有更多了 ~"));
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
        if (!this.results.isScrolledToEnd()) return;
        this.load(false);
        // load 只推进了状态并发出请求；列表底部的页脚要在这里换成「加载中」。
        this.renderFooter();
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
            if (child instanceof FooterRow) ((FooterRow) child).setRowWidth(viewport);
        }
        if (changed) this.results.invalidateLayout();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (this.trackMenu != null) this.trackMenu.toFront(this);
        this.revealQueue.beginFrame();
        this.revealQueue.setAnimationsSuppressed(this.results.isScrollActive());
        super.onRender(mouseX, mouseY);
        // 放在 super 之后：ScrollPanel 在这一帧里刚更新过滚动位置，此刻判断「是否到底」才准。
        this.maybeLoadMore();
    }

    private final class SearchTitle extends Panel {
        private String shown;
        private double lastBudget;
        private long revision;

        SearchTitle() {
            this.setClickable(false);
            this.setBeforeRenderCallback(() -> this.setBounds(MusicSearchResultsPanel.this.getWidth(), SPlayerStyle.px(44)));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            CFontRenderer title = SPlayerStyle.textXl();
            // 右上角原本是平台开关（NCM/QM/KG）的位置；它已交给统一音源系统，标题可以用满整行。
            double available = Math.max(1, getWidth() - MARGIN * 2);
            String suffix = "的搜索结果  ·  " + MusicSearchResultsPanel.this.platformLabel()
                    + (status == null || status.isEmpty() ? "" : "  ·  " + status);
            CFontRenderer detail = SPlayerStyle.textSm(false);
            double gap = SPlayerStyle.px(10);
            double reserve = Math.min(available * .45, detail.getStringWidthD(suffix) + gap);
            if (shown == null || lastBudget != available - reserve || revision != title.metricsRevision()) {
                lastBudget = available - reserve;
                revision = title.metricsRevision();
                shown = SPlayerStyle.fitTitle(title, keyword, lastBudget);
            }
            double used = title.getStringWidthD(shown) + gap;
            SPlayerStyle.text(title, shown, getX() + MARGIN, getY() + SPlayerStyle.px(20),
                    available, SPlayerStyle.a(SPlayerStyle.onSurface(), 1, getAlpha()));
            SPlayerStyle.text(detail, suffix, getX() + MARGIN + used, getY() + SPlayerStyle.px(22),
                    Math.max(1, available - used), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .78, getAlpha()));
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
                this.setPosition(x, SPlayerStyle.px(44));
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
        private long hoverStamp;
        private String[] titleLines;
        private long titleRevision;
        private double titleBudget;
        private final String detail;

        CatalogCard(UnifiedMusicSearchService.Item item) {
            this.item = item;
            this.detail = detailText();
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
                    PlayList preview = this.item.collection != null ? this.item.collection
                            : new PlayList(0L, this.item.title, this.item.coverUrl, this.item.itemCount,
                            0L, null, this.item.subtitle, 0L);
                    preview.setPlatform(MusicSearchResultsPanel.this.platform);
                    preview.setPlatformPlaylistId(this.item.id);
                    NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.asyncPreview(
                            preview, SPlayerIcons.MUSIC, "暂未获取到曲目",
                            () -> UnifiedMusicSearchService.openCollection(this.item)));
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
                PanelItemEntrance.applyTransform(this.entranceEased,
                        this.getX() + this.getWidth() * .5, this.getY() + this.getHeight() * .5);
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
            double targetHover = this.isHovering() ? 1.0 : 0.0;
            long now = SPlayerStyle.frameNanos();
            double ms = hoverStamp == 0 ? 0 : Math.min(64, (now - hoverStamp) / 1_000_000.0);
            hoverStamp = now;
            this.hover += (targetHover - this.hover) * (1 - Math.exp(-ms / 52));
            if (Math.abs(this.hover - targetHover) < .004) this.hover = targetHover;

            double inset = 0.0;
            double coverSize = this.width;
            this.cover.setBounds(inset, inset, coverSize, coverSize);
            this.cover.setRadius(this.item.category == UnifiedMusicSearchService.Category.ARTIST
                    ? coverSize * .5 : COVER_RADIUS);
            if (this.cover.getWidgetAlpha() < .99f) {
                SPlayerStyle.fill(getX(), getY(), coverSize, coverSize, this.cover.getRadius(),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .065, getAlpha()));
                SPlayerIcons.draw(SPlayerIcons.MUSIC, getX() + coverSize * .5, getY() + coverSize * .5,
                        coverSize * .24, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .42, getAlpha()));
            }
            if (this.hover > .002) {
                SPlayerStyle.card(this.getX(), this.getY(), this.getWidth(), this.getHeight(),
                        SPlayerStyle.RADIUS_MD, (float) this.hover, this.getAlpha());
            }

            CFontRenderer titleFont = SPlayerStyle.textSm(false);
            CFontRenderer detailFont = SPlayerStyle.textXs(false);
            double textX = this.getX() + SPlayerStyle.px(10);
            double maxWidth = Math.max(1.0, Math.floor(this.width - SPlayerStyle.px(20)));
            double lineHeight = SPlayerStyle.px(20);
            double textTop = this.getY() + coverSize + TEXT_GAP;
            if (titleLines == null || titleBudget != maxWidth || titleRevision != titleFont.metricsRevision()) {
                titleBudget = maxWidth;
                titleRevision = titleFont.metricsRevision();
                titleLines = wrapTitle(this.item.title, titleFont, maxWidth);
            }
            String[] lines = titleLines;
            for (int index = 0; index < lines.length; index++) {
                SPlayerStyle.text(titleFont, lines[index], textX, textTop + lineHeight * (index + .5), maxWidth,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
            }
            SPlayerStyle.text(detailFont, detail, textX,
                    textTop + lineHeight * lines.length + SPlayerStyle.px(10), maxWidth,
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

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            if (hover <= .002) return;
            // 封面子控件最后才画，在它上面叠加悬停反馈，避免图片加载后遮住反馈。
            SPlayerStyle.fill(getX(), getY(), width, width, cover.getRadius(),
                    SPlayerStyle.a(0x000000, .18 * hover, getAlpha()));
            double cx = getX() + width * .5;
            double cy = getY() + width * .5 + SPlayerStyle.px(5) * (1 - hover);
            SPlayerStyle.circle(cx, cy, SPlayerStyle.px(19), SPlayerStyle.a(0xFFFFFF, .90 * hover, getAlpha()));
            SPlayerIcons.draw(SPlayerIcons.MUSIC, cx, cy, SPlayerStyle.px(18),
                    SPlayerStyle.a(0x25252B, hover, getAlpha()));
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

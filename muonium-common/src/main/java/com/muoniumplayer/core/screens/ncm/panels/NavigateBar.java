package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RectWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.PlayerBarCache;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.render.skija.SkijaGfx;

import java.util.ArrayList;
import java.util.List;

/** 侧栏装配入口，保留跨重建状态、页面选中与指示条。 */
public class NavigateBar extends NCMPanel {

    final SidebarSearch search;
    MusicPlatform deferredLibrary;
    private final String sourceIdentity;
    final boolean sourceChanged;
    final SidebarTransitions transitions;
    final ScrollPanel playlistPanel = new SidebarList();

    private double indicatorTop, residualTop;
    private long indicatorStart;
    private boolean indicatorPlaced;
    private PlaylistItem indicatorOwner;
    private PlaylistItem homeItem;
    /**
     * 选中项缓存：高亮条每帧都要问「谁被选中」，原来每次全列表扫描。
     * 选中态只在离散时刻变化，写点必须调 {@link #invalidateSelectionCache()}。
     */
    private PlaylistItem cachedSelectedItem;
    private boolean selectionCacheDirty = true;
    /** SPlayer 顶栏：搜索、音源、账号与设置都挂在这里，见 {@link HeaderLayer}。 */
    private final HeaderLayer headerLayer;
    private final List<PlaylistItem> playlistItems = new ArrayList<>();

    /** 下一次整树重建跳过逐行进退场。 */
    private static boolean silentNextBuild;

    public NavigateBar() {
        this(null);
    }

    public NavigateBar(NavigateBar previous) {
        this.sourceIdentity = currentSourceIdentity();
        boolean silentBuild = silentNextBuild;
        silentNextBuild = false;
        this.sourceChanged = previous != null && !this.sourceIdentity.equals(previous.sourceIdentity);
        this.headerLayer = new HeaderLayer(previous == null ? null : previous.headerLayer);
        this.search = new SidebarSearch(this, previous == null ? null : previous.search);
        this.transitions = new SidebarTransitions(this, previous == null ? null : previous.transitions, silentBuild, sourceIdentity);
        if (previous != null) {
            this.playlistPanel.actualScrollOffset = previous.playlistPanel.actualScrollOffset;
            this.playlistPanel.targetScrollOffset = previous.playlistPanel.targetScrollOffset;
        }
        this.layout();
        if (previous != null && previous.indicatorPlaced) {
            this.indicatorTop = previous.indicatorTop;
            this.indicatorPlaced = true;
            // 新树的第一帧从原来的高亮位置接续，不持有旧条目的整棵树。
            this.indicatorOwner = null;
        }
    }

    private static String currentSourceIdentity() {
        MusicPlatform platform = MusicServices.getCurrentPlatform();
        return platform.name() + (platform == MusicPlatform.GD ? ":" + GdStudioSourceSettings.getPlatform() : "");
    }

    /**
     * 让下一次侧栏重建静默换代：不演行进场、不演旧行退场。
     * 常驻的刷新/音源切换默认保留逐项差量动画，仅明确需要静音重建时调用。
     */
    public static void suppressNextBuildAnimations() {
        silentNextBuild = true;
    }

    /**
     * 一张歌单在这一次侧栏里的签名。
     *
     * <p>平台必须写进来：网易云和酷狗完全可能给出同一个数字 id，签名撞上了换音源就演不出来 ——
     * 而换音源正是这次要治的两个症状之一。账号/收藏行用当前内容源；本地与导入行属于自己的存储身份，
     * 切换音源时它们仍是同一张歌单，不应重亮或退场。</p>
     */
    static String playlistRowKey(String kind, PlayList playlist) {
        String owner = ("local".equals(kind) || "imported".equals(kind))
                ? String.valueOf(playlist.getPlatform()) + ':' + playlist.getPlatformPlaylistId()
                : currentSourceIdentity();
        return kind + ':' + owner + ':' + playlist.getId() + ':' + playlist.getName();
    }

    private void layout() {
        buildSidebarFrame();
        new SidebarSections(this).populate();
        finishSidebar();
    }

    private void buildSidebarFrame() {
        // 侧栏底（surfacePanel）+ 右缘一条 border-primary/10，与 SPlayer 默认布局一致。
        RectWidget bg = new RectWidget() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                super.onRender(mouseX, mouseY);
                double edge = this.getX() + this.getWidth() - SPlayerStyle.px(.5);
                SPlayerStyle.line(edge, this.getY(), edge, this.getY() + this.getHeight(), SPlayerStyle.px(1),
                        SPlayerStyle.a(SPlayerStyle.primary(), .10, NavigateBar.this.getAlpha()));
            }
        };
        this.addChild(bg);

        this.setBeforeRenderCallback(() -> {
            NCMScreen screen = NCMScreen.getInstance();
            if (deferredLibrary != null && screen.isContentLayoutReady()) {
                MusicPlatform platform = deferredLibrary;
                deferredLibrary = null;
                if (platform == MusicServices.getCurrentPlatform()) {
                    SidebarLibrary.requestIfMissing(platform, SidebarSections::refreshLibrary);
                }
            }
            double panelWidth = screen.getPanelWidth();
            // SPlayer w-60；面板很窄时按比例收，但不窄过能放下图标 + 两个字的宽度。
            double width = Math.max(Math.min(SPlayerStyle.SIDEBAR_WIDTH, panelWidth * .2), Math.min(92.0, panelWidth * .30));
            double controlsHeight = screen.getControlsHeight();
            this.setBounds(width, Math.max(1.0, screen.getPanelHeight() - controlsHeight));
            this.setPosition(0, 0);

            bg.setMargin(0);
            bg.setColor(this.getColor(NCMScreen.ColorType.NAVIGATION_BACKGROUND));
            // 侧栏这块底是<em>压在面板根底之上</em>的第二张底，走玻璃的内层那一档：
            // 它自己那套「液态玻璃减 0.22」只把 0.9 压到 0.68，叠上根底之后仍然是一块不透的黑斑，
            // 而且完全不理设置里的「玻璃浓度」滑块——玩家说的「页面内部有暗色部分」就是这么来的。
            bg.setAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER,
                    0.9f - NCMTheme.getLiquidGlassAmount() * 0.22f));

            this.layoutSelectionIndicator();
        });

        this.setOnKeyTypedCallback((character, keyCode) -> {

            if (KeyboardUtils.isKeyComboCtrl(keyCode, Keyboard.KEY_F)) {
                NCMScreen.getInstance().openMusicSearch();
                return true;
            }

            return false;
        });

        // SPlayer 侧栏顶端是 Logo；搜索、音源、账号与设置都在右侧顶栏（HeaderLayer）。
        this.addChild(new LogoRow());
        this.headerLayer.build();

        Panel retirementLayer = transitions.retirementLayer;
        this.addChild(retirementLayer);
        retirementLayer.setClickable(false);
        retirementLayer.setBeforeRenderCallback(() -> {
            double top = sidebarListTop();
            retirementLayer.setBounds(0, top, this.getWidth(),
                    Math.max(0, this.getHeight() - top - sidebarListBottomInset()));
            transitions.advanceRetiringRows();
        });
        this.addChild(playlistPanel);
        this.playlistPanel.setBeforeRenderCallback(() -> {
            this.playlistPanel.setMargin(0);
            double top = sidebarListTop();
            this.playlistPanel.setPosition(this.playlistPanel.getRelativeX(), top);
            // 账号与快捷按钮都去了顶栏，列表一直铺到侧栏底，只留 SPlayer 的 pb-3。
            this.playlistPanel.setBounds(this.playlistPanel.getWidth(),
                    Math.max(0, this.getHeight() - top - sidebarListBottomInset()));
        });

        // Every row has its final height before insertion. Changes to the library rebuild the sidebar.
        this.playlistPanel.setSpacing(SPlayerStyle.NAV_GAP).setIndexedVerticalLayout();
    }

    private final class SidebarList extends ScrollPanel {
        private double previousOffset;

        @Override
        protected boolean shouldRenderChildren(AbstractWidget<?> row, double x, double y) {
            return super.shouldRenderChildren(row, x, y) && PlayerBarCache.SIDEBAR.needsPaint(row);
        }

        @Override
        public void renderWidget(double mouseX, double mouseY, int wheel) {
            PlayerBarCache part = PlayerBarCache.SIDEBAR;
            boolean moved = previousOffset != actualScrollOffset;
            previousOffset = actualScrollOffset;
            if (moved || !part.beginPart(this, mouseX, mouseY, wheel) || !settled(part)) {
                part.reset();
            } else if (part.draw(this, getRenderChildren(), () -> super.renderWidget(mouseX, mouseY, 0))) {
                return;
            }
            super.renderWidget(mouseX, mouseY, wheel);
        }

        private boolean settled(PlayerBarCache part) {
            if (!headerLayer.entrance.complete() || getWidth() != getParentWidth() || getRelativeY() != sidebarListTop()
                    || getHeight() != Math.max(0, getParentHeight() - sidebarListTop() - sidebarListBottomInset())
                    || !isLayoutSettled() || isScrollActive() || !transitions.retirementLayer.getChildren().isEmpty()) return false;
            if (indicatorVisible()) part.keepLive();
            for (AbstractWidget<?> row : getRenderChildren()) {
                if (row.hasTransformations() || row.getWidgetAlpha() != 1f) return false;
                if (row instanceof PlaylistItem item) {
                    if (!item.idleRow()) return false;
                    part.watch(row, item.hoverActive());
                } else if (row instanceof SectionHeader section && section.action != null) {
                    if (!section.action.stableIcon(part)) return false;
                    part.watch(row, false);
                }
            }
            return true;
        }
    }

    public void prepareArtwork() {
        int count = 0;
        for (AbstractWidget<?> row : playlistPanel.getChildren()) {
            if (++count > 16) break;
            if (row instanceof PlaylistItem item) item.prepareArtwork();
        }
        for (AbstractWidget<?> child : headerLayer.getChildren()) {
            if (child instanceof SPlayerButton button) button.prepareIcon();
        }
    }

    void registerHome(PlaylistItem item) {
        this.homeItem = item;
        invalidateSelectionCache();
    }

    void registerPlaylist(PlaylistItem item) {
        this.playlistItems.add(item);
    }

    private void finishSidebar() {
        this.transitions.publish();

        // 联想面板最后加入：渲染顺序即层次，而 iterateChildrenMouseClick 是倒序遍历子组件的，
        // 所以最后加入的既画在最上面、也最先拿到点击。否则它下面的歌单条目会把点击抢走。
        this.search.buildSuggestionPanel();
    }

    @Override
    public boolean onMouseClicked(double mouseX, double mouseY, int mouseButton) {
        return false;
    }

    /** Retarget from the last painted position. Scrolling moves the anchor, never the animation. */
    private void layoutSelectionIndicator() {
        PlaylistItem target = findSelectedItem();
        if (target == null) {
            this.indicatorOwner = null;
            this.indicatorPlaced = false;
            return;
        }
        double y = target.getRelativeY();
        long now = SPlayerStyle.frameNanos();
        if (target != this.indicatorOwner) {
            this.residualTop = this.indicatorPlaced ? this.indicatorTop - y : 0;
            this.indicatorStart = now;
            this.indicatorOwner = target;
            this.indicatorPlaced = true;
        }
        // Do not sweep across unrelated sections or chase an off-screen item.
        if (this.playlistPanel.isScrollActive() || Math.abs(this.residualTop) > SPlayerStyle.NAV_ROW_HEIGHT * 5) {
            this.residualTop = 0;
        }
        double t = Math.min(1, Math.max(0, (now - this.indicatorStart) / 220_000_000.0));
        double offset = this.residualTop * (1 - TransitionCurveCache.MOTION_LAGGING.at(t));
        target.setHighlightOffset(offset);
        this.indicatorTop = y + offset;
    }

    public boolean consumeSuggestionClick(double mouseX, double mouseY, int mouseButton,
                                          boolean pressVisible, int pressHoveredRow) {
        return search.consumeSuggestionClick(mouseX, mouseY, mouseButton, pressVisible, pressHoveredRow);
    }

    public boolean suggestionLayerVisibleNow() {
        return search.suggestionLayerVisibleNow();
    }

    public int suggestionHoveredRowAt(double mouseX, double mouseY) {
        return search.suggestionHoveredRowAt(mouseX, mouseY);
    }

    public boolean searchFor(String keyword) {
        return search.searchFor(keyword);
    }

    /** 列表里当前被选中的条目，没有选中项时返回 {@code null}。 */
    private PlaylistItem findSelectedItem() {
        // 选中态只在 selectCurrentPanel / 行点击 / 搜索重置这几个离散时刻变化（各
        // setSelected 写点都会调 invalidateSelectionCache）。原来每帧全列表扫描，
        // 歌单多的账号（几百行）就是每帧几百次 instanceof。
        if (!this.selectionCacheDirty) return this.cachedSelectedItem;
        this.cachedSelectedItem = findSelectedItemSlow();
        this.selectionCacheDirty = false;
        return this.cachedSelectedItem;
    }

    private PlaylistItem findSelectedItemSlow() {
        for (AbstractWidget<?> child : this.playlistPanel.getChildren()) {
            if (child instanceof PlaylistItem && ((PlaylistItem) child).isSelected()) {
                return (PlaylistItem) child;
            }
        }
        return null;
    }

    /** 任何写选中态的地方都必须调它，让下一次 findSelectedItem 重新扫一遍。 */
    void invalidateSelectionCache() {
        this.selectionCacheDirty = true;
    }

    // 主页有些入口和侧栏共用目标页。仅在当前音源有对应行时传递它的导航键。
    void openShortcut(String key, Runnable action) {
        String row = SidebarLayoutMotion.rowKey(key, sourceIdentity);
        if (transitions.entry(row) instanceof PlaylistItem) NCMScreen.getInstance().runSidebarAction(row, action);
        else action.run();
    }

    /**
     * 重新选中代表当前可见内容面板的侧边栏项。
     *
     * <p>不能只按面板类判断：排行榜、电台和最近播放会复用 HomePanel / DiscoveryPanel，
     * 但用户切的是不同栏目。语义键优先，旧的类型匹配只作为没有键的历史/外部面板退路。</p>
     */
    public void selectCurrentPanel(NCMPanel panel) {
        if (panel instanceof MusicSearchResultsPanel search && this.search.searchField != null) {
            this.search.searchField.setText(search.keyword());
            this.search.searchField.getTextField().setCursorPositionEnd();
        }
        PlaylistItem selectedItem = null;
        String navigationKey = panel == null ? null : panel.getNavigationKey();
        if (navigationKey != null) {
            AbstractWidget<?> entry = this.transitions.entry(navigationKey);
            if (entry instanceof PlaylistItem) {
                selectedItem = (PlaylistItem) entry;
            }
        }
        if (selectedItem == null && panel instanceof HomePanel) {
            // 只有真正的默认主页才能直接落到“主页”。固定结果页（排行榜/电台/搜索）由语义键负责，
            // 没有键时宁可不高亮，也不要误把结果页画成主页。
            if (((HomePanel) panel).isDefaultHomePage()) {
                selectedItem = this.homeItem;
            }
        } else if (selectedItem == null && panel instanceof PlaylistPanel) {
            PlayList activePlaylist = ((PlaylistPanel) panel).playList;
            if (activePlaylist != null && !activePlaylist.isSearchMode()) {
                for (PlaylistItem item : this.playlistItems) {
                    if (activePlaylist.equals(item.getPlaylist())) {
                        selectedItem = item;
                        break;
                    }
                }
            }
        }

        // 账号歌单只占侧栏的一部分。快捷入口和历史返回也要更新发现、统计等固定行。
        for (AbstractWidget<?> row : playlistPanel.getChildren()) {
            if (row instanceof PlaylistItem item) item.setSelected(item == selectedItem);
        }
        invalidateSelectionCache();
    }

    @Override
    public void onInit() {

    }

    // ── SPlayer 外观：侧栏 Logo、分组标题、顶栏 ───────────────────────────────

    /** 侧栏列表的上沿：Logo 行（{@code h-16}）之下。 */
    private double sidebarListTop() {
        return Math.min(SPlayerStyle.LOGO_HEIGHT, this.getHeight() * .2);
    }

    /** 侧栏列表的下沿留白（{@code pb-3}）。 */
    private static double sidebarListBottomInset() {
        return SPlayerStyle.px(12);
    }

    /** 顶栏图层。由 {@link NCMScreen} 摆位、渲染并分发输入，见 {@link HeaderLayer}。 */
    public HeaderLayer getHeaderLayer() {
        return this.headerLayer;
    }

    /** 回到默认主页；已经在默认主页时不重建（与「主页」那一行同一口径）。 */
    private static void goHome() {
        NCMScreen screen = NCMScreen.getInstance();
        NCMPanel current = screen.getCurrentPanel();
        if (current instanceof HomePanel && ((HomePanel) current).isDefaultHomePage()) return;
        screen.setCurrentPanel(new HomePanel());
    }

    /**
     * 侧栏顶端的 Logo 行（SPlayer {@code SideBarLogo}）：圆形标记 + 主色字标，悬停微放大，点击回主页。
     * 标记是自己画的矢量（主色 30% 圆盘 + lucide music），不借用 SPlayer 的品牌标志。
     */
    private final class LogoRow extends Panel {
        private final IconGesture note = new IconGesture();
        private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

        private LogoRow() {
            this.setShouldOverrideMouseCursor(true);
            this.setBeforeRenderCallback(() -> {
                this.setBounds(NavigateBar.this.getWidth(), sidebarListTop());
                this.setPosition(0, 0);
            });
            this.onPrimaryClick(() -> {
                feedback.click();
                note.fire();
                goHome();
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            feedback.update(testHovered(mouseX, mouseY));
            float alpha = this.getAlpha();
            CFontRenderer font = FontManager.pf24bold;
            String word = "MuoniumPlayer";
            double mark = SPlayerStyle.px(30);
            double gap = SPlayerStyle.px(8);
            double natural = mark + gap + font.getStringWidthD(word);
            double maxWidth = this.getWidth() - SPlayerStyle.px(16) * 2;
            boolean wordVisible = natural * .76 <= maxWidth;
            double fit = wordVisible ? Math.min(1, maxWidth / (natural * 1.04)) : 1;
            double scale = fit * (1 + .04 * feedback.hover() - .06 * feedback.press());
            double groupWidth = natural * scale;
            double centerY = this.getY() + this.getHeight() * .5;
            double startX = this.getX() + (this.getWidth() - (wordVisible ? groupWidth : mark * scale)) * .5;
            int primary = SPlayerStyle.primary();
            double markCenterX = startX + mark * scale * .5;
            SPlayerStyle.circle(markCenterX, centerY, mark * scale * .5, SPlayerStyle.a(primary, .30, alpha));
            note.draw(SPlayerIcons.MUSIC, markCenterX, centerY, mark * scale * .55,
                    SPlayerStyle.a(primary, 1, alpha), feedback.hover(), feedback.press());
            if (wordVisible) {
                SkijaGfx.pushMatrix();
                try {
                    double textX = startX + (mark + gap) * scale;
                    float shown = headerLayer.entrance.phase(.04, .69);
                    alpha *= shown;
                    SkijaGfx.translate(textX + PlayerEntrance.lift(shown), centerY);
                    SkijaGfx.scale(scale, scale);
                    font.drawString(word, 0, SPlayerStyle.centeredTextY(font, 0), SPlayerStyle.a(primary, 1.0, alpha));
                } finally {
                    SkijaGfx.popMatrix();
                }
            }
        }
    }

    /**
     * 侧栏分组标题（SPlayer 侧栏分组头：{@code min-h-10 px-3 text-sm text-on-surface-variant/70}），
     * 组与组之间一条 {@code bg-on-surface/10} 的分隔线；可带一颗行尾圆形小按钮（「＋」新建）。
     */
    static final class SectionHeader extends Panel {
        private final String title;
        private final boolean divider;
        private PlayerEntrance opening;
        private double delay;

        void onOpening(PlayerEntrance entrance, int order) {
            opening = entrance;
            delay = .05 + Math.min(order, 12) * .031;
        }
        private SPlayerButton action;

        SectionHeader(String title, boolean divider) {
            this.title = title;
            this.divider = divider;
            this.setClickable(false);
            this.setBounds(1, this.headerHeight());
            this.setBeforeRenderCallback(() -> {
                double inset = SPlayerStyle.px(12);
                this.setBounds(Math.max(1, this.getParentWidth() - inset * 2), this.headerHeight());
                this.setPosition(inset, this.getRelativeY());
            });
        }

        private double headerHeight() {
            return SPlayerStyle.px(40) + (this.divider ? SPlayerStyle.px(9) : 0);
        }

        SectionHeader withAction(String icon, Runnable run) {
            this.setClickable(true);
            this.action = SPlayerButton.icon(icon, SPlayerButton.Variant.TERTIARY).iconSize(SPlayerStyle.px(14));
            this.action.onPrimaryClick(run);
            this.action.setBeforeRenderCallback(() -> {
                double size = SPlayerStyle.px(26);
                double rowTop = this.divider ? SPlayerStyle.px(9) : 0;
                this.action.setBounds(this.getWidth() - size - SPlayerStyle.px(4),
                        rowTop + (SPlayerStyle.px(40) - size) * .5, size, size);
            });
            this.addChild(this.action);
            return this;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            float level = opening == null ? 1 : opening.phase(delay, delay + .51);
            alpha *= level;
            double rowTop = this.getY() + PlayerEntrance.lift(level);
            if (this.divider) {
                double lineY = this.getY() + SPlayerStyle.px(4);
                SPlayerStyle.line(this.getX() + SPlayerStyle.px(4), lineY,
                        this.getX() + this.getWidth() - SPlayerStyle.px(4), lineY,
                        SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.onSurface(), .10, alpha));
                rowTop += SPlayerStyle.px(9);
            }
            SPlayerStyle.text(SPlayerStyle.textSm(false), this.title, this.getX() + SPlayerStyle.px(12),
                    rowTop + SPlayerStyle.px(20), this.getWidth() - SPlayerStyle.px(48),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .70, alpha));
        }
    }

    /** 对外保留原顶栏类型，控件与菜单生命周期由 SidebarHeader 管理。 */
    public final class HeaderLayer extends SidebarHeader {
        private HeaderLayer(HeaderLayer previous) {
            super(NavigateBar.this, previous);
        }
    }

    /** 顶栏最窄时仍为每个操作保留独立的图标和命中区域。 */
    static final class HeaderLayout {
        double size, gap, backGap, source, account, search;
        boolean iconSource, iconSearch;

        void measure(double width, double preferred, boolean unread, boolean download,
                     double sourceWidth, double accountWidth) {
            int count = 7 + (unread ? 1 : 0) + (download ? 1 : 0);
            gap = Math.min(SPlayerStyle.px(12), Math.max(0, (width - count * preferred) / (count + 1)));
            backGap = Math.min(gap, SPlayerStyle.px(8));
            size = Math.min(preferred, Math.max(0, (width - count * gap - backGap) / count));
            double space = Math.max(0, width - count * gap - backGap - (count - 3) * size);
            double minimum = SPlayerStyle.px(140);
            account = space >= accountWidth + sourceWidth + minimum ? accountWidth : size;
            iconSource = space < account + sourceWidth + minimum;
            source = iconSource ? size : sourceWidth;
            double available = Math.max(0, space - account - source);
            iconSearch = available < SPlayerStyle.px(100);
            search = iconSearch ? size : Math.min(SPlayerStyle.px(280), available);
        }
    }

}

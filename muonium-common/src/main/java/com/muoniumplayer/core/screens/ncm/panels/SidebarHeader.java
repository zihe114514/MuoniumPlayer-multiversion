package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.download.DownloadCatalog;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.rendering.BrandVectorIcons;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.MusicBrandIcons;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.control.NotificationBadge;
import com.muoniumplayer.core.rendering.ui.widgets.BrandIconWidget;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.ThemedTextureIconWidget;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.PlatformAppIcons;
import com.muoniumplayer.core.screens.ncm.PlayerBarCache;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.screens.ncm.SheetHeroRelay;
import com.muoniumplayer.core.screens.ncm.SourceDropdown;
import com.muoniumplayer.core.screens.ncm.panels.HeaderMenu.MenuEntry;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;

/**
 * SPlayer 顶栏（{@code NavHeader}）：左侧后退/前进、搜索框、音源胶囊、（有未读时）公告；
 * 右侧（有任务时）下载、账号胶囊、设置。设置是一枚下拉菜单，收着原来侧栏底部那排快捷按钮
 * （主题、调色、字体、播放器大小、刷新歌单、公告、下载）。
 *
 * <p>它<b>不是</b>侧栏的子控件：{@link NCMScreen} 把它摆在内容区正上方、画在内容页之后
 * （搜索联想要压住内容区），并在侧栏之前给它分发点击与按键。搜索框与联想面板的状态仍然
 * 归侧栏所有 —— 搜索逻辑只有一份，这里只是换了它们的挂载点。</p>
 */
class SidebarHeader extends Panel {
    private static final SidebarRefresh REFRESH = new SidebarRefresh();
    private final NavigateBar bar;
    private boolean menuOpen;
    private final SourceDropdown sources = new SourceDropdown();
    private SourcePill source;

    public boolean isMenuOpen() {
        return menuOpen || sources.isOpen();
    }
    private float menuReveal;
    private HeaderMenu menu;
    private double lastMouseX = -1e6;
    private double lastMouseY = -1e6;
    private SPlayerButton settingsButton;
    private SearchBox searchBox;
    private SidebarAccountPill account;
    private boolean unread, download;
    private int searchMode;

    SidebarHeader(NavigateBar bar, SidebarHeader previous) {
        this.bar = bar;
        if (previous != null) {
            this.menuOpen = previous.menuOpen;
            this.menuReveal = previous.menuReveal;
        }
    }

    private final NavigateBar.HeaderLayout layout = new NavigateBar.HeaderLayout();

    private double buttonSize() {
        return layout.size;
    }

    private double rowTop() {
        return (this.getHeight() - this.buttonSize()) * .5;
    }

    void selectSearchMode(int mode) {
        if (this.searchBox != null) bar.search.selectMode(mode);
    }

    final void build() {
        buildNavigation();
        buildActions();
        this.menu = new HeaderMenu(this.settingsButton);
    }

    private void buildNavigation() {
        SPlayerButton back = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, SPlayerButton.Variant.TERTIARY);
        back.disabled(() -> !NCMScreen.getInstance().canNavigateBack());
        back.setTooltip("返回");
        back.onPrimaryClick(() -> NCMScreen.getInstance().navigateBack());
        back.setBeforeRenderCallback(() -> back.setBounds(layout.gap, this.rowTop(), this.buttonSize(), this.buttonSize()));
        this.addChild(back);

        SPlayerButton forward = SPlayerButton.icon(SPlayerIcons.CHEVRON_RIGHT, SPlayerButton.Variant.TERTIARY);
        forward.disabled(() -> !NCMScreen.getInstance().canNavigateForward());
        forward.setTooltip("前进");
        forward.onPrimaryClick(() -> NCMScreen.getInstance().navigateForward());
        forward.setBeforeRenderCallback(() -> forward.setBounds(
                back.getRelativeX() + back.getWidth() + layout.backGap, this.rowTop(),
                this.buttonSize(), this.buttonSize()));
        this.addChild(forward);

        this.searchBox = new SearchBox();
        this.searchBox.setTooltip("搜索音乐  Ctrl+F");
        final SearchBox searchBox = this.searchBox;
        searchBox.setBeforeRenderCallback(() -> {
            double left = forward.getRelativeX() + forward.getWidth() + layout.gap;
            searchBox.setBounds(left, this.rowTop(), layout.search, this.buttonSize());
            bar.search.searchField.setHidden(layout.iconSearch);
            bar.search.placeSearchBox(searchBox);
        });
        this.addChild(searchBox);
        searchBox.build();

        source = new SourcePill();
        source.setBeforeRenderCallback(() -> source.setBounds(
                searchBox.getRelativeX() + searchBox.getWidth() + layout.gap, this.rowTop(),
                layout.source, this.buttonSize()));
        this.addChild(source);
        if (bar.sourceChanged) {
            SidebarLayoutMotion sourceMotion = new SidebarLayoutMotion(null);
            source.setAlpha(0f);
            source.setTransformations(() -> {
                sourceMotion.tick(SPlayerStyle.frameTimeMillis(), 0.0, 600.0 / SheetClock.speed());
                source.setAlpha(sourceMotion.alpha());
                SharedConstants.api.getGLStateManager().translate(0.0, sourceMotion.offset() * .5, 0.0);
                if (sourceMotion.isFinished()) source.setTransformations(null);
            });
        }
    }

    private void buildActions() {
        // 刷新账号歌单：紧跟音源标签，常驻顶栏（不再收在设置菜单里，那是「一局只拉一次」的
        // 快照唯一的手动更新入口，得让人一眼看见）。与下载、公告同一形态的圆形图标按钮；
        // 刷新中由按钮自己的 loading 接管：图标换成旋转圆弧并禁点，转圈期间文案改成进行时。
        SPlayerButton refresh = SPlayerButton.icon(SPlayerIcons.REFRESH, SPlayerButton.Variant.TERTIARY)
                .loading(() -> REFRESH.spinning());
        refresh.setTooltip(() -> REFRESH.spinning() ? "正在刷新歌单…" : "刷新账号歌单");
        refresh.onPrimaryClick(() -> REFRESH.refresh());
        refresh.setBeforeRenderCallback(() -> refresh.setBounds(
                source.getRelativeX() + source.getWidth() + layout.gap, this.rowTop(),
                this.buttonSize(), this.buttonSize()));
        this.addChild(refresh);

        // 有未读公告时才出现，位置同 SPlayer 顶栏里那颗「有更新」按钮：紧跟在搜索区后面。
        SPlayerButton announcement = SPlayerButton.icon(SPlayerIcons.MEGAPHONE, SPlayerButton.Variant.TERTIARY)
                .badge(AnnouncementChecker::hasUnread);
        announcement.setTooltip("公告");
        announcement.onPrimaryClick(() -> NCMScreen.getInstance().openAnnouncements());
        announcement.setBeforeRenderCallback(() -> announcement.setBounds(
                refresh.getRelativeX() + refresh.getWidth() + layout.gap, this.rowTop(),
                this.buttonSize(), this.buttonSize()));
        this.addChild(announcement);

        this.settingsButton = SPlayerButton.icon(SPlayerIcons.SETTINGS, SPlayerButton.Variant.TERTIARY)
                .active(() -> this.menuOpen)
                .badge(AnnouncementChecker::hasUnread);
        this.settingsButton.setTooltip("设置");
        this.settingsButton.onPrimaryClick(() -> this.menuOpen = !this.menuOpen);
        this.settingsButton.setBeforeRenderCallback(() -> this.settingsButton.setBounds(
                this.getWidth() - layout.gap - this.buttonSize(), this.rowTop(), this.buttonSize(), this.buttonSize()));
        this.addChild(this.settingsButton);

        account = new SidebarAccountPill();
        account.setBeforeRenderCallback(() -> account.setBounds(
                this.settingsButton.getRelativeX() - layout.gap - layout.account, this.rowTop(),
                layout.account, this.buttonSize()));
        this.addChild(account);

        SPlayerButton downloads = SPlayerButton.icon(SPlayerIcons.DOWNLOAD, SPlayerButton.Variant.TERTIARY)
                .badge(() -> DownloadCatalog.activeTasks() > 0 || DownloadCatalog.waitingTasks() > 0);
        downloads.setTooltip("下载管理");
        downloads.onPrimaryClick(() -> NCMScreen.getInstance().openDownloadManager());
        downloads.setBeforeRenderCallback(() -> downloads.setBounds(
                account.getRelativeX() - layout.gap - this.buttonSize(), this.rowTop(),
                this.buttonSize(), this.buttonSize()));
        this.addChild(downloads);

        // 显隐由父组件驱动：被 setHidden 的控件整帧跳过自己的回调，没法把自己再显示回来。
        this.setBeforeRenderCallback(() -> {
            announcement.setHidden(!unread);
            downloads.setHidden(!download);
            double size = Math.max(SPlayerStyle.px(24), Math.min(SPlayerStyle.px(40), getHeight() - SPlayerStyle.px(16)));
            layout.measure(getWidth(), size, unread, download, sourcePillWidth(), account.preferredWidthFor(size));
            bar.search.layoutSuggestions();
        });
    }

    @Override
    public void renderWidget(double mouseX, double mouseY, int wheel) {
        boolean nextUnread = AnnouncementChecker.hasUnread();
        boolean nextDownload = DownloadCatalog.shouldShowEntry();
        int nextMode = bar.search.selectedMode();
        boolean unchanged = account.refresh() && unread == nextUnread && download == nextDownload && searchMode == nextMode;
        unread = nextUnread;
        download = nextDownload;
        searchMode = nextMode;
        PlayerBarCache part = PlayerBarCache.HEADER;
        if (!unchanged || !part.beginPart(this, mouseX, mouseY, wheel) || !settled(part)) {
            part.reset();
        } else if (part.draw(this, getRenderChildren(), () -> super.renderWidget(mouseX, mouseY, 0))) {
            return;
        }
        super.renderWidget(mouseX, mouseY, wheel);
    }

    @Override
    protected boolean shouldRenderChildren(AbstractWidget<?> child, double x, double y) {
        return PlayerBarCache.HEADER.needsPaint(child);
    }

    private boolean settled(PlayerBarCache part) {
        if (menuOpen || menuReveal > 0 || sources.isVisible() || source.hasTransformations()
                || searchBox.focus > 0
                || bar.search.searchField.isFocused() || !bar.search.searchField.getText().isEmpty()
                || bar.suggestionLayerVisibleNow()) return false;
        part.watch(source, source.hover > 0);
        part.watch(account, account.hoverActive());
        part.watch(searchBox, searchBox.hover > 0);
        for (AbstractWidget<?> child : getChildren()) {
            if (!child.isHidden() && child instanceof SPlayerButton button && !button.stableIcon(part)) return false;
        }
        return true;
    }

    private double sourcePillWidth() {
        CFontRenderer font = SPlayerStyle.textSm(false);
        return SPlayerStyle.px(12) + SPlayerStyle.px(16) + SPlayerStyle.px(6)
                + font.getStringWidthD(MusicServices.getCurrentPlatform().getDisplayName())
                + SPlayerStyle.px(6) + SPlayerStyle.px(12) + SPlayerStyle.px(12);
    }

    private double menuItemHeight() {
        return SPlayerStyle.px(32);
    }

    private double menuWidth() {
        CFontRenderer font = SPlayerStyle.textSm(false);
        double widest = 0;
        for (MenuEntry entry : this.menu.menuEntries) {
            widest = Math.max(widest, font.getStringWidthD(entry.label.get()));
        }
        return Math.max(SPlayerStyle.px(176), widest + SPlayerStyle.px(14) + SPlayerStyle.px(8) * 2
                + SPlayerStyle.px(8) + SPlayerStyle.px(4) * 2 + SPlayerStyle.px(10));
    }

    private double menuHeight() {
        int separators = 0;
        for (MenuEntry entry : this.menu.menuEntries) if (entry.separatorBefore) separators++;
        return SPlayerStyle.px(4) * 2 + this.menu.menuEntries.size() * this.menuItemHeight()
                + separators * SPlayerStyle.px(5);
    }

    /** 菜单左上角（绝对坐标）：右缘对齐设置按钮右缘，挂在按钮下方 6px。 */
    private double menuX() {
        return this.settingsButton.getX() + this.settingsButton.getWidth() - this.menuWidth();
    }

    private double menuY() {
        return this.settingsButton.getY() + this.settingsButton.getHeight() + SPlayerStyle.px(6);
    }

    /**
     * 菜单本帧的视觉顶边：入场动画期间整体从按钮下沿再往下探 {@code px(6)}，随 menuReveal 收回。
     *
     * <p>绘制与命中必须同时读这一个值。只补偿绘制（或只补偿悬停）会让刚展开的那十几帧里
     * 命中行比可见行高出最多 {@code px(6)=3.6} 布局单位（约五分之一行高）：点上一行的下沿
     * 会命中下一行，看起来就是「点全局设置却开了公告」。</p>
     */
    private double menuTop() {
        return this.menuY() + SPlayerStyle.px(6) * (1f - this.menuReveal);
    }

    /** 命中的菜单项下标；没命中返回 -1。 */
    private int menuEntryAt(double mouseX, double mouseY) {
        double x = this.menuX();
        double y = this.menuTop() + SPlayerStyle.px(4);
        double width = this.menuWidth();
        for (int index = 0; index < this.menu.menuEntries.size(); index++) {
            MenuEntry entry = this.menu.menuEntries.get(index);
            if (entry.separatorBefore) y += SPlayerStyle.px(5);
            if (mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY < y + this.menuItemHeight()) {
                return index;
            }
            y += this.menuItemHeight();
        }
        return -1;
    }

    /**
     * 设置菜单打开时，整块界面上的点击都先归它：点中菜单项就执行并收起，点在别处只收起菜单
     * （SPlayer 的下拉菜单是模态的，点外面不会顺带触发底下的控件）。
     */
    public boolean consumeOpenMenuClick(double mouseX, double mouseY, int mouseButton) {
        if (sources.isOpen()) {
            if (mouseButton == 0) sources.choose(mouseX, mouseY, source::manage, source::gd);
            else sources.close();
            return true;
        }
        if (!this.menuOpen) return false;
        int index = this.menuEntryAt(mouseX, mouseY);
        this.menuOpen = false;
        if (index >= 0 && mouseButton == 0) {
            this.menu.menuEntries.get(index).action.run();
        } else if (index >= 0 && mouseButton == 1 && this.menu.menuEntries.get(index) == this.menu.scaleEntry) {
            NCMPlayerConfig.resetScale();
            DownloadDynamicIsland.showPlayerScale(NCMPlayerConfig.getPlayerScalePercent());
        }
        return true;
    }

    @Override
    public boolean onKeyTyped(char character, int keyCode) {
        if (sources.isOpen()) {
            if (keyCode == Keyboard.KEY_ESCAPE) sources.close();
            else if (keyCode == Keyboard.KEY_DOWN || keyCode == Keyboard.KEY_UP)
                sources.move(keyCode == Keyboard.KEY_DOWN ? 1 : -1);
            else if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER)
                sources.confirm(source::manage, source::gd);
            return true;
        }
        if (this.menuOpen && keyCode == Keyboard.KEY_ESCAPE) {
            this.menuOpen = false;
            return true;
        }
        return super.onKeyTyped(character, keyCode);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.lastMouseX = mouseX;
        this.lastMouseY = mouseY;
    }

    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        if (source != null && sources.isVisible()) {
            NCMScreen screen = NCMScreen.getInstance();
            double edge = SPlayerStyle.px(10);
            sources.draw(source.getX(), getY() + getHeight() + SPlayerStyle.px(2),
                    screen.getPanelX() + edge, getX() + getWidth() - edge,
                    getY() + screen.getPanelHeight() - screen.getControlsHeight() - edge,
                    mouseX, mouseY, getAlpha());
        }
        this.menuReveal = SPlayerStyle.approach(this.menuReveal, this.menuOpen ? 1f : 0f);
        if (this.menuReveal <= .01f || this.settingsButton == null) return;
        float alpha = this.getAlpha() * this.menuReveal;
        double x = this.menuX();
        double y = this.menuTop();
        double width = this.menuWidth();
        double height = this.menuHeight();
        // shadow-lg：GPU 上的高斯遮罩，不是预渲染位图。
        Canvas canvas = SkijaGfx.canvas();
        if (canvas != null) {
            canvas.drawRRect(io.github.humbleui.types.RRect.makeXYWH((float) x, (float) (y + SPlayerStyle.px(4)),
                    (float) width, (float) height, (float) SPlayerStyle.RADIUS_LG),
                    SkijaGfx.fillBlurred(SPlayerStyle.a(0x000000, .35, alpha), (float) SPlayerStyle.px(10)));
        }
        SPlayerStyle.fill(x, y, width, height, SPlayerStyle.RADIUS_LG, SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));
        SPlayerStyle.stroke(x, y, width, height, SPlayerStyle.RADIUS_LG, SPlayerStyle.px(1),
                SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
        int hovered = this.menuOpen ? this.menuEntryAt(this.lastMouseX, this.lastMouseY) : -1;
        CFontRenderer font = SPlayerStyle.textSm(false);
        double rowY = y + SPlayerStyle.px(4);
        double inner = SPlayerStyle.px(4);
        for (int index = 0; index < this.menu.menuEntries.size(); index++) {
            MenuEntry entry = this.menu.menuEntries.get(index);
            if (entry.separatorBefore) {
                double lineY = rowY + SPlayerStyle.px(2.5);
                SPlayerStyle.line(x + SPlayerStyle.px(6), lineY, x + width - SPlayerStyle.px(6), lineY,
                        SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.onSurface(), .10, alpha));
                rowY += SPlayerStyle.px(5);
            }
            double itemHeight = this.menuItemHeight();
            entry.hover = SPlayerStyle.approach(entry.hover, index == hovered ? 1f : 0f);
            if (entry.hover > 0f) {
                SPlayerStyle.fill(x + inner, rowY, width - inner * 2, itemHeight, SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .12 * entry.hover, alpha));
            }
            double centerY = rowY + itemHeight * .5;
            double iconX = x + inner + SPlayerStyle.px(8) + SPlayerStyle.px(7);
            SPlayerIcons.draw(entry.icon, iconX, centerY, SPlayerStyle.px(14),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), entry.hover), .6 + .4 * entry.hover, alpha));
            double textX = iconX + SPlayerStyle.px(7) + SPlayerStyle.px(8);
            SPlayerStyle.text(font, entry.label.get(), textX, centerY, x + width - inner - textX - SPlayerStyle.px(14),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
            if (SPlayerIcons.MEGAPHONE.equals(entry.icon) && AnnouncementChecker.hasUnread()) {
                NotificationBadge.draw(x + width - inner - SPlayerStyle.px(12), centerY,
                        SPlayerStyle.px(3.5), 1, alpha, 0, 0);
            }
            rowY += itemHeight;
        }
    }

    /**
     * 搜索框（SPlayer {@code NavSearch}）：{@code h-10 rounded-full}，静止 {@code bg-on-surface/3 +
     * border-on-surface/15}，悬停底色 /10、边 /25；聚焦时边变主色并外扩一圈 {@code ring-primary/20}。
     * 搜索分类由结果页管理，顶栏只展示查询并打开搜索弹层。
     */
    private final class SearchBox extends Panel {
        private float hover;
        private float focus;

        private void build() {
            this.setShouldOverrideMouseCursor(true);
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                bar.search.searchField.setFocused(false);
                NCMScreen.getInstance().openMusicSearch();
                return true;
            });
            this.addChild(bar.search.searchField);
            bar.search.searchField.setBeforeRenderCallback(() -> {
                bar.search.searchField.drawUnderline(false);
                MusicPlatform platform = MusicServices.getCurrentPlatform();
                bar.search.searchField.setEnabled(false);
                bar.search.searchField.setClickable(false);
                double left = SPlayerStyle.px(16) + SPlayerStyle.px(16) + SPlayerStyle.px(8);
                bar.search.searchField.setBounds(left, 0, Math.max(1.0, this.getWidth() - left - SPlayerStyle.px(12)), this.getHeight());
                int placeholderMode = bar.search.selectedMode();
                bar.search.searchField.setPlaceholder(placeholderMode == 2 && SidebarSearch.supportsArtistSearch(platform)
                        ? "搜索歌手…"
                        : placeholderMode == 1 && SidebarSearch.supportsPlaylistSearch(platform) ? "搜索歌单…"
                        : "搜索歌曲、歌手或专辑");
                bar.search.searchField.setColor(SPlayerStyle.onSurface());
                bar.search.searchField.setDisabledTextColor(SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .40));
            });
            bar.search.searchField.setOnKeyTypedCallback(bar.search::onSearchFieldKey);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean focused = bar.search.searchField.isFocused();
            boolean hovered = this.isHovered(mouseX, mouseY, this.getX(), this.getY(), this.getWidth(), this.getHeight());
            this.hover = SPlayerStyle.approach(this.hover, hovered ? 1f : 0f);
            this.focus = SPlayerStyle.approach(this.focus, focused ? 1f : 0f);
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            double width = this.getWidth();
            double height = this.getHeight();
            double radius = height * .5;
            int onSurface = SPlayerStyle.onSurface();
            int primary = SPlayerStyle.primary();
            if (this.focus > 0f) {
                double ring = SPlayerStyle.px(2);
                SPlayerStyle.stroke(x - ring, y - ring, width + ring * 2, height + ring * 2, radius + ring,
                        ring, SPlayerStyle.a(primary, .20 * this.focus, alpha));
            }
            double fillLevel = .03 + .07 * Math.max(this.hover * (1f - this.focus), 0f) + .05 * this.focus;
            SPlayerStyle.fill(x, y, width, height, radius, SPlayerStyle.a(onSurface, fillLevel, alpha));
            int border = SPlayerStyle.mix(onSurface, primary, this.focus);
            double borderLevel = (.15 + .10 * this.hover) * (1f - this.focus) + this.focus;
            SPlayerStyle.stroke(x, y, width, height, radius, SPlayerStyle.px(1), SPlayerStyle.a(border, borderLevel, alpha));
            SPlayerIcons.draw(SPlayerIcons.SEARCH, x + (layout.iconSearch ? width * .5 : SPlayerStyle.px(24)), y + height * .5,
                    SPlayerStyle.px(16), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .5, alpha));
        }
    }

    /** 音源胶囊：品牌标识 + 平台名 + 下拉箭头，左键快捷切换，右键直达管理。 */
    private final class SourcePill extends Panel {
        private float hover;
        private final AbstractWidget<?> brand;

        private SourcePill() {
            this.setShouldOverrideMouseCursor(true);
            this.setTooltip(() -> sources.isOpen() ? "" : "切换音源 · 右键管理账号与音源");
            MusicPlatform platform = MusicServices.getCurrentPlatform();
            ThemedTextureIconWidget appIcon = PlatformAppIcons.widget(platform,
                    sourceGlyph(platform), sourceFont(platform), 0, 0, SOURCE_ICON_BOX);
            this.brand = appIcon != null ? appIcon : BrandVectorIcons.has(platform)
                    ? new BrandIconWidget(platform, SOURCE_ICON_BOX)
                    : new LabelWidget(sourceGlyph(platform), sourceFont(platform));
            this.brand.setClickable(false);
            final boolean texture = appIcon != null;
            this.brand.setBeforeRenderCallback(() -> {
                this.brand.setColor(texture ? 0xFFFFFFFF : platform.getBrandColor());
                this.brand.setPosition((layout.iconSource ? getWidth() * .5 : SPlayerStyle.px(20)) - this.brand.getWidth() * .5,
                        this.getHeight() * .5 - this.brand.getHeight() * .5 + (texture ? 0 : .5));
            });
            this.addChild(this.brand);
            this.setOnClickCallback((x, y, button) -> {
                if (button == 0) sources.open();
                else if (button == 1) manage();
                else return false;
                return true;
            });
        }

        private void manage() {
            NCMScreen.getInstance().openMusicSourceManager(SheetHeroRelay.from(this.getX(), this.getY(),
                    this.getWidth(), this.getHeight(), this.getHeight() * .5,
                    () -> MusicServices.getCurrentPlatform().getBrandColor()));
        }

        private void gd() {
            manage();
            NCMScreen.getInstance().accountManagerOverlay.openGdSelector();
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            this.hover = SPlayerStyle.approach(this.hover, sources.isOpen() || testHovered(mouseX, mouseY) ? 1f : 0f);
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            double height = this.getHeight();
            int onSurface = SPlayerStyle.onSurface();
            int accent = MusicServices.getCurrentPlatform().getBrandColor();
            SPlayerStyle.fill(x, y, this.getWidth(), height, height * .5,
                    SPlayerStyle.a(SPlayerStyle.mix(onSurface, accent, .45), .065 + .065 * this.hover, alpha));
            if (layout.iconSource) return;
            CFontRenderer font = SPlayerStyle.textSm(false);
            double textX = x + SPlayerStyle.px(12) + SPlayerStyle.px(16) + SPlayerStyle.px(6);
            String name = MusicServices.getCurrentPlatform().getDisplayName();
            SPlayerStyle.text(font, name, textX, y + height * .5, 0, SPlayerStyle.a(onSurface, 1.0, alpha));
            SPlayerIcons.draw(sources.isOpen() ? SPlayerIcons.CHEVRON_UP : SPlayerIcons.CHEVRON_DOWN,
                    textX + font.getStringWidthD(name) + SPlayerStyle.px(6) + SPlayerStyle.px(6), y + height * .5,
                    SPlayerStyle.px(12), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), 1.0, alpha));
        }
    }

    /**
     * 来源按钮上那枚矢量字标的方格。
     *
     * <p>和音源卡的圆盘（46 → 23）一样按「容器的一半」取，只是这一排本身小得多。
     * 不能照搬旧字形的高度：旧字标走 {@code pf12bold}，墨迹高只有 4.2，矢量按那个数画会小到看不见。</p>
     */
    private static final double SOURCE_ICON_BOX = 10.0;
    private static String sourceGlyph(MusicPlatform platform) {
        if (platform == MusicPlatform.GD) return "GD";
        if (platform == MusicPlatform.QQ) return MusicBrandIcons.QQ_MUSIC;
        if (platform == MusicPlatform.YOUTUBE) return MusicBrandIcons.YOUTUBE;
        if (platform == MusicPlatform.BILIBILI) return MusicBrandIcons.BILIBILI_MONOGRAM;
        if (platform == MusicPlatform.QISHUI) return MusicBrandIcons.QISHUI_MONOGRAM;
        if (platform == MusicPlatform.SPOTIFY) return MusicBrandIcons.SPOTIFY_MONOGRAM;
        if (platform == MusicPlatform.BODIAN) return "点";
        return MusicBrandIcons.NETEASE_CLOUD_MUSIC;
    }

    private static CFontRenderer sourceFont(MusicPlatform platform) {
        if (platform == MusicPlatform.GD) return FontManager.pf12bold;
        if (platform == MusicPlatform.QQ) return FontManager.qqMusicIcon20;
        if (platform == MusicPlatform.YOUTUBE) return FontManager.youtubeIcon24;
        if (platform == MusicPlatform.BILIBILI) return FontManager.pf12bold;
        if (platform == MusicPlatform.QISHUI) return FontManager.pf12bold;
        if (platform == MusicPlatform.SPOTIFY) return FontManager.pf12bold;
        if (platform == MusicPlatform.BODIAN) return FontManager.pf12bold;
        return FontManager.musicBrand16;
    }
}

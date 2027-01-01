package com.muoniumplayer.core.screens.ncm.panels;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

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
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.rendering.ui.control.NotificationBadge;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.ThemedTextureIconWidget;
import com.muoniumplayer.core.screens.ncm.HeaderMenuMotion;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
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
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.cursor.CursorUtils;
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

    private final HeaderMenuMotion menuMotion;
    private float menuReveal;
    private double menuRoom = Double.POSITIVE_INFINITY;
    private double menuRowHeight = SPlayerStyle.px(32);
    private double paintedMenuWidth;

    private HeaderMenu menu;
    private double lastMouseX = -1e6;
    private double lastMouseY = -1e6;
    private SPlayerButton settingsButton;
    private SPlayerButton refresh, downloads;
    private SearchBox searchBox;
    private SidebarAccountPill account;
    private boolean unread, download;
    private int searchMode;
    final PlayerEntrance entrance;
    private long opening;
    private int menuFocus = -1;
    private final WidgetFeedback.Pulse menuSelection = new WidgetFeedback.Pulse();
    private final IconGesture menuAction = new IconGesture();
    private int chosen = -1;
    private float menuLight;
    private double menuOffset;

    public boolean isMenuOpen() {
        return menuOpen || sources.isOpen();
    }

    public void setMenuRoom(double height) {
        menuRoom = height;
    }

    public void beginOpening(long generation) {
        if (generation == opening) return;
        opening = generation;
        entrance.restart();
    }

    SidebarHeader(NavigateBar bar, SidebarHeader previous) {
        this.bar = bar;
        menuMotion = previous == null ? new HeaderMenuMotion() : previous.menuMotion;
        entrance = previous == null ? new PlayerEntrance() : previous.entrance;
        if (previous != null) {
            this.opening = previous.opening;
            this.menuOpen = previous.menuOpen;
            this.menuReveal = previous.menuReveal;
        }
    }

    private final NavigateBar.HeaderLayout layout = new NavigateBar.HeaderLayout();

    private double buttonSize() {
        return layout.size;
    }

    private double rowTop(AbstractWidget<?> child, int order) {
        float reveal = entrance.reveal(order, 7 + (unread ? 1 : 0) + (download ? 1 : 0));
        // 保留微弱的首帧轮廓，快速操作时也能辨认目标。直接移动 bounds，命中同步。
        if (child != source || !child.hasTransformations()) child.setAlpha(.18f + .82f * reveal);
        return (this.getHeight() - this.buttonSize()) * .5 - PlayerEntrance.lift(reveal);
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
        SPlayerButton back = SPlayerButton.icon(SPlayerIcons.CHEVRON_LEFT, SPlayerButton.Variant.TERTIARY)
                .iconMotion(-2.5, 0, 0);
        back.disabled(() -> !NCMScreen.getInstance().canNavigateBack());
        back.setTooltip("返回");
        back.onPrimaryClick(() -> NCMScreen.getInstance().navigateBack());
        back.setBeforeRenderCallback(() -> back.setBounds(layout.gap, this.rowTop(back, 0), this.buttonSize(), this.buttonSize()));
        this.addChild(back);

        SPlayerButton forward = SPlayerButton.icon(SPlayerIcons.CHEVRON_RIGHT, SPlayerButton.Variant.TERTIARY)
                .iconMotion(2.5, 0, 0);
        forward.disabled(() -> !NCMScreen.getInstance().canNavigateForward());
        forward.setTooltip("前进");
        forward.onPrimaryClick(() -> NCMScreen.getInstance().navigateForward());
        forward.setBeforeRenderCallback(() -> forward.setBounds(
                back.getRelativeX() + back.getWidth() + layout.backGap, this.rowTop(forward, 1),
                this.buttonSize(), this.buttonSize()));
        this.addChild(forward);

        this.searchBox = new SearchBox();
        this.searchBox.setTooltip(() -> isMenuOpen() || NCMScreen.getInstance().musicSearchOverlay != null
                ? "" : "搜索音乐  Ctrl+F");
        final SearchBox searchBox = this.searchBox;
        searchBox.setBeforeRenderCallback(() -> {
            double left = forward.getRelativeX() + forward.getWidth() + layout.gap;
            searchBox.setBounds(left, this.rowTop(searchBox, 2), layout.search, this.buttonSize());
            bar.search.searchField.setHidden(layout.iconSearch);
            bar.search.placeSearchBox(searchBox);
        });
        this.addChild(searchBox);
        searchBox.build();

        source = new SourcePill();
        source.setBeforeRenderCallback(() -> source.setBounds(
                searchBox.getRelativeX() + searchBox.getWidth() + layout.gap, this.rowTop(source, 3),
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

    /** Only the unoccupied part of the header is safe for a native caption drag. */
    public double gapLeft() { return refresh.getX() + refresh.getWidth(); }
    public double gapRight() { return download ? downloads.getX() : account.getX(); }

    private void buildActions() {
        // 刷新账号歌单：紧跟音源标签，常驻顶栏（不再收在设置菜单里，那是「一局只拉一次」的
        // 快照唯一的手动更新入口，得让人一眼看见）。与下载、公告同一形态的圆形图标按钮；
        // 刷新中由按钮自己的 loading 接管：图标换成旋转圆弧并禁点，转圈期间文案改成进行时。
        refresh = SPlayerButton.icon(SPlayerIcons.REFRESH, SPlayerButton.Variant.TERTIARY)
                .iconMotion(0, 0, 28)
                .loading(() -> REFRESH.spinning());
        refresh.setTooltip(() -> REFRESH.spinning() ? "正在刷新歌单…" : "刷新账号歌单");
        refresh.onPrimaryClick(() -> REFRESH.refresh());
        refresh.setBeforeRenderCallback(() -> refresh.setBounds(
                source.getRelativeX() + source.getWidth() + layout.gap, this.rowTop(refresh, 4),
                this.buttonSize(), this.buttonSize()));
        this.addChild(refresh);

        // 有未读公告时才出现，位置同 SPlayer 顶栏里那颗「有更新」按钮：紧跟在搜索区后面。
        SPlayerButton announcement = SPlayerButton.icon(SPlayerIcons.MEGAPHONE, SPlayerButton.Variant.TERTIARY)
                .iconMotion(0, -1, -9)
                .badge(() -> hasGameUi() && AnnouncementChecker.hasUnread());
        announcement.setTooltip("公告");
        announcement.onPrimaryClick(() -> NCMScreen.getInstance().openAnnouncements());
        announcement.setBeforeRenderCallback(() -> announcement.setBounds(
                refresh.getRelativeX() + refresh.getWidth() + layout.gap, this.rowTop(announcement, 5),
                this.buttonSize(), this.buttonSize()));
        this.addChild(announcement);

        this.settingsButton = SPlayerButton.icon(SPlayerIcons.SETTINGS, SPlayerButton.Variant.TERTIARY)
                .iconMotion(0, 0, 7)
                .active(() -> this.menuOpen)
                .badge(() -> hasGameUi() && AnnouncementChecker.hasUnread());
        this.settingsButton.setTooltip(() -> isMenuOpen() ? "" : "设置");
        this.settingsButton.onPrimaryClick(() -> {
            if (menuReveal <= .01f) {
                for (MenuEntry entry : menu.menuEntries) entry.hover = 0;
            }
            menuFocus = chosen = -1;
            menuSelection.reset();
            menuOpen = true;
        });
        this.settingsButton.setBeforeRenderCallback(() -> this.settingsButton.setBounds(
                this.getWidth() - layout.gap - this.buttonSize(), this.rowTop(settingsButton, 6 + (unread ? 1 : 0) + (download ? 1 : 0)), this.buttonSize(), this.buttonSize()));
        this.addChild(this.settingsButton);

        account = new SidebarAccountPill(entrance);
        account.setBeforeRenderCallback(() -> account.setBounds(
                this.settingsButton.getRelativeX() - layout.gap - layout.account, this.rowTop(account, 5 + (unread ? 1 : 0) + (download ? 1 : 0)),
                layout.account, this.buttonSize()));
        this.addChild(account);

        downloads = SPlayerButton.icon(SPlayerIcons.DOWNLOAD, SPlayerButton.Variant.TERTIARY)
                .iconMotion(0, .6, 0)
                .badge(() -> DownloadCatalog.activeTasks() > 0 || DownloadCatalog.waitingTasks() > 0);
        downloads.setTooltip("下载管理");
        downloads.onPrimaryClick(() -> NCMScreen.getInstance().openDownloadManager());
        downloads.setBeforeRenderCallback(() -> downloads.setBounds(
                account.getRelativeX() - layout.gap - this.buttonSize(), this.rowTop(downloads, 5 + (unread ? 1 : 0)),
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
        entrance.advance();
        boolean nextUnread = hasGameUi() && AnnouncementChecker.hasUnread();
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
        if (!entrance.complete() || menuOpen || menuReveal > 0 || sources.isVisible() || source.hasTransformations()
                || searchBox.focus > 0
                || bar.search.searchField.isFocused() || !bar.search.searchField.getText().isEmpty()
                || bar.suggestionLayerVisibleNow()) return false;
        part.watch(source, source.feedback.hover() > 0 || source.feedback.press() > 0);
        part.watch(account, account.hoverActive());
        part.watch(searchBox, searchBox.lens.moving() || searchBox.hover > 0 || searchBox.feedback.press() > 0);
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

    private double measureMenuItemHeight() {
        return Math.min(SPlayerStyle.px(32), Math.max(SPlayerStyle.px(20),
                (menuRoom - menuPadding() - SPlayerStyle.px(14)) / menu.menuEntries.size()));
    }

    private double measureMenuWidth() {
        CFontRenderer font = SPlayerStyle.textSm(false);
        double widest = 0;
        for (MenuEntry entry : this.menu.menuEntries) {
            widest = Math.max(widest, font.getStringWidthD(entry.label.get()));
        }
        return Math.max(SPlayerStyle.px(176), widest + SPlayerStyle.px(14) + SPlayerStyle.px(8) * 2
                + SPlayerStyle.px(8) + SPlayerStyle.px(4) * 2 + SPlayerStyle.px(10));
    }

    private double menuHeight() {
        return menuPadding() + menu.menuEntries.size() * menuRowHeight;
    }

    private double menuPadding() {
        int separators = 0;
        for (MenuEntry entry : this.menu.menuEntries) if (entry.separatorBefore) separators++;
        return SPlayerStyle.px(8 + separators * 5);
    }

    /** 菜单左上角（绝对坐标）：右缘对齐设置按钮右缘，挂在按钮下方 6px。 */
    private double menuX() {
        return this.settingsButton.getX() + this.settingsButton.getWidth() - paintedMenuWidth;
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
        if (paintedMenuWidth <= 0) return -1;
        double x = this.menuX();
        double y = this.menuTop() + SPlayerStyle.px(4);
        double width = paintedMenuWidth;
        for (int index = 0; index < this.menu.menuEntries.size(); index++) {
            MenuEntry entry = this.menu.menuEntries.get(index);
            if (entry.separatorBefore) y += SPlayerStyle.px(5);
            if (mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY < y + menuRowHeight) {
                return index;
            }
            y += menuRowHeight;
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
        if (index >= 0 && (mouseButton == 0 || mouseButton == 1 && menu.menuEntries.get(index) == menu.scaleEntry)) {
            chosen = index;
            menuSelection.click();
            menuAction.fireBriefly();
        }
        if (index >= 0 && mouseButton == 0) {
            this.menu.menuEntries.get(index).action.run();
        } else if (index >= 0 && mouseButton == 1 && this.menu.menuEntries.get(index) == this.menu.scaleEntry) {
            NCMPlayerConfig.resetScale();
            DownloadDynamicIsland.showPlayerScale(NCMPlayerConfig.getPlayerScalePercent());
        }
        return true;
    }

    /** 顶栏内的图标和胶囊各自是唯一的点击目标，内部头像与文字只负责绘制。
     * 事件可能在两帧之间到达，不能用上一帧的 hovering 决定这次点击归谁。 */
    @Override
    public void onMouseClickReceived(double x, double y, int button) {
        if (isHidden()) return;
        if (!testHovered(x, y)) {
            super.onMouseClickReceived(x, y, button);
            return;
        }
        var children = getRenderChildren();
        for (int i = children.size() - 1; i >= 0; i--) {
            AbstractWidget<?> child = children.get(i);
            if (child.isHidden() || !child.isClickable()) continue;
            if (child != source && child != account && child != searchBox && !(child instanceof SPlayerButton)) continue;
            if (!isHovered(x, y, child.getX(), child.getY(), child.getWidth(), child.getHeight())) continue;
            child.onMouseClicked(x - child.getX(), y - child.getY(), button);
            return;
        }
    }

    @Override
    public boolean onKeyTyped(char character, int keyCode) {
        if (isMenuOpen() && keyCode == Keyboard.KEY_TAB) {
            keyCode = KeyboardUtils.isShiftKeyDown() ? Keyboard.KEY_UP : Keyboard.KEY_DOWN;
        }
        if (sources.isOpen()) {
            if (keyCode == Keyboard.KEY_ESCAPE) sources.close();
            else if (keyCode == Keyboard.KEY_DOWN || keyCode == Keyboard.KEY_UP)
                sources.move(keyCode == Keyboard.KEY_DOWN ? 1 : -1);
            else if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER)
                sources.confirm(source::manage, source::gd);
            return true;
        }
        if (menuOpen) {
            if (keyCode == Keyboard.KEY_ESCAPE) menuOpen = false;
            else if (keyCode == Keyboard.KEY_DOWN || keyCode == Keyboard.KEY_UP) {
                int count = menu.menuEntries.size();
                int step = keyCode == Keyboard.KEY_DOWN ? 1 : -1;
                menuFocus = Math.floorMod((menuFocus < 0 && step < 0 ? 0 : menuFocus) + step, count);
            } else if (menuFocus >= 0 && (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER)) {
                menuOpen = false;
                chosen = menuFocus;
                menuSelection.click();
                menuAction.fireBriefly();
                menu.menuEntries.get(chosen).action.run();
            }
            return true;
        }
        return super.onKeyTyped(character, keyCode);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (mouseX != lastMouseX || mouseY != lastMouseY) menuFocus = -1;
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
        this.menuReveal = menuMotion.update(menuOpen);
        if (this.menuReveal <= .01f || this.settingsButton == null) {
            menuLight = 0;
            paintedMenuWidth = 0;
            if (chosen >= 0) {
                chosen = -1;
                menuSelection.reset();
            }
            return;
        }
        float alpha = this.getAlpha() * this.menuReveal;
        menuRowHeight = measureMenuItemHeight();
        paintedMenuWidth = measureMenuWidth();
        double x = this.menuX();
        double y = this.menuTop();
        double width = paintedMenuWidth;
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
        if (hovered >= 0) CursorUtils.setOverride(CursorUtils.HAND);
        if (menuOpen && menuFocus >= 0) hovered = menuFocus;
        if (!menuOpen) hovered = chosen;
        menuSelection.update(false);
        drawMenuFocus(x, y, width, hovered, alpha);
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
            double itemHeight = menuRowHeight;
            entry.hover = SPlayerStyle.approach(entry.hover, index == hovered ? 1f : 0f);
            double cascade = menuMotion.row(index, menu.menuEntries.size());
            float rowAlpha = (float) (alpha * (.32 + .68 * cascade));
            double shift = SPlayerStyle.px(5) * (1 - cascade) + SPlayerStyle.px(2) * entry.hover;
            double centerY = rowY + itemHeight * .5;
            double iconX = x + shift + inner + SPlayerStyle.px(8) + SPlayerStyle.px(7);
            double iconSize = SPlayerStyle.px(14 + 1.5 * entry.hover);
            int tint = SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), entry.hover),
                    .6 + .4 * entry.hover, rowAlpha);
            if (index == chosen && !menuOpen) menuAction.draw(entry.icon, iconX, centerY, iconSize, tint);
            else SPlayerIcons.draw(entry.icon, iconX, centerY, iconSize, tint);
            double textX = iconX + SPlayerStyle.px(7) + SPlayerStyle.px(8);
            SPlayerStyle.text(font, entry.label.get(), textX, centerY + SPlayerStyle.px(3) * (1 - cascade), x + width - inner - textX - SPlayerStyle.px(14),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), .65 * entry.hover), 1, rowAlpha));
            if (SPlayerIcons.MEGAPHONE.equals(entry.icon) && AnnouncementChecker.hasUnread()) {
                NotificationBadge.draw(x + width - inner - SPlayerStyle.px(12), centerY,
                        SPlayerStyle.px(3.5), 1, alpha, 0, 0);
            }
            rowY += itemHeight;
        }
    }

    private void drawMenuFocus(double x, double y, double width, int index, float alpha) {
        if (index >= 0) {
            double target = index * menuRowHeight;
            for (int i = 0; i <= index; i++) {
                if (menu.menuEntries.get(i).separatorBefore) target += SPlayerStyle.px(5);
            }
            if (menuLight == 0 || Math.abs(target - menuOffset) > menuRowHeight * 2.5) menuOffset = target;
            else menuOffset += (target - menuOffset) * SPlayerStyle.approach(0, 1);
        }
        menuLight = SPlayerStyle.approach(menuLight, index >= 0 ? 1 : 0);
        if (menuLight == 0) return;
        double inset = SPlayerStyle.px(4 + 2 * menuSelection.press());
        SPlayerStyle.fill(x + inset, y + SPlayerStyle.px(4) + menuOffset, width - inset * 2,
                menuRowHeight, SPlayerStyle.RADIUS_MD,
                SPlayerStyle.a(SPlayerStyle.primary(), (.12 + .12 * menuSelection.press()) * menuLight, alpha));
    }

    /**
     * 搜索框（SPlayer {@code NavSearch}）：{@code h-10 rounded-full}，静止 {@code bg-on-surface/3 +
     * border-on-surface/15}，悬停底色 /10、边 /25；聚焦时边变主色并外扩一圈 {@code ring-primary/20}。
     * 搜索分类由结果页管理，顶栏只展示查询并打开搜索弹层。
     */
    private final class SearchBox extends Panel {
        private final IconGesture lens = new IconGesture();
        private float hover;
        private float focus;
        private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

        private double shortcutSpace() {
            return getWidth() >= SPlayerStyle.px(226) && bar.search.searchField.getText().isEmpty()
                    ? SPlayerStyle.px(56) : 0;
        }

        private void build() {
            this.setShouldOverrideMouseCursor(true);
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                feedback.click();
                lens.fireBriefly();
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
                float caption = entrance.phase(.18, .78);
                bar.search.searchField.setAlpha(caption);
                bar.search.searchField.setBounds(left + PlayerEntrance.lift(caption), 0, Math.max(1.0, this.getWidth() - left - shortcutSpace() - SPlayerStyle.px(12)), this.getHeight());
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
            boolean focused = bar.search.searchField.isFocused() || NCMScreen.getInstance().musicSearchOverlay != null;
            boolean hovered = this.isHovered(mouseX, mouseY, this.getX(), this.getY(), this.getWidth(), this.getHeight());
            feedback.update(hovered);
            this.hover = feedback.hover();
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
                double ring = SPlayerStyle.px(1 + 1.5 * focus);
                SPlayerStyle.stroke(x - ring, y - ring, width + ring * 2, height + ring * 2, radius + ring,
                        ring, SPlayerStyle.a(primary, .20 * this.focus, alpha));
            }
            double fillLevel = .03 + .07 * Math.max(this.hover * (1f - this.focus), 0f) + .05 * this.focus;
            SPlayerStyle.fill(x, y, width, height, radius, SPlayerStyle.a(SPlayerStyle.mix(onSurface, primary, .65 * hover + .35 * focus), fillLevel + .07 * feedback.press(), alpha));
            int border = SPlayerStyle.mix(onSurface, primary, Math.max(.65 * hover, this.focus));
            double borderLevel = (.15 + .10 * this.hover) * (1f - this.focus) + this.focus;
            SPlayerStyle.stroke(x, y, width, height, radius, SPlayerStyle.px(1), SPlayerStyle.a(border, borderLevel, alpha));
            lens.draw(SPlayerIcons.SEARCH, x + (layout.iconSearch ? width * .5 : SPlayerStyle.px(24)), y + height * .5,
                    SPlayerStyle.px(16 + 2 * hover - 2 * feedback.press()),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), primary, Math.max(hover, focus)),
                            .65 + .35 * Math.max(hover, focus), alpha));
            if (shortcutSpace() > 0) {
                double w = SPlayerStyle.px(50), h = SPlayerStyle.px(22);
                double left = x + width - w - SPlayerStyle.px(10);
                float key = entrance.phase(.34, .91);
                double cy = y + height * .5 + PlayerEntrance.lift(key) * .5;
                alpha *= key;
                SPlayerStyle.fill(left, cy - h * .5, w, h, SPlayerStyle.px(7),
                        SPlayerStyle.a(border, .065 + .05 * hover, alpha));
                SPlayerStyle.textCentered(SPlayerStyle.textXs(false), "Ctrl+F", left, cy, w,
                        SPlayerStyle.a(border, .58 + .28 * hover, alpha));
            }
        }
    }

    /** 音源胶囊：品牌标识 + 平台名 + 下拉箭头，左键快捷切换，右键直达管理。 */
    private final class SourcePill extends Panel {
        private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();
        private float expanded;
        private final AbstractWidget<?> brand;

        private SourcePill() {
            this.setShouldOverrideMouseCursor(true);
            this.setTooltip(() -> sources.isOpen() ? "" : "切换音源 · 右键管理账号与音源");
            MusicPlatform platform = MusicServices.getCurrentPlatform();
            ThemedTextureIconWidget appIcon = PlatformAppIcons.widget(platform,
                    sourceGlyph(platform), sourceFont(platform), 0, 0, SOURCE_ICON_BOX);
            this.brand = appIcon != null ? appIcon : BrandVectorIcons.has(platform)
                    ? PlatformAppIcons.vector(platform, SOURCE_ICON_BOX)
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
                if (button == 0 || button == 1) feedback.click();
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
            NCMScreen.getInstance().openGdSelector();
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            feedback.update(sources.isOpen() || testHovered(mouseX, mouseY));
            expanded = SPlayerStyle.approach(expanded, sources.isOpen() ? 1 : 0);
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            double height = this.getHeight();
            int onSurface = SPlayerStyle.onSurface();
            int accent = MusicServices.getCurrentPlatform().getBrandColor();
            HeaderPill.draw(x, y, getWidth(), height, accent, alpha, feedback);
            if (layout.iconSource) return;
            CFontRenderer font = SPlayerStyle.textSm(false);
            double textX = x + SPlayerStyle.px(12) + SPlayerStyle.px(16) + SPlayerStyle.px(6);
            String name = MusicServices.getCurrentPlatform().getDisplayName();
            entrance.line(font, name, textX, y + height * .5, 0, onSurface, alpha, .24, .81);
            double cx = textX + font.getStringWidthD(name) + SPlayerStyle.px(12);
            double cy = y + height * .5;
            float arrow = entrance.phase(.37, .90);
            double dy = SPlayerStyle.px(1.8) * (1 - 2 * expanded) * arrow;
            double dx = SPlayerStyle.px(3.5 + .6 * feedback.hover());
            int ink = SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), accent, expanded), arrow, alpha);
            SPlayerStyle.line(cx - dx, cy - dy, cx, cy + dy, SPlayerStyle.px(1.6), ink);
            SPlayerStyle.line(cx, cy + dy, cx + dx, cy - dy, SPlayerStyle.px(1.6), ink);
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

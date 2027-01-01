package com.muoniumplayer.ui.player.panels;


import com.muoniumplayer.render.DownloadDynamicIsland;
import com.muoniumplayer.render.SPlayerIcons;
import com.muoniumplayer.settings.PlayerPreferences;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.ui.player.PlayerTheme;
import com.muoniumplayer.ui.player.SPlayerButton;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** 菜单命令与顺序。定位、绘制和命中仍由顶栏使用同一坐标系。 */
final class HeaderMenu {
    final List<MenuEntry> menuEntries = new ArrayList<>();
    private final SPlayerButton settingsButton;
    MenuEntry scaleEntry;

    HeaderMenu(SPlayerButton settingsButton) {
        this.settingsButton = settingsButton;
        buildMenu();
    }

    private void buildMenu() {
        this.menuEntries.clear();
        // SPlayer 的全局设置是盖在主界面上的应用内对话框：放在菜单第一项，下面一条分隔线
        // 隔开原有的那排快捷入口（主题、布局、调色板、字体……）。
        this.menuEntries.add(new MenuEntry(SPlayerIcons.SETTINGS, () -> "全局设置",
                () -> PlayerScreen.getInstance().openSettings(), false));
        this.menuEntries.add(new MenuEntry(SPlayerIcons.PALETTE, () -> "切换主题 · " + PlayerTheme.getCurrentName(),
                () -> {
                    PlayerScreen.getInstance().cycleThemeFrom(
                            this.settingsButton.getX() + this.settingsButton.getWidth() * .5,
                            this.settingsButton.getY() + this.settingsButton.getHeight() * .5);
                    DownloadDynamicIsland.showTheme(PlayerTheme.getCurrentName());
                }, true));
        this.menuEntries.add(new MenuEntry(SPlayerIcons.PIPETTE, () -> "主题调色板",
                () -> PlayerScreen.getInstance().openThemePalette(), false));
        this.menuEntries.add(new MenuEntry(SPlayerIcons.TYPOGRAPHY, () -> "界面字体",
                () -> PlayerScreen.getInstance().openFontPicker(), false));
        this.scaleEntry = new MenuEntry("scaling",
                () -> "播放器大小 · " + PlayerPreferences.getPlayerScalePercent() + "%",
                () -> {
                    PlayerPreferences.cycleScale();
                    DownloadDynamicIsland.showPlayerScale(PlayerPreferences.getPlayerScalePercent());
                }, false);
        this.menuEntries.add(this.scaleEntry);
        this.menuEntries.add(new MenuEntry(SPlayerIcons.HISTORY, () -> "最近提醒",
                () -> PlayerScreen.getInstance().openRecentNotices(DownloadDynamicIsland.recentNotices()), false));
        this.menuEntries.add(new MenuEntry(SPlayerIcons.DOWNLOAD, () -> "下载管理",
                () -> PlayerScreen.getInstance().openDownloadManager(), false));
    }

    /** 设置菜单的一项。 */
    static final class MenuEntry {
        final String icon;
        final Supplier<String> label;
        final Runnable action;
        final boolean separatorBefore;
        float hover;

        MenuEntry(String icon, Supplier<String> label, Runnable action, boolean separatorBefore) {
            this.icon = icon;
            this.label = label;
            this.action = action;
            this.separatorBefore = separatorBefore;
        }
    }
}

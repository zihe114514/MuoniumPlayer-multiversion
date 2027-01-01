package com.muoniumplayer.core.screens.hud;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.core.update.UpdateChecker;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** about分类的条目定义。 */
final class AboutHudSection {
    private AboutHudSection() {}

    // 关于：版本、更新、公告。数据都来自 UpdateChecker —— 它由各版本树的入口用那棵树自己的
    // MOD_VERSION / MC_VERSION 启动，所以这里不用再各树写一遍常量。
    static Category create() {
        if (!hasGameUi()) return new Category("about", "关于", "MuoniumPlayer 桌面版", 0xFF9AA6B8, HudSettingsIcons.INFO,
                new Group("版本", HudSettingsIcons.INFO, info("MuoniumPlayer", "桌面版",
                        () -> "桌面版 " + com.muoniumplayer.core.MuoniumPlayerExtension.VERSION)));
        return new Category("about", "关于", "版本、更新与公告", 0xFF9AA6B8, HudSettingsIcons.INFO,
                versions(),
                notices());
    }

    private static Group versions() {
        return new Group("版本与更新", HudSettingsIcons.INFO,
            action(HudSettingsModel::versionLabel,
                    "打开官方下载页",
                    HudSettingsModel::openDownloadPage).caption("下载页"),
            action(HudSettingsModel::updateStateLabel,
                    "检查更新，有新版时打开下载页",
                    HudSettingsModel::onUpdateAction).caption(() -> UpdateChecker.state() == UpdateChecker.STATE_OUTDATED
                            ? "下载更新" : "检查更新"));
    }

    private static Group notices() {
        return new Group("公告", HudSettingsIcons.INFO,
            action(AnnouncementChecker::unreadLabel,
                    "查看所有公告，未读公告也会在主菜单提醒",
                    HudSettingsModel::openAnnouncements).caption("查看公告"));
    }
}

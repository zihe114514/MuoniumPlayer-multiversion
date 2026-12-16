package com.muoniumplayer.core.screens.hud;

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
        return new Category("about", "关于", "版本、更新与公告", 0xFF9AA6B8, HudSettingsIcons.INFO,
                versions(),
                notices());
    }

    private static Group versions() {
        return new Group("版本与更新", HudSettingsIcons.INFO,
            action(HudSettingsModel::versionLabel,
                    "现在装的是什么版本。点一下打开官方下载页。",
                    HudSettingsModel::openDownloadPage),
            action(HudSettingsModel::updateStateLabel,
                    "有新版本时点一下去下载页，没有的话就现在重新检查一次。",
                    HudSettingsModel::onUpdateAction));
    }

    private static Group notices() {
        return new Group("公告", HudSettingsIcons.INFO,
            action(AnnouncementChecker::unreadLabel,
                    "有没读过的公告时，主菜单会弹出来。看过以后可以从这里再看。",
                    HudSettingsModel::openAnnouncements));
    }
}

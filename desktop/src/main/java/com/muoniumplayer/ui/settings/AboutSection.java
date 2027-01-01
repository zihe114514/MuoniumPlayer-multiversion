package com.muoniumplayer.ui.settings;

import com.muoniumplayer.app.DesktopVersion;
import com.muoniumplayer.render.SettingsIcons;
import static com.muoniumplayer.ui.settings.SettingsModel.*;

/** Product information comes from the same resource as the Windows installer. */
final class AboutSection {
    private AboutSection() {}

    static Category create() {
        return new Category("about", "关于", "MuoniumPlayer 桌面版", 0xFF9AA6B8, SettingsIcons.INFO,
                new Group("版本", SettingsIcons.INFO, info("MuoniumPlayer", "桌面版",
                        () -> "桌面版 " + DesktopVersion.VERSION)));
    }
}

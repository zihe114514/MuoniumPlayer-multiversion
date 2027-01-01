package com.muoniumplayer.compat.mc;

import com.muoniumplayer.desktop.DesktopApplication;
import com.muoniumplayer.core.screens.hud.GuiPresetSettings;
import com.muoniumplayer.core.screens.hud.PresetSettingsActions;

/** Keep navigation on the same SDL window, retaining the actual return screen. */
public final class SettingsHostAccess {
    private SettingsHostAccess() {}
    public static int windowPixelHeight() { return DesktopApplication.instance().playerWindow().pixelHeight(); }

    public static void openPresetSettings(PresetSettingsActions.Mode mode) {
        var app = DesktopApplication.instance();
        app.push(new GuiPresetSettings(app::pop, mode));
    }

    public static void openAnnouncements() { DesktopApplication.instance().announcements(); }
}

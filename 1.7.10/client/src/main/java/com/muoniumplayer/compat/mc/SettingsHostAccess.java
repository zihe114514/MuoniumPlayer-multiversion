package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.screens.hud.GuiPresetSettings;
import com.muoniumplayer.core.screens.hud.PresetSettingsActions;
import com.muoniumplayer.core.screens.hudstudio.HudStudioScreen;
import net.minecraft.client.Minecraft;

/**
 * 1.7.10 设置模型宿主触点。
 */
public final class SettingsHostAccess {

    private SettingsHostAccess() {
    }

    public static int windowPixelHeight() {
        try {
            return Display.getHeight();
        } catch (Throwable unavailable) {
            return 0;
        }
    }

    public static void openPresetSettings(PresetSettingsActions.Mode mode) {
        Minecraft client = Minecraft.getMinecraft();
        if (client == null) return;
        net.minecraft.client.gui.GuiScreen parent = client.currentScreen;
        client.displayGuiScreen(HostGuiScreen.wrap(
                new GuiPresetSettings(() -> client.displayGuiScreen(parent), mode)));
    }

    public static void openAnnouncements() {
        Minecraft client = Minecraft.getMinecraft();
        GuiAnnouncements.open(client == null ? null : client.currentScreen);
    }

    public static void openHudStudio() {
        Minecraft client = Minecraft.getMinecraft();
        if (client == null) return;
        net.minecraft.client.gui.GuiScreen parent = client.currentScreen;
        client.displayGuiScreen(HostGuiScreen.wrap(
                new HudStudioScreen(() -> client.displayGuiScreen(parent))));
    }
}

package com.muoniumplayer.core.rendering;

import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.compat.mc.HostGuiScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;

/**
 * 1.7.10 灵动岛可见性门禁。
 */
final class IslandVisibilityGate {

    static final class Scene {
        final boolean inWorld;
        final boolean playerListVisible;
        final boolean playerUiOpen;
        final boolean anyScreenOpen;
        final boolean hudHidden;

        Scene(boolean inWorld, boolean playerListVisible, boolean playerUiOpen) {
            this(inWorld, playerListVisible, playerUiOpen, playerUiOpen, false);
        }

        Scene(boolean inWorld, boolean playerListVisible, boolean playerUiOpen, boolean anyScreenOpen, boolean hudHidden) {
            this.anyScreenOpen = anyScreenOpen;
            this.hudHidden = hudHidden;
            this.inWorld = inWorld;
            this.playerListVisible = playerListVisible;
            this.playerUiOpen = playerUiOpen;
        }
    }

    static final Scene UNKNOWN = new Scene(true, false, false);

    private IslandVisibilityGate() {
    }

    static boolean allowSurface(Scene scene) {
        if (scene == null) return true;
        return scene.inWorld && !scene.playerListVisible;
    }

    static boolean allowAmbient(Scene scene) {
        return scene == null || !scene.playerUiOpen;
    }

    static boolean allowSpectrumHud(Scene scene) {
        return scene != null && scene != UNKNOWN && scene.inWorld
                && !scene.anyScreenOpen && !scene.hudHidden && !scene.playerListVisible;
    }

    static boolean allowTrackNotice(Scene scene) {
        return scene == null || scene.inWorld && !scene.playerListVisible && !scene.anyScreenOpen;
    }

    static boolean allowTrackNoticeOverlay(Scene scene, boolean chatOpen, boolean transitioning) {
        return allowTrackNotice(scene) || chatOpen && scene != null && scene.inWorld
                && !scene.playerListVisible && !transitioning;
    }

    static Object chatScreenIdentity() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null) return null;
        return mc.currentScreen instanceof GuiChat ? mc.currentScreen : null;
    }

    static boolean isChatOpen() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc != null && Display.isActive() && mc.currentScreen instanceof GuiChat;
    }

    static Scene capture() {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) return UNKNOWN;
            boolean inWorld = mc.theWorld != null && mc.thePlayer != null;
            boolean playerList = false;
            if (inWorld && mc.gameSettings != null && mc.gameSettings.keyBindPlayerList != null) {
                playerList = mc.gameSettings.keyBindPlayerList.getIsKeyPressed();
            }
            GuiScreen unwrapped = HostGuiScreen.unwrap(mc.currentScreen);
            boolean playerUi = unwrapped instanceof com.muoniumplayer.core.screens.ncm.NCMScreen;
            boolean hudHidden = mc.gameSettings != null && mc.gameSettings.hideGUI;
            return new Scene(inWorld, playerList, playerUi, mc.currentScreen != null, hudHidden);
        } catch (Throwable ignored) {
            return UNKNOWN;
        }
    }
}

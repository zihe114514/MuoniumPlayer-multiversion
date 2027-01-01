package com.muoniumplayer.core.rendering;

/** Read screen, chat and world visibility from the current game. */
final class IslandVisibilityGate extends IslandVisibility {
    private IslandVisibilityGate() {}

    static Object chatScreenIdentity() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null) return null;
        net.minecraft.client.gui.screens.Screen screen = mc.gui.screen();
        return screen instanceof net.minecraft.client.gui.screens.ChatScreen ? screen : null;
    }

    /** 聊天岛只在窗口有焦点且没有宿主 overlay 时开放。 */
    static boolean isChatOpen() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc != null && mc.isWindowActive()
                && mc.gui.overlay() == null
                && mc.gui.screen() instanceof net.minecraft.client.gui.screens.ChatScreen;
    }

    /** 读取真实场合。任何取值异常都退化成"允许显示"，绝不因为判定失败把灵动岛整个弄没。 */
    static Scene capture() {
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null) return UNKNOWN;
            boolean inWorld = mc.level != null && mc.player != null;
            boolean playerList = false;
            if (inWorld && mc.options != null && mc.options.keyPlayerList != null) {
                // 只看按键是否按住：原版就是按住 Tab 才渲染玩家列表。
                // 26.2 官方名：Options#keyPlayerList、KeyMapping#isDown（Yarn: playerListKey / isPressed）。
                playerList = mc.options.keyPlayerList.isDown();
            }
            boolean playerUi = mc.gui.screen() instanceof com.muoniumplayer.core.screens.ncm.NCMScreen;
            return new Scene(inWorld, playerList, playerUi, mc.gui.screen() != null, mc.gui.hud.isHidden());
        } catch (Throwable ignored) {
            return UNKNOWN;
        }
    }
}

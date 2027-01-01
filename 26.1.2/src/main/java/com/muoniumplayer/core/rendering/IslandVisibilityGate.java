package com.muoniumplayer.core.rendering;

/** Read screen, chat and world visibility from the current game. */
final class IslandVisibilityGate extends IslandVisibility {
    private IslandVisibilityGate() {}

    static Object chatScreenIdentity() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc != null && mc.screen instanceof net.minecraft.client.gui.screens.ChatScreen ? mc.screen : null;
    }

    /** 聊天岛只在窗口有焦点且没有宿主 overlay 时开放。 */
    static boolean isChatOpen() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc != null && mc.isWindowActive()
                && mc.getOverlay() == null
                && mc.screen instanceof net.minecraft.client.gui.screens.ChatScreen;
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
            boolean playerUi = mc.screen instanceof com.muoniumplayer.core.screens.ncm.NCMScreen;
            // 26.2 把 HUD 的隐藏状态挂在了 mc.gui.hud.isHidden()；26.1.2 还没有那个 Hud 对象，
            // F1 的同一状态住在帧渲染状态的 optionsRenderState.hideGui（javap 核对）。
            // gameRenderState 在渲染器起来之前可能为 null，按「没隐藏」兜底。
            boolean hudHidden = false;
            try {
                hudHidden = mc.gameRenderer.getGameRenderState().optionsRenderState.hideGui;
            } catch (Throwable ignored2) {
            }
            return new Scene(inWorld, playerList, playerUi, mc.screen != null, hudHidden);
        } catch (Throwable ignored) {
            return UNKNOWN;
        }
    }
}

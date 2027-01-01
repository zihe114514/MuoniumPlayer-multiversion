package com.muoniumplayer.core.screens;

import com.muoniumplayer.core.update.GameRestart;
import com.muoniumplayer.render.skija.StartupRecovery;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

public final class StartupScreen extends GuiScreen {
    private final GuiScreen menu;
    private StartupRecovery.Action action;
    private static StartupScreen active;

    public StartupScreen(GuiScreen menu) {
        this.menu = menu;
        active = this;
    }

    public static boolean hold(Minecraft client) {
        if (client.theWorld != null) return false;
        if (active == null && client.currentScreen instanceof net.minecraft.client.gui.GuiMainMenu
                && StartupRecovery.required()) {
            client.displayGuiScreen(new StartupScreen(client.currentScreen));
        } else if (active != null && client.currentScreen != active) {
            client.displayGuiScreen(active);
        }
        if (active == null) return false;
        StartupRecovery.tick();
        return true;
    }

    @Override public void initGui() {
        buttonList.clear();
        action = StartupRecovery.action();
        int y = StartupRecovery.buttonsY(height);
        if (action != StartupRecovery.Action.WAIT) {
            buttonList.add(new GuiButton(1, width / 2 - (action == StartupRecovery.Action.RETRY ? 115 : 77), y, 74, 20, action.label));
        }
        if (action != StartupRecovery.Action.CONTINUE) {
            int copyX = width / 2 - (action == StartupRecovery.Action.RETRY ? 37 : 77);
            buttonList.add(new GuiButton(3, copyX, y, 74, 20, "复制安装信息"));
        }
        int x = width / 2 + (action == StartupRecovery.Action.RETRY ? 41 : 3);
        buttonList.add(new GuiButton(2, x, y, 74, 20, "退出游戏"));
    }

    @Override protected void actionPerformed(GuiButton button) {
        if (button.id == 3) {
            GuiScreen.setClipboardString(StartupRecovery.repairInfo());
        } else if (button.id == 2) {
            GameRestart.cancel();
            Minecraft.getMinecraft().shutdown();
        } else if (action == StartupRecovery.Action.RETRY) {
            StartupRecovery.retry();
        } else if (StartupRecovery.proceed()) {
            active = null;
            Minecraft.getMinecraft().displayGuiScreen(menu);
        }
    }

    @Override protected void keyTyped(char character, int key) {
        // Escape cancels automatic restart in GameRestart, without closing this screen.
    }

    @Override public void updateScreen() {
        if (action != StartupRecovery.action()) initGui();
    }

    @Override public void drawScreen(int mouseX, int mouseY, float delta) {
        drawDefaultBackground();
        StartupRecovery.draw(width, height, fontRendererObj::getStringWidth, Gui::drawRect,
                (line, x, y, color) -> fontRendererObj.drawString(line, x, y, color));
        super.drawScreen(mouseX, mouseY, delta);
    }
}

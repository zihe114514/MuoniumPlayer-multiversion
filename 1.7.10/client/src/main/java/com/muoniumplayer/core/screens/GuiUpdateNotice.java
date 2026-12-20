package com.muoniumplayer.core.screens;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.compat.mc.HostGuiScreen;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.ncm.UpdateNoticeOverlay;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.update.UpdateChecker;
import com.muoniumplayer.render.skija.SkijaGfx;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;

import java.io.IOException;

/**
 * 1.7.10 「有新版本」提示宿主界面。
 */
public class GuiUpdateNotice extends GuiScreen {

    private final net.minecraft.client.gui.GuiScreen parent;
    private final UpdateNoticeOverlay overlay = new UpdateNoticeOverlay();
    private boolean overlayBuilt;

    public GuiUpdateNotice(net.minecraft.client.gui.GuiScreen parent) {
        this.parent = parent;
    }

    public static void tickAutoShow(Minecraft mc) {
        if (mc == null || !UpdateChecker.shouldShow()) {
            return;
        }
        net.minecraft.client.gui.GuiScreen current = mc.currentScreen;
        boolean atMainMenu = current instanceof GuiMainMenu;
        boolean inGameIdle = current == null && mc.theWorld != null && mc.thePlayer != null;
        if (!atMainMenu && !inGameIdle) {
            return;
        }
        UpdateChecker.markShownThisSession();
        mc.displayGuiScreen(HostGuiScreen.wrap(new GuiUpdateNotice(atMainMenu ? current : null)));
    }

    @Override
    public void initGui() {
        if (overlayBuilt) {
            return;
        }
        overlayBuilt = true;
        overlay.onInit();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        if (!SkijaGfx.active()) {
            return;
        }
        RenderSystem.refreshResolution();
        WindowAdaptiveScale.beginForced();
        try {
            double sx = RenderSystem.getWidthNotScaled() / RenderSystem.getWidth();
            double sy = RenderSystem.getHeightNotScaled() / RenderSystem.getHeight();
            SkijaGfx.pushMatrix();
            SkijaGfx.scale(sx, sy);
            try {
                overlay.setBounds(0, 0, RenderSystem.getWidth(), RenderSystem.getHeight());
                overlay.renderWidget((int) Math.round(mouseX / sx), (int) Math.round(mouseY / sy), 0);
                if (overlay.shouldClose()) {
                    dismiss();
                }
            } finally {
                SkijaGfx.popMatrix();
            }
        } finally {
            WindowAdaptiveScale.end();
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        WindowAdaptiveScale.beginForced();
        try {
            RenderSystem.refreshResolution();
            double sx = RenderSystem.getWidthNotScaled() / RenderSystem.getWidth();
            double sy = RenderSystem.getHeightNotScaled() / RenderSystem.getHeight();
            overlay.onMouseClickReceived((int) Math.round(mouseX / sx), (int) Math.round(mouseY / sy), mouseButton);
        } finally {
            WindowAdaptiveScale.end();
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            overlay.handleEscape();
        }
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    private void dismiss() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null) {
            mc.displayGuiScreen(this.parent);
        }
    }
}

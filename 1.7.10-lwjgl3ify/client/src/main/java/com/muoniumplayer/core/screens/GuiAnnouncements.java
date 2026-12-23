package com.muoniumplayer.core.screens;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.compat.mc.HostGuiScreen;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.ncm.AnnouncementOverlay;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.settings.TouchSettings;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.render.skija.SkijaGfx;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;

import java.io.IOException;

/**
 * 1.7.10 公告中心宿主界面。
 */
public class GuiAnnouncements extends GuiScreen {

    private final net.minecraft.client.gui.GuiScreen parent;
    private final AnnouncementOverlay overlay = new AnnouncementOverlay();
    private boolean overlayBuilt;
    private boolean pendingClickActive;
    private double pendingClickX;
    private double pendingClickY;

    public GuiAnnouncements(net.minecraft.client.gui.GuiScreen parent) {
        this.parent = parent;
    }

    public static void open(Object parent) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null) return;
        net.minecraft.client.gui.GuiScreen resolvedParent = null;
        if (parent instanceof net.minecraft.client.gui.GuiScreen) {
            resolvedParent = (net.minecraft.client.gui.GuiScreen) parent;
        } else if (parent instanceof GuiScreen) {
            resolvedParent = HostGuiScreen.wrap((GuiScreen) parent);
        }
        mc.displayGuiScreen(HostGuiScreen.wrap(new GuiAnnouncements(resolvedParent)));
    }

    public static void tickAutoShow(Minecraft mc) {
        if (mc == null || !AnnouncementChecker.shouldShow()) {
            return;
        }
        net.minecraft.client.gui.GuiScreen current = mc.currentScreen;
        boolean atMainMenu = current instanceof GuiMainMenu;
        boolean inGameIdle = current == null && mc.theWorld != null && mc.thePlayer != null;
        if (!atMainMenu && !inGameIdle) {
            return;
        }
        AnnouncementChecker.markShownThisSession();
        mc.displayGuiScreen(HostGuiScreen.wrap(new GuiAnnouncements(atMainMenu ? current : null)));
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
            TouchGestures.get().advance(System.nanoTime(), mouseX / sx, mouseY / sy, Mouse.isButtonDown(0));
            SkijaGfx.pushMatrix();
            SkijaGfx.scale(sx, sy);
            try {
                overlay.setBounds(0, 0, RenderSystem.getWidth(), RenderSystem.getHeight());
                overlay.renderWidget((int) Math.round(mouseX / sx), (int) Math.round(mouseY / sy),
                        Mouse.getDWheel());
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
            double x = Math.round(mouseX / sx);
            double y = Math.round(mouseY / sy);
            if (TouchSettings.ENABLED && mouseButton == 0) {
                TouchGestures.get().advance(System.nanoTime(), mouseX / sx, mouseY / sy, true);
                pendingClickActive = true;
                pendingClickX = x;
                pendingClickY = y;
                return;
            }
            overlay.onMouseClickReceived(x, y, mouseButton);
        } finally {
            WindowAdaptiveScale.end();
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (state != 0 || !pendingClickActive) return;
        pendingClickActive = false;
        if (!TouchSettings.ENABLED) return;
        WindowAdaptiveScale.beginForced();
        try {
            RenderSystem.refreshResolution();
            double sx = RenderSystem.getWidthNotScaled() / RenderSystem.getWidth();
            double sy = RenderSystem.getHeightNotScaled() / RenderSystem.getHeight();
            TouchGestures.get().advance(System.nanoTime(), mouseX / sx, mouseY / sy, false);
            if (!TouchGestures.get().consumeTap()) return;
            overlay.onMouseClickReceived(pendingClickX, pendingClickY, state);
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
    public void onGuiClosed() {
        pendingClickActive = false;
        try {
            overlay.dispose();
        } finally {
            overlay.releaseResources();
        }
    }

    private void dismiss() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null) {
            mc.displayGuiScreen(parent);
        }
        overlay.releaseResources();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}

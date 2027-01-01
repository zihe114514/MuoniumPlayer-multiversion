package com.muoniumplayer.desktop;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.ncm.AnnouncementOverlay;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.render.skija.SkijaGfx;

/** Adapts the shared announcement sheet to SDL window coordinates. */
final class DesktopNotices extends GuiScreen {
    private final AnnouncementOverlay content = new AnnouncementOverlay();
    private boolean built;

    @Override public void initGui() {
        if (!built) content.onInit();
        built = true;
    }

    @Override public void drawScreen(int x, int y, float fraction) {
        WindowAdaptiveScale.beginForced();
        try {
            double sx = RenderSystem.getWidthNotScaled() / RenderSystem.getWidth();
            double sy = RenderSystem.getHeightNotScaled() / RenderSystem.getHeight();
            TouchGestures.get().advance(System.nanoTime(), x / sx, y / sy, Mouse.isButtonDown(0));
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.scale(sx, sy);
                content.setBounds(0, 0, RenderSystem.getWidth(), RenderSystem.getHeight());
                content.renderWidget((int) Math.round(x / sx), (int) Math.round(y / sy), Mouse.getDWheel());
            } finally {
                SkijaGfx.popMatrix();
            }
        } finally {
            WindowAdaptiveScale.end();
        }
        if (content.shouldClose()) closeScreen();
    }

    @Override protected void mouseClicked(int x, int y, int button) {
        WindowAdaptiveScale.beginForced();
        try {
            content.onMouseClickReceived(Math.round(x * RenderSystem.getWidth() / RenderSystem.getWidthNotScaled()),
                    Math.round(y * RenderSystem.getHeight() / RenderSystem.getHeightNotScaled()), button);
        } finally {
            WindowAdaptiveScale.end();
        }
    }

    @Override protected void keyTyped(char text, int key) {
        if (key == Keyboard.KEY_ESCAPE) content.handleEscape();
    }
    @Override public void onGuiClosed() {
        try { content.dispose(); } finally { content.releaseResources(); }
    }
}

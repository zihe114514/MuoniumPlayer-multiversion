package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.render.skija.SkijaHost;

/**
 * 1.7.10 原版 {@code net.minecraft.client.gui.GuiScreen} 宿主外壳，
 * 将原版界面生命周期与输入转发给 {@link com.muoniumplayer.compat.mc.GuiScreen}，
 * 并在绘制时包裹 {@link SkijaHost#beginFrame()} / {@link SkijaHost#endFrame()}。
 */
public final class HostGuiScreen extends net.minecraft.client.gui.GuiScreen {

    private final GuiScreen delegate;

    public HostGuiScreen(GuiScreen delegate) {
        this.delegate = delegate;
    }

    public static net.minecraft.client.gui.GuiScreen wrap(GuiScreen screen) {
        return screen == null ? null : new HostGuiScreen(screen);
    }

    public static GuiScreen unwrap(net.minecraft.client.gui.GuiScreen raw) {
        return raw instanceof HostGuiScreen ? ((HostGuiScreen) raw).delegate : null;
    }

    public GuiScreen getDelegate() {
        return delegate;
    }

    @Override
    public void initGui() {
        delegate.width = this.width;
        delegate.height = this.height;
        delegate.buttonList.clear();
        delegate.initGui();
    }

    @Override
    public void onGuiClosed() {
        delegate.onGuiClosed();
    }

    @Override
    public void updateScreen() {
        delegate.updateScreen();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        delegate.width = this.width;
        delegate.height = this.height;
        boolean skijaFrame = SkijaHost.beginFrame() != null;
        try {
            if (skijaFrame) {
                delegate.drawScreen(mouseX, mouseY, partialTicks);
            }
        } finally {
            if (skijaFrame) {
                SkijaHost.endFrame();
            }
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        delegate.dispatchKeyTyped(typedChar, keyCode);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        delegate.dispatchMouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    protected void mouseMovedOrUp(int mouseX, int mouseY, int state) {
        if (state >= 0) {
            delegate.dispatchMouseReleased(mouseX, mouseY, state);
        }
    }

    @Override
    public void handleMouseInput() {
        try {
            int dw = org.lwjglx.input.Mouse.getEventDWheel();
            if (dw != 0) {
                Mouse.pushRawDWheel(dw);
            }
        } catch (Throwable ignored) {
        }
        super.handleMouseInput();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return delegate.doesGuiPauseGame();
    }
}

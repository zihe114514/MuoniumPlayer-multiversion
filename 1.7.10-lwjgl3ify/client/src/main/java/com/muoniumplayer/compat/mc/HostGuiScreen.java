package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TextInputFocus;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.render.skija.SkijaHost;

/**
 * 1.7.10 原版 {@code net.minecraft.client.gui.GuiScreen} 宿主外壳，
 * 将原版界面生命周期与输入转发给 {@link com.muoniumplayer.compat.mc.GuiScreen}，
 * 并在绘制时包裹 {@link SkijaHost#beginFrame()} / {@link SkijaHost#endFrame()}。
 */
public final class HostGuiScreen extends net.minecraft.client.gui.GuiScreen {

    private static long lastScreenDrawNanos;
    private final GuiScreen delegate;

    public HostGuiScreen(GuiScreen delegate) {
        this.delegate = delegate;
    }

    /**
     * 刷新 GuiScreen 帧间隔（单位 10ms，与 {@code Interpolations#calcFrameDelta()} 同口径）。
     *
     * <p>{@code SkijaHost#renderCachedHud} 在 {@code finally} 里会把 {@code RenderSystem.frameDeltaTime}
     * 恢复为进入 HUD 缓存前的旧值；而 {@code NCMScreen} 打开期间 {@code deferIsland} 与
     * {@code needsScreenOverlay()} 均为 false，导致 {@code frameDeltaTime} 停在 0 或极小值，
     * 进而让依赖 {@code Interpolations.interpolate} 的输入框光标（{@code TextField.animatedCursorX}）
     * 一直停在最左侧闪烁。此处按两次 Screen 绘制的真实墙钟间隔更新，不受 HUD 缓存还原影响。</p>
     */
    private static void updateScreenFrameDelta() {
        long now = System.nanoTime();
        long prev = lastScreenDrawNanos;
        lastScreenDrawNanos = now;
        if (prev != 0L) {
            double delta = (double) (now - prev) / 10_000_000.0;
            if (delta > 0.0 && delta <= 20.0) {
                RenderSystem.setFrameDeltaTime(delta);
                return;
            }
        }
        RenderSystem.setFrameDeltaTime(1.0);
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
        Lwjgl3ifyTextInput.ensureActive(this);
        delegate.width = this.width;
        delegate.height = this.height;
        delegate.buttonList.clear();
        delegate.initGui();
    }

    @Override
    public void onGuiClosed() {
        try {
            delegate.onGuiClosed();
        } finally {
            Lwjgl3ifyTextInput.release(this);
        }
    }

    @Override
    public void updateScreen() {
        delegate.updateScreen();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        Lwjgl3ifyTextInput.ensureActive(this);
        updateScreenFrameDelta();
        delegate.width = this.width;
        delegate.height = this.height;
        boolean skijaFrame = SkijaHost.beginFrame() != null;
        try {
            if (skijaFrame) {
                TextInputFocus.beginFrame();
                TextInputFocus.Caret caret;
                try {
                    delegate.drawScreen(mouseX, mouseY, partialTicks);
                } finally {
                    caret = TextInputFocus.endFrame();
                }
                if (caret != null) {
                    Lwjgl3ifyTextInput.updateCaretArea(caret);
                }
            }
        } finally {
            if (skijaFrame) {
                SkijaHost.endFrame();
            }
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        // SDL3 文本输入开启时，可打印字符（含中英文/标点）由 keyCode==0 的 TextInputEvent 注入；
        // 物理按键事件（keyCode!=0）只保留键码用于快捷键与控制键，避免英文双打与拼音原文漏入。
        char effectiveChar = (keyCode != 0 && Lwjgl3ifyTextInput.isActive()) ? '\0' : typedChar;
        delegate.dispatchKeyTyped(effectiveChar, keyCode);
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

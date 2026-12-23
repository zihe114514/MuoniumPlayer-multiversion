package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.utils.KeyboardUtils;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 1.8.9 风格 {@code GuiScreen} 抽象基类（不直接继承 1.7.10 原版 GuiScreen，
 * 避免 1.7.10 原版 {@code keyTyped}/{@code mouseClicked} 无 {@code throws IOException}
 * 导致的子类编译冲突；由 {@link HostGuiScreen} 负责承接原版 Minecraft 屏幕生命周期）。
 */
public abstract class GuiScreen {

    protected final Minecraft mc = Minecraft.getMinecraft();
    protected final FontRenderer fontRendererObj = FontRenderer.vanilla();
    protected final List<GuiButton> buttonList = new ArrayList<>();

    public int width;
    public int height;

    protected GuiScreen() {
    }

    public void initGui() {
    }

    public void onGuiClosed() {
    }

    public void updateScreen() {
    }

    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
    }

    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            closeScreen();
        }
    }

    public void closeScreen() {
        Minecraft client = Minecraft.getMinecraft();
        if (client != null) {
            client.displayGuiScreen(null);
        }
    }

    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (mouseButton != 0) {
            return;
        }
        for (GuiButton button : new ArrayList<>(buttonList)) {
            if (button.mousePressed(mouseX, mouseY)) {
                if (mc != null) {
                    button.playDownSound(mc.getSoundHandler());
                }
                dispatchActionPerformed(button);
                return;
            }
        }
    }

    protected void mouseReleased(int mouseX, int mouseY, int state) {
    }

    protected void actionPerformed(GuiButton button) throws IOException {
    }

    public boolean doesGuiPauseGame() {
        return true;
    }

    public void drawDefaultBackground() {
        // Skija 界面自绘背景，这里保留方法签名以兼容共享层调用。
    }

    public void drawCenteredString(FontRenderer fontRenderer, String text, int x, int y, int color) {
        if (fontRenderer == null || text == null) {
            return;
        }
        fontRenderer.drawStringWithShadow(text, x - fontRenderer.getStringWidth(text) / 2.0F, y, color);
    }

    public static void drawRect(int left, int top, int right, int bottom, int color) {
        Gui.drawRect(left, top, right, bottom, color);
    }

    public static void setClipboardString(String text) {
        KeyboardUtils.setClipboardString(text);
    }

    public static String getClipboardString() {
        return KeyboardUtils.getClipboardString();
    }

    void dispatchActionPerformed(GuiButton button) {
        try {
            actionPerformed(button);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    void dispatchKeyTyped(char typedChar, int keyCode) {
        try {
            keyTyped(typedChar, keyCode);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    void dispatchMouseClicked(int mouseX, int mouseY, int mouseButton) {
        try {
            mouseClicked(mouseX, mouseY, mouseButton);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    void dispatchMouseReleased(int mouseX, int mouseY, int state) {
        mouseReleased(mouseX, mouseY, state);
    }
}

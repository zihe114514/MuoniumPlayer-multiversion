package com.muoniumplayer.platform.window;

import com.muoniumplayer.platform.input.Keyboard;
import com.muoniumplayer.platform.input.TextInputFocus;
import com.muoniumplayer.util.KeyboardUtils;
import com.muoniumplayer.desktop.DesktopApplication;
import java.io.IOException;

/** SDL screen lifecycle used by the shared ExtensionScreen, presets and HUD studio. */
public abstract class GuiScreen {
    private boolean open;
    private int pressed = -1;

    public final void enter() {
        open = true;
        initGui();
    }
    public final void leave() {
        if (!open) return;
        open = false;
        pressed = -1;
        try {
            onGuiClosed();
        } finally {
            TextInputFocus.noteReleased();
        }
    }

    public final void key(char text, int keyCode) throws IOException {
        if (open) keyTyped(text, keyCode);
    }

    public final void button(int x, int y, int button, boolean down) throws IOException {
        if (!open) return;
        if (down) {
            pressed = button;
            mouseClicked(x, y, button);
        } else {
            mouseReleased(x, y, button);
            if (pressed == button) pressed = -1;
        }
    }

    public void closeScreen() { DesktopApplication.instance().back(this); }
    public void initGui() { pressed = -1; }
    public void onGuiClosed() { pressed = -1; }
    public void updateScreen() { if (pressed >= 0 && !com.muoniumplayer.platform.input.Mouse.isButtonDown(pressed)) pressed = -1; }
    public abstract void drawScreen(int x, int y, float fraction);
    protected void keyTyped(char text, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE) closeScreen();
    }
    protected void mouseClicked(int x, int y, int button) throws IOException { pressed = button; }
    protected void mouseReleased(int x, int y, int button) { if (button == pressed) pressed = -1; }
    public boolean doesGuiPauseGame() { return false; }
    public static String getClipboardString() { return KeyboardUtils.getClipboardString(); }
    public static void setClipboardString(String text) { KeyboardUtils.setClipboardString(text); }
}

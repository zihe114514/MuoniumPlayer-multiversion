package com.muoniumplayer.core.utils;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import org.lwjgl.sdl.SDLClipboard;
import org.lwjgl.sdl.SDLError;

import static com.muoniumplayer.compat.lwjgl2.Keyboard.*;

/** All SDL clipboard access is serialized with window events. */
public final class KeyboardUtils {
    private KeyboardUtils() {}
    public static String getClipboardString() {
        return MultiThreadingUtil.runOnMainThreadBlocking(() -> {
            String text = SDLClipboard.SDL_GetClipboardText();
            return text == null ? "" : text;
        });
    }
    public static void setClipboardString(String text) {
        if (text == null || text.isEmpty()) return;
        MultiThreadingUtil.runOnMainThread(() -> {
            if (!SDLClipboard.SDL_SetClipboardText(text)) {
                System.err.println("Clipboard write failed: " + SDLError.SDL_GetError());
            }
        });
    }
    public static boolean isCtrlKeyDown() { return isKeyDown(KEY_LCONTROL) || isKeyDown(KEY_RCONTROL); }
    public static boolean isShiftKeyDown() { return isKeyDown(KEY_LSHIFT) || isKeyDown(KEY_RSHIFT); }
    public static boolean isAltKeyDown() { return isKeyDown(KEY_LMENU) || isKeyDown(KEY_RMENU); }
    public static boolean isKeyComboCtrl(int key, int expected) {
        return key == expected && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }
    public static boolean isKeyComboCtrlX(int key) { return isKeyComboCtrl(key, Keyboard.KEY_X); }
    public static boolean isKeyComboCtrlV(int key) { return isKeyComboCtrl(key, Keyboard.KEY_V); }
    public static boolean isKeyComboCtrlC(int key) { return isKeyComboCtrl(key, Keyboard.KEY_C); }
    public static boolean isKeyComboCtrlA(int key) { return isKeyComboCtrl(key, Keyboard.KEY_A); }
}

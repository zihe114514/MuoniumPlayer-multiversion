package com.muoniumplayer.core.utils;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import org.apache.commons.lang3.StringUtils;

/**
 * 1.7.10 GTNH 下的键盘组合键判定 + 系统剪贴板读写。
 * 优先走 SDL3 {@code SDLClipboard}（无 AWT headless 限制），失败时回退到 1.7.10 原版 {@code GuiScreen} 剪贴板。
 */
public class KeyboardUtils {

    private static final String TAG = "[MuoniumPlayer/Clipboard] ";
    private static boolean failureLogged;

    public static String getClipboardString() {
        try {
            Class<?> sdlClip = Class.forName("org.lwjgl.sdl.SDLClipboard");
            Object text = sdlClip.getMethod("SDL_GetClipboardText").invoke(null);
            if (text instanceof String) {
                return (String) text;
            }
        } catch (Throwable ignored) {
        }
        try {
            String text = net.minecraft.client.gui.GuiScreen.getClipboardString();
            return text == null ? "" : text;
        } catch (Throwable t) {
            logFailureOnce("读剪贴板失败: " + t);
            return "";
        }
    }

    public static void setClipboardString(String copyText) {
        if (StringUtils.isEmpty(copyText)) {
            return;
        }
        try {
            Class<?> sdlClip = Class.forName("org.lwjgl.sdl.SDLClipboard");
            Boolean ok = (Boolean) sdlClip.getMethod("SDL_SetClipboardText", CharSequence.class)
                    .invoke(null, copyText);
            if (Boolean.TRUE.equals(ok)) {
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            net.minecraft.client.gui.GuiScreen.setClipboardString(copyText);
        } catch (Throwable t) {
            logFailureOnce("写剪贴板失败: " + t);
        }
    }

    private static void logFailureOnce(String message) {
        if (failureLogged) {
            return;
        }
        failureLogged = true;
        System.out.println(TAG + message);
    }

    public static boolean isCtrlKeyDown() {
        return Keyboard.isKeyDown(29) || Keyboard.isKeyDown(157);
    }

    public static boolean isShiftKeyDown() {
        return Keyboard.isKeyDown(42) || Keyboard.isKeyDown(54);
    }

    public static boolean isAltKeyDown() {
        return Keyboard.isKeyDown(56) || Keyboard.isKeyDown(184);
    }

    public static boolean isKeyComboCtrlX(int keyID) {
        return keyID == 45 && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrlV(int keyID) {
        return keyID == 47 && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrlC(int keyID) {
        return keyID == 46 && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrlA(int keyID) {
        return keyID == 30 && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrl(int pressedKey, int comboKey) {
        return pressedKey == comboKey && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }
}

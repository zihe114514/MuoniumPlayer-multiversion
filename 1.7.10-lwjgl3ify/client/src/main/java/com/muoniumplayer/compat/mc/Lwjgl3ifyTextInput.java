package com.muoniumplayer.compat.mc;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 1.7.10 lwjgl3ify 3.x (SDL3) 文本输入 / 系统输入法（IME）桥接。
 *
 * <p>lwjgl3ify 3.x 在非原版 {@code GuiTextField} 界面默认关闭 SDL3 文本输入（{@code SDL_StopTextInput}），
 * 导致本模组自绘 Skija 界面内无法按 Shift 切换中英文、也无法接收中文 IME 提交的字符。
 * 本桥通过反射调用 {@code me.eigenraven.lwjgl3ify.client.TextFieldHandler#beginTextInput()} /
 * {@code endTextInput(null)}，仅在 {@link HostGuiScreen} 打开期间开启 SDL3 文本输入并在关闭时释放；
 * 在不含 {@code TextFieldHandler} 的旧版 lwjgl3ify 上自动退化为无操作。</p>
 *
 * <p>当 SDL3 文本输入处于开启状态时，lwjgl3ify 会同时派发物理按键事件（{@code keyCode != 0}）
 * 与文本字符事件（{@code keyCode == 0}，由 {@code SDL_TextInputEvent} 经 {@code Keyboard.addCharEvent} 注入）；
 * 调用方应据此在 {@link #isActive()} 为真且 {@code keyCode != 0} 时忽略物理事件携带的字符，避免英文双打
 * 与拼音未上屏字符漏入输入框。</p>
 */
public final class Lwjgl3ifyTextInput {

    private static boolean probed;
    private static boolean available;
    private static Method beginTextInputMethod;
    private static Method endTextInputMethod;
    private static Field textInputDepthField;
    private static boolean held;

    private Lwjgl3ifyTextInput() {
    }

    private static void probe() {
        if (probed) {
            return;
        }
        probed = true;
        try {
            Class<?> handler = Class.forName("me.eigenraven.lwjgl3ify.client.TextFieldHandler");
            beginTextInputMethod = handler.getMethod("beginTextInput");
            endTextInputMethod = handler.getMethod("endTextInput", net.minecraft.client.gui.GuiTextField.class);
            try {
                Field depth = handler.getDeclaredField("textInputDepth");
                depth.setAccessible(true);
                textInputDepthField = depth;
            } catch (Throwable ignored) {
                textInputDepthField = null;
            }
            available = true;
        } catch (Throwable ignored) {
            available = false;
        }
    }

    /** 确保当前 SDL3 文本输入已开启（幂等，不重复累加 textInputDepth）。 */
    public static synchronized void ensureActive() {
        probe();
        if (!available) {
            return;
        }
        boolean needsBegin = !held;
        if (!needsBegin && textInputDepthField != null) {
            try {
                // lwjgl3ify 的 ClientProxy 在 GuiOpenEvent 切屏时会调用 resetTextInput() 将深度清零；
                // 若被外部复位，则重新开启一次以保持 IME 可用。
                if (textInputDepthField.getInt(null) <= 0) {
                    needsBegin = true;
                }
            } catch (Throwable ignored) {
            }
        }
        if (needsBegin) {
            try {
                beginTextInputMethod.invoke(null);
                held = true;
            } catch (Throwable ignored) {
            }
        }
    }

    /** 释放由本桥持有的 SDL3 文本输入（幂等）。 */
    public static synchronized void release() {
        if (!held) {
            return;
        }
        held = false;
        if (!available) {
            return;
        }
        try {
            endTextInputMethod.invoke(null, new Object[]{null});
        } catch (Throwable ignored) {
        }
    }

    /** 当前是否已通过 lwjgl3ify SDL3 开启了文本输入通道。 */
    public static synchronized boolean isActive() {
        return available && held;
    }
}

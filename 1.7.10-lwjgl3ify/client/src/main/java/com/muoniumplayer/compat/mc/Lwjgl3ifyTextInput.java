package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.input.TextInputFocus;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 1.7.10 lwjgl3ify 3.x (SDL3) 文本输入 / 系统输入法（IME）桥接。
 *
 * <p>lwjgl3ify 3.x 在非原版 {@code GuiTextField} 界面默认关闭 SDL3 文本输入（{@code SDL_StopTextInput}），
 * 导致本模组自绘 Skija 界面内无法按 Shift 切换中英文、也无法接收中文 IME 提交的字符。
 * 本桥通过反射调用 {@code me.eigenraven.lwjgl3ify.client.TextFieldHandler#beginTextInput()} /
 * {@code endTextInput(null)}，仅在持有者（{@link HostGuiScreen}）打开期间开启 SDL3 文本输入并在关闭时释放；
 * 同时通过反射调用 SDL3 {@code SDL_SetTextInputArea} 将系统输入法候选框定位到聚焦输入框光标处。
 * 在不含 {@code TextFieldHandler} / SDL3 的旧版 lwjgl3ify 上自动退化为无操作。</p>
 *
 * <p>当 SDL3 文本输入处于开启状态时，lwjgl3ify 会同时派发物理按键事件（{@code keyCode != 0}）
 * 与文本字符事件（{@code keyCode == 0}，由 {@code SDL_TextInputEvent} 经 {@code Keyboard.addCharEvent} 注入）；
 * 调用方应据此在 {@link #isActive()} 为真且 {@code keyCode != 0} 时忽略物理事件携带的字符，避免英文双打
 * 与拼音未上屏字符漏入输入框。</p>
 */
public final class Lwjgl3ifyTextInput {

    interface Backend {
        boolean isAvailable();

        /** 返回 {@code TextFieldHandler.textInputDepth}，无法读取时返回 {@code -1}。 */
        int textInputDepth();

        void beginTextInput();

        void endTextInput();

        void setTextInputArea(int pixelX, int pixelY, int pixelHeight);
    }

    private static final Object DEFAULT_OWNER = new Object();

    private static Backend backend = new ReflectiveBackend();
    private static Object activeOwner;
    private static boolean hasLastCaret;
    private static int lastCaretPx;
    private static int lastCaretPy;
    private static int lastCaretPh;

    private Lwjgl3ifyTextInput() {
    }

    static synchronized void installBackendForTest(Backend testBackend) {
        backend = testBackend == null ? new ReflectiveBackend() : testBackend;
        activeOwner = null;
        clearCaretCache();
    }

    private static void clearCaretCache() {
        hasLastCaret = false;
        lastCaretPx = 0;
        lastCaretPy = 0;
        lastCaretPh = 0;
    }

    /** 确保当前 SDL3 文本输入已开启（幂等，不重复累加 textInputDepth）。 */
    public static void ensureActive() {
        ensureActive(DEFAULT_OWNER);
    }

    /** 以指定界面为持有者开启或续持 SDL3 文本输入（幂等，不重复累加 textInputDepth）。 */
    public static synchronized void ensureActive(Object owner) {
        if (!backend.isAvailable()) {
            return;
        }
        Object effectiveOwner = owner == null ? DEFAULT_OWNER : owner;
        boolean needsBegin = activeOwner == null;
        if (!needsBegin) {
            // lwjgl3ify 的 ClientProxy 在 GuiOpenEvent 切屏时会调用 resetTextInput() 将深度清零；
            // 若被外部复位，则重新开启一次以保持 IME 可用。
            if (backend.textInputDepth() == 0) {
                needsBegin = true;
            }
        }
        if (needsBegin) {
            backend.beginTextInput();
            activeOwner = effectiveOwner;
            clearCaretCache();
        } else {
            activeOwner = effectiveOwner;
        }
    }

    /** 无条件释放由本桥持有的 SDL3 文本输入（用于离屏兜底，幂等）。 */
    public static void release() {
        release(null);
    }

    /**
     * 释放指定持有者的 SDL3 文本输入（幂等）。
     *
     * <p>传入非空 {@code owner} 时仅当其仍为当前持有者才释放，避免界面切换顺序交错时
     * 旧界面的 {@code onGuiClosed()} 误关新界面的输入法；若 {@code textInputDepth} 已被
     * {@code GuiOpenEvent -> resetTextInput()} 清零，则不再多余递减。</p>
     */
    public static synchronized void release(Object owner) {
        if (activeOwner == null) {
            return;
        }
        if (owner != null && activeOwner != owner) {
            return;
        }
        int depth = backend.textInputDepth();
        activeOwner = null;
        clearCaretCache();
        if (!backend.isAvailable() || depth == 0) {
            return;
        }
        backend.endTextInput();
    }

    /** 当前是否已通过 lwjgl3ify SDL3 开启了文本输入通道（同步校验外部复位状态，防止吞字）。 */
    public static synchronized boolean isActive() {
        if (!backend.isAvailable() || activeOwner == null) {
            return false;
        }
        return backend.textInputDepth() != 0;
    }

    /**
     * 将聚焦输入框的设备像素光标位置同步给 SDL3 {@code SDL_SetTextInputArea}，
     * 使系统中文输入法候选框跟随搜索框光标，坐标未变化时不重复跨线程派发。
     */
    public static synchronized void updateCaretArea(TextInputFocus.Caret caret) {
        if (caret == null || !isActive()) {
            return;
        }
        if (!Double.isFinite(caret.x()) || !Double.isFinite(caret.top()) || !Double.isFinite(caret.bottom())) {
            return;
        }
        int px = (int) Math.round(caret.x());
        int py = (int) Math.floor(caret.top());
        int ph = Math.max(1, (int) Math.ceil(caret.bottom()) - py);
        if (hasLastCaret && px == lastCaretPx && py == lastCaretPy && ph == lastCaretPh) {
            return;
        }
        lastCaretPx = px;
        lastCaretPy = py;
        lastCaretPh = ph;
        hasLastCaret = true;
        backend.setTextInputArea(px, py, ph);
    }

    private static final class ReflectiveBackend implements Backend {
        private boolean probed;
        private boolean available;
        private Method beginTextInputMethod;
        private Method endTextInputMethod;
        private Field textInputDepthField;

        private boolean caretProbed;
        private boolean caretAvailable;
        private Method runOnMainThreadMethod;
        private Method getWindowMethod;
        private Method getPixelDensityMethod;
        private Method rectCallocMethod;
        private Method rectSetMethod;
        private Method rectAddressMethod;
        private Method rectFreeMethod;
        private Method setTextInputAreaMethod;

        private void probe() {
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

        private void probeCaret() {
            if (caretProbed) {
                return;
            }
            caretProbed = true;
            try {
                Class<?> mainThreadExec = Class.forName("me.eigenraven.lwjgl3ify.client.MainThreadExec");
                Class<?> display = Class.forName("org.lwjglx.opengl.Display");
                Class<?> sdlRect = Class.forName("org.lwjgl.sdl.SDL_Rect");
                Class<?> sdlKeyboard = Class.forName("org.lwjgl.sdl.SDLKeyboard");

                runOnMainThreadMethod = mainThreadExec.getMethod("runOnMainThread", Runnable.class);
                getWindowMethod = display.getMethod("getWindow");
                rectCallocMethod = sdlRect.getMethod("calloc");
                rectSetMethod = sdlRect.getMethod("set", int.class, int.class, int.class, int.class);
                rectAddressMethod = sdlRect.getMethod("address");
                rectFreeMethod = sdlRect.getMethod("free");
                setTextInputAreaMethod = sdlKeyboard.getMethod("nSDL_SetTextInputArea",
                        long.class, long.class, int.class);
                try {
                    Class<?> sdlVideo = Class.forName("org.lwjgl.sdl.SDLVideo");
                    getPixelDensityMethod = sdlVideo.getMethod("SDL_GetWindowPixelDensity", long.class);
                } catch (Throwable ignored) {
                    getPixelDensityMethod = null;
                }
                caretAvailable = true;
            } catch (Throwable ignored) {
                caretAvailable = false;
            }
        }

        @Override
        public boolean isAvailable() {
            probe();
            return available;
        }

        @Override
        public int textInputDepth() {
            probe();
            if (!available || textInputDepthField == null) {
                return -1;
            }
            try {
                return textInputDepthField.getInt(null);
            } catch (Throwable ignored) {
                return -1;
            }
        }

        @Override
        public void beginTextInput() {
            probe();
            if (!available) {
                return;
            }
            try {
                beginTextInputMethod.invoke(null);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void endTextInput() {
            probe();
            if (!available) {
                return;
            }
            try {
                endTextInputMethod.invoke(null, new Object[]{null});
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void setTextInputArea(int pixelX, int pixelY, int pixelHeight) {
            probeCaret();
            if (!caretAvailable) {
                return;
            }
            Runnable task = () -> applyTextInputAreaOnMainThread(pixelX, pixelY, pixelHeight);
            try {
                runOnMainThreadMethod.invoke(null, task);
            } catch (Throwable ignored) {
            }
        }

        private void applyTextInputAreaOnMainThread(int pixelX, int pixelY, int pixelHeight) {
            Object rect = null;
            try {
                long window = ((Number) getWindowMethod.invoke(null)).longValue();
                if (window == 0L) {
                    return;
                }
                float density = 1.0f;
                if (getPixelDensityMethod != null) {
                    try {
                        float d = ((Number) getPixelDensityMethod.invoke(null, window)).floatValue();
                        if (Float.isFinite(d) && d > 0f) {
                            density = d;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                int wx = Math.max(0, Math.round(pixelX / density));
                int wy = Math.max(0, Math.round(pixelY / density));
                int wh = Math.max(1, Math.round(pixelHeight / density));
                rect = rectCallocMethod.invoke(null);
                rectSetMethod.invoke(rect, wx, wy, 1, wh);
                long addr = ((Number) rectAddressMethod.invoke(rect)).longValue();
                setTextInputAreaMethod.invoke(null, window, addr, 0);
            } catch (Throwable ignored) {
            } finally {
                if (rect != null) {
                    try {
                        rectFreeMethod.invoke(rect);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }
}

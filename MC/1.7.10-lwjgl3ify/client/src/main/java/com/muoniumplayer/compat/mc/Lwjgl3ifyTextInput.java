package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.input.TextInputFocus;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjgl.sdl.SDLKeyboard;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.system.MemoryStack;
import org.lwjglx.opengl.Display;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 1.7.10 lwjgl3ify 3.x (SDL3) 文本输入 / 系统输入法（IME）桥接。
 *
 * <p>lwjgl3ify 3.x 在非原版 {@code GuiTextField} 界面默认关闭 SDL3 文本输入（{@code SDL_StopTextInput}），
 * 导致本模组自绘 Skija 界面内无法按 Shift 切换中英文、也无法接收中文 IME 提交的字符。
 * 本桥通过反射调用 {@code me.eigenraven.lwjgl3ify.client.TextFieldHandler#beginTextInput()} /
 * {@code endTextInput(null)}，仅在 {@link HostGuiScreen} 或 IRC 界面打开期间开启 SDL3 文本输入并在关闭时释放；
 * 在不含 {@code TextFieldHandler} 的旧版 lwjgl3ify 上自动退化为无操作。</p>
 *
 * <p>当 SDL3 文本输入处于开启状态时，lwjgl3ify 会同时派发物理按键事件（{@code keyCode != 0}）
 * 与文本字符事件（{@code keyCode == 0}，由 {@code SDL_TextInputEvent} 经 {@code Keyboard.addCharEvent} 注入）；
 * 调用方应据此在 {@link #isActive()} 为真且 {@code keyCode != 0} 时忽略物理事件携带的字符，避免英文双打
 * 与拼音未上屏字符漏入输入框。</p>
 */
public final class Lwjgl3ifyTextInput {

    interface Backend {
        boolean isAvailable();
        int textInputDepth();
        boolean beginTextInput();
        void endTextInput();
        boolean setTextInputArea(int x, int y, int height);
    }

    private static final Object IRC_OWNER = new Object();
    private static Backend backend = new LwjglBackend();
    private static Object activeOwner;
    private static Area lastArea;

    private Lwjgl3ifyTextInput() {
    }

    static synchronized void installBackendForTest(Backend replacement) {
        backend = replacement == null ? new LwjglBackend() : replacement;
        activeOwner = null;
        lastArea = null;
    }

    // IRC 的 Game.Screen 使用无参接口。迟到的 onGuiClosed 只能释放自己的输入。
    public static void ensureActive() {
        ensureActive(IRC_OWNER);
    }

    public static void release() {
        release(IRC_OWNER);
    }

    static synchronized void ensureActive(Object owner) {
        if (!backend.isAvailable()) return;
        // GuiOpenEvent 可能先于旧界面关闭将深度清零。
        if (activeOwner == null || backend.textInputDepth() == 0) {
            activeOwner = null;
            lastArea = null;
            if (!backend.beginTextInput()) return;
        }
        if (activeOwner != owner) lastArea = null;
        activeOwner = owner;
    }

    static synchronized void release(Object owner) {
        if (activeOwner == owner) releaseAll();
    }

    /** 客户端已离开播放器与 IRC 界面时兜底释放。 */
    public static synchronized void releaseAll() {
        if (activeOwner == null) return;
        activeOwner = null;
        lastArea = null;
        if (backend.textInputDepth() != 0) backend.endTextInput();
    }

    public static synchronized boolean isActive() {
        return activeOwner != null && backend.textInputDepth() != 0;
    }

    static synchronized void updateCaretArea(Object owner, TextInputFocus.Caret caret) {
        if (activeOwner != owner) return;
        if (caret == null || !isActive() || !Double.isFinite(caret.x())
                || !Double.isFinite(caret.top()) || !Double.isFinite(caret.bottom())) {
            lastArea = null;
            return;
        }
        int top = (int) Math.floor(caret.top());
        Area area = new Area((int) Math.round(caret.x()), top, Math.max(1, (int) Math.ceil(caret.bottom()) - top));
        if (!area.equals(lastArea) && backend.setTextInputArea(area.x, area.y, area.height)) {
            lastArea = area;
        }
    }

    record Area(int x, int y, int height) {
        Area toWindow(float density) {
            if (!Float.isFinite(density) || density <= 0) density = 1;
            return new Area(Math.max(0, Math.round(x / density)), Math.max(0, Math.round(y / density)),
                    Math.max(1, Math.round(height / density)));
        }
    }

    private static final class LwjglBackend implements Backend {
        private boolean probed;
        private Method begin;
        private Method end;
        private Field depth;
        private boolean caretUnavailable;

        @Override
        public boolean isAvailable() {
            if (!probed) {
                probed = true;
                try {
                    Class<?> handler = Class.forName("me.eigenraven.lwjgl3ify.client.TextFieldHandler");
                    end = handler.getMethod("endTextInput", net.minecraft.client.gui.GuiTextField.class);
                    begin = handler.getMethod("beginTextInput");
                    Field field = handler.getDeclaredField("textInputDepth");
                    if (field.trySetAccessible()) depth = field;
                } catch (ClassNotFoundException absent) {
                    // 旧版 lwjgl3ify 没有 SDL3 输入通道，保留原始按键字符。
                } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                    warn("Cannot probe lwjgl3ify text input", failure);
                }
            }
            return begin != null;
        }

        @Override
        public int textInputDepth() {
            if (depth == null) return -1;
            try {
                return depth.getInt(null);
            } catch (IllegalAccessException | RuntimeException failure) {
                depth = null;
                warn("Cannot read lwjgl3ify text input depth", failure);
                return -1;
            }
        }

        @Override
        public boolean beginTextInput() {
            try {
                begin.invoke(null);
                return true;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                begin = null;
                warn("Cannot start lwjgl3ify text input", failure);
                return false;
            }
        }

        @Override
        public void endTextInput() {
            try {
                end.invoke(null, (Object) null);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                warn("Cannot stop lwjgl3ify text input", failure);
            }
        }

        @Override
        public boolean setTextInputArea(int x, int y, int height) {
            if (caretUnavailable) return false;
            try {
                return SdlCaret.apply(new Area(x, y, height));
            } catch (LinkageError | RuntimeException failure) {
                caretUnavailable = true;
                warn("Cannot position SDL3 IME candidates", failure);
                return false;
            }
        }

        private static void warn(String message, Throwable failure) {
            System.getLogger("MuoniumPlayer").log(System.Logger.Level.WARNING, message, failure);
        }
    }

    // 延迟链接 SDL3。3.0.42 的 BooleanSupplier 重载会等待主线程并返回实际设置结果。
    private static final class SdlCaret {
        static boolean apply(Area pixels) {
            return MainThreadExec.runOnMainThread((java.util.function.BooleanSupplier) () -> {
                long window = Display.getWindow();
                if (window == 0L) return false;
                Area area = pixels.toWindow(SDLVideo.SDL_GetWindowPixelDensity(window));
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    SDL_Rect rect = SDL_Rect.malloc(stack).set(area.x, area.y, 1, area.height);
                    return SDLKeyboard.nSDL_SetTextInputArea(window, rect.address(), 0);
                }
            });
        }
    }
}

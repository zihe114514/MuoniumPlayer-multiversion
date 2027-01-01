package com.muoniumplayer.desktop;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.WNDCLASSEX;
import org.lwjgl.system.windows.WindowProc;
import org.lwjgl.system.windows.WindowsLibrary;

import java.nio.file.Path;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.lwjgl.system.windows.User32.*;

/**
 * Win64 shell integration. SDL pumps messages for all HWNDs on its UI thread.
 * The notification window has no GL context and never calls player code from its window procedure.
 */
final class WindowsTray implements AutoCloseable {
    enum Signal { SHOW, MENU, PLAY_PAUSE, EXIT, TASKBAR_RESTART }
    record Request(Signal signal, int x, int y) {}

    private static final NativeLibrary USER = NativeLibrary.getInstance("user32");
    private static final Function NOTIFY = NativeLibrary.getInstance("shell32").getFunction("Shell_NotifyIconW");
    private static final int CALLBACK = WM_APP + 42;
    private static final int ACTIVATE = WM_APP + 43;
    private static final int NIN_SELECT = 0x400, NIN_KEYSELECT = 0x401;
    private static final int ADD = 0, MODIFY = 1, DELETE = 2, SET_VERSION = 4;
    private static final int MESSAGE = 1, ICON = 2, TIP = 4, SHOW_TIP = 0x80;
    private static final int ID = 1;
    // x64 NOTIFYICONDATAW, including the 128-WCHAR tooltip. These are offsets in bytes.
    private static final int SIZE = 976, OWNER = 8, ICON_ID = 16, FLAGS = 20, EVENT = 24,
            IMAGE = 32, TOOLTIP = 40, VERSION = 816;
    private final Memory data = new Memory(SIZE);
    private final String name;
    private final int taskbarCreated;
    private final WindowProc proc;
    private long handle;
    private boolean registered, installed;
    private Request request;
    private String tooltip = "MuoniumPlayer";

    WindowsTray(long window, Path profile) {
        name = windowClass(profile);
        taskbarCreated = USER.getFunction("RegisterWindowMessageW")
                .invokeInt(new Object[]{new WString("TaskbarCreated")});
        proc = WindowProc.create(this::dispatch);
        try (var stack = MemoryStack.stackPush()) {
            var type = WNDCLASSEX.calloc(stack).cbSize(WNDCLASSEX.SIZEOF)
                    .hInstance(WindowsLibrary.HINSTANCE).lpszClassName(stack.UTF16(name)).lpfnWndProc(proc);
            registered = RegisterClassEx(null, type) != 0;
            if (!registered) throw new IllegalStateException("Tray window registration failed");
            handle = CreateWindowEx(null, 0, name, "MuoniumPlayer", WS_POPUP, 0, 0, 0, 0,
                    0, 0, WindowsLibrary.HINSTANCE, 0);
            if (handle == 0) throw new IllegalStateException("Tray window creation failed");
            Pointer owner = new Pointer(window);
            var get = USER.getFunction("SendMessageW");
            Pointer icon = get.invokePointer(new Object[]{owner, WM_GETICON, 0L, 0L});
            if (icon == null) icon = get.invokePointer(new Object[]{owner, WM_GETICON, 1L, 0L});
            if (icon == null) throw new IllegalStateException("No desktop application icon");
            data.clear();
            data.setInt(0, SIZE);
            data.setPointer(OWNER, new Pointer(handle));
            data.setInt(ICON_ID, ID);
            data.setInt(EVENT, CALLBACK);
            data.setPointer(IMAGE, icon); // Borrowed from SDL. Release our icon before destroying SDL.
            data.setWideString(TOOLTIP, tooltip);
            install();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private static String windowClass(Path profile) {
        return "MuoniumPlayer.Desktop." + UUID.nameUUIDFromBytes(profile.toString().getBytes(UTF_8));
    }

    static boolean activateExisting(Path profile) {
        Pointer target = USER.getFunction("FindWindowW").invokePointer(new Object[]{new WString(windowClass(profile)), null});
        if (target == null) return false;
        try (var process = new Memory(4)) {
            process.clear();
            if (USER.getFunction("GetWindowThreadProcessId").invokeInt(new Object[]{target, process}) == 0) return false;
            USER.getFunction("AllowSetForegroundWindow").invokeInt(new Object[]{process.getInt(0)});
        }
        return USER.getFunction("PostMessageW").invokeInt(new Object[]{target, ACTIVATE, 0L, 0L}) != 0;
    }

    private boolean notifyShell(int operation) {
        return NOTIFY.invokeInt(new Object[]{operation, data}) != 0;
    }

    boolean install() {
        if (installed) return true;
        data.setInt(FLAGS, MESSAGE | ICON | TIP | SHOW_TIP);
        if (!notifyShell(ADD)) return false;
        data.setInt(VERSION, 4);
        installed = notifyShell(SET_VERSION);
        if (!installed) notifyShell(DELETE);
        return installed;
    }

    void update(String value) {
        if (!installed) return;
        String label = value == null || value.isBlank() ? "MuoniumPlayer" : value;
        if (label.length() > 126) {
            int limit = Character.isHighSurrogate(label.charAt(124)) ? 124 : 125;
            label = label.substring(0, limit) + "…";
        }
        if (label.equals(tooltip)) return;
        tooltip = label;
        data.setInt(FLAGS, TIP | SHOW_TIP);
        data.setWideString(TOOLTIP, label);
        if (!notifyShell(MODIFY)) installed = false;
    }

    void reattach() {
        installed = false;
        install();
    }

    boolean installed() { return installed; }
    long handle() { return handle; }
    Request take() { var value = request; request = null; return value; }

    private long dispatch(long hwnd, int message, long wParam, long lParam) {
        if (message == CALLBACK && (int) (lParam >>> 16 & 0xffff) == ID) {
            Signal action = switch ((int) lParam & 0xffff) {
                case NIN_SELECT, NIN_KEYSELECT -> Signal.SHOW;
                case WM_CONTEXTMENU -> Signal.MENU;
                case WM_MBUTTONUP -> Signal.PLAY_PAUSE;
                default -> null;
            };
            if (action != null) request = new Request(action, (short) wParam, (short) (wParam >>> 16));
            return 0;
        }
        if (message == ACTIVATE) {
            request = new Request(Signal.SHOW, 0, 0);
            return 0;
        }
        if (message == taskbarCreated && message != 0) request = new Request(Signal.TASKBAR_RESTART, 0, 0);
        if (message == WM_QUERYENDSESSION) return 1;
        if (message == WM_ENDSESSION && wParam != 0 || message == WM_CLOSE) {
            request = new Request(Signal.EXIT, 0, 0);
            return 0;
        }
        return DefWindowProc(hwnd, message, wParam, lParam);
    }

    boolean postContext(int x, int y) {
        return PostMessage(null, handle, CALLBACK, (x & 0xffffL) | ((y & 0xffffL) << 16), ((long) ID << 16) | WM_CONTEXTMENU);
    }

    @Override public void close() {
        try {
            if (installed) notifyShell(DELETE);
            installed = false;
        } finally {
            if (handle != 0) DestroyWindow(null, handle);
            if (registered) UnregisterClass(null, name, WindowsLibrary.HINSTANCE);
            proc.free();
            data.close();
        }
    }
}

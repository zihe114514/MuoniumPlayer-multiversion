package com.muoniumplayer.platform.input;

import com.muoniumplayer.host.PlayerWindow;
import java.util.Objects;

/** Only publishes size and the native handle during the owning window's lifetime. */
public final class Display {
    private static volatile PlayerWindow current;
    private static volatile long handle;
    private Display() {}
    public static void attach(PlayerWindow window, long hwnd) {
        current = Objects.requireNonNull(window);
        handle = hwnd;
    }
    public static void detach() { handle = 0; current = null; }
    static PlayerWindow window() { return Objects.requireNonNull(current, "No active SDL window"); }
    public static int getWidth() { return window().pixelWidth(); }
    public static int getHeight() { return window().pixelHeight(); }
    public static long getHwnd() { return handle; }
}

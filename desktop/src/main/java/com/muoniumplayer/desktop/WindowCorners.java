package com.muoniumplayer.desktop;

import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

/** Client and outer bounds coincide on our borderless Windows x64 SDL window. */
final class WindowCorners {
    private static final Function ROUND_RECT = NativeLibrary.getInstance("gdi32").getFunction("CreateRoundRectRgn");
    private static final Function SET_REGION = NativeLibrary.getInstance("user32").getFunction("SetWindowRgn");
    private static final Function DELETE = NativeLibrary.getInstance("gdi32").getFunction("DeleteObject");
    private final Pointer hwnd;
    private int width, height, radius;

    WindowCorners(long handle) {
        if (handle == 0) throw new IllegalArgumentException("SDL window has no HWND");
        hwnd = new Pointer(handle);
    }

    void update(int w, int h, int r) {
        if (w < 1 || h < 1 || (w == width && h == height && r == radius)) return;
        Pointer region = null;
        if (r > 0) {
            // GDI excludes the far edge of the ellipse. Keep the full last row and column.
            region = ROUND_RECT.invokePointer(new Object[]{0, 0, w + 1, h + 1, r * 2, r * 2});
            if (region == null) throw new IllegalStateException("Could not create the rounded window");
        }
        boolean transferred = false;
        try {
            transferred = SET_REGION.invokeInt(new Object[]{hwnd, region, 1}) != 0;
            if (!transferred) throw new IllegalStateException("Could not update the window region");
            width = w;
            height = h;
            radius = r;
        } finally {
            // On success Windows owns the region and frees it on replacement or destruction.
            if (!transferred && region != null) DELETE.invokeInt(new Object[]{region});
        }
    }
}

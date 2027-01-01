package com.muoniumplayer.desktop;

import com.muoniumplayer.host.PlayerWindow;
import com.muoniumplayer.settings.DesktopLayout;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.sdl.SDL_HitTest;
import org.lwjgl.sdl.SDL_Point;

import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLMouse.SDL_GetMouseState;
import static org.lwjgl.sdl.SDLVideo.*;

/** SDL owns the window, the render thread owns the GL context. All calls are on that thread. */
final class DesktopWindow implements PlayerWindow.Borderless, AutoCloseable {
    private final long window;
    private final long gl;
    private int width, height, logicalWidth, logicalHeight, x, y;
    private boolean pointerKnown, showOnPresent, inTray;
    private final DesktopLayout preference;
    private boolean restoreMaximized, lastMaximized;
    private int normalWidth, normalHeight;
    private Resolution resolution;
    private final WindowControls controls = new WindowControls();
    private SDL_HitTest hitTest;
    private WindowCorners corners;
    private double zoom = 1.0;

    DesktopWindow(boolean hidden) { this(hidden, false); }

    DesktopWindow(boolean hidden, boolean customFrame) {
        require(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3));
        require(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 3));
        require(SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_CORE));
        require(SDL_GL_SetAttribute(SDL_GL_ALPHA_SIZE, 8));
        require(SDL_GL_SetAttribute(SDL_GL_STENCIL_SIZE, 8));
        preference = customFrame && !hidden ? new DesktopLayout() : null;
        long flags = SDL_WINDOW_RESIZABLE | SDL_WINDOW_OPENGL | SDL_WINDOW_HIGH_PIXEL_DENSITY;
        if (customFrame) flags |= SDL_WINDOW_BORDERLESS;
        int initialWidth = 480, initialHeight = 300;
        if (!hidden) {
            try (var stack = MemoryStack.stackPush()) {
                var bounds = org.lwjgl.sdl.SDL_Rect.malloc(stack);
                require(SDL_GetDisplayUsableBounds(SDL_GetPrimaryDisplay(), bounds));
                initialWidth = Math.max(720, Math.min(1440, Math.round(bounds.w() * .85f)));
                initialHeight = Math.max(460, Math.min(900, Math.round(bounds.h() * .86f)));
                if (preference != null) {
                    initialWidth = preference.size("width", initialWidth, 720, bounds.w());
                    initialHeight = preference.size("height", initialHeight, 460, bounds.h());
                    restoreMaximized = preference.maximized();
                }
            }
        }
        normalWidth = initialWidth;
        normalHeight = initialHeight;
        showOnPresent = !hidden;
        window = SDL_CreateWindow("MuoniumPlayer", initialWidth, initialHeight, flags | SDL_WINDOW_HIDDEN);
        require(window != 0);
        long context = SDL_GL_CreateContext(window);
        try {
            require(context != 0 && SDL_GL_MakeCurrent(window, context));
            GL.createCapabilities();
            if (!hidden) require(SDL_SetWindowMinimumSize(window, 720, 460));
            if (!hidden && !SDL_GL_SetSwapInterval(1)) System.err.println("VSync: " + SDL_GetError());
            if (customFrame) corners = new WindowCorners(hwnd());
            refresh();
            if (customFrame) {
                hitTest = SDL_HitTest.create((id, point, userData) -> controls.hit(
                        SDL_Point.nx(point) * (float) width / logicalWidth,
                        SDL_Point.ny(point) * (float) height / logicalHeight));
                require(SDL_SetWindowHitTest(window, hitTest, 0L));
            }
            gl = context;
        } catch (RuntimeException | Error failure) {
            GL.setCapabilities(null);
            if (context != 0) SDL_GL_DestroyContext(context);
            SDL_DestroyWindow(window);
            if (hitTest != null) hitTest.free();
            throw failure;
        }
    }

    static void require(boolean ok) {
        if (!ok) throw new IllegalStateException(SDL_GetError());
    }

    void resize(int w, int h) {
        require(SDL_SetWindowSize(window, w, h));
        require(SDL_SyncWindow(window));
        refresh();
    }

    void refresh() {
        try (var stack = MemoryStack.stackPush()) {
            var w = stack.mallocInt(1);
            var h = stack.mallocInt(1);
            require(SDL_GetWindowSizeInPixels(window, w, h));
            width = w.get(0);
            height = h.get(0);
            require(SDL_GetWindowSize(window, w, h));
            logicalWidth = Math.max(1, w.get(0));
            logicalHeight = Math.max(1, h.get(0));
            controls.resize(width, height, SDL_GetWindowDisplayScale(window), maximized());
            if (!inTray && !minimized()) {
                if (corners != null) corners.update(width, height, controls.radius());
                lastMaximized = maximized();
                if (!lastMaximized && !restoreMaximized && logicalWidth >= 720 && logicalHeight >= 460) {
                    normalWidth = logicalWidth;
                    normalHeight = logicalHeight;
                }
            }
            if (!pointerKnown) {
                var mx = stack.mallocFloat(1);
                var my = stack.mallocFloat(1);
                if ((SDL_GetWindowFlags(window) & SDL_WINDOW_MOUSE_FOCUS) != 0) {
                    SDL_GetMouseState(mx, my);
                    motion(mx.get(0), my.get(0));
                } else motion(-1, -1);
            } else updatePointer();
            // UI input uses framebuffer pixels, independent of the OS display scaling factor.
            if (resolution == null || width != resolution.width() || height != resolution.height()) {
                resolution = new Resolution(1, width, height);
            }
        }
    }

    private float logicalX, logicalY;
    void motion(float x, float y) {
        pointerKnown = true;
        logicalX = x;
        logicalY = y;
        updatePointer();
    }
    private void updatePointer() {
        x = (int) Math.floor(logicalX * width / logicalWidth);
        y = height - 1 - (int) Math.floor(logicalY * height / logicalHeight);
    }
    int topY() { return height - y - 1; }
    int logicalX(double pixel) { return (int) Math.round(pixel * logicalWidth / Math.max(1, width)); }
    int logicalY(double pixel) { return (int) Math.round(pixel * logicalHeight / Math.max(1, height)); }
    void zoom(double zoom) { this.zoom = zoom; }
    @Override public double fixedWidth() { return PlayerWindow.Borderless.super.fixedWidth() / zoom; }
    @Override public double fixedHeight() { return PlayerWindow.Borderless.super.fixedHeight() / zoom; }
    @Override public double captionWidth() { return controls.reserved(); }
    @Override public void titleBar(double left, double right, double height) { controls.titleBar(left, right, height); }
    long handle() { return window; }
    WindowControls controls() { return controls; }
    boolean pinned() { return (SDL_GetWindowFlags(window) & SDL_WINDOW_ALWAYS_ON_TOP) != 0; }
    void togglePin() {
        if (!SDL_SetWindowAlwaysOnTop(window, !pinned()))
            System.err.println("[Desktop] Pin request failed: " + SDL_GetError());
    }

    boolean maximized() { return (SDL_GetWindowFlags(window) & SDL_WINDOW_MAXIMIZED) != 0; }
    void minimize() { require(SDL_MinimizeWindow(window)); }
    boolean inTray() { return inTray; }
    boolean suspended() { return inTray || minimized(); }
    boolean hideToTray() {
        if (!SDL_HideWindow(window)) return false;
        inTray = true;
        showOnPresent = false;
        return true;
    }
    void activate() {
        if (inTray && !SDL_ShowWindow(window)) {
            System.err.println("[Desktop] Cannot show window: " + SDL_GetError());
            return;
        }
        inTray = false;
        if (minimized()) SDL_RestoreWindow(window);
        if (lastMaximized && !maximized()) SDL_MaximizeWindow(window);
        SDL_RaiseWindow(window);
        refresh();
    }
    void restore() { require(SDL_RestoreWindow(window)); }
    void toggleMaximize() {
        if (maximized()) restore();
        else require(SDL_MaximizeWindow(window));
    }

    long hwnd() {
        return org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty(
                SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0L);
    }
    boolean focused() { return (SDL_GetWindowFlags(window) & SDL_WINDOW_INPUT_FOCUS) != 0; }
    boolean minimized() { return (SDL_GetWindowFlags(window) & SDL_WINDOW_MINIMIZED) != 0; }
    void title(String title) { require(SDL_SetWindowTitle(window, title)); }
    void present() {
        require(SDL_GL_SwapWindow(window));
        if (showOnPresent) {
            require(SDL_ShowWindow(window));
            showOnPresent = false;
            if (restoreMaximized) {
                restoreMaximized = false;
                SDL_MaximizeWindow(window);
            }
        }
    }
    @Override public int pixelWidth() { return width; }
    @Override public int pixelHeight() { return height; }
    @Override public int mouseX() { return x; }
    @Override public int mouseY() { return y; }
    @Override public Resolution resolution() { return resolution; }

    @Override public void close() {
        if (preference != null) preference.save(normalWidth, normalHeight, lastMaximized);
        GL.setCapabilities(null);
        try {
            require(SDL_GL_DestroyContext(gl));
        } finally {
            try { SDL_DestroyWindow(window); }
            finally {
                if (hitTest != null) {
                    hitTest.free();
                    hitTest = null;
                }
            }
        }
    }
}

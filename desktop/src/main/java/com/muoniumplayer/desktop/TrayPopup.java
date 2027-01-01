package com.muoniumplayer.desktop;

import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.ui.player.PlayerScreen;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_Point;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.sdl.SDL_Surface;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.nio.ByteBuffer;

import static com.muoniumplayer.desktop.TrayLayout.*;
import static com.muoniumplayer.desktop.TrayLayout.Action.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLMouse.*;
import static org.lwjgl.sdl.SDLPixels.SDL_PIXELFORMAT_BGRA32;
import static org.lwjgl.sdl.SDLScancode.*;
import static org.lwjgl.sdl.SDLSurface.*;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.system.MemoryUtil.*;

/** One independent raster window. It can remain interactive while the GL window is hidden. */
final class TrayPopup implements AutoCloseable {
    private static final Action[] FOCUS = {SHOW, PIN, SETTINGS, EXIT, MODE, PREVIOUS, PLAY, NEXT, QUEUE, MUTE, VOLUME, SEEK};
    private final DesktopApplication app;
    private final DesktopWindow window;
    private final TrayPainter painter;
    private long popup, nextPaint;
    private ByteBuffer pixels;
    private Surface surface;
    private SDL_Surface buffer;
    private int width, height;
    private Action hot, pressed;
    private float unmuted = .65f;
    private float preview = -1;
    private CloudMusic.PlaybackSnapshot scrub;
    private boolean visible;

    TrayPopup(DesktopApplication app, DesktopWindow window) throws IOException {
        this.app = app;
        this.window = window;
        painter = new TrayPainter();
    }

    boolean visible() { return visible; }
    long handle() { return popup; }

    void show(int x, int y) {
        if (visible) { hide(); return; }
        try (var stack = MemoryStack.stackPush()) {
            int screen = SDL_GetDisplayForPoint(SDL_Point.malloc(stack).set(x, y));
            if (screen == 0) screen = SDL_GetPrimaryDisplay();
            var work = SDL_Rect.malloc(stack);
            DesktopWindow.require(SDL_GetDisplayUsableBounds(screen, work));
            if (x == -1 && y == -1) { x = work.x() + work.w(); y = work.y() + work.h(); }
            Placement place = place(x, y, work.x(), work.y(), work.w(), work.h(), SDL_GetDisplayContentScale(screen));
            if (popup != 0 && (width != place.width() || height != place.height())) releaseWindow();
            if (popup == 0) create(place.width(), place.height());
            DesktopWindow.require(SDL_SetWindowPosition(popup, place.x(), place.y()));
            visible = true;
            nextPaint = 0;
            paint(System.nanoTime());
            DesktopWindow.require(SDL_ShowWindow(popup));
            SDL_RaiseWindow(popup);
            nextPaint = 0;
        }
    }

    private void create(int w, int h) {
        width = w;
        height = h;
        popup = SDL_CreateWindow("MuoniumPlayer · 播放控制", w, h,
                SDL_WINDOW_BORDERLESS | SDL_WINDOW_ALWAYS_ON_TOP | SDL_WINDOW_UTILITY | SDL_WINDOW_HIDDEN);
        DesktopWindow.require(popup != 0);
        var frame = SDL_GetWindowSurface(popup);
        DesktopWindow.require(frame != null);
        var corners = new WindowCorners(org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty(
                SDL_GetWindowProperties(popup), SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0L));
        corners.update(frame.w(), frame.h(), Math.round(15f * frame.w() / WIDTH));
        int stride = Math.multiplyExact(frame.w(), 4);
        pixels = memAlloc(Math.multiplyExact(stride, frame.h()));
        buffer = SDL_CreateSurfaceFrom(frame.w(), frame.h(), SDL_PIXELFORMAT_BGRA32, pixels, stride);
        DesktopWindow.require(buffer != null);
        surface = Surface.makeRasterDirect(ImageInfo.makeN32Premul(frame.w(), frame.h()), memAddress(pixels), stride);
        if (surface == null) throw new IllegalStateException("Tray raster allocation failed");
    }

    void paint(long now) {
        if (!visible || now < nextPaint) return;
        var canvas = surface.getCanvas();
        canvas.save();
        try {
            canvas.scale(buffer.w() / (float) WIDTH, buffer.h() / (float) HEIGHT);
            painter.render(canvas, hot, window.pinned(), preview, now);
        } finally { canvas.restore(); }
        var target = SDL_GetWindowSurface(popup);
        DesktopWindow.require(target != null && SDL_BlitSurface(buffer, null, target, null));
        DesktopWindow.require(SDL_UpdateWindowSurface(popup));
        nextPaint = now + (CloudMusic.getSnapshot().playing ? 66_666_667L : 225_000_000L);
    }

    byte[] capture() {
        try (var image = surface.makeImageSnapshot(); var encoded = image.encodeToData()) {
            return encoded.getBytes();
        }
    }

    void hide() {
        if (!visible) return;
        visible = false;
        hot = pressed = null;
        scrub = null;
        preview = -1;
        SDL_HideWindow(popup);
    }

    boolean dispatch(SDL_Event event) {
        if (popup == 0 || SDL_GetWindowFromEvent(event) != popup) return false;
        if (!visible) return true;
        nextPaint = 0;
        switch (event.type()) {
            case SDL_EVENT_WINDOW_FOCUS_LOST, SDL_EVENT_WINDOW_CLOSE_REQUESTED -> hide();
            case SDL_EVENT_WINDOW_MOUSE_LEAVE -> { if (pressed == null) hot = null; }
            case SDL_EVENT_MOUSE_MOTION -> {
                float x = event.motion().x() * WIDTH / width;
                hot = hit(x, event.motion().y() * HEIGHT / height);
                if (pressed == VOLUME) setVolume(fraction(x, true));
                if (pressed == SEEK) { hot = SEEK; preview = fraction(x, false); }
            }
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                var button = event.button();
                if (button.button() != SDL_BUTTON_LEFT) return true;
                float x = button.x() * WIDTH / width;
                hot = hit(x, button.y() * HEIGHT / height);
                if (event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN) {
                    pressed = hot;
                    if (pressed == VOLUME) setVolume(fraction(x, true));
                    if (pressed == SEEK) { scrub = CloudMusic.getSnapshot(); preview = fraction(x, false); }
                } else {
                    Action action = pressed;
                    pressed = null;
                    if (action == VOLUME) setVolume(fraction(x, true));
                    else if (action == SEEK && scrub != null && scrub.durationMs > 0) {
                        CloudMusic.seekToMillis(fraction(x, false) * scrub.durationMs, scrub);
                    } else if (action != null && action == hot) run(action);
                    preview = -1;
                    scrub = null;
                }
            }
            case SDL_EVENT_MOUSE_WHEEL -> {
                float delta = event.wheel().y() * (event.wheel().direction() == SDL_MOUSEWHEEL_FLIPPED ? -.05f : .05f);
                setVolume(CloudMusic.displayVolume() + delta);
            }
            case SDL_EVENT_KEY_DOWN -> {
                int code = event.key().scancode();
                if (!event.key().repeat() || code == SDL_SCANCODE_LEFT || code == SDL_SCANCODE_RIGHT) key(code);
            }
            default -> { }
        }
        return true;
    }

    private void key(int code) {
        switch (code) {
            case SDL_SCANCODE_ESCAPE -> hide();
            case SDL_SCANCODE_SPACE -> run(PLAY);
            case SDL_SCANCODE_RETURN -> run(hot == null ? SHOW : hot);
            case SDL_SCANCODE_UP, SDL_SCANCODE_DOWN, SDL_SCANCODE_TAB -> {
                int i = java.util.Arrays.asList(FOCUS).indexOf(hot);
                hot = FOCUS[Math.floorMod(i < 0 ? 0 : i + (code == SDL_SCANCODE_UP ? -1 : 1), FOCUS.length)];
            }
            case SDL_SCANCODE_LEFT, SDL_SCANCODE_RIGHT -> {
                int sign = code == SDL_SCANCODE_RIGHT ? 1 : -1;
                if (hot == SEEK) CloudMusic.seekByMillis(sign * 5_000f);
                else { hot = VOLUME; setVolume(CloudMusic.displayVolume() + sign * .05f); }
            }
            default -> { }
        }
    }

    private void setVolume(float value) {
        if (value > 0) unmuted = Math.min(1, value);
        CloudMusic.setVolume(Math.max(0, Math.min(1, value)), false);
    }

    private void run(Action selected) {
        switch (selected) {
            case PLAY -> CloudMusic.togglePlayPause();
            case PREVIOUS -> CloudMusic.prev();
            case NEXT -> CloudMusic.next();
            case MODE -> CloudMusic.cyclePlayMode();
            case PIN -> window.togglePin();
            case VOLUME, MUTE -> {
                float before = CloudMusic.displayVolume();
                if (before > 0) unmuted = before;
                setVolume(before > 0 ? 0 : unmuted);
            }
            case EXIT -> { hide(); app.requestClose(); }
            case TRACK, SHOW, SETTINGS, QUEUE -> {
                hide();
                window.activate();
                PlayerScreen screen = PlayerScreen.getInstance();
                if (selected == SETTINGS && !screen.isModalOverlayActive()) screen.openSettings();
                if (selected == QUEUE && screen.queueSurface() != null) screen.queueSurface().setOpen(true);
            }
            case SEEK -> { }
        }
    }

    private void releaseWindow() {
        hide();
        if (surface != null) surface.close();
        if (buffer != null) SDL_DestroySurface(buffer);
        if (pixels != null) memFree(pixels);
        if (popup != 0) SDL_DestroyWindow(popup);
        surface = null;
        buffer = null;
        pixels = null;
        popup = 0;
    }

    @Override public void close() {
        releaseWindow();
        painter.close();
    }
}

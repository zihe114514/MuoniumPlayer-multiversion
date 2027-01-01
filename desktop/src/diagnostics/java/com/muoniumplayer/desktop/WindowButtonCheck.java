package com.muoniumplayer.desktop;

import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.render.skija.SkijaHost;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.muoniumplayer.desktop.WindowControls.Button.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLVideo.*;

/** Opt-in end-to-end check. Dispatch only into this window. No OS-global input or user profile. */
final class WindowButtonCheck {
    private enum Step { READY, MINIMIZE, MAXIMIZE, RESTORE, HOVER, CLOSE, DONE }
    private Step step = Step.READY;
    private final long started = System.nanoTime();
    private long changed;
    private int width, height;

    void frame(DesktopWindow window, DesktopApplication app, DesktopEvents events, Path output) throws IOException {
        long now = System.nanoTime();
        if (now - started > 50_000_000_000L) throw new IllegalStateException("Window test stalled at " + step);
        if (changed != 0 && now - changed < 350_000_000L) return;
        switch (step) {
            case READY -> {
                if (!NCMScreen.getInstance().isContentLayoutReady()) return;
                long flags = SDL_GetWindowFlags(window.handle());
                expect((flags & (SDL_WINDOW_BORDERLESS | SDL_WINDOW_RESIZABLE)) ==
                        (SDL_WINDOW_BORDERLESS | SDL_WINDOW_RESIZABLE) && (flags & SDL_WINDOW_HIDDEN) == 0, "frame");
                width = window.pixelWidth();
                height = window.pixelHeight();
                checkRegion(window, true);
                expect(window.controls().hit(width / 2f, height / 2f) == SDL_HITTEST_NORMAL, "player input");
                expect(window.controls().hit(7, 7) == SDL_HITTEST_RESIZE_TOPLEFT, "corner resize");
                expect(window.controls().hit(width / 2f, 8) == SDL_HITTEST_DRAGGABLE, "title drag");
                // A press dragged outside the button must not close the application.
                dispatch(window, events, CLOSE, true);
                dispatch(window, events, MINIMIZE, false);
                expect(app.running() && !window.minimized(), "cancel");
                step = Step.MINIMIZE;
            }
            case MINIMIZE -> {
                Files.write(output.resolve("normal.png"), SkijaHost.readPng());
                click(window, events, MINIMIZE);
                expect(window.minimized(), "minimize");
                window.restore();
                sync(window);
                expect(!window.minimized(), "restore from taskbar");
                step = Step.MAXIMIZE;
            }
            case MAXIMIZE -> {
                click(window, events, MAXIMIZE);
                expect(window.maximized(), "maximize");
                step = Step.RESTORE;
            }
            case RESTORE -> {
                expect(window.pixelWidth() >= width && window.pixelHeight() >= height, "maximized bounds");
                checkRegion(window, false);
                Files.write(output.resolve("maximized.png"), SkijaHost.readPng());
                click(window, events, MAXIMIZE);
                expect(!window.maximized(), "restore down");
                step = Step.HOVER;
            }
            case HOVER -> {
                expect(width == window.pixelWidth() && height == window.pixelHeight(), "restored bounds");
                checkRegion(window, true);
                var controls = window.controls();
                window.motion(window.logicalX(controls.centerX(CLOSE)), window.logicalY(controls.centerY()));
                step = Step.CLOSE;
            }
            case CLOSE -> {
                Files.write(output.resolve("restored.png"), SkijaHost.readPng());
                dispatch(window, events, CLOSE, true);
                expect(app.running(), "held close does not exit");
                dispatch(window, events, CLOSE, false);
                expect(!app.running(), "close");
                step = Step.DONE;
            }
            case DONE -> throw new IllegalStateException("Window remained open");
        }
        changed = System.nanoTime();
    }

    /** Inspect the HWND rather than inferring rounded corners from the rendered image. */
    private static void checkRegion(DesktopWindow window, boolean round) {
        var gdi = NativeLibrary.getInstance("gdi32");
        var user = NativeLibrary.getInstance("user32");
        var region = gdi.getFunction("CreateRectRgn").invokePointer(new Object[]{0, 0, 0, 0});
        if (region == null) throw new IllegalStateException("No region for verification");
        try {
            int type = user.getFunction("GetWindowRgn").invokeInt(new Object[]{new Pointer(window.hwnd()), region});
            int w = window.pixelWidth(), h = window.pixelHeight();
            if (!round && type == 0) {
                System.out.println("PASS window maximized with no custom region");
                return;
            }
            var inside = gdi.getFunction("PtInRegion");
            for (int x : new int[]{0, w - 1}) for (int y : new int[]{0, h - 1}) {
                if ((inside.invokeInt(new Object[]{region, x, y}) != 0) == round)
                    throw new IllegalStateException("Unexpected corner at " + x + ", " + y);
            }
            for (int[] point : new int[][]{{0,h/2},{w-1,h/2},{w/2,0},{w/2,h-1},{w/2,h/2}}) {
                if (inside.invokeInt(new Object[]{region, point[0], point[1]}) == 0)
                    throw new IllegalStateException("Missing window edge");
            }
            expect(type != 0, round ? "rounded HWND" : "maximized rectangle");
        } finally {
            gdi.getFunction("DeleteObject").invokeInt(new Object[]{region});
        }
    }

    private static void click(DesktopWindow window, DesktopEvents events, WindowControls.Button target) throws IOException {
        dispatch(window, events, target, true);
        dispatch(window, events, target, false);
        sync(window);
    }

    private static void sync(DesktopWindow window) {
        DesktopWindow.require(SDL_SyncWindow(window.handle()));
        SDL_PumpEvents();
        window.refresh();
    }

    private static void dispatch(DesktopWindow window, DesktopEvents events, WindowControls.Button target,
                                 boolean down) throws IOException {
        var controls = window.controls();
        try (var stack = MemoryStack.stackPush()) {
            var event = SDL_Event.calloc(stack);
            event.button().type(down ? SDL_EVENT_MOUSE_BUTTON_DOWN : SDL_EVENT_MOUSE_BUTTON_UP)
                    .button((byte) SDL_BUTTON_LEFT)
                    .x(window.logicalX(controls.centerX(target))).y(window.logicalY(controls.centerY()));
            events.dispatch(event);
        }
    }

    private static void expect(boolean passed, String label) {
        if (!passed) throw new IllegalStateException("Window check failed: " + label);
        System.out.println("PASS window " + label);
    }

    void complete() { expect(step == Step.DONE, "lifecycle"); }
}

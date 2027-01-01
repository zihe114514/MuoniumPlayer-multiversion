package com.muoniumplayer.desktop;

import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.player.model.Music;
import com.muoniumplayer.library.LocalMusicLibrary;
import java.util.concurrent.CompletableFuture;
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
    private enum Step { READY, PLAYING, MINIMIZE, MAXIMIZE, RESTORE, HOVER, CLOSE, HIDDEN, MENU, PAUSED, RESUMED, SEEKED, RESTORED, SECOND_HIDE, EXIT_MENU, DONE }
    private Step step = Step.READY;
    private final long started = System.nanoTime();
    private long changed;
    private int width, height;
    private long session, position;
    private float volume;
    private CompletableFuture<Music> song;

    void frame(DesktopWindow window, DesktopApplication app, DesktopEvents events, Path output, Path sample) throws IOException {
        long now = System.nanoTime();
        if (now - started > 50_000_000_000L) throw new IllegalStateException("Window test stalled at " + step);
        if (changed != 0 && now - changed < 350_000_000L) return;
        switch (step) {
            case READY -> {
                if (song == null) song = CompletableFuture.supplyAsync(() -> LocalMusicLibrary.fromLocalFile(sample.toFile()));
                if (!song.isDone() || !PlayerScreen.getInstance().isContentLayoutReady()) return;
                CloudMusic.setVolume(.63f, false);
                CloudMusic.play(java.util.List.of(song.join()), 0);
                step = Step.PLAYING;
            }
            case PLAYING -> {
                var playing = CloudMusic.getSnapshot();
                if (!playing.playing || playing.positionMs < 100) return;
                session = playing.sessionId;
                volume = CloudMusic.getVolume();
                expect(volume > 0, "local silent playback");
                if (!PlayerScreen.getInstance().isContentLayoutReady()) return;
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
                position = CloudMusic.getSnapshot().positionMs;
                dispatch(window, events, CLOSE, true);
                expect(app.running(), "held close does not exit");
                dispatch(window, events, CLOSE, false);
                expect(app.running() && window.inTray(), "close to tray");
                expect(app.tray() != null && app.tray().installed(), "shell icon");
                step = Step.HIDDEN;
            }
            case HIDDEN -> {
                if (now - changed < 1_000_000_000L) return;
                var playing = CloudMusic.getSnapshot();
                expect(playing.sessionId == session && playing.playing && playing.positionMs - position > 350,
                        "same playback continues in tray");
                expect(CloudMusic.getVolume() == volume, "volume stays unchanged on focus loss");
                expect((SDL_GetWindowFlags(window.handle()) & SDL_WINDOW_HIDDEN) != 0, "hidden HWND");
                expect(app.tray().postContext(900, 600), "shell context message");
                step = Step.MENU;
            }
            case MENU -> {
                if (app.popup() == null || !app.popup().visible()) return;
                Files.write(output.resolve("tray.png"), app.popup().capture());
                popupClick(app, events, 160, 128);
                step = Step.PAUSED;
            }
            case PAUSED -> {
                if (CloudMusic.getSnapshot().playing) return;
                expect(CloudMusic.getSnapshot().sessionId == session, "tray pause");
                position = CloudMusic.getSnapshot().positionMs;
                Files.write(output.resolve("tray-paused.png"), app.popup().capture());
                popupClick(app, events, 160, 128);
                step = Step.RESUMED;
            }
            case RESUMED -> {
                if (!CloudMusic.getSnapshot().playing || CloudMusic.getSnapshot().positionMs < position + 80) return;
                expect(CloudMusic.getSnapshot().sessionId == session, "tray resume");
                popupClick(app, events, 150, 89);
                step = Step.SEEKED;
            }
            case SEEKED -> {
                if (CloudMusic.getSnapshot().positionMs < 18_000) return;
                expect(CloudMusic.getSnapshot().positionMs < 28_000, "tray seek");
                popupClick(app, events, 32, 180);
                expect(CloudMusic.displayVolume() == 0, "mute");
                popupClick(app, events, 32, 180);
                expect(Math.abs(CloudMusic.displayVolume() - volume) < .01f, "restore volume");
                popupClick(app, events, 156, 180);
                expect(Math.abs(CloudMusic.displayVolume() - .50f) < .02f, "tray volume slider");
                popupClick(app, events, 130, 271);
                expect(window.pinned(), "always on top");
                popupClick(app, events, 130, 271);
                expect(!window.pinned(), "unpin");
                expect(WindowsTray.activateExisting(Path.of("").toRealPath()), "second-launch request");
                step = Step.RESTORED;
            }
            case RESTORED -> {
                if (window.inTray()) return;
                expect(!app.popup().visible() && !window.minimized(), "tray restore");
                expect(app.screen() == PlayerScreen.getInstance(), "preserved screen");
                try (var memory = MemoryStack.stackPush()) {
                    var close = SDL_Event.calloc(memory);
                    close.window().type(SDL_EVENT_WINDOW_CLOSE_REQUESTED).windowID(SDL_GetWindowID(window.handle()));
                    events.dispatch(close);
                }
                expect(app.running() && window.inTray(), "system close to tray");
                step = Step.SECOND_HIDE;
            }
            case SECOND_HIDE -> {
                expect(app.tray().postContext(900, 600), "second context message");
                step = Step.EXIT_MENU;
            }
            case EXIT_MENU -> {
                if (app.popup() == null || !app.popup().visible()) return;
                popupClick(app, events, 104, 360);
                expect(!app.running(), "explicit quit");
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

    private static void popupClick(DesktopApplication app, DesktopEvents events, int x, int y) throws IOException {
        var popup = app.popup();
        try (var memory = MemoryStack.stackPush()) {
            var width = memory.mallocInt(1);
            var height = memory.mallocInt(1);
            DesktopWindow.require(SDL_GetWindowSize(popup.handle(), width, height));
            for (int type : new int[]{SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP}) {
                var event = SDL_Event.calloc(memory);
                event.button().type(type).windowID(SDL_GetWindowID(popup.handle())).button((byte) SDL_BUTTON_LEFT)
                        .x(x * width.get(0) / (float) TrayLayout.WIDTH).y(y * height.get(0) / (float) TrayLayout.HEIGHT);
                events.dispatch(event);
            }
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

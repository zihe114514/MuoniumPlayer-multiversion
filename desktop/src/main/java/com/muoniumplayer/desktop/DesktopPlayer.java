package com.muoniumplayer.desktop;

import com.muoniumplayer.platform.input.TextInputFocus;
import com.muoniumplayer.ui.player.PlayerTheme;
import com.muoniumplayer.render.skija.GlassBackdrop;
import com.muoniumplayer.render.skija.SkijaFluidBackground;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.RRect;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

import static org.lwjgl.sdl.SDLInit.*;

/** Owns the SDL event pump and GL lifetime. Screens have no desktop-specific drawing path. */
public final class DesktopPlayer {
    private static final long TICK = 50_000_000L;
    private DesktopPlayer() {}

    public static void main(String[] args) {
        int result = 0;
        try {
            String profile = System.getenv("MUONIUM_DESKTOP_PROFILE");
            if (profile == null || !Path.of("").toRealPath().equals(Path.of(profile)))
                throw new IllegalStateException("Use DesktopLauncher to open an isolated player profile");
            System.setProperty("muonium.storage.privateProfile", "true");
            System.setProperty("muonium.storage.mode", "portable");
            System.setProperty("muonium.storage.instanceOnly", "true");
            String frames = System.getenv("MUONIUM_DESKTOP_FRAMES");
            if (frames != null) System.setProperty("muonium.lx.transpilerDownload", "false");
            run(frames == null ? null : new PlayerCheck(Path.of(frames)));
        } catch (Throwable failure) {
            failure.printStackTrace();
            result = 1;
        }
        // This process owns the audio workers and the AWT runtime. Run their registered shutdown hooks.
        System.exit(result);
    }

    private static void run(PlayerCheck check) throws Exception {
        DesktopWindow.require(SDL_Init(SDL_INIT_VIDEO));
        boolean hidden = check != null && !check.visibleWindow();
        try (var window = new DesktopWindow(hidden, true)) {
            if (hidden) window.resize(1440, 900);
            if (!SkijaNatives.ensureLoaded()) throw new IllegalStateException(SkijaNatives.failure());
            DesktopArtwork.setWindowIcon(window);
            try (var context = Objects.requireNonNull(DirectContext.makeGL(), "No Skija GL context");
                 var stack = MemoryStack.stackPush()) {
                SkijaHost.attach(window, context);
                try (var app = new DesktopApplication(window);
                     var events = new DesktopEvents(window, app)) {
                    app.start();
                    renderLoop(window, context, app, events, SDL_Event.malloc(stack), check);
                } finally {
                    SkijaHost.detach();
                }
            }
        } finally {
            SDL_Quit();
        }
    }

    private static void renderLoop(DesktopWindow window, DirectContext context, DesktopApplication app,
                                   DesktopEvents events, SDL_Event event, PlayerCheck check) throws Exception {
        long nextTick = System.nanoTime();
        while (app.running()) {
            events.poll(event);
            if (!app.running()) break;
            window.refresh();
            if (window.minimized() || window.pixelWidth() <= 0 || window.pixelHeight() <= 0) {
                app.tick();
                Thread.sleep(50);
                nextTick = System.nanoTime();
                continue;
            }
            try (var frame = new DesktopSurface(context, window)) {
                SkijaHost.target(frame.surface);
                try {
                    Image background = backdrop(context, frame);
                    GlassBackdrop.publishExternalCapture(background, frame.width, frame.height, true);
                    while (app.running() && frame.matches(window)) {
                        long now = System.nanoTime();
                        if (now >= nextTick) {
                            app.tick();
                            nextTick = Math.max(nextTick + TICK, now + 1);
                        }
                        if (!app.running() || !frame.matches(window)) break;
                        TextInputFocus.Caret caret;
                        var canvas = Objects.requireNonNull(SkijaHost.beginFrame(), "No active canvas");
                        try {
                            int radius = window.controls().radius();
                            if (radius > 0) {
                                canvas.clear(0);
                                canvas.clipRRect(RRect.makeXYWH(0, 0, frame.width, frame.height, radius), true);
                            }
                            canvas.drawImage(background, 0, 0);
                            caret = app.draw(Math.max(0, 1 - (nextTick - now) / (float) TICK));
                        } finally {
                            SkijaHost.endFrame();
                        }
                        window.controls().paint(canvas, window.mouseX(), window.topY(), window.focused(),
                                PlayerTheme.isLightPreset());
                        events.caret(caret);
                        context.flushAndSubmit(frame.surface, false);
                        if (check != null) check.frame(window, app, events);
                        if (frame.matches(window)) window.present();
                        long period = check != null || window.focused() ? 16_666_667L : 33_333_333L;
                        long delay = period - (System.nanoTime() - now);
                        if (delay > 0) Thread.sleep(delay / 1_000_000L, (int) (delay % 1_000_000L));
                        events.poll(event);
                        window.refresh();
                    }
                } finally {
                    GlassBackdrop.releaseExternalCapture();
                    SkijaHost.target(null);
                }
            }
        }
        if (check != null) check.complete();
    }

    /** The desktop has no world behind its glass. Keep a stable, shared artwork backdrop per drawable size. */
    private static Image backdrop(DirectContext context, DesktopSurface frame) throws IOException {
        var fluid = new SkijaFluidBackground(1L);
        try (var art = DesktopArtwork.cover();
             var layer = Surface.makeRenderTarget(context, false, ImageInfo.makeN32Premul(frame.width, frame.height))) {
            var canvas = layer.getCanvas();
            canvas.clear(0xff151824);
            if (!fluid.renderWithTime(canvas, context, 1, frame.width, frame.height, art, "first-light",
                    2f, System.nanoTime(), false, SkijaFluidBackground.STYLE_MESH_GRADIENT, 100, 1, 0))
                throw new IllegalStateException("Cannot render the shared background");
            canvas.drawColor(0x89070b16);
            return Objects.requireNonNull(layer.makeImageSnapshot());
        } finally {
            fluid.dispose();
        }
    }
}

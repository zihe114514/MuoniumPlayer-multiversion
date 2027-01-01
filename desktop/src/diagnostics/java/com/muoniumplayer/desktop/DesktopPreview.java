package com.muoniumplayer.desktop;

import com.muoniumplayer.render.skija.SkijaFluidBackground;
import io.github.humbleui.skija.*;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Objects;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLInit.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Exercise the production background, including GPU readback and resize. No second player UI. */
public final class DesktopPreview {
    private static final int[] STYLES = {
            SkijaFluidBackground.STYLE_PIXI_RENDERER, SkijaFluidBackground.STYLE_MESH_GRADIENT,
            SkijaFluidBackground.STYLE_CLASSIC, SkijaFluidBackground.STYLE_LATENT,
            SkijaFluidBackground.STYLE_SORA, SkijaFluidBackground.STYLE_NOMAND
    };
    private static final String[] LABELS = {"Pixi", "Mesh", "Classic", "Latent", "Sora", "Nomand"};

    public static void main(String[] args) throws Exception {
        boolean verify = args.length == 1 && args[0].equals("--verify");
        if (!verify && args.length != 0) throw new IllegalArgumentException("Expected --verify or no arguments");
        DesktopWindow.require(SDL_Init(SDL_INIT_VIDEO));
        try {
            run(verify);
            if (verify) run(true);
        } finally {
            SDL_Quit();
        }
    }

    private static void run(boolean verify) throws Exception {
        try (var window = new DesktopWindow(verify);
             var context = Objects.requireNonNull(DirectContext.makeGL(), "No Skija GL context");
             var cover = DesktopArtwork.cover();
             var stack = MemoryStack.stackPush()) {
            var preview = new DesktopPreview();
            try {
                if (verify) preview.verify(window, context, cover);
                else preview.show(window, context, cover, SDL_Event.malloc(stack));
            } finally {
                preview.background.dispose();
            }
        }
    }

    private final SkijaFluidBackground background = new SkijaFluidBackground(1L);
    private int style;
    private boolean paused;
    private double elapsed;

    private void verify(DesktopWindow window, DirectContext context, Image cover) throws IOException {
        int width = window.pixelWidth(), height = window.pixelHeight();
        for (style = 0; style < STYLES.length; style++) {
            if (style == 1) {
                window.resize(640, 360);
                if (window.pixelWidth() == width && window.pixelHeight() == height)
                    throw new IllegalStateException("Resize was not applied");
            }
            try (var frame = new DesktopSurface(context, window)) {
                elapsed = 2;
                paint(frame, context, cover, true);
                checkPixels(frame.surface, frame.width, frame.height, style);
                window.present();
            }
        }
    }

    private void show(DesktopWindow window, DirectContext context, Image cover, SDL_Event event)
            throws InterruptedException {
        window.title(title(style, paused));
        long previous = System.nanoTime();
        while (true) {
            if (!processEvents(window, event)) return;
            window.refresh();
            if (window.pixelWidth() < 1 || window.pixelHeight() < 1 || window.minimized()) {
                Thread.sleep(100);
                previous = System.nanoTime();
                continue;
            }
            try (var frame = new DesktopSurface(context, window)) {
                while (frame.matches(window)) {
                    long now = System.nanoTime();
                    if (!paused) elapsed += Math.min(.1, (now - previous) * 1e-9);
                    previous = now;
                    paint(frame, context, cover, false);
                    window.present();
                    long remaining = (paused ? 100_000_000L : 16_666_667L) - (System.nanoTime() - now);
                    if (remaining > 0) Thread.sleep(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
                    if (!processEvents(window, event)) return;
                    window.refresh();
                }
            }
        }
    }

    private boolean processEvents(DesktopWindow window, SDL_Event event) {
        while (SDL_PollEvent(event)) {
            if (closing(event)) return false;
            if (event.type() != SDL_EVENT_KEY_DOWN || event.key().repeat()) continue;
            int key = event.key().key();
            if (key == SDLK_ESCAPE) return false;
            if (key == SDLK_SPACE) paused = !paused;
            if (key == SDLK_LEFT || key == SDLK_RIGHT) {
                style = Math.floorMod(style + (key == SDLK_LEFT ? -1 : 1), STYLES.length);
            }
            window.title(title(style, paused));
        }
        return true;
    }

    private void paint(DesktopSurface frame, DirectContext context, Image cover, boolean verify) {
        var canvas = frame.surface.getCanvas();
        canvas.clear(0xff000000);
        if (!background.renderWithTime(canvas, context, 1, frame.width, frame.height, cover, "first-light",
                (float) elapsed, System.nanoTime(), false, STYLES[style], 100, 1, 0)) {
            throw new IllegalStateException("Shared renderer rejected " + LABELS[style]);
        }
        context.flushAndSubmit(frame.surface, verify);
    }

    private static String title(int style, boolean paused) {
        return "MuoniumPlayer  ·  共享背景预览  /  " + LABELS[style] + (paused ? "  已暂停" : "")
                + "     ← → 切换    空格 暂停    Esc 退出";
    }

    private static boolean closing(SDL_Event event) {
        return event.type() == SDL_EVENT_QUIT || event.type() == SDL_EVENT_WINDOW_CLOSE_REQUESTED;
    }

    private static void checkPixels(Surface surface, int width, int height, int style) throws IOException {
        try (var pixels = new Bitmap()) {
            if (!pixels.allocN32Pixels(width, height, false) || !surface.readPixels(pixels, 0, 0)) {
                throw new IllegalStateException("GPU readback failed");
            }
            var colors = new HashSet<Integer>();
            for (int y = 0; y < height; y += 9)
                for (int x = 0; x < width; x += 9) colors.add(pixels.getColor(x, y) & 0xffffff);
            if (colors.size() < 8) throw new IllegalStateException("Blank frame: " + LABELS[style]);
            String output = System.getProperty("muonium.preview.frames");
            if (output != null) {
                Path directory = Files.createDirectories(Path.of(output));
                try (Image image = Image.makeFromBitmap(pixels); Data png = EncoderPNG.encode(image)) {
                    Files.write(directory.resolve(LABELS[style] + ".png"), png.getBytes());
                }
            }
            System.out.printf("%s %dx%d distinct samples: %d%n", LABELS[style], width, height, colors.size());
        }
    }
}

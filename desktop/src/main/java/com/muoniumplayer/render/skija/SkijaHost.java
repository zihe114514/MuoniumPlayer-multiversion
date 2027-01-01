package com.muoniumplayer.render.skija;

import com.muoniumplayer.host.PlayerWindow;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.IRect;
import java.util.Objects;

/** Desktop adapter for the shared Skija canvas. All borrowed resources belong to the render thread. */
public final class SkijaHost {
    private static DirectContext context;
    private static PlayerWindow window;
    private static Surface target;
    private static Canvas canvas;
    private static Runnable overlay;
    private static int saved;
    private static Thread owner;
    private SkijaHost() {}

    public static void attach(PlayerWindow host, DirectContext device) {
        if (owner != null) throw new IllegalStateException("Desktop renderer already attached");
        window = Objects.requireNonNull(host);
        context = Objects.requireNonNull(device);
        owner = Thread.currentThread();
        SkijaImages.useRasterTextures(true);
    }

    private static void checkThread() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Canvas thread mismatch");
    }

    public static void target(Surface surface) {
        checkThread();
        if (canvas != null) throw new IllegalStateException("Resize during a frame");
        target = surface;
    }

    public static Canvas beginFrame() {
        checkThread();
        if (target == null || canvas != null) return null;
        canvas = target.getCanvas();
        saved = canvas.save();
        SkijaGfx.beginFrame();
        SkijaClip.resetFrame();
        return canvas;
    }

    public static void endFrame() {
        checkThread();
        if (canvas == null) throw new IllegalStateException("Unbalanced endFrame");
        try {
            Runnable post = overlay;
            overlay = null;
            if (post != null) post.run();
        } finally {
            GlassEdgeBatch.abandonIfOpen();
            SkijaGfx.restoreDepthTo(0);
            SkijaGfx.endFrame();
            SkijaClip.resetFrame();
            canvas.restoreToCount(saved);
            canvas = null;
        }
    }

    public static boolean deferPostCompositeOverlay(Runnable draw) {
        if (canvas == null || overlay != null || draw == null) return false;
        overlay = draw;
        return true;
    }

    static boolean renderOffscreen(Runnable draw) {
        if (canvas != null || context == null || draw == null || owner != Thread.currentThread()) return false;
        context.resetAll();
        try {
            draw.run();
            return true;
        } finally {
            context.resetAll();
        }
    }

    public static Image snapshotContent(IRect bounds) {
        if (!inFrame() || bounds == null || SkijaImages.recordingPortable()
                || bounds.getLeft() < 0 || bounds.getRight() > guiWidth()
                || bounds.getTop() < 0 || bounds.getBottom() > guiHeight()
                || bounds.getRight() <= bounds.getLeft() || bounds.getBottom() <= bounds.getTop()) return null;
        return target.makeImageSnapshot(bounds);
    }

    public static Canvas canvas() { return canvas; }
    public static boolean inFrame() { return canvas != null; }
    public static boolean isDisabled() { return context == null; }
    public static DirectContext context() { return context; }
    public static int guiWidth() { return window == null ? 0 : window.resolution().width(); }
    public static int guiHeight() { return window == null ? 0 : window.resolution().height(); }
    public static double guiScale() { return window == null ? 1 : window.resolution().scale(); }

    /** Copy on the owning thread before handing encoded pixels to an I/O worker. */
    public static byte[] readPng() {
        checkThread();
        try (var pixels = new Bitmap()) {
            if (target == null || !pixels.allocN32Pixels(guiWidth(), guiHeight(), false)
                    || !target.readPixels(pixels, 0, 0)) throw new IllegalStateException("Cannot read UI frame");
            try (Image image = Image.makeFromBitmap(pixels); Data png = EncoderPNG.encode(image)) {
                return png.getBytes();
            }
        }
    }

    public static void detach() {
        checkThread();
        if (inFrame()) endFrame();
        GlassBackdrop.releaseExternalCapture();
        SkijaImages.clear();
        SkijaImages.useRasterTextures(false);
        SkijaGfx.dispose();
        overlay = null;
        target = null;
        window = null;
        context = null;
        owner = null;
    }
}

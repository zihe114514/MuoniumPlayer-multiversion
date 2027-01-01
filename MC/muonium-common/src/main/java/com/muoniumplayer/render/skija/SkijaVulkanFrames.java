package com.muoniumplayer.render.skija;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;

import java.nio.ByteBuffer;
import java.util.function.Consumer;

/** Skia work between the two queue handoffs. The version host owns the image and its barriers. */
public final class SkijaVulkanFrames {
    private SkijaVulkanFrames() {}

    public static void submit(DirectContext context, Surface surface, Consumer<Canvas> draw) {
        var canvas = surface.getCanvas();
        canvas.clear(0);
        // VulkanGpuSurface flips the main texture vertically when blitting to the swapchain.
        canvas.save();
        try {
            canvas.translate(0, surface.getHeight());
            canvas.scale(1, -1);
            draw.accept(canvas);
        } finally {
            canvas.restore();
        }
        context.flush(surface);
        if (!context.submit(false)) throw new IllegalStateException("Skia Vulkan submit failed");
    }

    public static final int PROBE_Y = 24;
    public static final int ROW_BYTES = 48 * 4;

    public static int marker(int frame) {
        // Unique color per frame catches stale frames. Off-centre samples detect a vertical flip.
        return 0xff000000 | (frame * 73 & 255) << 16 | (frame * 37 & 255) << 8 | frame;
    }

    public static void drawMarker(Canvas canvas, int marker) {
        try (var paint = new Paint()) {
            canvas.drawRect(Rect.makeXYWH(8, PROBE_Y - 8, 16, 16), paint.setColor(marker));
            canvas.drawRect(Rect.makeXYWH(24, PROBE_Y - 8, 16, 16), paint.setColor(0x80ff0000));
        }
    }

    /** Compare opaque, half-transparent and untouched spans of a single RGBA8 row. */
    public static int verify(ByteBuffer pixels, int frame, int marker) {
        int mismatches = 0;
        for (int x = 0; x < 48; x++) {
            for (int channel = 0; channel < 3; channel++) {
                int offset = 4 * x + channel;
                int before = pixels.get(offset) & 255;
                int after = pixels.get(ROW_BYTES + offset) & 255;
                int expected = x < 16 ? marker >>> (16 - channel * 8) & 255
                        : x < 32 ? (channel == 0 ? 128 : 0) + Math.round(before * 127f / 255f) : before;
                if (Math.abs(after - expected) > 1) {
                    if (mismatches++ == 0) System.err.println("[Muonium/VulkanProbe] frame=" + frame + " x=" + x
                            + " channel=" + channel + " before=" + before + " expected=" + expected + " actual=" + after);
                }
            }
        }
        return mismatches;
    }
}

package com.muoniumplayer.core.rendering.font;

import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.TextBlob;
import io.github.humbleui.types.Rect;

import java.util.IdentityHashMap;

/** Render-thread coverage for short labels while the player changes scale. */
public final class MotionTextMasks {
    private static final int MAX_PIXELS = 2 * 1024 * 1024;
    private static final int MAX_ENTRIES = 128;
    private static final int MAX_BUILDS_PER_FRAME = 16;
    private static final IdentityHashMap<TextBlob, Mask> MASKS = new IdentityHashMap<>();
    private static Canvas target;
    private static float scale;
    private static int pixels, remaining;
    private static boolean unavailable;

    private MotionTextMasks() {}

    public static void begin(Canvas canvas, double pixelsPerUnit) {
        if (canvas == null || !(pixelsPerUnit > 0 && pixelsPerUnit <= 6) || unavailable) return;
        if (scale != (float) pixelsPerUnit) clear();
        scale = (float) pixelsPerUnit;
        target = canvas;
        // The first visible frame also builds icons and attaches controls.
        remaining = MASKS.isEmpty() ? 4 : MAX_BUILDS_PER_FRAME;
    }

    public static void end() {
        target = null;
    }

    public static void clear() {
        end();
        for (Mask mask : MASKS.values()) mask.image.close();
        MASKS.clear();
        pixels = 0;
        unavailable = false;
    }

    /** Called by the layout owner on eviction, font changes and shutdown. */
    static void discard(TextBlob blob) {
        Mask mask = MASKS.remove(blob);
        if (mask != null) {
            pixels -= (int) (mask.source.getWidth() * mask.source.getHeight());
            mask.image.close();
        }
    }

    static boolean draw(Canvas canvas, TextBlob blob, String text, double x, double y, int argb) {
        if (canvas != target || SkijaGfx.blendMode() != BlendMode.SRC_OVER) return false;
        if ((argb >>> 24) == 0) return true;
        // Skia adjusts glyph edge coverage for foreground luminance, even on an A8 surface.
        int rgb = argb | 0xFF000000;
        Mask mask = MASKS.get(blob);
        if (mask != null && mask.rgb != rgb) {
            discard(blob);
            mask = null;
        }
        if (mask == null) {
            if (remaining == 0 || MASKS.size() >= MAX_ENTRIES || !plainLabel(text)) return false;
            try {
                mask = rasterize(blob, rgb);
            } catch (RuntimeException failure) {
                clear();
                unavailable = true;
                System.err.println("[MuoniumPlayer] Motion text unavailable: " + failure);
                return false;
            }
            if (mask == null) return false;
            MASKS.put(blob, mask);
            --remaining;
        }
        mask.draw(canvas, (float) x, (float) y, argb);
        return true;
    }

    private static boolean plainLabel(String text) {
        if (text.length() > 96) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isSurrogate(c) || c == '\n' || c == '\uFE0F' || c == '\u200D'
                    || Character.getType(c) == Character.OTHER_SYMBOL) return false;
        }
        return true;
    }

    private static Mask rasterize(TextBlob blob, int rgb) {
        Rect bounds = blob.getBounds();
        int left = (int) Math.floor(bounds.getLeft() * scale) - 2;
        int top = (int) Math.floor(bounds.getTop() * scale) - 2;
        int width = (int) Math.ceil(bounds.getRight() * scale) + 2 - left;
        int height = (int) Math.ceil(bounds.getBottom() * scale) + 2 - top;
        if (width <= 0 || height <= 0 || width > 1024 || height > 192
                || pixels + width * height > MAX_PIXELS) return null;
        try (Surface surface = Surface.makeRaster(ImageInfo.makeA8(width, height))) {
            surface.getCanvas().clear(0).translate(-left, -top).scale(scale, scale)
                    .drawTextBlob(blob, 0, 0, SkijaGfx.fill(rgb));
            Image image = surface.makeImageSnapshot();
            if (image == null) return null;
            pixels += width * height;
            return new Mask(image, rgb, left, top, width, height);
        }
    }

    private static final class Mask {
        final Image image;
        final int rgb;
        final Rect source;
        final float left, top, width, height;
        Rect destination;

        Mask(Image image, int rgb, int left, int top, int width, int height) {
            this.image = image;
            this.rgb = rgb;
            this.source = Rect.makeXYWH(0, 0, width, height);
            this.left = left / scale;
            this.top = top / scale;
            this.width = width / scale;
            this.height = height / scale;
        }

        void draw(Canvas canvas, float x, float y, int argb) {
            // Most labels stand still in layout coordinates while the outer canvas moves.
            if (destination == null || destination.getLeft() != x + left || destination.getTop() != y + top) {
                destination = Rect.makeXYWH(x + left, y + top, width, height);
            }
            canvas.drawImageRect(image, source, destination, SamplingMode.LINEAR, SkijaGfx.fill(argb), true);
        }
    }
}

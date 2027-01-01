package com.muoniumplayer.core.lyrics3d;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Pixmap;

import java.lang.ref.Reference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** CPU bitmap conversion. Native views belong to the caller and never escape the current operation. */
public final class LyricBitmap {
    private LyricBitmap() {}

    private static ByteBuffer pixels(Bitmap bitmap, Pixmap view, int width) {
        if (view != null && view.getRowBytes() == width * 4) {
            try {
                return view.getBuffer();
            } catch (IllegalArgumentException unsupported) {
                // Skija BufferUtil cannot wrap native memory on every JVM.
            }
        }
        return ByteBuffer.wrap(bitmap.readPixels());
    }

    static float[] coverage(Bitmap bitmap, int width, int height) {
        try (Pixmap view = bitmap.peekPixels()) {
            ByteBuffer src = pixels(bitmap, view, width);
            float[] mask = new float[width * height];
            for (int i = 0; i < mask.length; i++) mask[i] = (src.get(i * 4 + 3) & 255) / 255f;
            return mask;
        } finally {
            Reference.reachabilityFence(bitmap);
        }
    }

    /** Convert once into the tightly packed RGBA upload image, then mirror just its rows. */
    public static void writeCell(ByteBuffer page, int stride, int x, int y, int w, int h,
                                 ByteBuffer cell, int[] argb) {
        var dst = page.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        var src = cell.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        long count = (long) w * h;
        if (w <= 0 || h <= 0 || stride < w || x < 0 || x > stride - w || y < 0
                || y > dst.limit() / stride - h || count != src.limit() || count > argb.length) {
            throw new IllegalArgumentException("Invalid glyph atlas cell: " + w + "x" + h);
        }
        for (int i = 0; i < (int) count; i++) {
            int color = argb[i];
            src.put(i, (color & 0xFF00FF00) | ((color & 0xFF) << 16) | ((color >>> 16) & 0xFF));
        }
        for (int row = 0; row < h; row++) {
            dst.put((y + row) * stride + x, src, row * w, w);
        }
    }

    static int[] atlas(Bitmap bitmap, int width, int height) {
        return atlas(bitmap, width, height, new int[width * height]);
    }

    static int[] atlas(Bitmap bitmap, int width, int height, int[] out) {
        if (out.length != width * height) throw new IllegalArgumentException("Wrong glyph buffer size");
        try (Pixmap view = bitmap.peekPixels()) {
            pixels(bitmap, view, width).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(out);
        } finally {
            Reference.reachabilityFence(bitmap);
        }
        for (int row = 0; row < out.length; row += width) {
            int end = row + width;
            // Premultiplied white is A:A:A:A. Check the actual samples, even for a tinted font
            // with a color fallback. A nonempty white row extends white into every transparent texel.
            int any = 0, different = 0;
            for (int i = row; i < end; i++) {
                int c = out[i];
                any |= c;
                different |= c ^ (c >>> 8);
            }
            if (any == 0) continue;
            if ((different & 0xffffff) == 0) {
                for (int i = row; i < end; i++) out[i] |= 0xffffff;
            } else {
                straighten(out, row, end, false);
                extendRow(out, row, end);
            }
        }
        return out;
    }

    /** Prefer the visible sample on the left. Only backfill zeros when the left color was black or absent. */
    static void extendRow(int[] pixels, int start, int end) {
        int left = 0;
        for (int i = start; i < end; i++) {
            if ((pixels[i] >>> 24) != 0) {
                int rgb = pixels[i] & 0xffffff;
                if (left == 0 && rgb != 0) {
                    for (int k = start; k < i; k++) if (pixels[k] == 0) pixels[k] = rgb;
                }
                left = rgb;
                start = i + 1;
            } else if (left != 0) {
                pixels[i] = left;
            }
        }
    }

    /** Return a full, zero-initialized image. Only pixels inside the conservative stroke bounds need conversion. */
    static int[] straight(Bitmap bitmap, int width, int height, boolean abgr, int x0, int y0, int x1, int y1) {
        int[] out = new int[width * height];
        if (x0 >= x1 || y0 >= y1) return out;
        try (Pixmap view = bitmap.peekPixels()) {
            var src = pixels(bitmap, view, width).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            for (int y = y0; y < y1; y++) {
                int start = y * width + x0, end = y * width + x1;
                src.get(start, out, start, end - start);
                straighten(out, start, end, abgr);
            }
            return out;
        } finally {
            Reference.reachabilityFence(bitmap);
        }
    }

    private static void straighten(int[] out, int start, int end, boolean abgr) {
        for (int i = start; i < end; i++) {
            int color = out[i];
            if (color == 0) continue;
            int a = color >>> 24;
            if (!abgr && a == 255) continue;
            int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255;
            if (a != 0 && a != 255) {
                b = Math.min(255, (b * 255 + a / 2) / a);
                g = Math.min(255, (g * 255 + a / 2) / a);
                r = Math.min(255, (r * 255 + a / 2) / a);
            }
            out[i] = abgr ? (a << 24) | (b << 16) | (g << 8) | r
                    : (a << 24) | (r << 16) | (g << 8) | b;
        }
    }
}

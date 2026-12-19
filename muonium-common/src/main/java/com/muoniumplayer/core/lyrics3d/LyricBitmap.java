package com.muoniumplayer.core.lyrics3d;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Pixmap;

import java.lang.ref.Reference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Render-thread readback of CPU N32 premultiplied bitmaps. No borrowed view escapes the bitmap. */
final class LyricBitmap {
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

    /** Return a full, zero-initialized image. Only pixels inside the conservative stroke bounds need conversion. */
    static int[] straight(Bitmap bitmap, int width, int height, boolean abgr, int x0, int y0, int x1, int y1) {
        int[] out = new int[width * height];
        if (x0 >= x1 || y0 >= y1) return out;
        try (Pixmap view = bitmap.peekPixels()) {
            var src = pixels(bitmap, view, width).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            for (int y = y0; y < y1; y++) {
                int start = y * width + x0, end = y * width + x1;
                src.get(start, out, start, end - start);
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
            return out;
        } finally {
            Reference.reachabilityFence(bitmap);
        }
    }
}

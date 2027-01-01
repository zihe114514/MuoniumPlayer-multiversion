package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.Test;

import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HuiguangMaskTest {
    @Test
    void textureStartupIsStaggeredAndResetsForTheNextWindow() {
        var warmup = new HuiguangMask.Warmup();
        long gap = 40_000_000L;
        assertNull(warmup.next(0));
        assertNull(warmup.next(gap - 1));
        assertEquals(HuiguangMask.HALO, warmup.next(gap));
        assertEquals(HuiguangMask.STREAK, warmup.next(10 * gap));
        assertNull(warmup.next(10 * gap), "a long frame must not trigger a burst of uploads");
        assertEquals(HuiguangMask.RING, warmup.next(11 * gap));
        assertEquals(HuiguangMask.STAR, warmup.next(12 * gap));
        warmup.reset();
        assertNull(warmup.next(12 * gap));
        assertEquals(HuiguangMask.HALO, warmup.next(13 * gap));
    }

    @Test
    void fullResolutionSpritesMatchTheOriginalPerPixelFormulas() {
        // Row-major alpha bytes from the original 26.3 WorldBillboard generators.
        verify(HuiguangMask.HALO, 128, 128, 0xd40992f4L);
        verify(HuiguangMask.RING, 128, 128, 0x8356eb4fL);
        verify(HuiguangMask.STAR, 256, 256, 0x97d028f3L);
        verify(HuiguangMask.STREAK, 128, 32, 0x6cc36f94L);
    }

    private static void verify(HuiguangMask mask, int width, int height, long expected) {
        assertEquals(width, mask.width);
        assertEquals(height, mask.height);
        int[] pixels = new int[width * height];
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) mask.prepare();
            java.util.Arrays.fill(pixels, 0);
            mask.writeTo((x, y, color) -> pixels[y * width + x] = color);
            CRC32 crc = new CRC32();
            for (int pixel : pixels) {
                assertEquals(0xffffff, pixel & 0xffffff);
                crc.update(pixel >>> 24);
            }
            assertEquals(expected, crc.getValue(), mask.name());
        }
    }
}

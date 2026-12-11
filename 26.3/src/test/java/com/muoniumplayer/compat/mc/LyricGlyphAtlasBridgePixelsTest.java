package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.NativeImage;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class LyricGlyphAtlasBridgePixelsTest {
    @Test
    void bulkRowsPreserveOffsetsAndPixelWords() {
        try (NativeImage actual = new NativeImage(8, 4, true);
             NativeImage expected = new NativeImage(8, 4, true)) {
            int sentinel = 0xA0402010;
            for (int row = 0; row < 4; row++) {
                for (int col = 0; col < 8; col++) {
                    actual.setPixelABGR(col, row, sentinel);
                    expected.setPixelABGR(col, row, sentinel);
                }
            }
            int[] pixels = {0x80402010, 0xFFFFFFFF, 0, 0xFF112233, 0x00010203, 0x400080FF};
            LyricGlyphAtlasBridge.writePagePixels(actual, 2, 1, 3, 2, pixels);
            for (int row = 0; row < 2; row++) {
                for (int col = 0; col < 3; col++) {
                    expected.setPixelABGR(2 + col, 1 + row, pixels[row * 3 + col]);
                }
            }
            assertArrayEquals(expected.getPixelsABGR(), actual.getPixelsABGR());
            ByteBuffer bytes = actual.getPixelBytes();
            int offset = (1 * 8 + 2) * 4;
            assertEquals(0x10, bytes.get(offset) & 255);
            assertEquals(0x20, bytes.get(offset + 1) & 255);
            assertEquals(0x40, bytes.get(offset + 2) & 255);
            assertEquals(0x80, bytes.get(offset + 3) & 255);
            assertEquals(sentinel, actual.getPixelsABGR()[0]);
        }
    }

    @Test
    void invalidRectanglesDoNotTouchThePage() {
        try (NativeImage image = new NativeImage(8, 4, true)) {
            int[] before = image.getPixelsABGR();
            int[] pixels = new int[64];
            Arrays.fill(pixels, 0xFFFFFFFF);
            assertThrows(IllegalArgumentException.class,
                    () -> LyricGlyphAtlasBridge.writePagePixels(image, 6, 0, 3, 1, pixels));
            assertThrows(IllegalArgumentException.class,
                    () -> LyricGlyphAtlasBridge.writePagePixels(image, 0, 0, 3, 2, new int[5]));
            assertArrayEquals(before, image.getPixelsABGR());
        }
    }
}

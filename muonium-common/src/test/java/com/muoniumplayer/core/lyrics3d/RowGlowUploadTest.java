package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RowGlowUploadTest {
    @Test void resolvesAllFourCornersWithTheCorrectStrideAndAbgrOrder() {
        int[] raster = {
                0xFFFF0000, 0x00FF00FF, 0, 0xFF0000FF,
                0, 0, 0, 0,
                0, 0, 0, 0,
                0xFF00FF00, 0, 0, 0xFF123456
        };
        assertArrayEquals(new int[]{0x400000FF, 0x40FF0000, 0x4000FF00, 0x40563412},
                RowGlowSprite.resolveUpload(raster, 4, 4));
    }

    @Test void transparentPixelsCannotTintOrDarkenTheEdge() {
        int[] raster = {0x80FF0000, 0x400000FF, 0x0000FF00, 0};
        assertArrayEquals(new int[]{0x305500AA}, RowGlowSprite.resolveUpload(raster, 2, 2));
        assertArrayEquals(new int[]{0}, RowGlowSprite.resolveUpload(new int[4], 2, 2));
        assertThrows(IllegalArgumentException.class, () -> RowGlowSprite.resolveUpload(new int[6], 3, 2));
        assertThrows(IllegalArgumentException.class, () -> RowGlowSprite.resolveUpload(new int[3], 2, 2));
    }
}

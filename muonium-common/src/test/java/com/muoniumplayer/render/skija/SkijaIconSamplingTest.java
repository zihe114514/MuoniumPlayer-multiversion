package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SkijaIconSamplingTest {
    @Test
    void smallIconSamplesEntireUploadedRaster() {
        int id = SkijaImages.newRasterHandle();
        boolean previous = SkijaImages.recordingPortable();
        try {
            SkijaImages.recordPortable(true);
            SkijaImages.uploadArgb(id, 128, 96, new int[128 * 96]);
            var image = SkijaImages.wrap(id, 22, 22);
            assertNotNull(image);
            var full = SkijaImages.source(image, 0, 0, 1, 1);
            assertEquals(128f, full.rect.getRight());
            assertEquals(96f, full.rect.getBottom());
            var flipped = SkijaImages.source(image, 1, .25, .5, 1);
            assertTrue(flipped.flipX);
            assertEquals(64f, flipped.rect.getLeft());
            assertEquals(24f, flipped.rect.getTop());
        } finally {
            SkijaImages.recordPortable(previous);
            SkijaImages.deleteRaster(id);
        }
    }
}

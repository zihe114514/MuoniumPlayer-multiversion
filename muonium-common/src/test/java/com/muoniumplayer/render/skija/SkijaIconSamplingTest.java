package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.*;

class SkijaIconSamplingTest {
    @Test
    void samplingUsesRasterDimensionsAndPreservesFlips() {
        var full = SkijaImages.source(0, 0, 1, 1, 128, 96);
        assertEquals(128f, full.rect.getRight());
        assertEquals(96f, full.rect.getBottom());
        var flipped = SkijaImages.source(1, .25, .5, 1, 128, 96);
        assertTrue(flipped.flipX);
        assertFalse(flipped.flipY);
        assertEquals(64f, flipped.rect.getLeft());
        assertEquals(24f, flipped.rect.getTop());
    }

    @Test
    @DisabledIfSystemProperty(named = "muonium.ci.skipSkijaNative", matches = "true")
    void smallIconSamplesEntireUploadedRaster() {
        assertTrue(SkijaNatives.ensureLoaded(), SkijaNatives::failure);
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

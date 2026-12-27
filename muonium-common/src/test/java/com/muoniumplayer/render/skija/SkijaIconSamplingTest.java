package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.*;

class SkijaIconSamplingTest {
    @Test
    @DisabledIfSystemProperty(named = "muonium.ci.skipSkijaNative", matches = "true")
    void switchKeepsVisiblePixelsAndRejectsStaleTextureNames() {
        assertTrue(SkijaNatives.ensureLoaded(), SkijaNatives::failure);
        int id = SkijaImages.newRasterHandle();
        boolean portable = SkijaImages.recordingPortable();
        boolean mirror = SkijaImages.mirrorsUploads();
        boolean cache = SkijaImages.switchCache(true);
        try (var surface = io.github.humbleui.skija.Surface.makeRasterN32Premul(2, 1);
             var bitmap = new io.github.humbleui.skija.Bitmap()) {
            assertTrue(bitmap.allocN32Pixels(2, 1));
            SkijaImages.mirrorUploads(false);
            SkijaImages.rememberSize(id, 2, 1);
            SkijaImages.transferForSwitch(id, 2, 1, new int[]{0xff123456, 0xffabcdef});
            SkijaImages.mirrorUploads(true);
            SkijaImages.recordPortable(true);
            var first = SkijaImages.wrap(id);
            assertNotNull(first);
            surface.getCanvas().drawImage(first, 0, 0);
            assertTrue(surface.readPixels(bitmap, 0, 0));
            assertEquals(0xff123456, bitmap.getColor(0, 0));
            assertEquals(0xffabcdef, bitmap.getColor(1, 0));
            SkijaImages.suspendMirrors();
            SkijaImages.mirrorUploads(true);
            assertSame(first, SkijaImages.wrap(id));
            SkijaImages.suspendMirrors();
            SkijaImages.invalidate(id);
            assertTrue(first.isClosed());
            SkijaImages.transferForSwitch(id, 2, 1, new int[]{0xff00ffff, 0xff00ff00});
            SkijaImages.mirrorUploads(true);
            surface.getCanvas().drawImage(SkijaImages.wrap(id), 0, 0);
            assertTrue(surface.readPixels(bitmap, 0, 0));
            assertEquals(0xff00ffff, bitmap.getColor(0, 0));
            var second = SkijaImages.wrap(id);
            SkijaImages.rememberSize(id, 8, 1);
            assertTrue(second.isClosed());
        } finally {
            SkijaImages.deleteRaster(id);
            SkijaImages.switchCache(cache);
            SkijaImages.mirrorUploads(mirror);
            SkijaImages.recordPortable(portable);
        }
    }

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

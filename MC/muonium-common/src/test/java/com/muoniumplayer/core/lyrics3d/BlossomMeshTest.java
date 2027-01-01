package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class BlossomMeshTest {
    private static Image mask(int w, int h) {
        try (Bitmap bitmap = new Bitmap()) {
            assertTrue(bitmap.allocPixels(ImageInfo.makeA8(w, h)));
            try (Canvas canvas = new Canvas(bitmap)) {
                canvas.clear(0x80ffffff);
            }
            bitmap.setImmutable();
            return Image.makeRasterFromBitmap(bitmap);
        }
    }

    @Test void aDiscardedFrameDoesNotPublishItsSlotsAndVisibleMasksCannotBeEvicted() {
        assertTrue(SkijaNatives.ensureLoaded());
        var list = new LyricDrawList();
        var mesh = new BlossomMesh(list, 1, 2);
        try (Image small = mask(67, 93); Image large = mask(144, 186)) {
            Rect a = Rect.makeWH(67, 93), b = Rect.makeWH(144, 186);
            var glyph = new BlossomMasks.Mask(small, a, a, 67, 93, 6);
            var outline = new BlossomMasks.Mask(large, b, b, 144, 186, 10);
            mesh.begin();
            assertNotNull(mesh.stage('A', glyph));
            assertTrue(mesh.hasUploads());
            mesh.begin();
            assertFalse(mesh.hasUploads());
            assertNotNull(mesh.stage('A', glyph));
            assertTrue(mesh.hasUploads());
            assertNotNull(mesh.stage('A', glyph));
            for (int i = 0; i < 12; i++) assertNotNull(mesh.stage(65536 + i, outline));
            assertNull(mesh.stage(65536 + 12, outline));
            Set<Integer> offsets = new HashSet<>();
            mesh.upload((x, y, width, height, pixels) -> {
                assertTrue(x >= 0 && x + width <= BlossomMesh.WIDTH && y >= 0 && y + height <= BlossomMesh.HEIGHT);
                assertEquals(width * height, pixels.remaining());
                assertEquals(128, pixels.get(0) & 255);
                assertTrue(offsets.add(y * BlossomMesh.WIDTH + x));
            });
            assertEquals(13, offsets.size());
            assertFalse(mesh.hasUploads());
            mesh.begin();
            assertNotNull(mesh.stage('A', glyph));
            assertNotNull(mesh.stage(65536, outline));
            assertFalse(mesh.hasUploads());
            assertNotNull(mesh.stage(65536 + 12, outline));
            mesh.upload((x, y, width, height, pixels) -> {
                assertTrue(offsets.contains(y * BlossomMesh.WIDTH + x));
                assertNotEquals(0, x);
            });
            assertNotNull(mesh.stage(65536, outline));
            assertFalse(mesh.hasUploads());
        }
    }
}

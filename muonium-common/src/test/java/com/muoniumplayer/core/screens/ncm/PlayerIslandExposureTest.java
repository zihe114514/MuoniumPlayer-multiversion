package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class PlayerIslandExposureTest {
    @Test void movingSideSoftensAndInteriorRemainsUntouched() {
        assertTrue(SkijaNatives.ensureLoaded());
        var frame = new PlayerIslandMotion.Sample();
        frame.x = frame.y = 24;
        frame.width = 160;
        frame.height = 80;
        frame.radius = 12;
        frame.timeMillis = 100;
        try (Surface surface = Surface.makeRasterN32Premul(208, 128); Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(208, 128));
            var canvas = surface.getCanvas();
            canvas.clear(0);
            int saved = canvas.getSaveCount();
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                assertEquals(0f, PlayerIslandExposure.draw(frame, -1));
                // 仅左边运动，右边速度由平移和拉伸精确抵消。
                frame.velocityX = -3000;
                frame.velocityWidth = 3000;
                assertTrue(PlayerIslandExposure.draw(frame, -1) > .95f);
                assertEquals(saved, canvas.getSaveCount());
            }));
            assertTrue(surface.readPixels(pixels, 0, 0));
            int near = pixels.getColor(23, 64) >>> 24;
            int far = pixels.getColor(18, 64) >>> 24;
            assertTrue(near > far && far > 0);
            assertTrue((pixels.getColor(184, 64) >>> 24) < near / 10);
            assertEquals(0, pixels.getColor(4, 64));
            assertEquals(0, pixels.getColor(25, 64));
            assertEquals(0, pixels.getColor(104, 64));
        }
    }
}

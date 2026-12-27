package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaNatives;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CompositionPlaybackTest {
    private static final int RED = 0xffff0000, BLUE = 0xff0000ff, GREEN = 0xff00ff00;

    @Test void clockBoundsAndPauseSeek() {
        var clock = new CompositionPlayback.Clock(10, 400, 2000, 1.5);
        assertEquals(400d, clock.at(0));
        assertEquals(550d, clock.at(100_000_010L));
        assertEquals(1150d, clock.at(800_000_010L));
        assertFalse(clock.advancing(500_000_010L));
        var paused = CompositionPlayback.clock(new PlaybackSnapshot(4, 23, 900, 2000, false, null, null), 900);
        assertFalse(paused.advancing(paused.sampled()));
        assertEquals(900d, paused.at(paused.sampled() + 100_000_000));
        var seek = new CompositionPlayback.Clock(100, 25, 300, 1);
        assertEquals(25d, seek.at(100));
        assertEquals(1d, seek.fraction(300_000_100));
        assertFalse(seek.advancing(300_000_100));
        var reset = new CompositionPlayback.Clock(1, 0, 0, 1);
        assertEquals(0d, reset.fraction(100_000_001));
    }

    @Test void exactWordTimingAndHover() {
        var clock = new CompositionPlayback.Clock(0, 0, 2000, 1);
        var row = new CompositionLyrics.Row(clock, List.of(
                new CompositionLyrics.Span(10, 100, 2, 20),
                new CompositionLyrics.Span(150, 250, 20, 60)),
                null, -20, 90, 10, 0, RED, BLUE, true, null);
        assertEquals(-20d, row.front(9));
        assertEquals(11d, row.front(55));
        assertEquals(20d, row.front(130));
        assertEquals(40d, row.front(200));
        assertEquals(90d, row.front(250));
        var bar = new CompositionPlayback.Bar(clock, 0, 4, 100, 5, 0, RED, BLUE, 2, 6, 0, true);
        assertEquals(0d, bar.hoverAt(0));
        assertTrue(bar.hoverAt(50_000_000L) > .5);
        assertEquals(1d, bar.hoverAt(150_000_000L));
    }

    private static void requireNative() {
        assumeTrue(System.getenv("MUONIUM_DX12_NATIVE") != null, "Win64 Skija integration");
        assertTrue(SkijaNatives.ensureLoaded(), SkijaNatives.failure());
    }

    @Test void immediateHostLayersAreReportedUntilTheFrameEnds() {
        requireNative();
        try (DxCapture capture = new DxCapture(true);
             Surface out = Surface.makeRasterN32Premul(32, 16);
             Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(32, 16));
            capture.begin(out.getCanvas(), 32, 16, false, true).clear(GREEN);
            assertTrue(capture.finish());
            assertFalse(capture.drewOnHost());
            assertEquals(DxCapture.MAIN, capture.available(DxCapture.MAIN));
            capture.begin(out.getCanvas(), 32, 16, false, false);
            assertFalse(capture.finish());
            assertTrue(capture.drewOnHost());
            assertEquals(0, capture.available(DxCapture.MAIN));
            assertTrue(out.readPixels(pixels, 0, 0));
            assertEquals(GREEN, pixels.getColor(4, 4));
            capture.endPresent();
            assertFalse(capture.drewOnHost());
            capture.begin(out.getCanvas(), 32, 16, true, true).clear(RED);
            capture.pinToGl();
            assertFalse(capture.finish());
            assertTrue(capture.drewOnHost());
            assertTrue(out.readPixels(pixels, 0, 0));
            assertEquals(RED, pixels.getColor(4, 4));
            capture.endPresent();
            assertFalse(capture.drewOnHost());
        }
    }

    @Test void emptyDrawsAndRedrawsRetainTheRightLayer() {
        requireNative();
        try (DxCapture capture = new DxCapture(true);
             Surface out = Surface.makeRasterN32Premul(128, 48);
             Paint paint = new Paint();
             Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(128, 48));
            var hud = capture.begin(out.getCanvas(), 128, 48, true, true);
            hud.save();
            hud.scale(2, 2);
            hud.restore();
            assertTrue(capture.finish());
            assertEquals(0, capture.visible(DxCapture.HUD));
            capture.begin(out.getCanvas(), 128, 48, true, true).clear(GREEN);
            assertTrue(capture.finish());
            capture.begin(out.getCanvas(), 128, 48, false, true).clear(RED);
            assertTrue(capture.finish());
            capture.begin(out.getCanvas(), 128, 48, false, true)
                    .drawRect(Rect.makeWH(24, 24), paint.setColor(BLUE));
            assertTrue(capture.finish());
            try (var old = capture.acquire(DxCapture.MAIN, DxCapture.MAIN)) {
                capture.endPresent();
                assertEquals(DxCapture.HUD, capture.visible(DxCapture.HUD));
                capture.replay(DxCapture.HUD, out, null);
                assertTrue(out.readPixels(pixels, 0, 0));
                assertEquals(GREEN, pixels.getColor(54, 10));
                assertFalse(old.draw(out.getCanvas(), paint, 0));
                assertTrue(out.readPixels(pixels, 0, 0));
                assertEquals(RED, pixels.getColor(54, 10));
                assertEquals(BLUE, pixels.getColor(10, 10));
            }
        }
    }

    @Test void splittingPreservesClipsStackAndMenuOrder() {
        requireNative();
        try (DxCapture capture = new DxCapture(true);
             Surface out = Surface.makeRasterN32Premul(128, 48);
             Paint paint = new Paint();
             Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(128, 48));
            var c = (CompositionCanvas) capture.begin(out.getCanvas(), 128, 48, true, true);
            c.clear(BLUE);
            c.save();
            c.translate(8, 4);
            c.clipRect(Rect.makeXYWH(0, 0, 52, 18));
            int nested = c.save();
            c.scale(2, 2);
            var clock = new CompositionPlayback.Clock(0, 0, 500, 1);
            c.insert(new CompositionPlayback.Bar(clock, 0, 5, 50, 10, 0, RED, 0, 0, 0, 0, false));
            assertEquals(3, c.getSaveCount());
            c.restoreToCount(nested);
            c.drawRect(Rect.makeXYWH(5, 0, 5, 18), paint.setColor(GREEN));
            int layer = c.saveLayer(Rect.makeWH(20, 20), null);
            assertFalse(c.supported());
            c.restoreToCount(layer);
            assertTrue(c.supported());
            c.restore();
            c.drawRect(Rect.makeXYWH(92, 4, 8, 10), paint.setColor(GREEN));
            assertTrue(capture.finish());
            try (var scene = capture.acquire(DxCapture.HUD, DxCapture.HUD)) {
                capture.clearHud();
                assertTrue(scene.draw(out.getCanvas(), paint, 100_000_000));
                assertTrue(out.readPixels(pixels, 0, 0));
                assertEquals(RED, pixels.getColor(9, 8));
                assertEquals(GREEN, pixels.getColor(15, 8));
                assertEquals(BLUE, pixels.getColor(40, 8));
                assertFalse(scene.draw(out.getCanvas(), paint, 600_000_000));
                assertTrue(out.readPixels(pixels, 0, 0));
                assertEquals(RED, pixels.getColor(40, 8));
                assertEquals(BLUE, pixels.getColor(62, 8));
                assertEquals(BLUE, pixels.getColor(40, 23));
                assertEquals(GREEN, pixels.getColor(95, 8));
                assertEquals(1, out.getCanvas().getSaveCount());
            }
        }
    }

    @Test void sealedInkMovesWithoutAnotherFontCall() {
        requireNative();
        Rect bounds = Rect.makeWH(100, 20);
        int[] records = {0};
        try (Surface target = Surface.makeRasterN32Premul(100, 20);
             Paint brush = new Paint(); Bitmap bitmap = new Bitmap();
             var row = new CompositionLyrics.Row(new CompositionPlayback.Clock(0, 0, 1000, 1),
                     List.of(new CompositionLyrics.Span(0, 500, 0, 100)), bounds, -20, 105, 5, 0,
                     GREEN, RED, true, SkijaGfx.recordLocal(bounds, () -> {
                         records[0]++;
                         SkijaGfx.canvas().drawRect(Rect.makeXYWH(5, 2, 90, 15), brush.setColor(-1));
                     }))) {
            assertTrue(bitmap.allocN32Pixels(100, 20));
            target.getCanvas().clear(0);
            assertTrue(row.draw(target.getCanvas(), brush, 100_000_000));
            assertTrue(target.readPixels(bitmap, 0, 0));
            assertEquals(RED, bitmap.getColor(45, 8));
            assertEquals(GREEN, bitmap.getColor(8, 8));
            assertTrue(row.draw(target.getCanvas(), brush, 300_000_000));
            assertTrue(target.readPixels(bitmap, 0, 0));
            assertEquals(GREEN, bitmap.getColor(45, 8));
            assertEquals(0, bitmap.getColor(2, 8));
            assertEquals(1, records[0]);
        }
    }
}

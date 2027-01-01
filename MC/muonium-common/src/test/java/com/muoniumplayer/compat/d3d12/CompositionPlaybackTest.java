package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.render.skija.SkijaText;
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

    @Test void islandForegroundReplaysAroundALiveClippedLensAtDeviceScale() {
        requireNative();
        try (IslandReplay replay = new IslandReplay();
             Surface surface = Surface.makeRasterN32Premul(80, 48);
             Paint paint = new Paint(); Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(80, 48));
            int[] tint = {RED};
            int[] invocations = new int[2];
            var out = surface.getCanvas();
            out.scale(2, 2);
            Runnable foreground = () -> {
                invocations[0]++;
                var layer = SkijaGfx.canvas();
                assertNotSame(out, layer);
                int base = layer.save();
                layer.translate(3, 2);
                layer.drawRect(Rect.makeWH(30, 15), paint.setColor(GREEN));
                layer.clipRect(Rect.makeWH(20, 12));
                assertTrue(IslandReplay.defer((canvas, brush, now) -> {
                    assertSame(out, canvas);
                    assertSame(out, SkijaGfx.canvas());
                    invocations[1]++;
                    canvas.drawRect(Rect.makeWH(28, 14), brush.setColor(tint[0]));
                    return true;
                }));
                layer.drawRect(Rect.makeXYWH(2, 2, 5, 4), paint.setColor(BLUE));
                layer.restoreToCount(base);
            };
            assertTrue(SkijaGfx.renderTo(out, () -> {
                for (int i = 0; i < 2; ++i) {
                    out.clear(0);
                    tint[0] = i == 0 ? RED : BLUE;
                    if (i == 0) replay.update(out, 80, 48, 2, 6, foreground);
                    else replay.replay(out);
                    assertTrue(replay.matches(80, 48, 2, 6));
                    assertFalse(replay.matches(80, 48, 2, 8));
                    assertFalse(replay.matches(80, 48, 3, 6));
                    assertFalse(replay.matches(80, 50, 2, 6));
                    assertSame(out, SkijaGfx.canvas());
                    assertTrue(surface.readPixels(pixels, 0, 0));
                    assertEquals(0, pixels.getColor(5, 8));
                    assertEquals(BLUE, pixels.getColor(12, 10));
                    assertEquals(tint[0], pixels.getColor(40, 19));
                    assertEquals(GREEN, pixels.getColor(49, 19));
                    assertEquals(1, out.getSaveCount());
                }
                assertArrayEquals(new int[]{1, 2}, invocations);
                replay.update(out, 80, 48, 2, 6, () -> {
                    foreground.run();
                    IslandReplay.borrowedTexture();
                });
                assertFalse(replay.matches(80, 48, 2, 6));
                assertArrayEquals(new int[]{2, 3}, invocations);
                replay.update(out, 80, 48, 2, 6, () -> {});
                assertFalse(replay.matches(80, 48, 2, 6));
            }));
            assertFalse(IslandReplay.defer((canvas, brush, now) -> true));
        }
    }

    @Test void failedRecordingRestoresCanvasAndPortableImageMode() {
        requireNative();
        try (IslandReplay replay = new IslandReplay();
             Surface surface = Surface.makeRasterN32Premul(24, 24)) {
            var out = surface.getCanvas();
            assertTrue(SkijaGfx.renderTo(out, () -> {
                boolean previous = com.muoniumplayer.render.skija.SkijaImages.recordingPortable();
                assertThrows(IllegalStateException.class, () -> replay.update(out, 24, 24, 2, 6, () -> {
                    assertTrue(IslandReplay.defer((canvas, brush, now) -> true));
                    throw new IllegalStateException("failed draw");
                }));
                assertSame(out, SkijaGfx.canvas());
                assertEquals(previous, com.muoniumplayer.render.skija.SkijaImages.recordingPortable());
                assertFalse(replay.matches(24, 24, 2, 6));
                assertFalse(IslandReplay.defer((canvas, brush, now) -> true));
            }));
        }
    }

    @Test void inkRecorderSurvivesAnInterruptedGlyphWithoutChangingEarlierPictures() {
        requireNative();
        var area = Rect.makeWH(48, 24);
        try (var ink = new SkijaGfx.InkRecorder();
             Surface target = Surface.makeRasterN32Premul(48, 24);
             Bitmap pixels = new Bitmap();
             Paint brush = new Paint()) {
            assertTrue(pixels.allocN32Pixels(48, 24));
            try (var first = ink.record(area, () -> SkijaGfx.canvas().drawRect(area, brush.setColor(RED)))) {
                assertThrows(IllegalArgumentException.class, () -> ink.record(area, () -> {
                    throw new IllegalArgumentException("incomplete ink");
                }));
                try (var next = ink.record(area, () -> SkijaGfx.canvas().drawRect(
                        Rect.makeWH(16, 24), brush.setColor(GREEN)))) {
                    target.getCanvas().clear(0);
                    target.getCanvas().drawPicture(first);
                    target.getCanvas().drawPicture(next);
                    assertTrue(target.readPixels(pixels, 0, 0));
                    assertEquals(GREEN, pixels.getColor(8, 8));
                    assertEquals(RED, pixels.getColor(24, 8));
                }
            }
        }
    }

    @Test void cachedInkMatchesLiveRecordingAtFractionalScalesAndPulseTimes() throws Exception {
        requireNative();
        try (var file = getClass().getResourceAsStream("/muonium/fonts/pf_normal.ttf")) {
            assertNotNull(file);
            byte[] data = file.readAllBytes();
            var type = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
            SkijaText.register(type, data);
            Object token = new Object();
            try (CFontRenderer font = new CFontRenderer(type, 21.125f);
                 DxCapture direct = new DxCapture(true); DxCapture reuse = new DxCapture(true);
                 Surface output = Surface.makeRasterN32Premul(420, 164);
                 Paint paint = new Paint(); Bitmap pixels = new Bitmap()) {
                assertTrue(pixels.allocN32Pixels(420, 164));
                for (double top : new double[]{20, 26.125, 31.625}) {
                    try (var a = recordTestWord(direct, output, token, font, top, false);
                         var b = recordTestWord(reuse, output, token, font, top, true)) {
                        for (long elapsed : new long[]{0, 87, 146, 299, 345}) {
                            var canvas = output.getCanvas();
                            for (float scale : new float[]{1f, 1.375f, 2f}) {
                                int save = canvas.save();
                                canvas.scale(scale, scale);
                                canvas.clear(0xff182136);
                                a.draw(canvas, paint, elapsed * 1_000_000);
                                assertTrue(output.readPixels(pixels, 0, 0));
                                byte[] expected = pixels.readPixels();
                                canvas.clear(0xff182136);
                                b.draw(canvas, paint, elapsed * 1_000_000);
                                assertTrue(output.readPixels(pixels, 0, 0));
                                assertArrayEquals(expected, pixels.readPixels(),
                                        "top " + top + " scale " + scale + " time " + elapsed);
                                canvas.restoreToCount(save);
                            }
                        }
                    }
                }
            }
        }
    }

    private static CompositionCanvas.Frame recordTestWord(DxCapture capture, Surface output, Object token,
                                                          CFontRenderer font, double top, boolean cached) {
        var dst = (CompositionCanvas) capture.begin(output.getCanvas(), 420, 164, true, true);
        int dark = 0xa6596e71, lit = 0xf7e9fa76;
        var span = new CompositionLyrics.Span(0, 300, 14.5, 134.5);
        var area = Rect.makeXYWH(-6, (float)top - 24, 168, 75);
        double y = cached ? 2 : top;
        Runnable base = () -> font.paintLabel("Av 光 12", 14.5, y, dark, true);
        Runnable active = () -> {
            TextGlow.draw(font, "Av 光 12", 14.5, y, lit & 0xffffff, (lit >>> 24) / 255d, .75, 1);
            font.paintLabel("Av 光 12", 14.5, y, lit, true);
        };
        try (var words = new CompositionLyrics.Words(dst, new CompositionPlayback.Clock(0, 0, 1000, 1))) {
            if (cached) {
                words.style(1, font, font.metricsRevision(), dark, lit, true, .75, 1);
                assertTrue(words.cached(token, span, area, Rect.makeXYWH(-6, -22, 168, 75),
                        14.5, top, 120, top + 12, 3, .12, base, active));
            } else assertTrue(words.add(span, area, 14.5, 120, top + 12, 3, .12, base, active));
        }
        assertTrue(capture.finish());
        return capture.acquire(DxCapture.HUD, DxCapture.HUD);
    }

    @Test void cachedWordInkSurvivesContentReplacementResizeAndWindowRetirement() {
        requireNative();
        Object font = new Object(), token = new Object();
        int[] recorded = {0};
        var kept = new java.util.ArrayList<CompositionCanvas.Frame>();
        try (Surface output = Surface.makeRasterN32Premul(144, 80);
             Paint paint = new Paint(); Bitmap result = new Bitmap()) {
            assertTrue(result.allocN32Pixels(144, 80));
            try (DxCapture capture = new DxCapture(true)) {
                for (int i = 0; i < 7; i++) {
                    int frame = i;
                    float y = 6 + 8 * i;
                    var dst = (CompositionCanvas) capture.begin(output.getCanvas(), i == 6 ? 144 : 128, 80, true, true);
                    dst.clear(0);
                    var fixed = Rect.makeXYWH(8, 2, 100, 6);
                    var box = Rect.makeXYWH(8, y, 100, 6);
                    int high = i >= 4 ? BLUE : GREEN;
                    try (var words = new CompositionLyrics.Words(dst, new CompositionPlayback.Clock(0, 0, 1000, 1))) {
                        words.style(i >= 5 ? 2 : 1, font, i >= 3 ? 7 : 6, RED, high, false, .3, 1);
                        assertTrue(words.reusesInk());
                        assertTrue(words.cached(token, new CompositionLyrics.Span(0, 300, 8, 108), box, fixed,
                                8, y, 100, y + 3, 2, .07,
                                () -> { recorded[0]++; SkijaGfx.canvas().drawRect(fixed, paint.setColor(RED)); },
                                () -> { recorded[0]++; SkijaGfx.canvas().drawRect(fixed, paint.setColor(high)); }));
                    }
                    assertTrue(capture.finish());
                    kept.add(capture.acquire(DxCapture.HUD, DxCapture.HUD));
                    assertEquals(new int[]{2, 2, 2, 4, 6, 8, 10}[frame], recorded[0]);
                }
            }
            for (int i = kept.size() - 1; i >= 0; i--) {
                var saved = kept.get(i);
                int high = i >= 4 ? BLUE : GREEN;
                int y = 9 + i * 8;
                output.getCanvas().clear(0);
                assertTrue(saved.draw(output.getCanvas(), paint, 150_000_000L));
                assertTrue(output.readPixels(result, 0, 0));
                assertEquals(high, result.getColor(16, y));
                assertEquals(RED, result.getColor(98, y));
                assertEquals(0, result.getColor(16, y - 6));
                assertFalse(saved.draw(output.getCanvas(), paint, 500_000_000L));
                assertTrue(output.readPixels(result, 0, 0));
                assertEquals(high, result.getColor(98, y));
            }
            assertEquals(10, recorded[0]);
        } finally {
            kept.forEach(CompositionCanvas.Frame::close);
        }
    }

    @Test void groupedWordsKeepIndependentPulseClipAndPaintOrder() {
        requireNative();
        int[] records = {0};
        try (DxCapture capture = new DxCapture(true);
             Surface out = Surface.makeRasterN32Premul(128, 32);
             Paint brush = new Paint(); Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(128, 32));
            var canvas = (CompositionCanvas) capture.begin(out.getCanvas(), 128, 32, true, true);
            canvas.clear(BLUE);
            canvas.save();
            canvas.clipRect(Rect.makeXYWH(6, 4, 106, 20));
            try (var words = new CompositionLyrics.Words(canvas, new CompositionPlayback.Clock(0, 0, 1000, 1))) {
                assertFalse(words.near(501, 900));
                for (int i = 0; i < 3; ++i) {
                    float left = i * 40;
                    var box = Rect.makeXYWH(left, 5, 40, 18);
                    assertTrue(words.add(new CompositionLyrics.Span(i * 150, i * 150 + 150, left, left + 40),
                            box, left, 40, 14, 2, .15,
                            () -> { records[0]++; SkijaGfx.canvas().drawRect(box, brush.setColor(RED)); },
                            () -> { records[0]++; SkijaGfx.canvas().drawRect(box, brush.setColor(GREEN)); }));
                }
            }
            canvas.restore();
            canvas.drawRect(Rect.makeXYWH(48, 4, 5, 20), brush.setColor(BLUE));
            assertTrue(capture.finish());
            try (var scene = capture.acquire(DxCapture.HUD, DxCapture.HUD)) {
                capture.clearHud();
                assertTrue(scene.draw(out.getCanvas(), brush, 75_000_000));
                assertTrue(out.readPixels(pixels, 0, 0));
                assertEquals(BLUE, pixels.getColor(3, 12));
                assertEquals(GREEN, pixels.getColor(9, 12));
                assertEquals(RED, pixels.getColor(30, 12));
                assertEquals(RED, pixels.getColor(80, 12));
                assertEquals(BLUE, pixels.getColor(114, 12));
                assertFalse(scene.draw(out.getCanvas(), brush, 500_000_000));
                assertTrue(out.readPixels(pixels, 0, 0));
                assertEquals(GREEN, pixels.getColor(99, 12));
                assertEquals(BLUE, pixels.getColor(50, 12));
                assertEquals(1, out.getCanvas().getSaveCount());
                assertEquals(6, records[0]);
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

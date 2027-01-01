package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.Test;

import java.awt.Font;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class HudTextRunsTest {
    private static void words(CFontRenderer font, double left, double top, int color, boolean shadow, double glow) {
        for (String word : new String[]{"A", "V", "云", "开", "1", "9"}) {
            if (glow > 0) TextGlow.draw(font, word, left, top, color & 0xffffff, (color >>> 24) / 255d, glow, .875);
            font.paintLabel(word, left, top, color, shadow);
            left += 15.375;
        }
    }

    @Test void portableMasksReusePlainRunsAcrossColorChangesWithoutOpeningANestedRecorder() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        var clock = new HudFrameClock();
        var key = new Object();
        var styled = new Object();
        String[] parts = {"A", "V", "云", "开", "1", "9"};
        boolean previous = SkijaImages.recordingPortable();
        try (var file = getClass().getResourceAsStream("/muonium/fonts/pf_normal.ttf");
             var surface = Surface.makeRasterN32Premul(520, 150);
             var pixels = new Bitmap()) {
            assertNotNull(file);
            byte[] data = file.readAllBytes();
            var type = Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(data));
            SkijaText.register(type, data);
            try (var font = new CFontRenderer(type, 19.25f)) {
                assertTrue(pixels.allocPixels(ImageInfo.makeN32Premul(520, 150)));
                Canvas canvas = surface.getCanvas();
                canvas.scale(1.625f, 1.625f);
                SkijaImages.recordPortable(true);
                clock.baseDue(1_000_000_000L, 0, true);
                clock.enter();
                try {
                    for (int frame = 0; frame < 7; frame++) {
                        int color = 0x812f8235 + 0x0d030507 * frame;
                        double y = 5.625 + frame * 7.03125;
                        canvas.clear(0xff0e1937);
                        assertTrue(SkijaGfx.renderTo(canvas, () -> words(font, 30.625, y, color, false, 0)));
                        assertTrue(surface.readPixels(pixels, 0, 0));
                        byte[] expected = pixels.readPixels();
                        canvas.clear(0xff0e1937);
                        boolean warm = frame > 0;
                        try (var picture = SkijaGfx.recordLocal(io.github.humbleui.types.Rect.makeWH(274, 90), () -> {
                            boolean cached = HudTextRuns.draw(key, 0, parts.length, font, color, 30.625, y, 108,
                                    false, 0, 0, () -> fail("nested mask recording"),
                                    i -> parts[i], i -> 30.625 + i * 15.375);
                            assertEquals(warm, cached);
                            if (!cached) words(font, 30.625, y, color, false, 0);
                            assertFalse(HudTextRuns.draw(styled, 0, 2, font, color, 30.625, y, 30,
                                    false, 0, 0, () -> fail("nested formatted recording"),
                                    i -> "§bX", i -> 30.625 + i * 15.375));
                        })) {
                            canvas.drawPicture(picture);
                        }
                        assertTrue(surface.readPixels(pixels, 0, 0));
                        assertArrayEquals(expected, pixels.readPixels(), "frame " + frame);
                    }
                } finally {
                    clock.leave();
                }
            }
        } finally {
            SkijaImages.recordPortable(previous);
            HudTextRuns.release();
        }
    }

    @Test void repeatedAndMovingInkPreservesGlyphClipsShadowGlowAndFontGeneration() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        Field target = SkijaHost.class.getDeclaredField("canvas");
        target.setAccessible(true);
        Object previous = target.get(null);
        var clock = new HudFrameClock();
        var key = new Object();
        try (var file = getClass().getResourceAsStream("/muonium/fonts/pf_normal.ttf");
             var surface = Surface.makeRasterN32Premul(520, 200);
             var pixels = new Bitmap()) {
            assertNotNull(file);
            byte[] data = file.readAllBytes();
            var type = Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(data));
            SkijaText.register(type, data);
            try (var font = new CFontRenderer(type, 19.25f)) {
                assertTrue(pixels.allocPixels(ImageInfo.makeN32Premul(520, 200)));
                Canvas canvas = surface.getCanvas();
                target.set(null, canvas);
                clock.baseDue(1_000_000_000L, 0, true);
                int[] paints = {0};
                for (boolean shadow : new boolean[]{false, true}) {
                    for (double glow : new double[]{0, .85}) {
                        for (int color : new int[]{0xbb326aa4, 0xffa5b227, 0xff000000}) {
                            for (int i = 0; i < 5; i++) {
                                double top = 20.5 + i * 5.125;
                                canvas.clear(0xff17202c);
                                int save = canvas.save();
                                canvas.scale(1.75f, 1.75f);
                                canvas.clipRect(io.github.humbleui.types.Rect.makeXYWH(34, 10, 84, 65));
                                words(font, 30.625, top, color, shadow, glow);
                                assertTrue(surface.readPixels(pixels, 0, 0));
                                byte[] expected = pixels.readPixels();
                                canvas.restoreToCount(save);
                                canvas.clear(0xff17202c);
                                save = canvas.save();
                                canvas.scale(1.75f, 1.75f);
                                canvas.clipRect(io.github.humbleui.types.Rect.makeXYWH(34, 10, 84, 65));
                                clock.enter();
                                int painted = paints[0];
                                try {
                                    boolean hit = HudTextRuns.draw(key, 0, 6, font, color, 30.625, top, 108,
                                            shadow, glow, .875, () -> {
                                                paints[0]++;
                                                words(font, 30.625, 2, color, shadow, glow);
                                            });
                                    if (!hit) words(font, 30.625, top, color, shadow, glow);
                                    assertEquals(i != 0, hit);
                                    assertEquals(painted + (i == 1 ? 1 : 0), paints[0]);
                                } finally {
                                    clock.leave();
                                    canvas.restoreToCount(save);
                                }
                                assertTrue(surface.readPixels(pixels, 0, 0));
                                assertArrayEquals(expected, pixels.readPixels(), "iteration " + i + " glow " + glow);
                            }
                        }
                    }
                }
                font.retarget(type, new Font[]{type}, font.lineBox(), false, null);
                clock.enter();
                try {
                    assertFalse(HudTextRuns.draw(key, 0, 6, font, 0xff000000, 30.625, 32, 108, true, .85, .875,
                            () -> fail("previous font generation")));
                } finally { clock.leave(); }
                clock.baseDue(5_000_000_000L, 0, true);
                clock.enter();
                try {
                    assertFalse(HudTextRuns.draw(key, 0, 6, font, 0xff000000, 30.625, 32, 108, true, .85, .875,
                            () -> fail("expired run was recorded")));
                } finally { clock.leave(); }
            }
        } finally {
            target.set(null, previous);
            HudTextRuns.release();
        }
    }
}

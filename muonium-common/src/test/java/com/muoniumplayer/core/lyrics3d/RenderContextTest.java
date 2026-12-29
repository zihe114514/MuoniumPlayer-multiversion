package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.settings.HudConfig;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.*;
import static org.junit.jupiter.api.Assertions.*;

class RenderContextTest {
    // A dynamic proxy can initialize Skija types from unrelated drawing signatures
    // on Java 17. A light-only host keeps this test runnable without a native device.
    private static final class LightHost implements Host {
        int calls;

        @Override public float worldLightLevel() { return calls++ == 0 ? .28f : 2f; }

        private static AssertionError unexpected() {
            return new AssertionError("Light sampling must not measure or draw glyphs");
        }

        @Override public void pushBillboard(double x, double y, double z, double yaw, double pitch, float scale) {
            throw unexpected();
        }
        @Override public void popBillboard() { throw unexpected(); }
        @Override public void drawPixelText(String text, float x, float y, int color, boolean shadow) { throw unexpected(); }
        @Override public void drawGlowBackdrop(String text, float width, int color, float alpha) { throw unexpected(); }
        @Override public float pixelWidth(String text) { throw unexpected(); }
        @Override public float pixelCharWidth(char c) { throw unexpected(); }
        @Override public float smoothCharWidth(char c, float size) { throw unexpected(); }
        @Override public void drawSmoothGlyph(char c, float x, float y, float size, int rgb, float alpha,
                                             float rotation, float dx, float dy, float scale, float glow,
                                             boolean enabled, int glowColor, int ink) {
            throw unexpected();
        }
    }

    @Test void sampleLightOnlyOnceAcrossRowsAndNeverForHiddenFrames() {
        LightHost host = new LightHost();
        var settings = WorldLyricsSettings.snapshot();
        var context = new RenderContext();
        context.begin(settings);
        context.begin(settings);
        assertEquals(0, host.calls);
        for (int i = 0; i < 8; i++) context.light(settings, host);
        assertEquals(1, host.calls);
        assertEquals(.75f, context.night);
        assertEquals(ambientGlow(.75f), context.ambient);
        context.begin(settings);
        context.light(settings, host);
        assertEquals(2, host.calls);
        assertEquals(0, context.night);
    }

    @Test void solidCoverAndGradientShareTheSameSnapshotAndReactToEdits() {
        int mode = HudConfig.worldLyricsCoverColorMode;
        int first = HudConfig.worldLyricsCoverPaletteRgb0;
        int last = HudConfig.worldLyricsCoverPaletteRgb3;
        try {
            HudConfig.worldLyricsCoverColorMode = 2;
            HudConfig.worldLyricsCoverPaletteRgb0 = 0x123456;
            HudConfig.worldLyricsCoverPaletteRgb3 = 0;
            var settings = WorldLyricsSettings.snapshot();
            settings.colorCustom = true;
            settings.colorRgb = 0xabcdef;
            settings.coverColorGradient = false;
            settings.sonnet = false;
            settings.huiguang = settings.styleModern = true;
            settings.keywordColors = "星:00ff77";
            var frame = new RenderContext();
            frame.begin(settings);
            assertNull(frame.coverLut);
            assertEquals(0x123456, frame.inkRgb);
            assertSame(settings.keywords(), frame.keywords);
            settings.coverColorGradient = true;
            frame.begin(settings);
            assertSame(LyricKeywordTable.EMPTY, frame.keywords);
            int[] old = frame.coverLut;
            assertEquals(32, old.length);
            assertEquals(0, old[31]);
            frame.begin(settings);
            assertSame(old, frame.coverLut);
            var line = new WorldLyricsState.SpawnedLine(List.of("星光远方"), 0, 900, 0, 0, 0, 0, 0, null);
            for (int preset = 0; preset < 3; preset++) {
                settings.glowColorMode = preset == 0 ? 0 : 1;
                settings.glowColorRgb = preset == 1 ? 0 : 0x123467;
                for (float night : new float[]{0, .5f, 1f, 1f}) {
                    frame.begin(settings);
                    frame.shade(settings, frame.inkRgb, night);
                    var glyphs = WorldLyricsState.buildGlyphsForRender(line, 650, 1, false, false,
                            text -> text.length() * 6f, false, true, null, frame.coverLut);
                    assertFalse(glyphs.glyphs.isEmpty());
                    for (var glyph : glyphs.glyphs) {
                        int rgb = glyph.ink(frame.inkRgb);
                        assertTrue(glyph.gradient);
                        assertEquals(frame.coverLut[glyph.colorSlot - 1], rgb);
                        assertEquals(translationInk(rgb, night), frame.dimColor(glyph, true));
                        assertEquals(huiguangUnlitInk(rgb, night), frame.dimColor(glyph, false));
                        assertEquals(resolveGlowColor(settings, rgb, 0, rgb), frame.lightColor(settings, glyph, rgb));
                    }
                }
            }
            HudConfig.worldLyricsCoverPaletteRgb0 = 0;
            var updated = WorldLyricsSettings.snapshot();
            updated.coverColorGradient = true;
            frame.begin(updated);
            assertNotSame(old, frame.coverLut);
            assertEquals(0x123456, old[0]);
            assertEquals(0, frame.inkRgb);
            frame.release();
            settings.coverColorMode = 0;
            frame.begin(settings);
            assertNull(frame.coverLut);
            assertEquals(0xabcdef, frame.inkRgb);
        } finally {
            HudConfig.worldLyricsCoverColorMode = mode;
            HudConfig.worldLyricsCoverPaletteRgb0 = first;
            HudConfig.worldLyricsCoverPaletteRgb3 = last;
        }
    }

    @Test void longestThenLeftmostThenConfiguredOrderWinsAcrossRows() {
        var settings = WorldLyricsSettings.snapshot();
        settings.keywordColors = "b:11,ab:22,abc:33,bcd:44,abc:55,d:66,xy:0,x:77";
        var table = settings.keywords();
        var line = new WorldLyricsState.SpawnedLine(List.of("a b", "c dxy"), 0, 900, 0, 0, 0, 0, 0, null);
        int[] matches = table.match(line);
        assertArrayEquals(new int[]{0x33,0x33,0x33,0x66,0,0}, matches);
        assertSame(matches, table.match(line));
        settings.keywordColors = new String(settings.keywordColors);
        assertSame(table, settings.keywords());
        settings.keywordColors = "a:10,invalid,b:0Xff";
        assertArrayEquals(new int[]{16,255,0,0,0,0}, settings.keywords().match(line));
        settings.keywordColors = "";
        assertNull(settings.keywords().match(line));
    }
}

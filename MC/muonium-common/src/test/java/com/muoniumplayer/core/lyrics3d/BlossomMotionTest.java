package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlossomMotionTest {
    private static final float EPS = 1e-3f;

    /** Fast English with uneven, repeated and slightly reversed times. */
    private static final float[] LEFTS = new float[24], STARTS = new float[24];

    static {
        for (int i = 0; i < LEFTS.length; i++) {
            LEFTS[i] = i * 5f;
            STARTS[i] = 800f + i * 70f + (i % 3 - 1) * 25f + (i % 7 == 6 ? -60f : 0f);
        }
    }

    @Test
    void theVineGrowsWithoutJumpsAndNeverBack() {
        float[] x = new float[26], at = new float[26];
        int n = BlossomMotion.route(x, at, LEFTS, STARTS, LEFTS.length, -5f, 125f);
        float last = BlossomMotion.tip(x, at, n, -1000f), lastStep = 0f;
        assertEquals(-5f, last, EPS);
        for (float t = -990f; t < 5000f; t += 10f) {
            float now = BlossomMotion.tip(x, at, n, t), step = now - last;
            assertTrue(step >= -EPS, "grows back at " + t);
            assertTrue(step < 1.2f, "speed at " + t + ": " + step);
            assertTrue(Math.abs(step - lastStep) < 0.06f, "jerk at " + t + ": " + (step - lastStep));
            last = now;
            lastStep = step;
        }
        assertEquals(125f, last, 0.01f);
    }

    @Test
    void everyPlaceIsPassedInOrder() {
        float[] x = new float[26], at = new float[26];
        int n = BlossomMotion.route(x, at, LEFTS, STARTS, LEFTS.length, -5f, 125f);
        float last = -10_000f;
        for (float place = -6f; place <= 126f; place += 0.5f) {
            float when = BlossomMotion.passes(x, at, n, place);
            assertTrue(when >= last - 20f, "at " + place + ": " + when + " after " + last);
            last = when;
        }
    }

    @Test
    void wordsLiftAndColourSoftly() {
        assertEquals(0f, BlossomMotion.sung(-40f, true), EPS);
        assertEquals(1f, BlossomMotion.sung(700f, true), EPS);
        assertEquals(0f, BlossomMotion.lift(0f), EPS);
        assertEquals(0f, BlossomMotion.lift(750f), EPS);
        float last = 0f;
        for (float t = 0f; t < 800f; t += 10f) {
            assertTrue(Math.abs(BlossomMotion.lift(t) - last) < 0.05f);
            last = BlossomMotion.lift(t);
        }
    }

    @Test
    void theWindHasTakenAllWhenTheTimeIsUp() {
        for (float total : new float[] {BlossomMotion.EXIT_MS, BlossomMotion.EXIT_QUICK_MS}) {
            for (float order = 0f; order <= 1f; order += 0.25f) {
                assertEquals(0f, BlossomMotion.gone(-1f, total, order), EPS);
                assertEquals(0f, BlossomMotion.gone(0f, total, order), EPS);
                assertEquals(1f, BlossomMotion.gone(total, total, order), EPS);
            }
        }
    }

    @Test
    void petalSeedsKeepTheirExactValuesAfterCacheCollisions() {
        for (int pass = 0; pass < 2; pass++) {
            for (int i = -5000; i <= 5000; i++) {
                float seed = i * 1.9f + pass * 3.7f;
                assertEquals(BlossomMotion.random(seed), BlossomRenderer.random(seed));
            }
        }
    }

    @Test
    void flowerKeepsUnlitCharactersAndTranslationAcrossSeeks() {
        var line = new WorldLyricsState.SpawnedLine(List.of("春 风", "AB"), List.of("C D"),
                new long[]{0, 500}, true, 0, 1400, 0, 0, 0, 0, 0, 0, new long[]{0, 420, 600, 900});
        var widths = WorldLyricsState.cachedTextMetrics(line, s -> 10 * s.length(), this, 1);
        int[] black = {0, 0};
        var frame = WorldLyricsState.blossomLayout(line, widths, black);
        assertEquals(6, frame.glyphs.size());
        assertTrue(frame.glyphs.get(1).gradient);
        assertEquals(0, frame.glyphs.get(1).ink(0xffffff));
        assertEquals(420, frame.appearAt(1), 20);
        assertEquals(500, frame.appearAt(5));
        assertTrue(frame.glyphs.get(4).k < 0);
        assertSame(frame, WorldLyricsState.blossomLayout(line, widths, black));
        var plain = WorldLyricsState.blossomLayout(line, widths, null);
        assertNotSame(frame, plain);
        var revised = WorldLyricsState.cachedTextMetrics(line, s -> 11 * s.length(), this, 2);
        assertNotSame(plain, WorldLyricsState.blossomLayout(line, revised, null));
    }

    @Test
    void alternatingLinesKeepIndependentPoses() {
        var a = new WorldLyricsState.SpawnedLine(List.of("春风"), null, null, false,
                0, 100, 0, 0, 0, 0, 0, 0, null);
        var b = new WorldLyricsState.SpawnedLine(List.of("盛开"), null, null, false,
                0, 100, 1, 0, 0, 0, 0, 0, null);
        var wa = WorldLyricsState.cachedTextMetrics(a, s -> 10 * s.length(), this, 1);
        var wb = WorldLyricsState.cachedTextMetrics(b, s -> 10 * s.length(), this, 1);
        var first = WorldLyricsState.buildGlyphsForRender(a, 1400, 1, false, false, wa, false, false, null, null);
        var next = WorldLyricsState.buildGlyphsForRender(b, 1400, 1, false, false, wb, false, false, null, null);
        assertNotSame(first, next);
        assertEquals('春', first.glyphs.get(0).c);
        assertSame(first, WorldLyricsState.buildGlyphsForRender(a, 1450, 1, false, false, wa, false, false, null, null));
    }

    @Test
    void domeAndBothCurtainsCloseWithoutInvalidVerticesOrAudio() {
        AuroraSky sky = new AuroraSky(1800, null);
        int[] count = {0};
        AuroraSky.Vertex out = (x, y, z, u, v, color) -> {
            assertTrue(Float.isFinite(x + y + z + u + v));
            count[0]++;
        };
        sky.sky(out);
        assertEquals(24, count[0]);
        count[0] = 0;
        sky.aurora(out);
        assertEquals(2 * 192 * 4, count[0]);
        count[0] = 0;
        sky.stars(out);
        assertEquals(680 * 4, count[0]);
        count[0] = 0;
        sky.spectrum(out);
        assertEquals(2 * com.muoniumplayer.core.ncm.music.AudioSpectrumAnalyzer.BANDS * 4, count[0]);
    }

    @Test
    void secondaryPrewarmTracksEditsWithoutConcatenatingEveryFrame() {
        String main = "Spring";
        String combined = WorldLyricsRenderer.warmText(main, "春天");
        assertEquals("Spring春天", combined);
        assertSame(combined, WorldLyricsRenderer.warmText(main, new String("春天")));
        assertEquals("Spring春日", WorldLyricsRenderer.warmText(main, "春日"));
        assertSame(main, WorldLyricsRenderer.warmText(main, "  "));
        assertSame(main, WorldLyricsRenderer.warmText(main, "字".repeat(513)));
    }
}

package com.muoniumplayer.core.lyrics3d;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorldLineGeometryTest {
    @Test void subtitleLayoutMatchesLiveMeasurementsWithSeeksAndNonMonotoneWords() {
        for (long[] times : new long[][]{null, {}, {0, 50, 100, 300}, {250, 100, 0, 550, 110}, {7}}) {
            var cached = translated(times);
            Object owner = new Object();
            int[] colors = {0, 0xaabbcc, 0x123456, 0xdedede};
            for (int font = 1; font <= 2; ++font) {
                var dynamic = translated(times);
                int generation = font;
                WorldLyricsState.PixelWidthOf source = s -> s.length() * 6.75f * generation;
                var metrics = WorldLyricsState.cachedTextMetrics(cached, source, owner, generation);
                for (long ms : new long[]{0, 15, 50, 200, 300, 650, 1550, 200, 160, 320, 20}) {
                    assertEquals(subtitle(dynamic, source, ms, colors), subtitle(cached, metrics, ms, colors));
                }
            }
        }
    }

    private static WorldLyricsState.SpawnedLine translated(long[] times) {
        return new WorldLyricsState.SpawnedLine(List.of("北 雨"), List.of("A B", "云界", " C"), times,
                true, 0, 900, 0, 0, 0, 0, 0, 0, new long[]{0, 400});
    }

    private static String subtitle(WorldLyricsState.SpawnedLine line, WorldLyricsState.PixelWidthOf width,
                                   long ms, int[] colors) {
        var frame = WorldLyricsState.buildGlyphsForRender(line, ms, .87f, true, false, width,
                false, true, false, null, colors);
        var out = new StringBuilder();
        for (int i = 0; i < frame.glyphs.size(); ++i) {
            var g = frame.glyphs.get(i);
            if (g.k >= 0) continue;
            var flight = frame.huiguangFlights.get(i);
            if (flight != null) {
                var expected = HuiguangMotion.flight(g.k, frame.seed, flight.fromX, flight.fromY,
                        flight.toX, flight.toY, WorldLyricsState.LYRIC_SIZE * .72f, false);
                assertEquals(expected.c1x, flight.c1x);
                assertEquals(expected.c1y, flight.c1y);
                assertEquals(expected.c2x, flight.c2x);
                assertEquals(expected.c2y, flight.c2y);
                assertEquals(expected.wobblePhase, flight.wobblePhase);
                assertEquals(expected.delay, flight.delay);
                assertEquals(expected.duration, flight.duration);
            }
            out.append(g.c).append(g.k).append(',').append(g.x).append(',').append(g.y)
                    .append(',').append(g.pop).append(',').append(g.alpha).append(',').append(g.huiguangFlash)
                    .append(',').append(g.huiguangLit).append(',').append(g.rgbOverride)
                    .append(',').append(g.position).append(',').append(frame.appearAt(i)).append('|');
        }
        if (ms == 1550) assertEquals(5, out.chars().filter(c -> c == '|').count());
        return out.toString();
    }

    @Test
    void cachedAndDynamicGeometryAgreeAcrossStylesAndSeeks() {
        for (int style = 0; style < 4; style++) {
            for (long[] times : new long[][]{null, {0, 100, 100, 800}}) {
                var lines = List.of("星 Aあ", "한  字B");
                var cached = new WorldLyricsState.SpawnedLine(lines, 0, 900, 0, 0, 0, 0, 0, times);
                Object owner = new Object();
                for (int gen = 1; gen <= 2; gen++) {
                    int scale = gen;
                    WorldLyricsState.PixelWidthOf source = s -> s.length() * 6f * scale;
                    var metrics = WorldLyricsState.cachedTextMetrics(cached, source, owner, gen);
                    // 新字体用新的参照句，防止无代数的参照路径沿用上轮特效布局。
                    var dynamic = new WorldLyricsState.SpawnedLine(lines, 0, 900, 0, 0, 0, 0, 0, times);
                    for (long ms : new long[]{0, 150, 600, 1550, 300}) {
                        assertEquals(frame(dynamic, source, style, ms), frame(cached, metrics, style, ms));
                    }
                }
            }
        }
    }

    private static String frame(WorldLyricsState.SpawnedLine line, WorldLyricsState.PixelWidthOf width,
                                int style, long ms) {
        var frame = WorldLyricsState.buildGlyphsForRender(line, ms, 1f, true, false, width,
                style == 1, style == 2, style == 3, null, null);
        StringBuilder snapshot = new StringBuilder();
        for (int i = 0; i < frame.glyphs.size(); i++) {
            var g = frame.glyphs.get(i);
            snapshot.append(g.c).append(':').append(g.x).append(',').append(g.y).append(',')
                    .append(g.alpha).append(',').append(g.rot).append(',').append(g.scale)
                    .append(',').append(g.pop).append(',').append(g.huiguangFlash)
                    .append(',').append(g.huiguangLit).append(',').append(g.position)
                    .append(',').append(frame.appearAt(i)).append('|');
        }
        return snapshot.toString();
    }
}

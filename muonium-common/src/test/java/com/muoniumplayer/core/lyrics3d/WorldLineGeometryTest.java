package com.muoniumplayer.core.lyrics3d;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorldLineGeometryTest {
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
                    .append(',').append(frame.appearAt(i)).append('|');
        }
        return snapshot.toString();
    }
}

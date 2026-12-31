package com.muoniumplayer.core.rendering;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.PathDirection;
import org.junit.jupiter.api.Test;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class SpectrumBarPathTest {
    private static void equalGeometry(Path expected, Path result) {
        assertNotNull(result);
        assertArrayEquals(expected.getVerbs(), result.getVerbs());
        assertArrayEquals(expected.getPoints(), result.getPoints());
        assertArrayEquals(expected.getConicWeights(), result.getConicWeights());
    }

    @Test void barsRetainSkiaContourOrderAndRebuildOnlyAfterGeometryChanges() {
        assertTrue(SkijaNatives.ensureLoaded());
        var random = new Random(263);
        try (var cached = new SpectrumBarPath(true); var original = new PathBuilder()) {
            float[] radius = new float[1];
            for (int frame = 0; frame < 64; frame++) {
                int count = new int[]{1, 48, 64, 96, 128, 160, 192, 256}[frame % 8];
                float[] values = new float[1 + random.nextInt(199)];
                for (int b = 0; b < values.length; b++) values[b] = b % 7 == 0 ? 0 : random.nextFloat();
                values[0] = 1;
                float x = random.nextFloat() * 60, bottom = 216.625f, maxHeight = 37.3f;
                float w = SpectrumVisualMath.fullBarWidth(818.3f, count), step = w + 1.5f;
                original.reset();
                for (int j = 0; j < count; j++) {
                    float v = SpectrumVisualMath.fullLevel(values, j, count);
                    if (v < .001f) continue;
                    float h = Math.max(1f, v * maxHeight);
                    float l = x + j * step, t = bottom - h;
                    radius[0] = Math.min(1.6f, Math.min(h, w) * .25f);
                    PathBuilder._nAddRRect(original._ptr, l, t, l + w, t + h, radius,
                            PathDirection.COUNTER_CLOCKWISE.ordinal(), 0);
                }
                try (Path path = original.snapshot()) {
                    Path updated = cached.update(values, 0, values.length, count, x, step, w, bottom, maxHeight);
                    equalGeometry(path, updated);
                    assertSame(updated, cached.update(values, 0, values.length, count, x, step, w, bottom, maxHeight));
                    assertNull(cached.update(new float[values.length], 0, values.length, count, x, step, w, bottom, maxHeight));
                    assertTrue(updated.isClosed());
                }
            }
        }
    }

    @Test void splitWingsPreserveGapsRoundCapsAndHalfBandSelection() {
        assertTrue(SkijaNatives.ensureLoaded());
        try (var cached = new SpectrumBarPath(false); var original = new PathBuilder()) {
            float[] values = new float[192];
            for (int i = 0; i < values.length; i++) values[i] = i % 8 < 3 ? 0 : i * .004f;
            values[88] = Float.NaN;
            for (int first : new int[]{0, 96, 0}) {
                for (int count : new int[]{18, 32, 64, 96}) {
                    float x = 267.25f, bottom = 198.125f, step = 140f / count, stroke = 1.5f;
                    original.reset();
                    for (int i = 0; i < count; i++) {
                        int from = first + i * 96 / count, to = first + (i + 1) * 96 / count;
                        float v = 0;
                        for (int j = from; j < to; j++) v = Math.max(v, SpectrumVisualMath.finite01(values[j]));
                        if (v < .008f) continue;
                        float edge = Math.min(1f, Math.min(i + 1, count - i) / 3f);
                        float h = Math.max(stroke, v * 23 * edge), cx = x + (i + .5f) * step;
                        original.moveTo(cx, bottom - stroke * .5f);
                        original.lineTo(cx, bottom - h + stroke * .5f);
                    }
                    try (var path = original.snapshot()) {
                        equalGeometry(path, cached.update(values, first, 96, count, x, step, stroke, bottom, 23));
                    }
                }
            }
        }
    }
}

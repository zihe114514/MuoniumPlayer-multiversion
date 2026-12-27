package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HuiguangRibbonTest {
    record Point(float x, float y, float u, float v, int color) {}

    @AfterEach void reset() {
        HuiguangTrailCanvas.close();
    }

    private static HuiguangTrailCanvas.Strokes line(float x, float y) {
        var strokes = HuiguangTrailCanvas.beginStrokes(256, 128, x, y, 64);
        float[] xs = new float[21], ys = new float[21];
        for (int i = 0; i < 21; i++) {
            xs[i] = x + 20 + i * 10;
            ys[i] = y + 40;
        }
        HuiguangTrailCanvas.appendStroke(xs, ys, 0, 0, 0x12acfd, .8f);
        return strokes;
    }

    private static List<Point> vertices(HuiguangRibbon batch) {
        List<Point> vertices = new ArrayList<>();
        batch.emit((x, y, u, v, color) -> vertices.add(new Point(x, y, u, v, color)));
        return vertices;
    }

    @Test void rowSurvivesNextCollectionAndCanBeSubmittedAgain() {
        var strokes = line(-64, -32);
        var mesh = HuiguangRibbon.snapshot(strokes, 512, 256, -64, -32);
        var expected = vertices(mesh);
        assertEquals(4 * (20 + 6), expected.size());
        assertTrue(expected.stream().allMatch(p -> p.color == 0xff12acfd && p.u >= 0 && p.u <= 1
                && p.v >= 0 && p.v <= 1 && p.y >= 4.5f && p.y <= 11.5f));
        assertEquals(-47.5f, expected.stream().mapToDouble(Point::x).min().orElseThrow());
        assertEquals(159.5f, expected.stream().mapToDouble(Point::x).max().orElseThrow());
        for (int k = 12; k < 12 + 19 * 4; k += 4) {
            assertEquals(expected.get(k + 2), expected.get(k + 5));
            assertEquals(expected.get(k + 3), expected.get(k + 4));
            assertTrue(expected.get(k).v < expected.get(k + 3).v);
        }
        line(0, 0).points(0)[9] = Float.NaN;
        HuiguangTrailCanvas.close();
        assertEquals(expected, vertices(mesh));
    }

    @Test void rejectsEntireRowBeforeSubmittingWhenOneStrokeNeedsCanvas() {
        var s = line(0, 0);
        assertNull(HuiguangRibbon.snapshot(s, 256, 256, 0, 0), "右侧需要裁切");
        float[] x = new float[21], y = new float[21];
        java.util.Arrays.fill(x, 80);
        java.util.Arrays.fill(y, 70);
        x[20] = 80.4f;
        HuiguangTrailCanvas.appendStroke(x, y, 0, 0, 0xabcdef, .5f);
        assertEquals(2, s.count());
        assertNull(HuiguangRibbon.snapshot(s, 512, 256, 0, 0));
        x[20] = 80;
        HuiguangTrailCanvas.appendStroke(x, y, 0, 0, 0, .5f);
        assertNull(HuiguangRibbon.snapshot(s, 512, 256, 0, 0));
    }

    @Test void stationarySamplesDoNotTurnIntoSpikesOrLoseTheEndpoint() {
        var s = line(0, 0);
        for (int i = 2; i < 40; i += 2) s.points(0)[i] = 40 + (i % 4) * .1f;
        var points = vertices(HuiguangRibbon.snapshot(s, 512, 256, 0, 0));
        assertEquals(7 * 4, points.size());
        assertTrue(points.stream().allMatch(p -> p.x >= 16.5f && p.x <= 223.5f && p.y >= 36.5f && p.y <= 43.5f));
        s.points(0)[1] = Float.NaN;
        assertNull(HuiguangRibbon.snapshot(s, 512, 256, 0, 0));
    }

    @Test void fourLayerProfileIsSymmetricMonotoneAndTintable() {
        int n = HuiguangRibbon.SIZE;
        for (int x = 0; x < n; x++) {
            assertEquals(0, HuiguangRibbon.profile(x, 0) >>> 24);
            int last = 0;
            for (int y = 0; y < n; y++) {
                int p = HuiguangRibbon.profile(x, y);
                assertEquals(p, HuiguangRibbon.profile(n - x - 1, y));
                assertEquals(0xffffff, p & 0xffffff);
                assertTrue((p >>> 24) >= last);
                last = p >>> 24;
            }
        }
        assertEquals(0, HuiguangRibbon.profile(0, n - 1) >>> 24);
        assertTrue((HuiguangRibbon.profile(n / 2, n - 1) >>> 24) >= 253);
    }

    @Test void vertexStrengthKeepsCutoffAndStrongGlowAndRequiresAnEligibleHost() {
        var s = WorldLyricsSettings.defaults();
        s.huiguang = true;
        s.glowTier = 2;
        assertEquals(.35f, s.glowBakeStrength(.35f));
        s.useVertexGlow(true);
        assertEquals(.004f, s.glowBakeStrength(.004f));
        assertEquals(.85f, s.glowBakeStrength(.85f));
        for (float strength : new float[]{.021f, .1575f, .35f, .4375f}) {
            assertEquals(.5f, s.glowBakeStrength(strength));
            for (int i = 0; i <= 255; i++) {
                assertEquals(strength * i / 255, s.glowVertexAlpha(i / 255f, strength) * .5f / 255, .001f);
            }
        }
        s.glowMode = WorldLyricsState.GLOW_BLOOM;
        s.useVertexGlow(true);
        assertEquals(.35f, s.glowBakeStrength(.35f));
        s.glowMode = WorldLyricsState.GLOW_CLASSIC;
        s.glowTier = 1;
        s.useVertexGlow(true);
        assertEquals(.35f, s.glowBakeStrength(.35f));
    }
}

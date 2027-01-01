package com.muoniumplayer.core.rendering;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class SpectrumCoverageTest {
    // A much finer integral than the shader. The original path rasterizer is itself approximate.
    private static double area(double x, double y, double w, double h, double radius) {
        double l = Math.max(0, x - .5), r = Math.min(w, x + .5);
        double t = Math.max(0, y - .5), b = Math.min(h, y + .5);
        if (l >= r || t >= b) return 0;
        if ((l >= radius && r <= w - radius) || (t >= radius && b <= h - radius))
            return (r - l) * (b - t);
        double sum = 0;
        for (int j = 0; j < 512; j++) {
            double v = t + (b - t) * (j + .5) / 512;
            double d = Math.max(0, radius - Math.min(v, h - v));
            double inset = radius - Math.sqrt(Math.max(0, radius * radius - d * d));
            sum += Math.max(0, Math.min(r, w - inset) - Math.max(l, inset));
        }
        return sum * (b - t) / 512;
    }

    @Test void roundedBarsKeepTheGapsAndResolveSubpixelEdges() {
        assertTrue(SkijaNatives.ensureLoaded());
        final int w = 896, h = 72;
        try (var dst = Surface.makeRasterN32Premul(w, h); var bm = new Bitmap();
             var bars = new SpectrumCoverage();
             var fill = Shader.makeLinearGradient(0, 0, w, 0, new int[]{-1, -1})) {
            assertTrue(bm.allocN32Pixels(w, h));
            float[] levels = new float[256];
            for (int i = 0; i < levels.length; i++) levels[i] = i % 7 == 0 ? 0 : ((i * 19) % 31) / 30f;
            var canvas = dst.getCanvas();
            for (float scale : new float[]{1, 1.5f, 2, 2.375f, 3}) {
                int state = canvas.save();
                canvas.scale(scale, scale);
                float x = 3 / scale, width = 888 / scale, bottom = 69 / scale, height = 63 / scale;
                for (int max : new int[]{256, 48, 96, 193}) {
                    int n = SpectrumVisualMath.fullBars(width, max);
                    float bar = SpectrumVisualMath.fullBarWidth(width, n);
                    canvas.clear(0);
                    assertTrue(bars.draw(canvas, fill, levels, n, bar, x, width, bottom, height, 1));
                    assertTrue(dst.readPixels(bm, 0, 0));
                    byte[] pixels = bm.readPixels();
                    double peak = 0, sum = 0;
                    for (int i = 0; i < w; i++) {
                        int j = Math.max(0, Math.min(n - 1, (int)(((i + .5) / scale - x + .75) / (bar + 1.5))));
                        double start = (x + j * (bar + 1.5f)) * scale;
                        float v = SpectrumVisualMath.fullLevel(levels, j, n);
                        float barHeight = v < .001f ? 0 : Math.max(1, height * v);
                        double radius = Math.min(1.6f, Math.min(bar, barHeight) * .25f) * scale;
                        for (int row = 0; row < h; row++) {
                            double expected = area(i + .5 - start, 69 - (row + .5),
                                    bar * scale, barHeight * scale, radius) * 255;
                            int actual = pixels[(row * w + i) * 4 + 3] & 255;
                            double error = Math.abs(expected - actual);
                            peak = Math.max(peak, error);
                            sum += error;
                        }
                    }
                    assertTrue(peak < 5 && sum / (w * h) < .12,
                            "scale=" + scale + " count=" + n + " peak=" + peak + " mean=" + sum / (w * h));
                }
                canvas.restoreToCount(state);
            }
            canvas.scale(.75f, .75f);
            assertFalse(bars.draw(canvas, fill, levels, 48, 5, 1, 320, 60, 18, 1));
        }
    }

    @Test void wingsUseTheSameCapRadiusAndSourceOverHalo() {
        assertTrue(SkijaNatives.ensureLoaded());
        final int w = 572, h = 128;
        try (var dst = Surface.makeRasterN32Premul(w, h); var bm = new Bitmap();
             var bars = new SpectrumCoverage(true);
             var fill = Shader.makeLinearGradient(0, 0, w, 0, new int[]{-1, -1})) {
            assertTrue(bm.allocN32Pixels(w, h));
            float[] levels = new float[96];
            for (int i = 0; i < 32; i++) {
                levels[32 + i] = i % 5 == 0 ? 0 : i == 1 ? .01f : ((i * 7) % 13) / 12f;
            }
            var canvas = dst.getCanvas();
            float left = 3.125f, width = 178.25f, height = 33.25f, bottom = 38.25f;
            int n = SpectrumVisualMath.bars(width, 32);
            float step = width / n, stroke = Math.min(2.8f, step * .43f);
            for (float scale : new float[]{1, 1.5f, 2.375f, 3}) {
                int state = canvas.save();
                canvas.scale(scale, scale);
                canvas.clear(0);
                assertTrue(bars.draw(canvas, fill, levels, 32, 32, n, stroke, step, left,
                        width, bottom, height, .81f));
                assertTrue(dst.readPixels(bm, 0, 0));
                byte[] pixels = bm.readPixels();
                double peak = 0;
                double radius = stroke * scale * .5, outer = .7 * scale;
                for (int i = 0; i < w; i++) {
                    int j = Math.max(0, Math.min(n - 1, (int)(((i + .5) / scale - left) / step)));
                    double px = i + .5 - (left + (j + .5f) * step) * scale + radius;
                    float v = levels[32 + j];
                    float edge = Math.min(1f, Math.min(j + 1, n - j) / 3f);
                    double barHeight = v < .008f ? 0 : Math.max(stroke, v * height * edge) * scale;
                    for (int y = 0; y < h; y++) {
                        double py = bottom * scale - y - .5;
                        double ink = area(px, py, 2 * radius, barHeight, radius) * .81;
                        double halo = barHeight == 0 ? 0 : area(px + outer, py + outer, 2 * (radius + outer),
                                barHeight + outer * 2, radius + outer) * .08 * .81;
                        double expected = 255 * (ink + (1 - ink) * halo);
                        peak = Math.max(peak, Math.abs(expected - (pixels[(y * w + i) * 4 + 3] & 255)));
                    }
                }
                assertTrue(peak < 5, "scale=" + scale + " peak=" + peak);
                canvas.restoreToCount(state);
            }
        }
    }
}

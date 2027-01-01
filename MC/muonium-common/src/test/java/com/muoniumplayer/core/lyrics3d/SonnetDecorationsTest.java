package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class SonnetDecorationsTest {
    @Test
    void linearGuideProgressPreservesSeparateDrawFadeAndParticleWindows() {
        assertEquals(0f, SonnetDecorations.guideDrawProgress(0f));
        assertEquals(0.5f, SonnetDecorations.guideDrawProgress(0.175f), 1e-6f);
        assertEquals(1f, SonnetDecorations.guideDrawProgress(0.35f));
        assertEquals(1f, SonnetDecorations.guideFade(0.4f));
        assertEquals(0.5f, SonnetDecorations.guideFade(0.55f), 1e-6f);
        assertEquals(0f, SonnetDecorations.guideFade(0.7f), 1e-6f);
        assertEquals(0f, SonnetDecorations.guideBurstProgress(0.3f));
        assertEquals(0.5f, SonnetDecorations.guideBurstProgress(0.65f), 1e-6f);
        assertTrue(SonnetDecorations.guideBurstProgress(0.85f) < 1f,
                "particles must outlive the guide strokes instead of disappearing with their .7 cutoff");
        assertEquals(1f, SonnetDecorations.guideBurstProgress(1f));
    }

    @Test
    void seededPlansKeepAllParticleShapesAndBothEmphasisThreadsWithoutGlobalRandomness() {
        Set<Integer> kinds = new HashSet<>();
        boolean foundSpline = false;
        boolean foundWithoutSpline = false;
        for (int seed = 0; seed < 32; seed++) {
            SonnetDecorations.GuidePlan emphasis = SonnetDecorations.guidePlan(seed, true);
            assertEquals(6, emphasis.particles().length);
            assertNotNull(emphasis.sCurve());
            assertNotNull(emphasis.ribbon());
            assertSame(emphasis, SonnetDecorations.guidePlan(seed, true), "reuse plans across frames");
            assertEquals(3, SonnetDecorations.guidePlan(seed, false).particles().length);
            for (SonnetDecorations.Particle particle : emphasis.particles()) {
                kinds.add(particle.kind());
                assertTrue(particle.size() >= 3f && particle.size() < 6.5f);
                assertTrue(particle.speed() >= 15f && particle.speed() < 60f);
                assertTrue(particle.rotationSpeed() >= -4f && particle.rotationSpeed() < 4f);
            }
            foundSpline |= emphasis.spline() != null;
            foundWithoutSpline |= emphasis.spline() == null;
        }
        assertEquals(Set.of(0, 1, 2, 3), kinds);
        assertTrue(foundSpline && foundWithoutSpline, "the swept HUD spline remains a seeded probabilistic accent");
    }

    @Nested
    @RequiresSkijaNative
    class NativePixels {
        @BeforeEach
        void loadNative() { assertTrue(SkijaNatives.ensureLoaded()); }

        @AfterEach
        void releaseOwnedResources() { SonnetDecorations.close(); }

        @Test
        void guideHasTaperedTailAndWhiteFilledHeadBeforeTextArrival() {
            Raster image = raster(1024, 640, c -> SonnetDecorations.drawGuide(c, 512f, 320f,
                    0x1AA6C8, 24f, -320f, -160f, 0.175f, true, 123));
            // At progress .175 the curve has drawn to t=.5, whose independently computed head is (-136,-50).
            int pixel = image.pixel(376, 270);
            assertTrue(red(pixel) > 220 && green(pixel) > 220 && blue(pixel) > 220,
                    "the guide needs a bright filled white core, not a star sprite or a uniform line");
            // These points lie on t=.1 and t=.4 of the main curve, far from threads and particles.
            int tail = image.peakAlpha(230, 187, 3);
            int headward = image.peakAlpha(342, 253, 3);
            assertTrue(tail > 0 && headward > tail * 4, "per-segment quadratic opacity must taper the tail");
            assertTrue(image.occupied(335, 245, 348, 262) > image.occupied(224, 179, 237, 196),
                    "the headward line must also be thicker than the tail");
        }

        @Test
        void threadsHaveAnActualHollowFollowingRing() {
            int seed = 0;
            for (; seed < 512; seed++) {
                SonnetDecorations.GuidePlan plan = SonnetDecorations.guidePlan(seed, false);
                if (plan.sCurve() != null && plan.ribbon() == null && plan.spline() == null) break;
            }
            assertTrue(seed < 512);
            SonnetDecorations.Curve curve = SonnetDecorations.guidePlan(seed, false).sCurve();
            int selectedSeed = seed;
            float progress = 0.24f;
            float t = (progress - curve.delay()) / 0.55f;
            float x = 512f + SonnetDecorations.bezier(curve.x0(), curve.x1(), curve.x2(), curve.x3(), t) * 90f;
            float y = 320f + SonnetDecorations.bezier(curve.y0(), curve.y1(), curve.y2(), curve.y3(), t) * 90f;
            Raster image = raster(1024, 640, c -> SonnetDecorations.drawGuide(c, 512f, 320f,
                    0x20B5FF, 90f, -900f, -700f, progress, false, selectedSeed));
            boolean foundHollowRim = false;
            for (int i = 0; i < 32; i++) {
                double angle = i * Math.PI / 16;
                int rim = image.peakAlpha(Math.round(x + (float) Math.cos(angle) * 12f),
                        Math.round(y + (float) Math.sin(angle) * 12f), 1);
                int gap = image.peakAlpha(Math.round(x + (float) Math.cos(angle) * 8f),
                        Math.round(y + (float) Math.sin(angle) * 8f), 0);
                foundHollowRim |= rim > 20 && gap == 0;
            }
            assertTrue(foundHollowRim, "a real ring must leave a transparent gap between its rim and filled head");
        }

        @Test
        void rectangularSplineSweepsAWhiteCoreWithARecedingTail() {
            int seed = 0;
            for (; seed < 4096; seed++) {
                SonnetDecorations.GuidePlan plan = SonnetDecorations.guidePlan(seed, false);
                SonnetDecorations.Spline s = plan.spline();
                if (plan.sCurve() == null && plan.ribbon() == null && s != null && s.x() > 0.2f && s.dx() > 1f) break;
            }
            assertTrue(seed < 4096);
            SonnetDecorations.Spline spline = SonnetDecorations.guidePlan(seed, false).spline();
            int selectedSeed = seed;
            float progress = spline.delay() + spline.duration() * 0.6f;
            // At local progress .6 the head is at .9 and the tail at .45 along the straight spline.
            Raster image = raster(1024, 640, c -> SonnetDecorations.drawGuide(c, 512f, 320f,
                    0x20B5FF, 100f, -900f, -700f, progress, false, selectedSeed));
            int middleX = Math.round(512f + (spline.x() + spline.dx() * 0.65f) * 100f);
            int middleY = Math.round(320f + (spline.y() + spline.dy() * 0.65f) * 100f);
            int tailX = Math.round(512f + (spline.x() + spline.dx() * 0.2f) * 100f);
            int tailY = Math.round(320f + (spline.y() + spline.dy() * 0.2f) * 100f);
            int aheadX = Math.round(512f + (spline.x() + spline.dx() * 1.05f) * 100f);
            int aheadY = Math.round(320f + (spline.y() + spline.dy() * 1.05f) * 100f);
            assertTrue(image.hasWhiteCore(middleX, middleY, 1), "the thick spline needs a filled narrow white core");
            assertFalse(image.hasWhiteCore(tailX, tailY, 1), "the receding tail must erase the beginning of the spline");
            assertFalse(image.hasWhiteCore(aheadX, aheadY, 1), "the trajectory must not be pre-drawn ahead of its head");
        }

        @Test
        void particlesOutliveStrokesDisperseAndThenVanish() {
            Raster late = guideAt(0.85f);
            Raster dying = guideAt(0.98f);
            assertTrue(late.occupied(190, 190, 322, 322) > 0);
            assertTrue(late.occupied(190, 190, 322, 322) > late.occupied(245, 245, 267, 267),
                    "particles must burst away from the word rather than stay fixed at its center");
            assertTrue(late.alphaMass() > dying.alphaMass(), "particle opacity and scale decay independently");
            for (int p : late.argb()) {
                if (alpha(p) > 0) assertTrue(red(p) <= green(p) * 0.3 + 2,
                        "only colored particles survive after .7, no white guide heads or spline cores");
            }
            assertEquals(0, guideAt(-0.01f).alphaMass());
            assertEquals(0, guideAt(1f).alphaMass());
            assertEquals(0, guideAt(1.1f).alphaMass());
        }

        @Test
        void localTransformsAreRestoredAndCloseCanRecreateAllOwnedResources() {
            Consumer<Canvas> draw = c -> {
                c.translate(20f, 30f);
                c.rotate(7f);
                c.scale(0.85f, 0.85f);
                int saves = c.getSaveCount();
                SonnetDecorations.drawGuide(c, 240f, 240f, 0x23B7FF, 32f, -100f, -50f, 0.24f, true, 18);
                assertEquals(saves, c.getSaveCount());
                // This marker uses the caller's original transform, which no decoration may change.
                SonnetDecorations.drawGuide(c, 70f, 70f, 0xFFFFFF, 20f, -20f, -10f, 0.24f, false, 0);
            };
            Raster first = raster(512, 512, draw);
            SonnetDecorations.close();
            SonnetDecorations.close();
            Raster afterClose = raster(512, 512, draw);
            assertArrayEquals(first.argb(), afterClose.argb());
            Raster marker = raster(512, 512, c -> {
                c.translate(20f, 30f);
                c.rotate(7f);
                c.scale(0.85f, 0.85f);
                SonnetDecorations.drawGuide(c, 70f, 70f, 0xFFFFFF, 20f, -20f, -10f, 0.24f, false, 0);
            });
            for (int y = 35; y < 115; y++) for (int x = 35; x < 115; x++) {
                assertEquals(marker.pixel(x, y), first.pixel(x, y), "local transform leaked into caller marker");
            }
        }

        @Test
        void directSeekAndIntermediateFramesProduceTheSameGuidePixels() {
            Raster direct = guideAt(0.43f);
            Raster seek = raster(512, 512, c -> {
                for (float p : new float[] {0f, 0.1f, 0.6f, 0.9f, 0.25f}) {
                    SonnetDecorations.drawGuide(c, 256f, 256f, 0x1AA6C8, 32f, -140f, -70f, p, true, 123);
                }
                c.clear(0);
                SonnetDecorations.drawGuide(c, 256f, 256f, 0x1AA6C8, 32f, -140f, -70f, 0.43f, true, 123);
            });
            assertArrayEquals(direct.argb(), seek.argb(), "absolute time must not depend on update history");
        }
    }

    private static Raster guideAt(float progress) {
        return raster(512, 512, c -> SonnetDecorations.drawGuide(c, 256f, 256f,
                0x1AA6C8, 32f, -140f, -70f, progress, true, 123));
    }
    private static Raster raster(int width, int height, Consumer<Canvas> draw) {
        try (Bitmap bitmap = new Bitmap()) {
            assertTrue(bitmap.allocPixels(ImageInfo.makeN32Premul(width, height)));
            try (Canvas canvas = new Canvas(bitmap)) {
                canvas.clear(0);
                draw.accept(canvas);
            }
            byte[] bytes = bitmap.readPixels();
            assertNotNull(bytes);
            int[] pixels = new int[width * height];
            for (int i = 0; i < pixels.length; i++) {
                int at = i * 4;
                pixels[i] = (bytes[at + 3] & 255) << 24 | (bytes[at + 2] & 255) << 16
                        | (bytes[at + 1] & 255) << 8 | bytes[at] & 255;
            }
            return new Raster(width, height, pixels);
        }
    }
    private record Raster(int width, int height, int[] argb) {
        int pixel(int x, int y) { return x < 0 || x >= width || y < 0 || y >= height ? 0 : argb[y * width + x]; }
        int peakAlpha(int x, int y, int radius) {
            int max = 0;
            for (int dy = -radius; dy <= radius; dy++) for (int dx = -radius; dx <= radius; dx++) {
                max = Math.max(max, alpha(pixel(x + dx, y + dy)));
            }
            return max;
        }
        int occupied(int x0, int y0, int x1, int y1) {
            int count = 0;
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
                if (alpha(pixel(x, y)) > 0) count++;
            }
            return count;
        }
        boolean hasWhiteCore(int x, int y, int radius) {
            for (int dy = -radius; dy <= radius; dy++) for (int dx = -radius; dx <= radius; dx++) {
                int p = pixel(x + dx, y + dy);
                if (red(p) > 16 && red(p) * 3 > blue(p)) return true;
            }
            return false;
        }
        long alphaMass() {
            long sum = 0;
            for (int pixel : argb) sum += alpha(pixel);
            return sum;
        }
    }
    private static int alpha(int pixel) { return pixel >>> 24; }
    private static int red(int pixel) { return pixel >>> 16 & 255; }
    private static int green(int pixel) { return pixel >>> 8 & 255; }
    private static int blue(int pixel) { return pixel & 255; }
}

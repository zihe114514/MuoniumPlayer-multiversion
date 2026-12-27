package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaText;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Picture;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class SonnetCanvasRendererTest {
    private static final int WIDTH = 960, HEIGHT = 540;

    @Test void productionPictureContainsRealTextArtworkAndBothSubswitchesRemoveTheirLayers() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        List<LyricLine> lines = fixture();
        String seed = seedFor(lines, SonnetTypography.Kind.TYPE_IMPACT);
        try (CFontRenderer bold = new CFontRenderer(font("/muonium/fonts/sfbold.otf"), 25, font("/muonium/fonts/pf_middleblack.ttf"));
             CFontRenderer regular = new CFontRenderer(latin, 25, cjk);
             SonnetCanvasRenderer renderer = new SonnetCanvasRenderer(new SonnetTextFonts(bold, regular));
             SonnetFrameSurface raster = new SonnetFrameSurface()) {
            renderer.updateProgram(lines, 1, seed);
            WorldLyricsSettings settings = settings();
            double now = 1480;
            int[] full = render(renderer, raster, now, settings);
            settings.sonnetDecorations = false;
            int[] withoutDecor = render(renderer, raster, now, settings);
            settings.sonnetGlyphEffects = false;
            int[] core = render(renderer, raster, now, settings);
            assertTrue(visible(core) > 100, "Disabling optional effects must keep the animated lyric body");
            assertFalse(Arrays.equals(full, withoutDecor), "Guide/particle switch must change production pixels");
            assertFalse(Arrays.equals(core, withoutDecor), "Typography switch must remove outline/SCREEN/echo pixels");
            settings.sonnetDecorations = settings.sonnetGlyphEffects = true;
            assertArrayEquals(full, render(renderer, raster, now, settings), "A direct seek must reproduce the same frame");
            assertFalse(Arrays.equals(full, render(renderer, raster, now + 160, settings)), "Effects must actually move");
            String output = System.getenv("MUONIUM_SONNET_RENDER_PROBE_DIR");
            if (output != null && !output.isEmpty()) {
                Path directory = Path.of(output);
                Files.createDirectories(directory);
                ImageIO.write(image(full), "png", directory.resolve("all-effects.png").toFile());
                ImageIO.write(image(withoutDecor), "png", directory.resolve("glyph-effects.png").toFile());
                ImageIO.write(image(core), "png", directory.resolve("core-only.png").toFile());
                BufferedImage contact = new BufferedImage(WIDTH * 3, HEIGHT * 2, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = contact.createGraphics();
                for (int i = 0; i < 6; i++) {
                    int[] pixels = render(renderer, raster, 900 + i * 500, settings);
                    graphics.drawImage(image(pixels), i % 3 * WIDTH, i / 3 * HEIGHT, null);
                }
                graphics.dispose();
                ImageIO.write(contact, "png", directory.resolve("timeline-contact.png").toFile());
                for (int i = 0; i < 60; i++) {
                    int[] pixels = render(renderer, raster, 750 + i * 60, settings);
                    ImageIO.write(image(pixels), "png", directory.resolve(String.format("frame-%03d.png", i)).toFile());
                }
            }
        } finally { SonnetDecorations.close(); }
    }

    @Test void stableGlyphBatchMatchesPerGlyphRasterWithAllTextEffects() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        List<LyricLine> lines = fixture();
        String seed = seedFor(lines, SonnetTypography.Kind.TYPE_IMPACT);
        try (CFontRenderer bold = new CFontRenderer(font("/muonium/fonts/sfbold.otf"), 25,
                font("/muonium/fonts/pf_middleblack.ttf"));
             CFontRenderer regular = new CFontRenderer(latin, 25, cjk);
             SonnetCanvasRenderer renderer = new SonnetCanvasRenderer(new SonnetTextFonts(bold, regular));
             SonnetFrameSurface raster = new SonnetFrameSurface()) {
            renderer.updateProgram(lines, 1, seed);
            WorldLyricsSettings settings = settings();
            settings.glowEnabled = true;
            settings.glowStrength = 0.32f;
            settings.glowSpread = 0.8f;
            boolean compared = false;
            boolean dispersionCompared = false;
            for (double now : new double[]{1900, 2300, 2700, 3100, 3500, 3900, 2300}) {
                renderer.stableGlyphBatching = true;
                int[] batched = render(renderer, raster, now, settings);
                int batchedCount = renderer.stableGlyphCountLastFrame;
                dispersionCompared |= renderer.dispersionGlyphCountLastFrame >= 2;
                assertTrue(renderer.dispersionGlyphCountLastFrame <= batchedCount);
                if (batchedCount < 2) continue;
                renderer.stableGlyphBatching = false;
                int[] legacy = render(renderer, raster, now, settings);
                double error = premultipliedMeanError(batched, legacy);
                assertTrue(error < 1.25, "Stable RSXform batch changed the rendered frame at " + now
                        + "ms; premultiplied mean error=" + error + ", batched glyphs=" + batchedCount);
                compared = true;
            }
            assertTrue(compared, "Fixture must reach a stable multi-glyph prefix for comparison");
            assertTrue(dispersionCompared, "Compare the stable red/cyan pass too");
        } finally { SonnetDecorations.close(); }
    }

    @Test void cachedInkPreservesDispersedTextWhenItMovesSettlesAndSeeks() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        var lyrics = fixture();
        try (var bold = new CFontRenderer(font("/muonium/fonts/sfbold.otf"), 25, font("/muonium/fonts/pf_middleblack.ttf"));
             var regular = new CFontRenderer(font("/muonium/fonts/sfregular.otf"), 25, font("/muonium/fonts/pf_normal.ttf"));
             var raster = new SonnetFrameSurface()) {
            var options = settings();
            options.glowEnabled = true;
            options.glowStrength = .35f;
            options.glowSpread = 1.3f;
            options.glowTier = 2;
            for (var kind : new SonnetTypography.Kind[]{
                    SonnetTypography.Kind.TYPE_IMPACT, SonnetTypography.Kind.EDITORIAL_COLUMN}) {
                String seed = seedFor(lyrics, kind);
                var liveFonts = new SonnetTextFonts(bold, regular);
                liveFonts.cachedInk = false;
                try (var live = new SonnetCanvasRenderer(liveFonts);
                     var cached = new SonnetCanvasRenderer(new SonnetTextFonts(bold, regular))) {
                    live.updateProgram(lyrics, 1, seed);
                    cached.updateProgram(lyrics, 1, seed);
                    for (int t : new int[]{1550, 2570, 3860, 1820}) {
                        int[] reference = render(live, raster, t, options);
                        int[] actual = render(cached, raster, t, options);
                        assertTrue(visible(reference) > 0);
                        double delta = premultipliedMeanError(reference, actual);
                        assertTrue(delta < 1.75, kind + " time=" + t + " mean channel error=" + delta);
                    }
                }
            }
        } finally { SonnetDecorations.close(); }
    }

    @Test void cachedWideGlowLayersMatchLiveBlurAndDoNotDependOnCacheWarmth() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        List<LyricLine> lines = fixture();
        String seed = seedFor(lines, SonnetTypography.Kind.TYPE_IMPACT);
        try (CFontRenderer bold = new CFontRenderer(font("/muonium/fonts/sfbold.otf"), 25,
                font("/muonium/fonts/pf_middleblack.ttf"));
             CFontRenderer regular = new CFontRenderer(latin, 25, cjk);
             SonnetFrameSurface raster = new SonnetFrameSurface()) {
            SonnetTextFonts liveFonts = new SonnetTextFonts(bold, regular);
            liveFonts.cachedGlow = false;
            try (SonnetCanvasRenderer cached = new SonnetCanvasRenderer(new SonnetTextFonts(bold, regular));
                 SonnetCanvasRenderer live = new SonnetCanvasRenderer(liveFonts)) {
                cached.updateProgram(lines, 1, seed);
                live.updateProgram(lines, 1, seed);
                for (float spread : new float[]{0.5f, 1.0f, 1.6f}) {
                    for (int tier : new int[]{com.muoniumplayer.core.rendering.font.TextGlow.GLOW_TIER_ULTRA,
                            com.muoniumplayer.core.rendering.font.TextGlow.GLOW_TIER_HIGH}) {
                        WorldLyricsSettings settings = settings();
                        settings.glowEnabled = true;
                        settings.glowStrength = 0.45f;
                        settings.glowSpread = spread;
                        settings.glowTier = tier;
                        WorldLyricsSettings dark = settings();
                        for (double now : new double[]{1480, 2300, 3100}) {
                            int[] cold = render(cached, raster, now, settings);
                            int[] reference = render(live, raster, now, settings);
                            double glowWeight = premultipliedMeanError(reference, render(live, raster, now, dark));
                            double error = premultipliedMeanError(cold, reference);
                            assertTrue(glowWeight > 0.5, "Fixture glow must be visible to compare; weight=" + glowWeight);
                            assertTrue(error < glowWeight * 0.05, "Cached wide glow drifted from the live blur at "
                                    + now + "ms spread " + spread + " tier " + tier + ": error=" + error + ", glow weight=" + glowWeight);
                            assertArrayEquals(cold, render(cached, raster, now, settings),
                                    "A frame must not depend on whether its glow masks were already baked");
                        }
                    }
                }
            }
        } finally { SonnetDecorations.close(); }
    }

    @Test void cachedShotColorsMatchFreshPixelsAndRefreshOnSettingsChange() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        var lines = fixture();
        String seed = seedFor(lines, SonnetTypography.Kind.TYPE_IMPACT);
        try (CFontRenderer source = new CFontRenderer(latin, 25, cjk);
             SonnetCanvasRenderer renderer = new SonnetCanvasRenderer(new SonnetTextFonts(source, source));
             SonnetCanvasRenderer reference = new SonnetCanvasRenderer(new SonnetTextFonts(source, source));
             SonnetFrameSurface raster = new SonnetFrameSurface()) {
            // Isolate color reuse from history-dependent prewarming of native text batches.
            renderer.stableGlyphBatching = false;
            reference.stableGlyphBatching = false;
            var options = settings();
            options.glowEnabled = true;
            options.glowStrength = 0.32f;
            options.glowColorMode = 1;
            options.keywordColors = "微光:#80C0FF, invalid:not-a-color";
            renderer.updateProgram(lines, 1, seed);
            reference.updateProgram(lines, 1, seed);
            render(renderer, raster, 2100, options);
            assertArrayEquals(render(reference, raster, 2350, options), render(renderer, raster, 2350, options));
            int[] old = render(renderer, raster, 2350, options);
            options.colorCustom = true;
            options.colorRgb = 0xE08040;
            options.keywordColors = "微光:#C080FF";
            reference.updateProgram(lines, 2, seed);
            int[] refreshed = render(renderer, raster, 2350, options);
            assertFalse(java.util.Arrays.equals(old, refreshed));
            assertArrayEquals(render(reference, raster, 2350, options), refreshed);
        } finally { SonnetDecorations.close(); }
    }

    private static Object maskField(Object owner, String name) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static CompletableFuture<?> pendingMasks(Object masks) throws ReflectiveOperationException {
        Object batch = maskField(masks, "pending");
        assertNotNull(batch);
        return (CompletableFuture<?>) maskField(batch, "result");
    }

    @Test void maskWorkerPublishesOnlyCompleteBatchesAndMatchesSynchronousPixels() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        var lyrics = fixture();
        var seed = seedFor(lyrics, SonnetTypography.Kind.TYPE_IMPACT);
        try (CFontRenderer source = new CFontRenderer(latin, 25, cjk);
             SonnetFrameSurface raster = new SonnetFrameSurface()) {
            for (int tier = 0; tier <= 2; tier++) {
                var settings = settings();
                settings.glowEnabled = true;
                settings.glowStrength = .6f;
                settings.glowSpread = 1.3f;
                settings.glowTier = tier;
                SonnetTextFonts fonts = new SonnetTextFonts(source, source);
                try (var warm = new SonnetCanvasRenderer(fonts);
                     var cold = new SonnetCanvasRenderer(new SonnetTextFonts(source, source))) {
                    warm.updateProgram(lyrics, 1, seed);
                    cold.updateProgram(lyrics, 1, seed);
                    Object masks = maskField(fonts, "glowMasks");
                    var entries = (java.util.Map<?, ?>) maskField(masks, "masks");
                    try (Picture ignored = warm.record(0, 620, settings, WIDTH, HEIGHT)) {
                        assertFalse(fonts.canPrewarm());
                        assertNotNull(pendingMasks(masks).get(10, TimeUnit.SECONDS));
                        assertTrue(entries.isEmpty(), "工作线程不得直接修改渲染缓存");
                    }
                    fonts.beginFrame();
                    assertEquals(new int[] {1, 2, 4}[tier], entries.size());
                    settings.glowColorRgb = 0xED9B23;
                    settings.keywordColors = "微光:123456";
                    assertArrayEquals(render(cold, raster, 1120, settings), render(warm, raster, 1120, settings));
                    assertArrayEquals(render(cold, raster, 1000, settings), render(warm, raster, 1000, settings));
                }
            }
        } finally { SonnetDecorations.close(); }
    }

    @Test void simultaneousNewGlyphsCanPrewarmPastTheFirstTwelveCandidates() throws Exception {
        var line = new LyricLine(1000, "微光 穿过 漫长 夜色 落在 你的 肩上");
        line.duration = 3200;
        for (String word : line.lyric.split(" ")) line.words.add(new LyricLine.Word(word, 1000, 280));
        var lyrics = List.of(line);
        var options = settings();
        options.glowEnabled = true;
        options.glowStrength = .6f;
        options.glowSpread = 1;
        options.glowTier = 2;
        try (var source = new CFontRenderer(font("/muonium/fonts/sfregular.otf"), 25,
                font("/muonium/fonts/pf_normal.ttf"))) {
            var fonts = new SonnetTextFonts(source, source);
            try (var warm = new SonnetCanvasRenderer(fonts);
                 var cold = new SonnetCanvasRenderer(new SonnetTextFonts(source, source));
                 var raster = new SonnetFrameSurface()) {
                String seed = seedFor(lyrics, SonnetTypography.Kind.TYPE_IMPACT);
                warm.updateProgram(lyrics, 1, seed);
                cold.updateProgram(lyrics, 1, seed);
                var masks = maskField(fonts, "glowMasks");
                for (int t = 750; t < 950; t += 10) {
                    try (Picture ignored = warm.record(0, t, options, WIDTH, HEIGHT)) {
                        if (maskField(masks, "pending") != null)
                            pendingMasks(masks).get(10, TimeUnit.SECONDS);
                    }
                }
                fonts.beginFrame();
                assertTrue(fonts.canPrewarm());
                for (char c : line.lyric.replace(" ", "").toCharArray()) {
                    assertFalse(fonts.prewarmGlyph(String.valueOf(c), options), "漏预热 " + c);
                }
                assertArrayEquals(render(cold, raster, 1150, options), render(warm, raster, 1150, options));
            }
        } finally { SonnetDecorations.close(); }
    }

    @Test void aFullMaskCacheCanKeepPrewarmingWithoutEvictingRecentGlyphs() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        try (CFontRenderer source = new CFontRenderer(latin, 25, cjk);
             SonnetTextFonts fonts = new SonnetTextFonts(source, source)) {
            var settings = settings();
            settings.glowEnabled = true;
            settings.glowStrength = .6f;
            settings.glowSpread = 1f;
            settings.glowTier = 2;
            var masks = (SonnetTextFonts.GlowMasks) maskField(fonts, "glowMasks");
            var entries = (java.util.Map<?, ?>) maskField(masks, "masks");
            var bold = (CFontRenderer) maskField(fonts, "bold");
            var hot = masks.glyph(bold, false, "0", 1.25f, 1f);
            var cold = masks.glyph(bold, false, "1", 1.25f, 1f);
            for (int i = 2; i < 512; i++) {
                assertNotNull(masks.glyph(bold, false, Integer.toString(i), 1.25f, 1f));
            }
            assertEquals(512, entries.size());
            fonts.beginFrame();
            assertFalse(fonts.prewarmGlyph("光", settings), "满缓存中所有遮罩仍在使用");
            assertNull(maskField(masks, "pending"));
            for (int i = 0; i < 32; i++) {
                fonts.beginFrame();
                assertSame(hot, masks.glyph(bold, false, "0", 1.25f, 1f));
            }
            assertTrue(fonts.prewarmGlyph("光", settings));
            assertNotNull(pendingMasks(masks).get(10, TimeUnit.SECONDS));
            fonts.beginFrame();
            assertTrue(cold.image.isClosed());
            assertFalse(hot.image.isClosed());
            assertEquals(512, entries.size());
            assertTrue((long) maskField(masks, "bytes") <= (24L << 20));
            assertFalse(fonts.prewarmGlyph("光", settings), "新字所有层都应命中");
        }
    }

    @Test void retiredPrefixesAndCancelledMasksCannotEnterTheCache() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        try (CFontRenderer source = new CFontRenderer(latin, 25, cjk);
             SonnetTextFonts fonts = new SonnetTextFonts(source, source)) {
            var settings = settings();
            settings.glowEnabled = true;
            settings.glowTier = 2;
            settings.glowSpread = 1.3f;
            settings.glowStrength = .5f;
            Object masks = maskField(fonts, "glowMasks");
            var entries = (java.util.Map<?, ?>) maskField(masks, "masks");
            var program = SonnetProgram.compile(fixture(), seedFor(fixture(), SonnetTypography.Kind.TYPE_IMPACT));
            SonnetTextScene scene = new SonnetTextScene(program.shots.get(0), fonts, 1280, 720);
            try {
                var segment = scene.segments.stream().filter(s -> !s.staff && s.glyphs.size() >= 2
                        && s.box.role != SonnetTypography.Role.DECORATION).findFirst().orElseThrow();
                var blob = segment.prewarmStableBlob(fonts, 2);
                assertNotNull(blob);
                assertTrue(fonts.prewarm(segment.box.role, blob, settings));
                var work = pendingMasks(masks);
                segment.close();
                assertTrue(blob.isClosed());
                assertNotNull(work.get(10, TimeUnit.SECONDS));
                fonts.beginFrame();
                assertTrue(entries.isEmpty());
                assertTrue(fonts.prewarmGlyph("A", settings));
                assertFalse(fonts.prewarmGlyph("B", settings));
                fonts.cancelPrewarm();
                assertNull(maskField(masks, "pending"));
                fonts.beginFrame();
                assertTrue(entries.isEmpty());
                assertTrue(fonts.canPrewarm());
                assertTrue(fonts.prewarmGlyph("C", settings));
                var ready = (SonnetTextFonts.GlowMasks.Mask[]) pendingMasks(masks).get(10, TimeUnit.SECONDS);
                assertTrue(ready.length > 0);
                assertFalse(ready[0].image.isClosed());
                fonts.cancelPrewarm();
                for (var mask : ready) {
                    assertTrue(mask.image.isClosed());
                    assertTrue(mask.bitmap.isClosed());
                }
                fonts.beginFrame();
                assertTrue(entries.isEmpty(), "取消后不能领取已交付的原生遮罩");
            } finally { scene.close(); }
        }
    }

    @Test void prewarmedStableBlobIsPromotedWithoutRebuildingAtTheRevealBoundary() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        try (CFontRenderer source = new CFontRenderer(latin, 25, cjk);
             SonnetTextFonts fonts = new SonnetTextFonts(source, source)) {
            SonnetProgram program = SonnetProgram.compile(fixture(),
                    seedFor(fixture(), SonnetTypography.Kind.TYPE_IMPACT));
            SonnetTextScene scene = new SonnetTextScene(program.shots.get(0), fonts, 1280, 720);
            try {
                SonnetTextScene.Segment segment = scene.segments.stream()
                        .filter(candidate -> !candidate.staff && candidate.glyphs.size() >= 2)
                        .findFirst().orElseThrow();
                double ghostDuration = SonnetTextMotion.ghostDuration(scene.shot.endMs - scene.shot.startMs);
                double ready = segment.stableReadyMs(2, ghostDuration);
                scene.update(ready - 200);
                io.github.humbleui.skija.TextBlob prepared = segment.prewarmStableBlob(fonts, 2);
                assertNotNull(prepared, "The future stable prefix should be built during the lead-in");
                scene.update(ready + 1);
                assertSame(prepared, segment.stableBlob(fonts, 2),
                        "The reveal boundary must promote the prewarmed native blob instead of rebuilding it");
            } finally {
                scene.close();
            }
        }
    }

    @Test void everyShotRendersThroughTheSameCanvasPipelineWithoutMissingGraphemes() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        List<LyricLine> lines = fixture();
        try (CFontRenderer bold = new CFontRenderer(latin, 25, cjk);
             CFontRenderer regular = new CFontRenderer(latin, 25, cjk);
             SonnetCanvasRenderer renderer = new SonnetCanvasRenderer(new SonnetTextFonts(bold, regular));
             SonnetFrameSurface raster = new SonnetFrameSurface()) {
            BufferedImage contact = new BufferedImage(WIDTH * 4, HEIGHT * 2, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = contact.createGraphics();
            int i = 0;
            for (SonnetTypography.Kind kind : SonnetTypography.Kind.values()) {
                String seed = seedFor(lines, kind);
                renderer.updateProgram(lines, 1, seed);
                int[] pixels = render(renderer, raster, 3100, settings());
                assertTrue(visible(pixels) > 200, "Missing text for " + kind);
                graphics.drawImage(image(pixels), i % 4 * WIDTH, i / 4 * HEIGHT, null);
                graphics.setColor(java.awt.Color.WHITE);
                graphics.setFont(new Font("Dialog", Font.PLAIN, 18));
                graphics.drawString(kind.name(), i % 4 * WIDTH + 18, i / 4 * HEIGHT + 28);
                i++;
            }
            graphics.dispose();
            String output = System.getenv("MUONIUM_SONNET_RENDER_PROBE_DIR");
            if (output != null && !output.isEmpty()) {
                Files.createDirectories(Path.of(output));
                ImageIO.write(contact, "png", Path.of(output).resolve("seven-layouts.png").toFile());
            }
        } finally { SonnetDecorations.close(); }
    }

    @Test void allSevenLayoutsKeepSettledWordsStillWithoutPanningZoomRotationOrParallax() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        LyricLine line = new LyricLine(1000, "微光 穿过 漫长 夜色 落在 你的 肩上");
        line.duration = 10000;
        for (String word : line.lyric.split(" ")) line.words.add(new LyricLine.Word(word, 1000, 300));
        List<LyricLine> lyrics = List.of(line);
        try (CFontRenderer bold = new CFontRenderer(latin, 25, cjk);
             CFontRenderer regular = new CFontRenderer(latin, 25, cjk);
             SonnetTextFonts fonts = new SonnetTextFonts(bold, regular);
             SonnetCanvasRenderer renderer = new SonnetCanvasRenderer(new SonnetTextFonts(bold, regular));
             SonnetFrameSurface raster = new SonnetFrameSurface()) {
            WorldLyricsSettings options = settings();
            options.sonnetDecorations = false;
            BufferedImage contact = new BufferedImage(WIDTH * 4, HEIGHT * 2, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = contact.createGraphics();
            int index = 0;
            for (SonnetTypography.Kind kind : SonnetTypography.Kind.values()) {
                String seed = seedFor(lyrics, kind);
                SonnetProgram program = SonnetProgram.compile(lyrics, seed);
                SonnetTextScene scene = new SonnetTextScene(program.shots.get(0), fonts, 1280, 720);
                float centerX = scene.layoutCenterX, centerY = scene.layoutCenterY, scale = scene.layoutScale;
                scene.update(4000);
                for (SonnetTextScene.Segment segment : scene.segments) {
                    for (SonnetTextScene.Glyph glyph : segment.glyphs) {
                        assertEquals(glyph.baseX, glyph.x, 1e-5, kind + " must settle at its layout X");
                        assertEquals(glyph.baseY, glyph.y, 1e-5, kind + " must settle at its layout Y");
                        assertEquals(1, glyph.scale, 1e-6, kind + " must not keep a camera/depth scale");
                        assertEquals(segment.box.rotationRad, glyph.rotation, 1e-6);
                    }
                    if (segment.box.role == SonnetTypography.Role.DECORATION) continue;
                    assertTrue((segment.x - segment.box.width / 2 - centerX) * scale >= -1280 * 0.43f - 0.01f);
                    assertTrue((segment.x + segment.box.width / 2 - centerX) * scale <= 1280 * 0.43f + 0.01f);
                    assertTrue((segment.y - segment.box.height / 2 - centerY) * scale >= -720 * 0.4f - 0.01f);
                    assertTrue((segment.y + segment.box.height / 2 - centerY) * scale <= 720 * 0.4f + 0.01f);
                }
                scene.update(8000);
                assertEquals(centerX, scene.layoutCenterX); assertEquals(centerY, scene.layoutCenterY);
                assertEquals(scale, scene.layoutScale, "Placement is determined once from the complete layout");
                renderer.updateProgram(lyrics, 1, seed);
                int[] settled = render(renderer, raster, 4000, options);
                options.sonnetDecorations = true;
                assertArrayEquals(settled, render(renderer, raster, 4000, options),
                        kind + " must leave no frames or geometry after the guide fades");
                options.sonnetDecorations = false;
                assertTrue(visible(settled) > 100, kind + " must keep the whole core layout visible");
                assertArrayEquals(settled, render(renderer, raster, 8000, options),
                        kind + " pixels must not drift as playback advances after entry");
                assertFalse(Arrays.equals(settled, render(renderer, raster, 1150, options)),
                        "Removing the camera must retain the actual text entrance animation");
                graphics.drawImage(image(settled), index % 4 * WIDTH, index / 4 * HEIGHT, null);
                graphics.setColor(java.awt.Color.WHITE); graphics.setFont(new Font("Dialog", Font.PLAIN, 18));
                graphics.drawString(kind.name(), index % 4 * WIDTH + 18, index / 4 * HEIGHT + 28);
                index++;
            }
            graphics.dispose();
            String output = System.getenv("MUONIUM_SONNET_RENDER_PROBE_DIR");
            if (output != null && !output.isEmpty()) {
                Files.createDirectories(Path.of(output));
                ImageIO.write(contact, "png", Path.of(output).resolve("static-seven-layouts.png").toFile());
            }
        } finally { SonnetDecorations.close(); }
    }

    @Test void earlierWordsDoNotFollowLaterWordRevealsInTheSameLayout() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        try (CFontRenderer source = new CFontRenderer(latin, 25, cjk);
             SonnetTextFonts fonts = new SonnetTextFonts(source, source)) {
            for (SonnetTypography.Kind kind : SonnetTypography.Kind.values()) {
                SonnetProgram program = SonnetProgram.compile(fixture(), seedFor(fixture(), kind));
                SonnetTextScene scene = new SonnetTextScene(program.shots.get(0), fonts, 1280, 720);
                SonnetTextScene.Glyph first = scene.segments.stream()
                        .filter(segment -> segment.box.role != SonnetTypography.Role.DECORATION)
                        .flatMap(segment -> segment.glyphs.stream())
                        .min(java.util.Comparator.comparingDouble(glyph -> glyph.startMs)).orElseThrow();
                scene.update(first.settleMs + 1);
                float x = first.x, y = first.y, scale = first.scale, rotation = first.rotation;
                scene.update(first.settleMs + 450);
                assertEquals(x, first.x); assertEquals(y, first.y);
                assertEquals(scale, first.scale); assertEquals(rotation, first.rotation);
            }
        }
    }

    @Test void gpuRejectionDoesNotReplayARasterCanvasOnTheRenderThread() {
        try (SonnetFrameSurface surface = new SonnetFrameSurface()) {
            io.github.humbleui.skija.Canvas canvas = surface.begin(32, 32);
            try (io.github.humbleui.skija.Paint paint = new io.github.humbleui.skija.Paint().setColor(0x80FF4080)) {
                canvas.drawRect(io.github.humbleui.types.Rect.makeXYWH(4, 5, 15, 10), paint);
            }
            try (Picture picture = surface.finish()) {
                int[] reference = surface.rasterize(picture, 32, 32).clone();
                WorldLyricsRenderer.Host host = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                        WorldLyricsRenderer.Host.class.getClassLoader(), new Class<?>[]{WorldLyricsRenderer.Host.class},
                        (proxy, method, args) -> {
                            if (method.getName().equals("drawSonnetCanvas")) return false;
                            throw new AssertionError("Unexpected fallback call: " + method.getName());
                        });
                assertFalse(surface.present(host, picture, 32, 32, 20, 20, 1));
                assertEquals(0x808040FF, reference[6 * 32 + 5], "Raster reference must use straight ABGR");
            }
        }
    }

    @Test void hostUsesTheShotAnchorAndIgnoresUndrawnRowProtectionAcrossGroupedLines() throws Exception {
        List<LyricLine> previous = new java.util.ArrayList<>(com.muoniumplayer.core.ncm.music.CloudMusic.lyrics);
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        try (CFontRenderer bold = new CFontRenderer(latin, 25, cjk);
             CFontRenderer regular = new CFontRenderer(latin, 25, cjk);
             SonnetCanvasRenderer renderer = new SonnetCanvasRenderer(new SonnetTextFonts(bold, regular))) {
            com.muoniumplayer.core.ncm.music.CloudMusic.lyrics.clear();
            com.muoniumplayer.core.ncm.music.CloudMusic.lyrics.addAll(fixture());
            com.muoniumplayer.core.ncm.music.CloudMusic.lyricsRevision++;
            final float[] values = new float[2];
            final Picture[] submitted = new Picture[1];
            final int[] pushes = new int[1], pops = new int[1];
            WorldLyricsRenderer.Host host = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                    WorldLyricsRenderer.Host.class.getClassLoader(), new Class<?>[]{WorldLyricsRenderer.Host.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "supportsSonnetCanvas": return true;
                            case "pushBillboard": values[0] = (float) args[5]; pushes[0]++; return null;
                            case "popBillboard": pops[0]++; return null;
                            case "drawSonnetCanvas": submitted[0] = (Picture) args[0]; values[1] = (float) args[7]; return true;
                            default: return null;
                        }
                    });
            WorldLyricsState.SpawnedLine line = new WorldLyricsState.SpawnedLine(List.of("微光"),
                    1000, 1000, 0, 0, 10, 0, 0, new long[]{0, 200});
            WorldLyricsState.Row first = new WorldLyricsState.Row(line, 0, 0, 10, 0, 0, 0,
                    0, 0, 42, 0.4f, 0, true, 0.4f);
            WorldLyricsSettings settings = settings(); settings.keepDistance = false;
            com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot snap =
                    new com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot(1, 1, 1500, 5000, true, null, null);
            long now = 1_000_000_000L;
            assertTrue(renderer.draw(new WorldLyricsState.Frame(List.of(first), true), null, settings, host, snap, now));
            Picture original = submitted[0];
            assertNotNull(original);
            float expectedScale = values[0];
            assertEquals(1, values[1], 1e-6);
            WorldLyricsState.Row next = new WorldLyricsState.Row(line, 8, 0, 20, 0, 0, 0,
                    0, 0, 73, 0.15f, 0, true, 0.5f);
            var nextFrame = new WorldLyricsState.Frame(List.of(next), true);
            assertTrue(renderer.draw(nextFrame, null, settings, host, snap, now + 4_166_666L));
            assertSame(original, submitted[0], "播放位置未变，仍提交同一份录制");
            var forward = new com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot(
                    1, 1, 1508, 5000, true, null, null);
            assertTrue(renderer.draw(nextFrame, null, settings, host, forward, now + 8_333_333L));
            int cap = Integer.getInteger("muonium.lyrics3d.sonnetFps", 0);
            if (cap <= 0) assertNotSame(original, submitted[0], "120 Hz 下前进一帧就重录");
            if (cap == 60) assertSame(original, submitted[0], "显式 60 FPS 时保留选定的间隔");
            assertEquals(expectedScale, values[0], 1e-6, "Another row must not resize a fixed shot plane");
            assertEquals(1f, values[1], 1e-6,
                    "Single-row fades cannot dim or truncate the independently animated shot");
            assertEquals(pushes[0], pops[0], "The production host stack must be balanced");
            var held = new LyricLine(1000, "微光 穿过 夜色");
            held.duration = 10000;
            for (String word : held.lyric.split(" ")) held.words.add(new LyricLine.Word(word, 1000, 300));
            com.muoniumplayer.core.ncm.music.CloudMusic.lyrics.clear();
            com.muoniumplayer.core.ncm.music.CloudMusic.lyrics.add(held);
            com.muoniumplayer.core.ncm.music.CloudMusic.lyricsRevision++;
            var steady = new com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot(
                    1, 1, 4500, 12000, true, null, null);
            var later = new com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot(
                    1, 1, 4850, 12000, true, null, null);
            assertTrue(renderer.draw(nextFrame, null, settings, host, steady, now + 100_000_000L));
            Picture heldPicture = submitted[0];
            assertTrue(renderer.draw(nextFrame, null, settings, host, later, now + 450_000_000L));
            assertSame(heldPicture, submitted[0], "落位后应沿用纹理，继续提交公告牌");
            settings.glowEnabled = true;
            settings.glowTier = 1;
            settings.glowColorRgb = 0x336699;
            assertTrue(renderer.draw(nextFrame, null, settings, host, later, now + 460_000_000L));
            assertNotSame(heldPicture, submitted[0]);
            Picture beforeEdit = submitted[0];
            settings.glowTier++;
            settings.glowColorRgb--;
            assertTrue(renderer.draw(nextFrame, null, settings, host, later, now + 470_000_000L));
            assertNotSame(beforeEdit, submitted[0], "质量和颜色的旧哈希值相同也必须重画");
            Picture beforeSeek = submitted[0];
            assertTrue(renderer.draw(nextFrame, null, settings, host, forward, now + 480_000_000L));
            assertNotSame(beforeSeek, submitted[0], "回拖至入场中途必须重画");
            assertEquals(pushes[0], pops[0], "The production host stack must be balanced");
        } finally {
            com.muoniumplayer.core.ncm.music.CloudMusic.lyrics.clear();
            com.muoniumplayer.core.ncm.music.CloudMusic.lyrics.addAll(previous);
            com.muoniumplayer.core.ncm.music.CloudMusic.lyricsRevision++;
            SonnetDecorations.close();
        }
    }

    @Test void titleScreenHeartbeatReleasesIdleNativeFontsAndClearsTheRenderer() throws Exception {
        Font latin = font("/muonium/fonts/sfregular.otf"), cjk = font("/muonium/fonts/pf_normal.ttf");
        java.lang.reflect.Field singleton = SonnetCanvasRenderer.class.getDeclaredField("instance");
        java.lang.reflect.Field last = SonnetCanvasRenderer.class.getDeclaredField("lastRenderNanos");
        java.lang.reflect.Field fontField = SonnetTextFonts.class.getDeclaredField("bold");
        singleton.setAccessible(true); last.setAccessible(true); fontField.setAccessible(true);
        SonnetCanvasRenderer.release();
        try (CFontRenderer sourceBold = new CFontRenderer(latin, 25, cjk);
             CFontRenderer sourceRegular = new CFontRenderer(latin, 25, cjk)) {
            SonnetTextFonts fonts = new SonnetTextFonts(sourceBold, sourceRegular);
            CFontRenderer ownedFont = (CFontRenderer) fontField.get(fonts);
            SonnetCanvasRenderer renderer = new SonnetCanvasRenderer(fonts);
            singleton.set(null, renderer);
            last.setLong(renderer, 10_000_000_000L);
            SonnetCanvasRenderer.releaseIfIdle(13_000_000_000L);
            assertSame(renderer, singleton.get(null), "Keep active/briefly idle word-plane resources");
            SonnetCanvasRenderer.releaseIfIdle(13_000_000_001L);
            assertNull(singleton.get(null));
            assertEquals(-1, ownedFont.fontHeight, "The renderer must close its owned native font");
            assertTrue(sourceBold.fontHeight > 0, "The renderer must not close FontManager-owned source fonts");
            SonnetCanvasRenderer.release();
        } finally { SonnetCanvasRenderer.release(); }
    }

    private static int[] render(SonnetCanvasRenderer renderer, SonnetFrameSurface raster,
                                double now, WorldLyricsSettings settings) {
        try (Picture picture = renderer.record(0, now, settings, WIDTH, HEIGHT)) {
            int[] pixels = raster.rasterize(picture, WIDTH, HEIGHT);
            assertNotNull(pixels);
            return pixels.clone();
        }
    }

    static WorldLyricsSettings settings() {
        WorldLyricsSettings settings = WorldLyricsSettings.snapshot();
        settings.sonnet = true;
        settings.sonnetDecorations = settings.sonnetGlyphEffects = true;
        settings.glowEnabled = false;
        settings.colorCustom = false;
        settings.coverColorMode = 0;
        settings.coverColorGradient = false;
        settings.keywordColors = "";
        settings.scale = 1;
        settings.glowColorRgb = 0x79CBE3;
        return settings;
    }

    static String seedFor(List<LyricLine> lines, SonnetTypography.Kind wanted) {
        for (int i = 0; i < 1000; i++) {
            String seed = "probe-" + i;
            if (SonnetProgram.compile(lines, seed).shots.get(0).kind == wanted) return seed;
        }
        throw new AssertionError("No deterministic fixture for " + wanted);
    }

    static List<LyricLine> fixture() {
        String[] words = {"微光", "穿过", "漫长", "夜色", "落在", "你的", "肩上"};
        LyricLine line = new LyricLine(1000, String.join(" ", words));
        line.duration = 3200;
        for (int i = 0; i < words.length; i++) line.words.add(new LyricLine.Word(words[i], 1000 + i * 400, 360));
        return List.of(line);
    }

    static Font font(String path) throws Exception {
        try (InputStream stream = SonnetCanvasRendererTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            byte[] bytes = stream.readAllBytes();
            Font font = Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(bytes));
            SkijaText.register(font, bytes);
            return font;
        }
    }

    private static int visible(int[] pixels) {
        int count = 0;
        for (int pixel : pixels) if ((pixel >>> 24) > 10) count++;
        return count;
    }

    private static double premultipliedMeanError(int[] first, int[] second) {
        double error = 0;
        for (int i = 0; i < first.length; i++) {
            int alphaA = first[i] >>> 24, alphaB = second[i] >>> 24;
            error += Math.abs(alphaA - alphaB);
            for (int shift : new int[]{0, 8, 16}) {
                int colorA = first[i] >>> shift & 255, colorB = second[i] >>> shift & 255;
                error += Math.abs(colorA * alphaA - colorB * alphaB) / 255.0;
            }
        }
        return error / (first.length * 4.0);
    }

    private static BufferedImage image(int[] abgr) {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        int[] argb = new int[abgr.length];
        for (int i = 0; i < argb.length; i++) {
            int color = abgr[i];
            int a = color >>> 24, r = color & 255, g = color >> 8 & 255, b = color >> 16 & 255;
            r = (r * a + 16 * (255 - a)) / 255;
            g = (g * a + 23 * (255 - a)) / 255;
            b = (b * a + 32 * (255 - a)) / 255;
            argb[i] = 0xFF000000 | r << 16 | g << 8 | b;
        }
        image.setRGB(0, 0, WIDTH, HEIGHT, argb, 0, WIDTH);
        return image;
    }
}

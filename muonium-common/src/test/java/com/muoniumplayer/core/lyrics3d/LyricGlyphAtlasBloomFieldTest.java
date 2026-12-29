package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.utils.other.multithreading.LatestWork;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaText;
import com.muoniumplayer.render.skija.SkijaTrailRenderer;
import com.muoniumplayer.testsupport.ApiHost;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.awt.Font;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@RequiresSkijaNative
class LyricGlyphAtlasBloomFieldTest {
    private static Font latin;
    private CFontRenderer previousFont;
    private CFontRenderer base;
    private LyricGlyphAtlas.Host previousHost;
    private CaptureHost host;

    private static final class CaptureHost implements LyricGlyphAtlas.Host {
        final List<int[]> pixels = new ArrayList<>();
        final List<Thread> uploads = new ArrayList<>();
        final List<Object> deleted = new ArrayList<>();
        boolean reject;
        boolean tint;
        boolean borrow;
        int[] lastInput;
        boolean gpu;
        boolean rejectGpu;
        boolean refusePage;
        int createdPages;
        int gpuJobs;
        com.muoniumplayer.core.rendering.font.GpuTextGlow job;

        @Override public boolean supportsInkTint() { return tint; }
        @Override public boolean acceptsBorrowedPixels() { return borrow; }
        @Override public boolean supportsGpuGlow() { return gpu; }
        @Override public boolean drawGpuGlow(Object page, int x, int y,
                                              com.muoniumplayer.core.rendering.font.GpuTextGlow glow) {
            job = glow;
            gpuJobs++;
            return !rejectGpu;
        }

        @Override
        public Object createPage(int width, int height) {
            createdPages++;
            if (refusePage) return null;
            return new Object();
        }

        @Override
        public void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb) {
            uploads.add(Thread.currentThread());
            if (reject) throw new IllegalStateException("Rejected upload");
            assertEquals(w * h, pixelsArgb.length);
            if (borrow) lastInput = pixelsArgb;
            pixels.add(pixelsArgb.clone());
        }

        @Override
        public void deletePage(Object page) {
            deleted.add(page);
        }
    }

    @Test
    void gradientWarmupOnlyChargesNewMeasurements() {
        String text = "ABCDEFGHIJKLM";
        var settings = WorldLyricsSettings.defaults();
        int[] lut = {0x123456, 0xfedcba};
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells(text, 0xffffff, false, 0, 1, 0,
                TextGlow.GLOW_TIER_ULTRA, lut, settings, 1f, null, 0, 0);
        assertTrue(host.pixels.isEmpty(), "uncached widths must stay within the measurement budget");
        for (int i = 0; i < text.length(); i++) assertTrue(LyricGlyphAtlas.designAdvance(text.charAt(i)) > 0);
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells(text, 0xffffff, false, 0, 1, 0,
                TextGlow.GLOW_TIER_ULTRA, lut, settings, 1f, null, 0, 0);
        assertEquals(1, host.pixels.size(), "ready metrics should let the first cell start immediately");
    }

    @Test
    void upcomingRepeatedLettersWarmEachGradientPositionAndInvalidateOnPaletteChange() {
        host.gpu = true;
        var settings = WorldLyricsSettings.defaults();
        settings.glowColorMode = 0;
        settings.glowStrength = .5f;
        int[] first = {0x116688, 0x660011, 0x880055, 0x009911};
        int[] second = {0x336622, 0x990055, 0x000000, 0x440066};
        for (int[] lut : new int[][] {first, second}) {
            for (int frame = 0; frame < 16; frame++) {
                LyricGlyphAtlas.beginFrame();
                int before = host.pixels.size() + host.gpuJobs;
                LyricGlyphAtlas.prewarmUpcomingCells("AAAA", 0xFFFFFF, true, .5f, 1f, 0xffffff,
                        TextGlow.GLOW_TIER_ULTRA, lut, settings, 1f, null, 0, 0);
                assertTrue(host.pixels.size() + host.gpuJobs - before <= 1);
            }
            int inks = host.pixels.size(), glows = host.gpuJobs;
            assertTrue(inks >= 3);
            assertTrue(glows >= 3);
            var row = WorldLyricsState.gradientLine("AAAA", lut, false, s -> s.length() * 5f);
            var batch = new LyricGlyphAtlas.DrawCells();
            for (int rgb : row.colors()) {
                LyricGlyphAtlas.beginFrame();
                assertNotNull(LyricGlyphAtlas.getInkCell('A', rgb));
                int light = WorldLyricsRenderer.resolveGlowColor(settings, rgb, 0, rgb);
                assertNotNull(LyricGlyphAtlas.getGlowCell('A', .5f, 1f, light, rgb, TextGlow.GLOW_TIER_ULTRA));
                batch.resolve('A', rgb, .5f, 1f, light, TextGlow.GLOW_TIER_ULTRA);
                assertSame(LyricGlyphAtlas.getInkCell('A', rgb), batch.ink);
                assertSame(LyricGlyphAtlas.getGlowCell('A', .5f, 1f, light, rgb, TextGlow.GLOW_TIER_ULTRA), batch.light);
                batch.resolve('A', rgb, 0, 1f, light, TextGlow.GLOW_TIER_ULTRA);
                assertNull(batch.light);
                assertNotNull(batch.ink);
                batch.clear();
                assertNull(batch.ink);
            }
            assertEquals(inks, host.pixels.size());
            assertEquals(glows, host.gpuJobs);
        }
    }

    @Test
    void vertexGlowSharesOneColorAcrossMotionAndResetsOnHostChange() {
        host.gpu = true;
        host.tint = true;
        var settings = WorldLyricsSettings.defaults();
        settings.huiguang = true;
        settings.glowStrength = .35f;
        settings.glowColorMode = 1;
        settings.glowColorRgb = 0xff6020;
        settings.glowTier = TextGlow.GLOW_TIER_ULTRA;
        settings.useVertexGlow(true);
        var line = new LyricLine(1000, "A");
        for (boolean direct : new boolean[]{true, false, true}) {
            settings.useVertexGlow(direct);
            for (int frame = 0; frame < 12; frame++) {
                LyricGlyphAtlas.beginFrame();
                LyricGlyphAtlas.prewarmUpcomingCells("A", 0xffffff, true, .35f, settings.glowSpread,
                        settings.glowColorRgb, settings.glowTier, null, settings, 1, line, 5000, 0);
            }
            if (!direct) assertTrue(host.gpuJobs >= 3, "原通路必须拿到亮、暗两个实际档");
            int before = host.gpuJobs;
            for (float multiplier : new float[]{.06f, 1f, 1.25f}) {
                if (!direct && multiplier > 1) continue;
                LyricGlyphAtlas.beginFrame();
                float requested = .35f * multiplier;
                assertNotNull(LyricGlyphAtlas.getGlowCell('A', settings.glowBakeStrength(requested),
                        settings.glowSpread, settings.glowColorRgb, 0xffaa00, settings.glowTier));
            }
            assertEquals(before, host.gpuJobs, "预热与正式绘制必须共用键");
        }
        LyricGlyphAtlas.beginFrame();
        int before = host.gpuJobs;
        assertNotNull(LyricGlyphAtlas.getGlowCell('A', .5f, settings.glowSpread, 0x2060ff, 0, settings.glowTier));
        assertEquals(before + 1, host.gpuJobs, "异色仍需保留各自内外层");
    }

    @Test
    void neutralPlanSharesFieldsAcrossPaletteChangesButKeepsHighPowerSeparate() {
        host.tint = true;
        host.gpu = true;
        var settings = WorldLyricsSettings.defaults();
        settings.huiguang = settings.styleModern = settings.glowEnabled = true;
        settings.sonnet = settings.cadenza = settings.blossom = false;
        settings.glowMode = WorldLyricsState.GLOW_CLASSIC;
        settings.glowStrength = .35f;
        settings.glowTier = TextGlow.GLOW_TIER_ULTRA;
        settings.glowColorMode = 0;
        settings.useVertexGlow(true);
        settings.useGlowBasis(true);
        var line = new LyricLine(1000, "AB BA");
        for (int[] colors : new int[][]{{0xff3010, 0x652134}, {0x1040ff, 0x38ef55}}) {
            for (int i = 0; i < 16; i++) {
                LyricGlyphAtlas.beginFrame();
                LyricGlyphAtlas.prewarmUpcomingCells(line.lyric, colors[0], true, settings.glowStrength,
                        settings.glowSpread, colors[0], settings.glowTier, colors, settings, 1, line, 5000, 0);
            }
            for (int rgb : colors) {
                for (float power : new float[]{.021f, .35f, .4375f}) {
                    LyricGlyphAtlas.beginFrame();
                    assertNotNull(LyricGlyphAtlas.getInkCell('A', rgb));
                    assertNotNull(LyricGlyphAtlas.getGlowCell('A', settings.glowBakeStrength(power),
                            settings.glowSpread, settings.glowBakeColor(rgb, power), rgb, settings.glowTier));
                }
            }
            assertEquals(2, host.gpuJobs, "two distinct glyphs across both palettes");
            assertEquals(2, host.pixels.size(), "one white ink cell per letter");
        }
        assertEquals(0, settings.glowBakeColor(0, .2f));
        assertEquals(0x602aff, settings.glowBakeColor(0x602aff, .55f));
        assertEquals(.55f, settings.glowBakeStrength(.55f));
        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getGlowCell('A', .55f, settings.glowSpread, 0x602aff, 0, settings.glowTier));
        assertEquals(3, host.gpuJobs);
    }

    @Test
    void changingPaletteOrSwitchingToRowGlowDiscardsPendingGradientJobs() throws Exception {
        var settings = WorldLyricsSettings.defaults();
        settings.glowColorMode = 0;
        int[] red = {0xFF0000}, blue = {0x0000FF};
        for (int[] lut : new int[][] {red, blue}) {
            for (int frame = 0; frame < 2; frame++) {
                LyricGlyphAtlas.beginFrame();
                LyricGlyphAtlas.prewarmUpcomingCells("A", 0xFFFFFF, true, .5f, 1f, 0xFFFFFF,
                        TextGlow.GLOW_TIER_ULTRA, lut, settings, 1f, null, 0, 0);
            }
            assertNotNull(awaitGlow());
            int light = WorldLyricsRenderer.resolveGlowColor(settings, lut[0], 0, lut[0]);
            assertNotNull(worker().poll('A', .5f, 1f, light));
        }
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells("A", 0xFFFFFF, false, .5f, 1f, 0,
                TextGlow.GLOW_TIER_ULTRA, blue, settings, 1f, null, 0, 0);
        assertFalse(worker().pending());
        assertEquals(2, host.pixels.size(), "仅上传两种墨格，之前排队的晕格都必须作废");
    }

    @Test
    void repeatedCadenzaTextCanAcquireTimingWithoutReusingTheUntimedPlan() {
        host.gpu = true;
        host.tint = true;
        var settings = WorldLyricsSettings.defaults();
        settings.cadenza = true;
        int[] lut = {0x006688};
        var line = new LyricLine(0, "A");
        for (boolean timed : new boolean[] {false, true}) {
            if (timed) line.words.add(new LyricLine.Word("A", 200, 100));
            for (int frame = 0; frame < 5; frame++) {
                LyricGlyphAtlas.beginFrame();
                LyricGlyphAtlas.prewarmUpcomingCells("A", 0xFFFFFF, true, .5f, 1f, settings.glowColorRgb,
                        TextGlow.GLOW_TIER_ULTRA, lut, settings, 1f, line, 2000, 0);
            }
            assertEquals(1, host.pixels.size());
            assertEquals(timed ? 2 : 1, host.gpuJobs);
            assertEquals(timed ? .5f : .175f, host.job.strength());
            assertEquals(settings.glowColorRgb, host.job.rgb());
        }
    }

    @Test
    void unbatchedGpuWarmsOneTintAtATimeEvenWithALongLead() {
        host.gpu = true;
        host.tint = true;
        var settings = WorldLyricsSettings.defaults();
        settings.cadenza = true;
        int[] lut = {0x116688, 0x883311};
        var line = new LyricLine(0, "AB");
        line.words.add(new LyricLine.Word("AB", 0, 400));
        for (int frame = 0; frame < 12; frame++) {
            LyricGlyphAtlas.beginFrame();
            int before = host.gpuJobs;
            LyricGlyphAtlas.prewarmUpcomingCells("AB", 0xFFFFFF, true, .5f, 1f, settings.glowColorRgb,
                    TextGlow.GLOW_TIER_ULTRA, lut, settings, 1f, line, 2000, 900);
            assertTrue(host.gpuJobs - before <= 1, "未开启 GL 分组时只允许烧录一格");
        }
        assertEquals(2, host.pixels.size());
        assertEquals(4, host.gpuJobs, "心象每个字的普通和高亮两档都应准备完成");
    }

    @Test
    void solidCadenzaPrewarmsActualBlockColorsAndBothStrengths() {
        host.gpu = host.tint = true;
        var settings = WorldLyricsSettings.defaults();
        settings.cadenza = true;
        settings.glowColorMode = 0;
        var source = new LyricLine(1000, "AB CD");
        source.words.add(new LyricLine.Word("AB", 1000, 400));
        source.words.add(new LyricLine.Word("CD", 1700, 400));
        for (int i = 0; i < 20; i++) {
            LyricGlyphAtlas.beginFrame();
            WorldLyricsRenderer.prewarmNextLine(source, settings, 0x112233, 1f, 0, 3000);
        }
        assertEquals(8, host.gpuJobs);
        var line = new WorldLyricsState.SpawnedLine(List.of(source.lyric), 1000, 800, 0,
                0, 0, 0, 0, WorldLyricsState.charTimesOf(source, 3000));
        for (long time = 1200; time < 2800; time += 100) {
            var glyphs = WorldLyricsState.buildGlyphsForRender(line, time, 1f, true, false,
                    text -> text.length() * 5f, true, false, null, null);
            for (var g : glyphs.glyphs) {
                int rgb = g.tokenRgb & 0xffffff;
                if (g.tokenActive) rgb = CadenzaMotion.brighten(rgb, CadenzaMotion.ACTIVE_BRIGHTEN);
                int light = WorldLyricsRenderer.resolveGlowColor(settings, rgb, 0, 0);
                assertNotNull(LyricGlyphAtlas.getGlowCell(g.c, settings.glowStrength * CadenzaMotion.glowMultiplier(g.tokenActive),
                        settings.glowSpread, light, rgb, settings.glowTier));
            }
        }
        assertEquals(8, host.gpuJobs, "普通色与唱到时的提亮色都应命中");
    }

    @Test
    void huiguangWarmsOnlyPossibleFlightAccentsAndInvalidatesKeywordTints() {
        host.gpu = host.tint = true;
        var settings = WorldLyricsSettings.defaults();
        settings.huiguang = true;
        settings.glowColorMode = 0;
        var line = new LyricLine(1000, "A B");
        line.words.add(new LyricLine.Word("A", 1000, 300));
        line.words.add(new LyricLine.Word("B", 1900, 100));
        int base = 0x87bcee;
        for (int color : new int[]{0xff0033, 0x11ffaa}) {
            settings.keywordColors = "A:" + Integer.toHexString(color);
            for (int i = 0; i < 16; i++) {
                LyricGlyphAtlas.beginFrame();
                WorldLyricsRenderer.prewarmNextLine(line, settings, base, 1f, 0, 3000);
            }
            int count = host.gpuJobs;
            assertEquals(color == 0xff0033 ? 5 : 8, count, "B 飞行结束后才点亮，换色只重烘 A");
            int lit = WorldLyricsRenderer.keywordLight(base, color, .6f);
            int glow = WorldLyricsRenderer.resolveGlowColor(settings, lit, color, 0);
            assertNotNull(LyricGlyphAtlas.getGlowCell('A', settings.glowStrength * 1.25f, settings.glowSpread,
                    glow, lit, settings.glowTier));
            assertEquals(count, host.gpuJobs);
        }
    }

    @Test
    void collidingSlotsCheckAllColorsTiersAndTheOwningPage() throws Exception {
        host.gpu = true;
        LyricGlyphAtlas.beginFrame();
        var ink = LyricGlyphAtlas.getInkCell('A', 0x123456);
        assertNotNull(ink);
        LyricGlyphAtlas.beginFrame();
        var other = LyricGlyphAtlas.getInkCell('A', 0x123656);
        assertNotNull(other);
        assertNotSame(ink, other);
        assertSame(ink, LyricGlyphAtlas.getInkCell('A', 0x123456));
        var a = glow('A', .5f, 1f, 0xff4080);
        assertNotSame(a, glow('A', .5f, 1f, 0xff4480));
        assertNotSame(a, glow('A', .5f, 2f, 0xff4080));
        assertSame(a, glow('A', .5f, 1f, 0xff4080));
        LyricGlyphAtlas.beginFrame();
        var evict = LyricGlyphAtlas.class.getDeclaredMethod("evictLocked");
        evict.setAccessible(true);
        assertTrue((boolean) evict.invoke(null));
        assertNotSame(ink.page, LyricGlyphAtlas.getInkCell('A', 0x123456).page);
        assertNotSame(a.page, glow('A', .5f, 1f, 0xff4080).page);
    }

    @Test
    void rowGpuJobsRestoreDimensionsAndExpireWithTheFontAndIdleRelease() {
        try {
            var first = RowGlowSprite.prepareGpu("ABC", 0x123456, .6f, 1f);
            assertNotNull(first);
            float textWidth = RowGlowSprite.textWidth();
            assertNotNull(RowGlowSprite.prepareGpu("ABCDEF", 0xFFFFFF, .6f, .5f));
            assertNotEquals(textWidth, RowGlowSprite.textWidth());
            assertSame(first, RowGlowSprite.prepareGpu(new String("ABC"), 0x123456, .6f, 1f));
            assertEquals(first.width(), RowGlowSprite.width());
            assertEquals(first.height(), RowGlowSprite.height());
            assertEquals(textWidth, RowGlowSprite.textWidth());
            assertNotSame(first, RowGlowSprite.prepareGpu("ABC", 0x123457, .6f, 1f));
            assertNotSame(first, RowGlowSprite.prepareGpu("ABC", 0x123456, .601f, 1f));
            assertNotSame(first, RowGlowSprite.prepareGpu("ABC", 0x123456, .6f, 1.001f));
            LyricGlyphAtlas.onFontChanged();
            var next = RowGlowSprite.prepareGpu("ABC", 0x123456, .6f, 1f);
            assertNotNull(next);
            assertNotSame(first.font(), next.font());
            RowGlowSprite.releaseIfIdle(System.nanoTime() + 4_000_000_000L);
            assertNotSame(next, RowGlowSprite.prepareGpu("ABC", 0x123456, .6f, 1f));
        } finally {
            RowGlowSprite.close();
        }
    }

    @Test
    void whiteInkAndTintShareOneCellInEitherOrderButNotColoredSymbols() {
        host.tint = true;
        LyricGlyphAtlas.beginFrame();
        var ink = LyricGlyphAtlas.getInkCell('A', 0x123456);
        assertNotNull(ink);
        assertSame(ink, LyricGlyphAtlas.getTintCell('A'));
        LyricGlyphAtlas.beginFrame();
        var tint = LyricGlyphAtlas.getTintCell('B');
        assertNotNull(tint);
        assertSame(tint, LyricGlyphAtlas.getInkCell('B', 0xabcd00));
        assertEquals(2, host.pixels.size());
        LyricGlyphAtlas.beginFrame();
        assertNotSame(LyricGlyphAtlas.getInkCell('!', 0x8030ff), LyricGlyphAtlas.getTintCell('!'));
    }

    @Test
    void upcomingWhiteInkUsesTheSamePixelsAndOnlyUploadsOnTheCallingThread() throws Exception {
        host.tint = true;
        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getInkCell('B', 0x432115));
        int[] expected = host.pixels.get(0);
        LyricGlyphAtlas.invalidateAll();
        host.borrow = true;
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells("ABC", 0x432115, false, 0, .5f, 0, 0,
                null, null, 0, null, 0, 800);
        var executor = InkPrewarm.class.getDeclaredField("RASTER");
        executor.setAccessible(true);
        ((java.util.concurrent.ExecutorService) executor.get(null)).submit(() -> {}).get(5, TimeUnit.SECONDS);
        assertEquals(2, host.pixels.size(), "后台不能分配图集格或执行上传");
        var queue = (InkPrewarm) field("INK_PREWARM").get(null);
        assertFalse(queue.ready('A'));
        assertTrue(queue.ready('B'));
        int[] ready = queuedInk(queue, 'B');
        assertNotNull(ready);
        assertNotNull(queuedInk(queue, 'C'));
        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getInkCell('B', 0xabcdef));
        assertSame(ready, host.lastInput);
        assertFalse(queue.ready('B'));
        assertArrayEquals(expected, host.pixels.get(2));
        assertTrue(host.uploads.stream().allMatch(thread -> thread == Thread.currentThread()));
        LyricGlyphAtlas.onFontChanged();
        assertNull(queuedInk(queue, 'C'));
        assertFalse(queue.ready('C'));
        assertTrue(queue.hasRoom());
    }

    @Test
    void shortHuiguangLeadNeverWaitsForBusyInkOrRastersASecondCharacter() throws Exception {
        host.tint = host.borrow = true;
        var settings = WorldLyricsSettings.defaults();
        settings.sonnet = false;
        settings.huiguang = true;
        settings.glowEnabled = false;
        settings.translation = WorldLyricsState.TRANSLATION_OFF;
        var line = new LyricLine(1000, "ABCDE");
        var executor = InkPrewarm.class.getDeclaredField("RASTER");
        executor.setAccessible(true);
        var worker = (java.util.concurrent.ExecutorService) executor.get(null);
        var gate = new CountDownLatch(1);
        var busy = worker.submit(() -> gate.await(5, TimeUnit.SECONDS));
        try {
            LyricGlyphAtlas.beginFrame();
            WorldLyricsRenderer.prewarmNextLine(line, settings, 0x123456, 1f, 200, 4000);
            assertEquals(1, host.pixels.size());
            assertFalse(((InkPrewarm) field("INK_PREWARM").get(null)).ready('B'));
        } finally {
            gate.countDown();
        }
        assertTrue(busy.get(5, TimeUnit.SECONDS));
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
        var queue = (InkPrewarm) field("INK_PREWARM").get(null);
        assertTrue(queue.ready('B'));
        assertTrue(queue.ready('C'));
        int[] b = queuedInk(queue, 'B'), c = queuedInk(queue, 'C');
        LyricGlyphAtlas.beginFrame();
        WorldLyricsRenderer.prewarmNextLine(line, settings, 0x123456, 1f, 180, 4000);
        // 机器繁忙时可能先撞到时间预算，只提交第一份后台结果。
        assertTrue(host.pixels.size() == 2 || host.pixels.size() == 3);
        assertSame(host.pixels.size() == 2 ? b : c, host.lastInput);
        assertTrue(host.uploads.stream().allMatch(thread -> thread == Thread.currentThread()));
    }

    @Test
    void aBusyGlowFrameCanConsumeReadyHuiguangInkWithoutChargingAnotherGlow() throws Exception {
        host.tint = host.borrow = host.gpu = true;
        var settings = WorldLyricsSettings.defaults();
        settings.huiguang = true;
        settings.sonnet = false;
        settings.translation = WorldLyricsState.TRANSLATION_OFF;
        var next = new LyricLine(1000, "ABCD");
        var queue = (InkPrewarm) field("INK_PREWARM").get(null);
        var executor = InkPrewarm.class.getDeclaredField("RASTER");
        executor.setAccessible(true);
        var worker = (java.util.concurrent.ExecutorService) executor.get(null);
        var glowCount = field("bakesThisFrame");
        assertTrue(LyricGlyphAtlas.isFunctional());

        LyricGlyphAtlas.beginFrame();
        glowCount.setInt(null, 2);
        WorldLyricsRenderer.prewarmNextLine(next, settings, 0x123456, 1f, 600, 4000);
        assertTrue(host.pixels.isEmpty(), "光晕占用帧不能同步光栅化下一句");
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
        assertTrue(queue.ready('A'));
        assertTrue(queue.ready('B'));
        assertNull(queuedInk(queue, 'C'));

        LyricGlyphAtlas.beginFrame();
        glowCount.setInt(null, 2);
        field("bakeNanosThisFrame").setLong(null, longField("TOTAL_BAKE_NANOS_BUDGET"));
        WorldLyricsRenderer.prewarmNextLine(next, settings, 0x123456, 1f, 580, 4000);
        assertTrue(queue.ready('A'));
        assertTrue(host.pixels.isEmpty());

        int[] first = queuedInk(queue, 'A'), second = queuedInk(queue, 'B');
        LyricGlyphAtlas.beginFrame();
        glowCount.setInt(null, 2);
        WorldLyricsRenderer.prewarmNextLine(next, settings, 0x123456, 1f, 560, 4000);
        assertTrue(host.pixels.size() == 1 || host.pixels.size() == 2);
        assertSame(host.pixels.size() == 1 ? first : second, host.lastInput);
        assertFalse(queue.ready('A'));
        assertEquals(2, glowCount.getInt(null));
        assertEquals(0, host.gpuJobs);
        assertTrue(host.uploads.stream().allMatch(thread -> thread == Thread.currentThread()));
    }

    private static int[] queuedInk(InkPrewarm queue, char c) throws Exception {
        var jobs = InkPrewarm.class.getDeclaredField("jobs");
        jobs.setAccessible(true);
        for (Object job : (Object[]) jobs.get(queue)) {
            if (job == null) continue;
            var ch = job.getClass().getDeclaredField("ch");
            var pixels = job.getClass().getDeclaredField("pixels");
            ch.setAccessible(true);
            pixels.setAccessible(true);
            if (ch.getChar(job) == c) return (int[]) pixels.get(job);
        }
        return null;
    }

    @Test
    void inkStagingBuffersAreOnlyReusedAfterUploadAndClearedAtGenerationChange() {
        host.borrow = host.tint = true;
        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getInkCell('A', 0x123456));
        int[] first = host.lastInput;
        int[] saved = first.clone();
        assertNotNull(LyricGlyphAtlas.getInkCell('A', 0xabcdef));
        assertArrayEquals(saved, first);
        var pool = new InkPrewarm();
        pool.recycle(first);
        assertSame(first, pool.acquire(first.length, 1));
        pool.recycle(first);
        pool.reset();
        assertNotSame(first, pool.acquire(first.length, 1));
        LyricGlyphAtlas.invalidateAll();
        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getInkCell('A', 0x123456));
        assertNotSame(first, host.lastInput);
        assertArrayEquals(saved, host.lastInput);
    }

    @Test
    void prewarmedWhiteInkSurvivesTintChangesAndKeepsOriginalModulation() {
        host.tint = true;
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells("A", 0x123456, false, 0, .5f, 0, 0);
        assertEquals(1, host.pixels.size());
        var cell = LyricGlyphAtlas.getInkCell('A', 0x008080);
        assertNotNull(cell);
        assertSame(cell, LyricGlyphAtlas.getInkCell('A', 0xfe0099));
        assertEquals(1, host.pixels.size());
        assertEquals(0xff4010, LyricGlyphAtlas.inkVertexRgb('字', 0xff8040));
        assertEquals(0xff8040, LyricGlyphAtlas.inkVertexRgb('★', 0xff8040));
    }

    @Test
    void lowerTiersUseGpuAndRejectedDrawFillsSameCellOnCpu() {
        host.gpu = true;
        for (int tier : new int[]{TextGlow.GLOW_TIER_STANDARD, TextGlow.GLOW_TIER_HIGH}) {
            LyricGlyphAtlas.beginFrame();
            host.rejectGpu = tier == TextGlow.GLOW_TIER_HIGH;
            var cell = LyricGlyphAtlas.getGlowCell('A', .8f, 1, 0xff6020, 0x804020, tier);
            assertNotNull(cell);
            assertEquals(tier, host.job.tier());
            assertEquals(0x804020, host.job.inkRgb());
            assertEquals(host.rejectGpu ? 1 : 0, host.pixels.size());
            assertSame(cell, LyricGlyphAtlas.getGlowCell('A', .8f, 1, 0xff6020, 0x804020, tier));
        }
    }

    @BeforeAll
    static void font() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (InputStream stream = LyricGlyphAtlasBloomFieldTest.class.getResourceAsStream("/muonium/fonts/sfregular.otf")) {
            assertNotNull(stream);
            byte[] bytes = stream.readAllBytes();
            latin = Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(bytes));
            SkijaText.register(latin, bytes);
        }
    }

    @BeforeEach
    void install() {
        previousFont = FontManager.pf25bold;
        previousHost = LyricGlyphAtlas.host();
        LyricGlyphAtlas.invalidateAll();
        base = new CFontRenderer(latin, 12.5f);
        FontManager.pf25bold = base;
        host = new CaptureHost();
        LyricGlyphAtlas.setHost(host);
    }

    @AfterEach
    void clear() {
        LyricGlyphAtlas.invalidateAll();
        LyricGlyphAtlas.setHost(previousHost);
        FontManager.pf25bold = previousFont;
        base.close();
    }

    private LyricGlyphAtlas.GlyphCell glow(char c, float strength, float spread, int color) {
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.GlyphCell cell = LyricGlyphAtlas.getGlowCell(c, strength, spread,
                color, 0x804020, TextGlow.GLOW_TIER_ULTRA);
        assertNotNull(cell);
        return cell;
    }

    @Test
    void hotFontChangeBorrowsOnlyMatchingCellsUntilReplacementIsReady() throws Exception {
        LyricGlyphAtlas.beginFrame();
        var ink = LyricGlyphAtlas.getInkCell('A', 0x123456);
        assertNotNull(ink);
        var halo = glow('A', .45f, .5f, 0xFFFFFF);
        LyricGlyphAtlas.beginFrame();
        var tint = LyricGlyphAtlas.getTintCell('A');
        assertNotNull(tint);
        LyricGlyphAtlas.onFontChanged();
        LyricGlyphAtlas.beginFrame();
        exhaustFrameBudget();

        assertSame(ink, LyricGlyphAtlas.getInkCell('A', 0x123456));
        assertSame(tint, LyricGlyphAtlas.getTintCell('A'));
        assertSame(halo, LyricGlyphAtlas.getGlowCell('A', .45f, .5f,
                0xFFFFFF, 0x804020, TextGlow.GLOW_TIER_ULTRA));
        assertNull(LyricGlyphAtlas.getInkCell('A', 0x111111));
        assertNull(LyricGlyphAtlas.getInkCell('B', 0x123456));
        assertNull(LyricGlyphAtlas.getGlowCell('A', .45f, .5f,
                0xFF0000, 0x804020, TextGlow.GLOW_TIER_ULTRA));
        assertEquals(3, host.pixels.size(), "借用旧格不能突破烘焙预算");

        LyricGlyphAtlas.beginFrame();
        var replacement = LyricGlyphAtlas.getInkCell('A', 0x123456);
        assertNotNull(replacement);
        assertNotSame(ink.page, replacement.page, "新格不能写入待回收的页");
        assertFalse(host.deleted.contains(ink.page));
        LyricGlyphAtlas.beginFrame();
        assertTrue(host.deleted.contains(ink.page), "整帧未再借用，下一帧释放");
        assertSame(replacement, LyricGlyphAtlas.getInkCell('A', 0x123456));
    }

    @Test
    void hotFontChangeHasABoundedLifetimeAndHardResetNeverBorrows() throws Exception {
        LyricGlyphAtlas.beginFrame();
        var old = LyricGlyphAtlas.getInkCell('A', 0xFFFFFF);
        assertNotNull(old);
        LyricGlyphAtlas.onFontChanged();
        for (int i = 0; i < 32; i++) {
            LyricGlyphAtlas.beginFrame();
            exhaustFrameBudget();
            var cell = LyricGlyphAtlas.getInkCell('A', 0xFFFFFF);
            if (i == 0) assertSame(old, cell);
            if (i == 31) assertNull(cell, "持续耗尽预算也不能无限持有旧页");
        }
        assertEquals(1, host.deleted.stream().filter(p -> p == old.page).count());
        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getInkCell('B', 0x123456));
        LyricGlyphAtlas.onFontChanged();
        LyricGlyphAtlas.invalidateAll();
        exhaustFrameBudget();
        assertNull(LyricGlyphAtlas.getInkCell('B', 0x123456));
    }

    private static void exhaustFrameBudget() throws Exception {
        Field budget = LyricGlyphAtlas.class.getDeclaredField("inkBakeNanosThisFrame");
        budget.setAccessible(true);
        budget.setLong(null, 20_000_000L);
    }

    @Test
    void colorsAndStrengthsReuseTheSameConvolutionButKeepTheirOwnPixels() throws Exception {
        glow('A', .45f, .5f, 0xFF8040);
        Map<?, ?> fields = fields();
        assertEquals(1, fields.size());
        Object shape = fields.values().iterator().next();
        LyricGlyphAtlas.GlyphCell variant = glow('A', .8f, .5f, 0x4080FF);
        assertEquals(1, fields.size());
        assertSame(shape, fields.values().iterator().next());
        int[] expected = host.pixels.get(host.pixels.size() - 1);
        glow('B', .8f, .5f, 0x4080FF);
        assertEquals(2, fields.size());
        LyricGlyphAtlas.invalidateAll();
        LyricGlyphAtlas.GlyphCell fresh = glow('A', .8f, .5f, 0x4080FF);
        assertArrayEquals(expected, host.pixels.get(host.pixels.size() - 1));
        assertEquals(variant.w, fresh.w);
        assertEquals(variant.h, fresh.h);
        assertEquals(variant.advance, fresh.advance);
        assertEquals(variant.inkX, fresh.inkX);
        assertEquals(variant.scale, fresh.scale);
    }

    @Test
    void exactSpreadAndFontEpochKeepDifferentShapesSeparate() throws Exception {
        String before = LyricGlyphAtlas.bloomFieldKey('A', .5f);
        assertNotEquals(before, LyricGlyphAtlas.bloomFieldKey('A', .5005f));
        glow('A', .45f, .5f, 0xFFFFFF);
        Object previous = fields().values().iterator().next();
        glow('A', .8f, .5005f, 0x4080FF);
        assertEquals(2, fields().size());
        assertTrue(longField("bloomFieldFloats") > 0);
        LyricGlyphAtlas.onFontChanged();
        assertTrue(fields().isEmpty());
        assertEquals(0, longField("bloomFieldFloats"));
        assertNotEquals(before, LyricGlyphAtlas.bloomFieldKey('A', .5f));
        glow('A', .45f, .5f, 0xFFFFFF);
        assertNotSame(previous, fields().values().iterator().next());
    }

    @Test
    void failedUploadRetainsThePreparedShapeWithoutCommittingACell() throws Exception {
        host.reject = true;
        LyricGlyphAtlas.beginFrame();
        assertNull(LyricGlyphAtlas.getGlowCell('A', .45f, .5f, 0xFF8040,
                0x804020, TextGlow.GLOW_TIER_ULTRA));
        assertEquals(1, fields().size());
        Object shape = fields().values().iterator().next();
        host.reject = false;
        glow('A', .45f, .5f, 0xFF8040);
        assertSame(shape, fields().values().iterator().next());
        assertEquals(1, host.pixels.size());
    }

    @Test
    void prewarmPreparesOneShapePerIdleFrameWithoutTouchingPagesAndIsReusedByTheBake() throws Exception {
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmBloomFields("AB", .5f);
        LyricGlyphAtlas.prewarmBloomFields("AB", .5f);
        assertEquals(1, fields().size(), "At most one convolution per frame");
        assertTrue(host.pixels.isEmpty(), "Prewarm is a CPU cache: no cell upload");
        assertTrue(((List<?>) field("PAGES").get(null)).isEmpty(), "Prewarm must not allocate atlas pages");

        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmBloomFields("A B", .5f);   // whitespace skipped, A already warm
        assertEquals(2, fields().size());
        Object b = fields().get(LyricGlyphAtlas.bloomFieldKey('B', .5f));
        assertNotNull(b);

        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getGlowCell('C', .45f, .5f, 0xFF8040, 0x804020, TextGlow.GLOW_TIER_ULTRA));
        LyricGlyphAtlas.prewarmBloomFields("D", .5f);
        assertNull(fields().get(LyricGlyphAtlas.bloomFieldKey('D', .5f)),
                "A frame that already baked on demand must not also prewarm");

        LyricGlyphAtlas.beginFrame();
        assertNotNull(LyricGlyphAtlas.getGlowCell('B', .45f, .5f, 0xFF8040, 0x804020, TextGlow.GLOW_TIER_ULTRA));
        assertSame(b, fields().get(LyricGlyphAtlas.bloomFieldKey('B', .5f)),
                "The on-demand bake must consume the prewarmed shape instead of convolving again");
    }

    @Test
    void longUpcomingLineCompletesTheFieldPassEvenWhenItOutgrowsTheLru() throws Exception {
        StringBuilder text = new StringBuilder();
        for (char c = '!'; c <= '~'; c++) text.append(c);
        String line = text.toString();
        for (int i = 0; i <= line.length(); i++) {
            LyricGlyphAtlas.beginFrame();
            LyricGlyphAtlas.prewarmBloomFields(line, .5f);
            LyricGlyphAtlas.prewarmUpcomingCells(line, 0x123456, false, 0, .5f, 0, 0);
            if (!host.pixels.isEmpty()) break;
        }
        assertTrue(fields().size() <= intField("BLOOM_FIELD_ENTRIES"));
        assertEquals(1, host.pixels.size(), "evicted prefix must not starve the first ink cell");
    }

    @Test
    void prewarmResumesBetweenInkAndGlowAndRestartsOnColorOrFontChange() throws Exception {
        String line = "A A\uD83C\uDFB5B";
        // 两个有效字各占墨格、提交卷积、领取晕格三帧，其余帧不得再上传。
        int[] uploads = {1, 1, 2, 3, 3, 4, 4, 4};
        for (int i = 0; i < uploads.length; i++) {
            LyricGlyphAtlas.beginFrame();
            for (int j = 0; j < 2; j++) {
                LyricGlyphAtlas.prewarmUpcomingCells(line, 0x804020, true, .45f, .5f, 0xFF8040,
                        TextGlow.GLOW_TIER_ULTRA);
            }
            assertEquals(uploads[i], host.pixels.size());
            if (i == 1 || i == 4) assertNotNull(awaitGlow());
        }
        assertNotNull(LyricGlyphAtlas.getInkCell('A', 0xFF804020));
        assertNotNull(glow('B', .45f, .5f, 0xFF8040));
        assertEquals(4, host.pixels.size(), "the live lookup must reuse both prewarmed cell types");
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells(line, 0xFFFFFF, true, .45f, .5f, 0xFF8040,
                TextGlow.GLOW_TIER_ULTRA);
        assertEquals(5, host.pixels.size());
        LyricGlyphAtlas.onFontChanged();
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells(line, 0xFFFFFF, true, .45f, .5f, 0xFF8040,
                TextGlow.GLOW_TIER_ULTRA);
        assertEquals(6, host.pixels.size());
        assertNotNull(LyricGlyphAtlas.getInkCell('A', 0xFFFFFF));
        assertEquals(6, host.pixels.size());
    }

    @Test
    void gradientTranslationWarmsTheSamePositionsAsLiveHuiguangWithoutReusingMainColors() {
        var previous = ApiHost.install(WorldLyricsLineFilterTest.lyricApi());
        boolean oldTrans = CloudMusic.hasTransLyrics;
        try {
            CloudMusic.hasTransLyrics = true;
            host.gpu = true;
            var settings = WorldLyricsSettings.defaults();
            settings.huiguang = true;
            settings.glowColorMode = 0;
            int[] lut = {0x116688, 0x660011, 0x880055, 0x009911};
            var source = new LyricLine(1000, "XY");
            source.translationText = "AB A";
            for (boolean effects : new boolean[]{false, true}) {
                settings.translation = effects ? WorldLyricsState.TRANSLATION_KARAOKE : WorldLyricsState.TRANSLATION_FADE;
                settings.translationEffects = effects;
                for (int i = 0; i < 36; i++) {
                    LyricGlyphAtlas.beginFrame();
                    LyricGlyphAtlas.prewarmUpcomingCells(source.lyric, 0xffffff, true, settings.glowStrength,
                            settings.glowSpread, 0xffffff, settings.glowTier, lut, settings, 1f, source, 6000, 0);
                }
                int inks = host.pixels.size(), glows = host.gpuJobs;
                var line = WorldLyricsState.spawn(source, List.of(source), 0,
                        SonnetLivePipelineTest.CAMERA, settings, new java.util.Random(1));
                assertNotNull(line.translationLines);
                var glyphs = WorldLyricsState.buildGlyphsForRender(line, 5200, 1f, true, false,
                        s -> (float) s.chars().mapToDouble(c -> LyricGlyphAtlas.designAdvance((char) c)).sum(),
                        false, true, null, lut);
                int translations = 0;
                for (var g : glyphs.glyphs) {
                    if (g.k >= 0) continue;
                    translations++;
                    int rgb = g.ink(0xffffff);
                    int light = WorldLyricsRenderer.resolveGlowColor(settings, rgb, 0, g.rgbOverride);
                    int dim = effects ? WorldLyricsRenderer.huiguangUnlitInk(rgb, 1f)
                            : WorldLyricsRenderer.translationInk(rgb, 1f);
                    LyricGlyphAtlas.beginFrame();
                    assertNotNull(LyricGlyphAtlas.getInkCell(g.c, dim));
                    assertNotNull(LyricGlyphAtlas.getGlowCell(g.c, settings.glowStrength * .06f,
                            settings.glowSpread, light, dim, settings.glowTier));
                    if (effects) {
                        assertNotNull(LyricGlyphAtlas.getInkCell(g.c, rgb));
                        assertNotNull(LyricGlyphAtlas.getGlowCell(g.c, settings.glowStrength,
                                settings.glowSpread, light, rgb, settings.glowTier));
                    }
                }
                assertEquals(3, translations);
                assertEquals(inks, host.pixels.size(), "副行不得在绘制中补烘墨格");
                assertEquals(glows, host.gpuJobs, "副行不得在绘制中补烘晕格");
            }
        } finally {
            CloudMusic.hasTransLyrics = oldTrans;
            ApiHost.restore(previous);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void temporaryPagePressureRetriesTheSameInkAndGlowWithoutEvictingVisiblePages() throws Exception {
        host.gpu = true;
        var pages = (List<LyricGlyphAtlas.Page>) field("PAGES").get(null);
        LyricGlyphAtlas.beginFrame();
        for (int i = 0; i < LyricGlyphAtlas.MAX_PAGES; i++) {
            var page = new LyricGlyphAtlas.Page(i, 128, 128);
            page.commit(0, 0, 126, 126);
            page.touch();
            pages.add(page);
        }
        var settings = WorldLyricsSettings.defaults();
        settings.cadenza = true;
        var next = new LyricLine(0, "A");
        WorldLyricsRenderer.prewarmNextLine(next, settings, 0xffffff, 1, 0, 5000);
        assertTrue(host.pixels.isEmpty());
        LyricGlyphAtlas.beginFrame();
        WorldLyricsRenderer.prewarmNextLine(next, settings, 0xffffff, 1, 0, 5000);
        assertEquals(1, host.pixels.size());
        LyricGlyphAtlas.beginFrame();
        for (var page : pages) {
            page.commit(0, 0, page.width - 2, page.height - 2);
            page.touch();
        }
        WorldLyricsRenderer.prewarmNextLine(next, settings, 0xffffff, 1, 0, 5000);
        assertEquals(0, host.gpuJobs);
        pages.get(0).lastUseNanos -= 2_000_000_000L;
        LyricGlyphAtlas.beginFrame();
        WorldLyricsRenderer.prewarmNextLine(next, settings, 0xffffff, 1, 0, 5000);
        assertEquals(1, host.gpuJobs);
    }

    @Test
    void blossomSpreadsPairsAcrossAvailableFramesAndCatchesUpAfterASeek() {
        assertEquals(2, BlossomMasks.quota(64, 680, 690));
        assertEquals(4, BlossomMasks.quota(64, 680, 700));
        assertEquals(6, BlossomMasks.quota(64, 680, 720));
        assertEquals(8, BlossomMasks.quota(64, 680, 760));
        assertEquals(8, BlossomMasks.quota(12, 320, 1000));
        assertEquals(8, BlossomMasks.quota(12, 800, 450));
        assertEquals(8, BlossomMasks.quota(12, 100, 116));
        for (int step : new int[]{8, 16, 20, 33, 40, 50, 60}) {
            int remaining = 64;
            for (int lead = 680; lead >= 120 && remaining > 0; lead -= step) {
                int quota = BlossomMasks.quota(remaining, lead, lead + step);
                assertTrue(quota >= 2 && quota <= 8 && quota % 2 == 0);
                remaining -= quota;
            }
            assertTrue(remaining <= 0, "step " + step);
        }
    }

    @Test
    void flowerPrewarmsExactCoverageAndDoesNotPublishCancelledOrDuplicateMasks() throws Exception {
        LyricGlyphAtlas.beginFrame();
        var font = LyricGlyphAtlas.canvasFont();
        assertNotNull(font);
        int bake = LyricGlyphAtlas.bakeScale();
        var warm = new BlossomMasks();
        var cold = new BlossomMasks();
        var field = BlossomMasks.class.getDeclaredField("masks");
        field.setAccessible(true);
        var ready = (Map<?, ?>) field.get(warm);
        try {
            warm.prewarm(font, "XYZ", 3, 500);
            warm.clear();
            assertTrue(warm.isEmpty());
            warm.prewarm(font, "AAB", 2, 500);
            var visible = warm.get(font, 'A', false, bake);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (ready.size() < 3 && System.nanoTime() < deadline) {
                warm.prewarm(font, "AAB", 2, 450);
                Thread.sleep(1);
            }
            assertEquals(3, ready.size(), "正文重复字只做一套遮罩，普通译文只做填充");
            assertSame(visible, warm.get(font, 'A', false, bake));
            try (var surface = Surface.makeRasterN32Premul(16, 4); var bitmap = new Bitmap()) {
                assertTrue(bitmap.allocPixels(ImageInfo.makeN32Premul(16, 4)));
                surface.getCanvas().clear(0xff123456);
                assertTrue(surface.readPixels(bitmap, 0, 0));
                byte[] before = bitmap.readPixels();
                try (var scratch = warm.prime(surface, null)) {
                    assertNotNull(scratch);
                    assertNotSame(surface, scratch);
                    assertSame(scratch, warm.prime(surface, scratch), "空批保留已有表面，不重复分配");
                }
                assertTrue(surface.readPixels(bitmap, 0, 0));
                assertArrayEquals(before, bitmap.readPixels(), "预热只能采样到独立的临时表面");
            }
            for (var outline : new boolean[]{false, true}) {
                char c = outline ? 'A' : 'B';
                try (var expected = Bitmap.makeFromImage(cold.get(font, c, outline, bake).image());
                     var actual = Bitmap.makeFromImage(warm.get(font, c, outline, bake).image())) {
                    assertArrayEquals(expected.readPixels(), actual.readPixels());
                }
            }
            assertEquals(3, ready.size());
        } finally {
            warm.clear();
            cold.clear();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void huiguangOnlyBorrowsBoundedExtraPagesDuringOverlapAndStopsOnAllocationFailure() throws Exception {
        host.gpu = true;
        var pages = (List<LyricGlyphAtlas.Page>) field("PAGES").get(null);
        var probe = LyricGlyphAtlas.class.getDeclaredMethod("probeOrMakePageLocked",
                LyricGlyphAtlas.Host.class, int.class, int.class);
        probe.setAccessible(true);
        var settings = WorldLyricsSettings.defaults();
        settings.cadenza = settings.sonnet = false;
        settings.huiguang = settings.glowEnabled = true;
        settings.glowStrength = .5f;
        settings.glowMode = WorldLyricsState.GLOW_CLASSIC;
        int extra = field("TRAIL_EXTRA_PAGES").getInt(null);
        assertTrue(extra >= 0 && extra <= 2);
        for (boolean refuse : new boolean[]{false, true}) {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.beginFrame();
            for (int i = 0; i < LyricGlyphAtlas.MAX_PAGES; i++) {
                var page = new LyricGlyphAtlas.Page(i, 64, 64);
                page.commit(0, 0, 62, 62);
                page.touch();
                pages.add(page);
            }
            WorldLyricsRenderer.prewarmNextLine(new LyricLine(0, "A"), settings, 0xffffff, 1f, 0, 3000);
            assertEquals(LyricGlyphAtlas.MAX_PAGES, pages.size());
            field("haveWindow").setBoolean(null, true);
            host.refusePage = refuse;
            int before = host.createdPages;
            for (int i = 0; i < (refuse ? 0 : extra); i++) {
                int[] at = (int[]) probe.invoke(null, host, 900, 900);
                assertNotNull(at);
                var page = pages.get(at[2]);
                page.commit(at[0], at[1], 900, 900);
                page.touch();
            }
            assertNull(probe.invoke(null, host, 900, 900));
            assertNull(probe.invoke(null, host, 900, 900));
            assertEquals(refuse ? Math.min(1, extra) : extra, host.createdPages - before);
            assertEquals(LyricGlyphAtlas.MAX_PAGES + (refuse ? 0 : extra), pages.size());
        }
    }

    @Test
    void huiguangLeavesTheFirstFramesFreeOnlyWhenTheNextLineCanStillBePrepared() throws Exception {
        try (var run = new SonnetLivePipelineTest.Harness("[00:01.000]AB\n[00:01.840]CD\n[00:02.680]EF")) {
            var state = WorldLyricsState.get();
            var settings = run.settings;
            settings.sonnet = settings.cadenza = settings.blossom = false;
            settings.huiguang = true;
            state.update(run.camera, settings, 1_000_000_000L, true, 1000);
            assertFalse(state.deferHuiguangWarmup(1000, new LyricLine(1840, "CD"), settings));
            for (long ms = 1020; ms <= 1840; ms += 20)
                state.update(run.camera, settings, ms * 1_000_000L, true, ms);
            var next = new LyricLine(2680, "A".repeat(32));
            assertTrue(state.deferHuiguangWarmup(1840, next, settings));
            assertFalse(state.deferHuiguangWarmup(1960, next, settings));
            assertFalse(state.deferHuiguangWarmup(1840, new LyricLine(2440, "EF"), settings));
            assertFalse(state.deferHuiguangWarmup(1840, new LyricLine(2680, "A".repeat(60)), settings));
            state.update(run.camera, settings, 1_880_000_000L, true, 1880);
            assertFalse(state.deferHuiguangWarmup(1880, next, settings));
        }
    }

    @Test
    void sharedGlowKeepsEntryFreeOnlyWithEnoughMeasuredHeadroomForBothRows() throws Exception {
        try (var run = new SonnetLivePipelineTest.Harness("[00:01.000]AB\n[00:01.840]CD\n[00:02.440]EF")) {
            var state = WorldLyricsState.get();
            var settings = run.settings;
            settings.sonnet = settings.cadenza = settings.blossom = false;
            settings.styleModern = settings.huiguang = settings.glowEnabled = true;
            settings.glowMode = WorldLyricsState.GLOW_CLASSIC;
            settings.glowStrength = .35f;
            settings.glowTier = TextGlow.GLOW_TIER_ULTRA;
            settings.useVertexGlow(true);
            for (long ms = 1000; ms <= 1840; ms += 20)
                state.update(run.camera, settings, ms * 1_000_000L, true, ms);
            var next = new LyricLine(2440, "A".repeat(32));
            assertFalse(state.deferSharedGlowWarmup(1840, next, settings));
            settings.useGlowBasis(true);
            assertTrue(state.deferSharedGlowWarmup(1840, next, settings));
            assertTrue(state.deferSharedGlowWarmup(1940, next, settings));
            assertFalse(state.deferSharedGlowWarmup(1960, next, settings));
            assertFalse(state.deferSharedGlowWarmup(1840, new LyricLine(2240, "AB"), settings));
            assertFalse(state.deferSharedGlowWarmup(1840, new LyricLine(2440, "A".repeat(60)), settings));
            settings.glowStrength = .5f;
            assertFalse(state.deferSharedGlowWarmup(1840, next, settings));
            settings.huiguang = false;
            settings.cadenza = true;
            assertFalse(state.deferSharedGlowWarmup(1840, next, settings));
            assertTrue(state.deferSharedGlowWarmup(1840, new LyricLine(2680, "A".repeat(32)), settings));
            state.update(run.camera, settings, 1_880_000_000L, true, 1880);
            assertFalse(state.deferSharedGlowWarmup(1880, next, settings));
        }
    }

    @Test
    void blossomLeavesTheEntryFramesFreeOnlyWhenThereIsEnoughLead() throws Exception {
        try (var run = new SonnetLivePipelineTest.Harness("[00:01.000]AB\n[00:01.840]CD\n[00:02.680]EF")) {
            var state = WorldLyricsState.get();
            var settings = run.settings;
            settings.sonnet = settings.cadenza = settings.huiguang = false;
            settings.blossom = true;
            state.update(run.camera, settings, 1_000_000_000L, true, 1000);
            assertFalse(state.deferNextWarmup(1000, 1840, true), "首句没有余光行");
            for (long ms = 1100; ms <= 1800; ms += 100) {
                state.update(run.camera, settings, ms * 1_000_000L, true, ms);
            }
            state.update(run.camera, settings, 1_840_000_000L, true, 1840);
            assertTrue(state.deferNextWarmup(1840, 2680, true));
            assertTrue(state.deferNextWarmup(1999, 2680, true));
            assertFalse(state.deferNextWarmup(2000, 2680, true));
            assertFalse(state.deferNextWarmup(1840, 2400, true), "快句不能饿死预热");
            assertFalse(state.deferNextWarmup(1840, 2680, false), "其他样式沿用原来的提前量");
        }
    }

    @Test
    void blossomReservesOnlyTheFreeSlotOnceAndRechecksFontGeneration() throws Exception {
        try (var run = new SonnetLivePipelineTest.Harness("[00:01.000]AB CD")) {
            var state = WorldLyricsState.get();
            var settings = run.settings;
            settings.sonnet = settings.cadenza = settings.huiguang = false;
            settings.blossom = true;
            state.resetForTest();
            state.update(run.camera, settings, 0, true, 0);
            var old = new WorldLyricsState.SpawnedLine(List.of("A"), 0, 600, 0, 0, 0, 0, 0, null);
            var fading = new WorldLyricsState.Row(old, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0, false);
            var live = new WorldLyricsState.Row(old, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0, true);
            var busy = new WorldLyricsState.Frame(List.of(fading, live), true);
            var one = new WorldLyricsState.Frame(List.of(live), true);
            var calls = new ArrayList<Integer>();
            WorldLyricsRenderer.BlossomWarmup target = (width, height, slot) -> {
                assertTrue(width > 0 && width <= 2048 && height > 0 && height <= 1024);
                calls.add(slot);
            };
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < 12; i++) state.prepareUpcoming(state.upcomingLyric(), settings, run.host, null);
                state.prepareBlossomCanvas(target, one, 900, 100_000_000L);
                state.prepareBlossomCanvas(target, one, 30, 970_000_000L);
                state.prepareBlossomCanvas(target, busy, 400, 600_000_000L);
                assertEquals(pass, calls.size(), "有行将在交接前退场时必须等它让出槽位");
                state.prepareBlossomCanvas(target, one, 400, 600_000_000L);
                state.prepareBlossomCanvas(target, one, 360, 640_000_000L);
                assertEquals(pass + 1, calls.size());
                if (pass == 0) LyricGlyphAtlas.onFontChanged();
            }
            assertEquals(List.of(1, 1), calls);
        }
    }

    @Test
    void aHiddenRowDoesNotPublishAFrameAndCanReenterAtTheSameTime() {
        boolean[] hidden = {true};
        int[] draws = {0}, reuse = {0};
        var presenter = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                WorldLyricsRenderer.Host.class.getClassLoader(),
                new Class<?>[]{WorldLyricsRenderer.Host.class, WorldLyricsRenderer.CanvasVisibility.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "supportsGpuTrailCanvas" -> true;
                    case "outsideCanvas" -> hidden[0];
                    case "reuseTrailCanvas" -> { reuse[0]++; yield false; }
                    case "drawGpuTrailCanvas" -> { draws[0]++; yield true; }
                    default -> throw new AssertionError(method.getName());
                });
        var line = new WorldLyricsState.SpawnedLine(List.of("AB"), 0, 600, 0, 0, 0, 0, 0, null);
        var settings = WorldLyricsSettings.defaults();
        settings.blossom = true;
        var widths = WorldLyricsState.cachedTextMetrics(line, s -> 10f * s.length(), presenter,
                LyricGlyphAtlas.fontGeneration());
        var row = new WorldLyricsState.Row(line, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0, true);
        try {
            assertTrue(BlossomCanvas.render(presenter, row, widths, settings, 0xff1234, null, 1, 440, 1, 0));
            assertEquals(0, draws[0]);
            hidden[0] = false;
            assertTrue(BlossomCanvas.render(presenter, row, widths, settings, 0xff1234, null, 1, 440, 2, 0));
            assertEquals(1, draws[0]);
            assertEquals(0, reuse[0]);
        } finally {
            BlossomCanvas.release();
        }
    }

    @Test
    void flowerDirectDrawRestoresTheSurfaceAndMatchesThePictureFallback() {
        var frames = new ArrayList<byte[]>();
        int[] attempts = {0};
        var presenter = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                WorldLyricsRenderer.Host.class.getClassLoader(),
                new Class<?>[]{WorldLyricsRenderer.Host.class, WorldLyricsRenderer.BlossomHost.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("supportsGpuTrailCanvas")) return true;
                    if (method.getName().equals("reuseTrailCanvas")) return false;
                    boolean direct = method.getName().equals("drawBlossomCanvas");
                    if (direct) {
                        int attempt = ++attempts[0];
                        if (attempt == 2) return false;
                        if (attempt == 3) throw new WorldLyricsRenderer.BlossomHost.DrawFailed(
                                new IllegalStateException("test surface unavailable"));
                        assertEquals(1, attempt);
                    }
                    if (!direct) assertEquals("drawGpuTrailCanvas", method.getName());
                    int w = (int) args[1], h = (int) args[2];
                    try (var surface = Surface.makeRasterN32Premul(w, h); Bitmap bitmap = new Bitmap()) {
                        int saves = surface.getCanvas().getSaveCount();
                        if (direct) {
                            SkijaTrailRenderer.drawCanvas(surface, (WorldLyricsRenderer.BlossomDraw) args[0], w, h);
                        } else {
                            SkijaTrailRenderer.replay(surface, (Picture) args[0], w, h);
                        }
                        assertEquals(saves, surface.getCanvas().getSaveCount());
                        assertTrue(bitmap.allocPixels(ImageInfo.makeN32Premul(w, h)));
                        assertTrue(surface.readPixels(bitmap, 0, 0));
                        frames.add(bitmap.readPixels());
                    }
                    return true;
                });
        var settings = WorldLyricsSettings.defaults();
        settings.blossom = true;
        var line = new WorldLyricsState.SpawnedLine(List.of("A B"), 0, 600, 0, 0, 0, 0, 0, null);
        var widths = WorldLyricsState.cachedTextMetrics(line, s -> 10f * s.length(), presenter,
                LyricGlyphAtlas.fontGeneration());
        var row = new WorldLyricsState.Row(line, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0, true);
        try {
            for (int i = 0; i < 4; i++) {
                assertTrue(BlossomCanvas.render(presenter, row, widths, settings, 0xff1234, null,
                        1, 480, 480_000_000L, 0));
            }
            assertEquals(3, attempts[0], "直绘失败后本代画布只走录制路径");
            assertEquals(4, frames.size());
            assertFalse(java.util.Arrays.equals(new byte[frames.get(0).length], frames.get(0)));
            for (int i = 1; i < frames.size(); i++) assertArrayEquals(frames.get(0), frames.get(i));
        } finally {
            BlossomCanvas.release();
        }
    }

    @Test
    void flowerReusesOnlyTheActiveIdenticalFrameAndRecoversWhenTheHostDropsIt() {
        int[] hits = {0}, draws = {0};
        var presenter = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                WorldLyricsRenderer.Host.class.getClassLoader(), new Class<?>[]{WorldLyricsRenderer.Host.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "supportsGpuTrailCanvas" -> true;
                    case "reuseTrailCanvas" -> ++hits[0] != 2;
                    case "drawGpuTrailCanvas" -> {
                        draws[0]++;
                        yield true;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        var settings = WorldLyricsSettings.defaults();
        settings.blossom = true;
        var line = new WorldLyricsState.SpawnedLine(List.of("A B"), 0, 600, 0, 0, 0, 0, 0, null);
        var widths = WorldLyricsState.cachedTextMetrics(line, s -> 10f * s.length(), presenter,
                LyricGlyphAtlas.fontGeneration());
        var active = new WorldLyricsState.Row(line, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0, true);
        var exit = new WorldLyricsState.Row(line, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0, false);
        try {
            for (int i = 0; i < 3; i++) {
                assertTrue(BlossomCanvas.render(presenter, active, widths, settings, 0xff1234, null,
                        1, 1200, 1_200_000_000L + i, 0));
            }
            assertEquals(2, hits[0]);
            assertEquals(2, draws[0], "宿主不能复用时必须当帧补画");
            settings.glowSpread += .5f;
            for (var row : List.of(active, exit, active)) {
                assertTrue(BlossomCanvas.render(presenter, row, widths, settings, 0xff1234, null,
                        1, 1200, 1_200_000_005L, 0));
            }
            assertEquals(5, draws[0], "调色、退场和退场占用过的纹理槽必须重画");
            assertTrue(BlossomCanvas.render(presenter, active, widths, settings, 0xff1234, null,
                    1, 1201, 1_201_000_000L, 0));
            assertEquals(6, draws[0], "时间推进一毫秒也不能复用旧动效");
            LyricGlyphAtlas.onFontChanged();
            assertTrue(BlossomCanvas.render(presenter, active, widths, settings, 0xff1234, null,
                    1, 1201, 1_201_000_001L, 0));
            assertEquals(7, draws[0]);
        } finally {
            BlossomCanvas.release();
        }
    }

    @Test
    void stagedGeometryIsReadyAtHandoffAndDiscardedWhenTimingsChange() throws Exception {
        for (boolean paint : new boolean[]{false, true}) {
            try (var run = new SonnetLivePipelineTest.Harness("[00:01.000]AB CD")) {
                var state = WorldLyricsState.get();
                var settings = run.settings;
                settings.sonnet = settings.splitLines = false;
                settings.huiguang = paint;
                settings.cadenza = !paint;
                var source = CloudMusic.lyrics.get(0);
                source.words.add(new LyricLine.Word("AB CD", 1000, 800));
                for (boolean edit : new boolean[]{false, true}) {
                    state.resetForTest();
                    state.update(run.camera, settings, 0, true, 0);
                    for (int i = 0; i < 12; i++) {
                        state.prepareUpcoming(state.upcomingLyric(), settings, run.host, null);
                    }
                    if (edit) source.words.set(0, new LyricLine.Word("AB CD", 1300, 500));
                    var frame = state.update(run.camera, settings, 1_000_000_000L, true, 1000);
                    var live = frame.rows.get(0).floating;
                    assertEquals(edit ? 300 : 0, live.charTimes[0]);
                    assertEquals(!edit, paint ? live.huiguangLayoutCache != null : live.cadenzaTokens != null);
                    assertNull(live.huiguangEntry, "预排不能提前生成相机相关的飞行轨迹");
                }
            }
        }
    }

    @Test
    void failedSpeculationDoesNotPoisonTheNextLineOrBlockLiveRetries() {
        LyricGlyphAtlas.beginFrame();
        host.reject = true;
        LyricGlyphAtlas.prewarmUpcomingCells("AB", 0xFFFFFF, false, 0, 1, 0, 0);
        host.reject = false;
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells("AB", 0xFFFFFF, false, 0, 1, 0, 0);
        assertNotNull(LyricGlyphAtlas.getInkCell('B', 0xFFFFFF));
        assertEquals(1, host.pixels.size());
        LyricGlyphAtlas.beginFrame();
        LyricGlyphAtlas.prewarmUpcomingCells("AC", 0xFFFFFF, false, 0, 1, 0, 0);
        assertEquals(2, host.pixels.size());
        assertNotNull(LyricGlyphAtlas.getInkCell('A', 0xFFFFFF));
        assertEquals(2, host.pixels.size());
    }

    @Test
    void aSingleAtlasBasisReconstructsColoredBloomAcrossAllStrengths() {
        float[] mask = new float[64 * 64];
        for (int y = 10; y < 54; y++) for (int x = 24; x < 42; x++) {
            mask[y * 64 + x] = (y < 20 || x < 30) ? 1f : .25f;
        }
        var field = TextGlow.prepareBloomGlowField(mask, 64, 64, 40f, .85f);
        assertNotNull(field);
        int[] data = TextGlow.shadeBloomGlowPixels(field, .5f, TextGlow.BLOOM_BASIS);
        assertNotNull(data);
        assertNotEquals(TextGlow.bloomKeyColor(0xffffff), TextGlow.bloomKeyColor(TextGlow.BLOOM_BASIS));
        for (int color : new int[]{0xffffff, 0xff7021, 0x1839fc, 0x20ff00, 0xff0000}) {
            double gray = ((color >>> 16) * .299 + (color >>> 8 & 255) * .587 + (color & 255) * .114) / 255;
            for (float power : new float[]{.021f, .1575f, .35f, .4375f, .5f}) {
                int[] original = TextGlow.shadeBloomGlowPixels(field, power, color);
                assertNotNull(original);
                double max = 0, total = 0;
                for (int i = 0; i < data.length; i++) {
                    int value = data[i];
                    assertEquals(255, value >>> 24);
                    for (int shift = 0; shift <= 16; shift += 8) {
                        double old = (original[i] >>> shift & 255) * (original[i] >>> 24) / 255.0;
                        double c = (color >>> shift & 255) / 255.0;
                        double decoded = c * (value >>> 16 & 255) / .75
                                - gray * (value >>> 8 & 255) / 32 + (value & 255) / 6.0;
                        double error = Math.abs(old - power * Math.max(0, decoded));
                        max = Math.max(max, error);
                        total += error;
                    }
                }
                assertTrue(max <= 2 && total / (3 * data.length) < .6,
                        "colour " + Integer.toHexString(color) + ", intensity " + power + ", worst " + max);
            }
        }
    }

    @Test
    void lruAndFloatBudgetBoundMemoryEvenWhenKeysKeepChanging() throws Exception {
        float[] mask = new float[64 * 64];
        for (int y = 20; y < 40; y++) for (int x = 24; x < 32; x++) mask[y * 64 + x] = 1f;
        TextGlow.BloomGlowField field = TextGlow.prepareBloomGlowField(mask, 64, 64, 40f, .5f);
        assertNotNull(field);
        Class<?> type = Class.forName(LyricGlyphAtlas.class.getName() + "$BloomGlyph");
        Constructor<?> constructor = type.getDeclaredConstructor(TextGlow.BloomGlowField.class,
                int.class, int.class, float.class);
        constructor.setAccessible(true);
        Object glyph = constructor.newInstance(field, 8, 48, 30f);
        Method put = LyricGlyphAtlas.class.getDeclaredMethod("rememberBloomFieldLocked", String.class, type);
        put.setAccessible(true);
        int capacity = intField("BLOOM_FIELD_ENTRIES");
        for (int i = 0; i <= capacity; i++) put.invoke(null, "shape" + i, glyph);
        assertEquals(capacity, fields().size());
        assertFalse(fields().containsKey("shape0"));
        assertEquals(field.floatCount() * capacity, longField("bloomFieldFloats"));
        fields().get("shape1");
        put.invoke(null, "shape-next", glyph);
        assertTrue(fields().containsKey("shape1"));
        assertFalse(fields().containsKey("shape2"));

        LyricGlyphAtlas.invalidateAll();
        TextGlow.BloomGlowField larger = TextGlow.prepareBloomGlowField(new float[256 * 256],
                256, 256, 40f, .5f);
        assertNotNull(larger);
        Object big = constructor.newInstance(larger, 8, 48, 30f);
        for (int i = 0; i < capacity; i++) put.invoke(null, "large" + i, big);
        assertTrue(fields().size() < capacity);
        long budget = longField("BLOOM_FIELD_FLOAT_BUDGET");
        assertTrue(longField("bloomFieldFloats") <= budget);
        assertEquals(larger.floatCount() * fields().size(), longField("bloomFieldFloats"));
    }

    @Test
    void screenWidthRetriesMissingFontsAndRescansOnlyAfterFontChange() {
        class Rows extends AbstractList<String> {
            int reads;
            @Override public String get(int i) { reads++; return i == 0 ? "A" : "WWW"; }
            @Override public int size() { return 2; }
        }
        Rows rows = new Rows();
        var line = new WorldLyricsState.SpawnedLine(rows, 0, 500, 0, 0, 0, 0, 0, null);
        FontManager.pf25bold = null;
        assertEquals(15f, line.widestMainLine());
        FontManager.pf25bold = base;
        float expected = 3 * LyricGlyphAtlas.designAdvance('W');
        assertEquals(expected, line.widestMainLine(), .0001f);
        int reads = rows.reads;
        for (int i = 0; i < 100; i++) assertEquals(expected, line.widestMainLine(), .0001f);
        assertEquals(reads, rows.reads);
        LyricGlyphAtlas.onFontChanged();
        assertEquals(expected, line.widestMainLine(), .0001f);
        assertEquals(reads + rows.size(), rows.reads);
    }

    @Test
    void ambientPrewarmMatchesTheLiveCpuBakeAndDoesNotUploadFromTheWorker() throws Exception {
        WorldLyricsSettings settings = WorldLyricsSettings.defaults();
        settings.glowColorRgb = 0x4080FF;
        for (float night : new float[]{0f, .25f, .5f, .75f, 1f}) {
            float strength = settings.glowStrength * (.45f + .55f * night);
            LyricGlyphAtlas.invalidateAll();
            glow('A', strength, settings.glowSpread, settings.glowColorRgb);
            int[] expected = host.pixels.get(host.pixels.size() - 1);
            LyricGlyphAtlas.invalidateAll();
            int before = host.pixels.size();
            warm("A", settings, night);
            warm("A", settings, night);
            var ready = awaitGlow();
            assertNotNull(ready);
            assertArrayEquals(expected, ready.pixels());
            assertTrue(fields().isEmpty(), "worker must not publish into the atlas");
            assertEquals(before + 1, host.pixels.size());
            warm("A", settings, night);
            assertSame(ready.glyph(), fields().get(LyricGlyphAtlas.bloomFieldKey('A', settings.glowSpread)));
            assertArrayEquals(expected, host.pixels.get(before + 1));
            glow('A', strength, settings.glowSpread, settings.glowColorRgb);
            assertEquals(before + 2, host.pixels.size(), "live glow must hit the prewarmed cell");
            assertFalse(worker().pending());
        }
        assertTrue(host.uploads.stream().allMatch(thread -> thread == Thread.currentThread()));
    }

    @Test
    void gpuAndRowGlowNeverQueueCpuConvolution() throws Exception {
        WorldLyricsSettings settings = WorldLyricsSettings.defaults();
        host.gpu = true;
        warm("A", settings, 0);
        warm("A", settings, 0);
        assertNotNull(host.job);
        assertEquals(settings.glowStrength * .45f, host.job.strength());
        assertFalse(worker().pending());
        assertTrue(fields().isEmpty());
        host.gpu = false;
        settings.glowMode = WorldLyricsState.GLOW_BLOOM;
        warm("B", settings, 0);
        warm("B", settings, 0);
        assertFalse(worker().pending());
        assertEquals(2, host.pixels.size());
    }

    @Test
    void busyWorkerDoesNotBlockFramesAndOnlyTheLatestJobCanPublish() throws Exception {
        Field pool = BloomPrewarm.class.getDeclaredField("work");
        pool.setAccessible(true);
        LatestWork work = (LatestWork) pool.get(worker());
        CountDownLatch started = new CountDownLatch(1), resume = new CountDownLatch(1);
        work.submit(ticket -> {
            started.countDown();
            try {
                resume.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        WorldLyricsSettings settings = WorldLyricsSettings.defaults();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            warm("AC", settings, 1);
            warm("AC", settings, 1);
            warm("AC", settings, 1);
            assertTrue(worker().pending());
            assertFalse(worker().done());
            assertEquals(2, host.pixels.size(), "the next ink must not wait for A's glow");
            assertNotNull(LyricGlyphAtlas.getInkCell('C', 0x804020));
            assertEquals(2, host.pixels.size());
            assertTrue(fields().isEmpty());
            warm("B", settings, 1);
            assertFalse(worker().pending());
            warm("B", settings, 1);
            assertTrue(worker().pending());
            settings.glowColorRgb = 0xFF8040;
            warm("B", settings, 1);
            assertTrue(worker().pending());
            assertFalse(worker().done());
        } finally {
            resume.countDown();
        }
        assertNotNull(awaitGlow());
        assertNull(worker().poll('B', settings.glowStrength, settings.glowSpread, 0xFFFFFF));
        assertNull(worker().poll('B', settings.glowStrength, settings.glowSpread + .001f, settings.glowColorRgb));
        warm("B", settings, 1);
        assertEquals(4, host.pixels.size());
        assertEquals(1, fields().size());
        assertTrue(fields().containsKey(LyricGlyphAtlas.bloomFieldKey('B', settings.glowSpread)));
        glow('B', settings.glowStrength, settings.glowSpread, settings.glowColorRgb);
        assertEquals(4, host.pixels.size());
    }

    @Test
    void pendingPixelsExpireOnFontChangeOrWorldExitAndLiveDrawsCanUseThemEarly() throws Exception {
        WorldLyricsSettings settings = WorldLyricsSettings.defaults();
        warm("A", settings, 1);
        warm("A", settings, 1);
        assertNotNull(awaitGlow());
        LyricGlyphAtlas.onFontChanged();
        assertFalse(worker().pending());
        warm("A", settings, 1);
        warm("A", settings, 1);
        var prepared = awaitGlow();
        assertNotNull(prepared);
        glow('A', settings.glowStrength, settings.glowSpread, settings.glowColorRgb);
        assertSame(prepared.glyph(), fields().values().iterator().next());
        warm("A", settings, 1);
        assertFalse(worker().pending());
        warm("B", settings, 1);
        warm("B", settings, 1);
        assertTrue(worker().pending());
        WorldLyricsRenderer.releaseResources();
        assertFalse(worker().pending());
        assertEquals(4, host.pixels.size());
    }

    @Test
    void firstLineWarmsBeforeAnyBillboardWithoutDrawingEarlyOrBakingWhilePaused() throws Exception {
        try (var run = new SonnetLivePipelineTest.Harness("[00:03.000]ABC")) {
            run.settings.sonnet = run.settings.huiguang = run.settings.cadenza = false;
            run.settings.glowEnabled = false;
            LyricGlyphAtlas.beginFrame();
            run.frame(100, true);
            LyricGlyphAtlas.beginFrame();
            run.frame(1700, false);
            assertTrue(host.pixels.isEmpty());
            for (int i = 1; i <= 4; i++) {
                LyricGlyphAtlas.beginFrame();
                run.frame(1800 + i * 20, true);
                assertEquals(Math.min(i, 3), host.pixels.size());
                assertEquals(0, run.glyphs);
                assertEquals(0, run.pushes);
            }
        }
    }

    private static void warm(String text, WorldLyricsSettings settings, float night) {
        LyricGlyphAtlas.beginFrame();
        WorldLyricsRenderer.prewarmNextLine(new LyricLine(0, text), settings, 0x804020, night, 0, 5000);
    }

    private static BloomPrewarm worker() throws Exception {
        return (BloomPrewarm) field("BLOOM_PREWARM").get(null);
    }

    private static BloomPrewarm.Result awaitGlow() throws Exception {
        Field job = BloomPrewarm.class.getDeclaredField("pending");
        job.setAccessible(true);
        Object pending = job.get(worker());
        assertNotNull(pending);
        Field result = pending.getClass().getDeclaredField("result");
        result.setAccessible(true);
        return (BloomPrewarm.Result) ((CompletableFuture<?>) result.get(pending)).get(5, TimeUnit.SECONDS);
    }

    private static Map<?, ?> fields() throws Exception {
        return (Map<?, ?>) field("BLOOM_FIELDS").get(null);
    }

    private static Field field(String name) throws Exception {
        Field field = LyricGlyphAtlas.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static long longField(String name) throws Exception {
        return field(name).getLong(null);
    }

    private static int intField(String name) throws Exception {
        return field(name).getInt(null);
    }
}

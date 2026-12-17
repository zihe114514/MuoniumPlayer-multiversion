package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaText;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
        final List<Object> deleted = new ArrayList<>();
        boolean reject;
        boolean tint;
        boolean gpu;
        boolean rejectGpu;
        com.muoniumplayer.core.rendering.font.GpuTextGlow job;

        @Override public boolean supportsInkTint() { return tint; }
        @Override public boolean supportsGpuGlow() { return gpu; }
        @Override public boolean drawGpuGlow(Object page, int x, int y,
                                              com.muoniumplayer.core.rendering.font.GpuTextGlow glow) {
            job = glow;
            return !rejectGpu;
        }

        @Override
        public Object createPage(int width, int height) {
            return new Object();
        }

        @Override
        public void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb) {
            if (reject) throw new IllegalStateException("Rejected upload");
            assertEquals(w * h, pixelsArgb.length);
            pixels.add(pixelsArgb.clone());
        }

        @Override
        public void deletePage(Object page) {
            deleted.add(page);
        }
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
    void prewarmResumesBetweenInkAndGlowAndRestartsOnColorOrFontChange() {
        String line = "A A\uD83C\uDFB5B";
        for (int i = 0; i < 6; i++) {
            LyricGlyphAtlas.beginFrame();
            for (int j = 0; j < 2; j++) {
                LyricGlyphAtlas.prewarmUpcomingCells(line, 0x804020, true, .45f, .5f, 0xFF8040,
                        TextGlow.GLOW_TIER_ULTRA);
            }
            assertEquals(Math.min(i + 1, 4), host.pixels.size());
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

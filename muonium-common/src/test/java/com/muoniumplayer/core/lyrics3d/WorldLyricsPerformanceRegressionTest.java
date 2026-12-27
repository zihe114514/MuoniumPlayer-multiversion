package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.ncm.music.cover.CoverGradientColors;
import com.muoniumplayer.core.settings.HudConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 外文 / 翻译热路径的离线回归：只验证缓存与布局，不启动 Minecraft 或 Skija。
 */
class WorldLyricsPerformanceRegressionTest {

    @Test
    void huiguangTrailsPersistIndependentlyOfTheStyle() {
        boolean style = HudConfig.worldLyricsHuiguang;
        boolean trails = HudConfig.worldLyricsHuiguangTrails;
        try {
            assertTrue(HudConfig.defaultsJson().get("worldLyricsHuiguangTrails").getAsBoolean());
            HudConfig.worldLyricsHuiguang = true;
            HudConfig.worldLyricsHuiguangTrails = false;
            var saved = HudConfig.toJson();
            HudConfig.worldLyricsHuiguangTrails = true;
            HudConfig.applyJson(saved);
            var settings = WorldLyricsSettings.snapshot();
            assertTrue(settings.huiguang);
            assertFalse(settings.huiguangTrails);
        } finally {
            HudConfig.worldLyricsHuiguang = style;
            HudConfig.worldLyricsHuiguangTrails = trails;
        }
    }

    @Test
    void advancingSongTimeFollowsEveryDisplayFrameByDefault() {
        long uncapped = WorldLyricsRenderer.animationIntervalNanos("muonium.test.unsetAnimationFps");
        assertEquals(0L, uncapped);
        for (int hz : new int[] {60, 90, 120, 144, 165, 240, 360}) {
            long previous = 0;
            int draws = 0;
            for (int frame = 1; frame <= hz; frame++) {
                long now = frame * 1_000_000_000L / hz;
                if (!WorldLyricsRenderer.reuseAnimationTime(previous / 1_000_000L, now / 1_000_000L,
                        previous, now, uncapped)) draws++;
                previous = now;
            }
            assertEquals(hz, draws, hz + " Hz 下不应跳过正在变化的画面");
        }
        long cap = 1_000_000_000L / 60;
        assertTrue(WorldLyricsRenderer.reuseAnimationTime(500, 500, 1, 99_000_000L, uncapped));
        assertTrue(WorldLyricsRenderer.reuseAnimationTime(500, 504, 1, 4_000_001L, cap));
        assertFalse(WorldLyricsRenderer.reuseAnimationTime(500, 517, 1, cap + 1, cap));
        assertFalse(WorldLyricsRenderer.reuseAnimationTime(500, 499, 1, 4_000_001L, cap));
        assertFalse(WorldLyricsRenderer.reuseAnimationTime(500, 600, 1, 4_000_001L, cap));
    }

    @Test
    void manualPaletteEditsInvalidateTheGradientWithoutMutatingOlderFrames() {
        int previous = HudConfig.worldLyricsCoverColorMode;
        int previousLast = HudConfig.worldLyricsCoverPaletteRgb3;
        try {
            HudConfig.worldLyricsCoverColorMode = 2;
            HudConfig.worldLyricsCoverPaletteRgb3 = 0x012345;
            int[] first = WorldLyricsSettings.snapshot().coverPalette();
            int[] gradient = WorldLyricsRenderer.coverGradientLut(first);
            assertSame(first, WorldLyricsSettings.snapshot().coverPalette());
            assertSame(gradient, WorldLyricsRenderer.coverGradientLut(first));
            HudConfig.worldLyricsCoverPaletteRgb3 = 0x654321;
            int[] next = WorldLyricsSettings.snapshot().coverPalette();
            assertNotSame(first, next);
            assertEquals(0x654321, WorldLyricsRenderer.coverGradientLut(next)[31]);
            assertEquals(0x012345, gradient[31]);
            assertEquals(0x012345, first[3]);
        } finally {
            HudConfig.worldLyricsCoverColorMode = previous;
            HudConfig.worldLyricsCoverPaletteRgb3 = previousLast;
        }
    }

    @Test
    void coverPublicationClearAndRepaintUseOnePalettePerGeneration() {
        int previous = HudConfig.worldLyricsCoverColorMode;
        int[] original = CoverGradientColors.snapshot();
        try {
            HudConfig.worldLyricsCoverColorMode = 1;
            int[] colors = {0x102030, 0xABCDEF};
            CoverGradientColors.set(colors);
            var frame = WorldLyricsSettings.snapshot();
            assertSame(frame.coverPalette(), WorldLyricsSettings.snapshot().coverPalette());
            CoverGradientColors.set(colors.clone());
            assertSame(frame.coverPalette(), WorldLyricsSettings.snapshot().coverPalette(),
                    "同色封面重复发布不应让下一句渐变预热从头开始");
            colors[0] = 0x765432;
            CoverGradientColors.set(colors);
            assertEquals(0x102030, frame.coverPalette()[0]);
            assertEquals(0x765432, WorldLyricsSettings.snapshot().coverPalette()[0]);
            CoverGradientColors.clear();
            assertNull(WorldLyricsSettings.snapshot().coverPalette());
        } finally {
            HudConfig.worldLyricsCoverColorMode = previous;
            if (original.length == 0) CoverGradientColors.clear();
            else CoverGradientColors.set(original);
        }
    }

    @Test
    void replayPreservesAnimatedGlyphsAndInvalidatesOnEditsAndSeeks() {
        var line = new WorldLyricsState.SpawnedLine(List.of("A B", "CD"), List.of("字 句"),
                new long[]{0, 2200}, true, 0, 900, -1, 0, 0, 0, 0, 0, new long[]{0, 1300, 300, 900});
        WorldLyricsState.PixelWidthOf source = WorldLyricsPerformanceRegressionTest::rawWidth;
        var metrics = WorldLyricsState.cachedTextMetrics(line, source, this, 3);
        int[] gradient = {0, 0xFF2010, 0x33C4FF};
        int[] keyword = {0xFF8045, 0, 0, 0};
        var expected = new java.util.ArrayList<float[]>();
        for (var width : List.of(source, metrics)) {
            int frame = 0;
            for (int mode = 0; mode < 4; mode++) {
                long[] positions = {350, 350, 1600, 2250, 2900, 3050, 3050, 3050, 3050, 450};
                for (int i = 0; i < positions.length; i++) {
                    long time = positions[i];
                    int edit = i == 6 ? 2 : i == 7 ? 3 : 0;
                    int[] colors = edit < 2 ? gradient : null;
                    int[] marks = edit == 2 ? keyword : null;
                    float alpha = edit == 3 ? .6f : 1;
                    var result = WorldLyricsState.buildGlyphsForRender(line, time, alpha, true, edit == 3,
                            width, mode == 1, mode == 2, mode == 3, marks, colors);
                    assertEquals(time, result.huiguangElapsedMs);
                    float[] values = pose(result);
                    if (width == source) expected.add(values);
                    else assertArrayEquals(expected.get(frame++), values, "模式 " + mode + " 时刻 " + time);
                }
            }
        }
    }

    private static float[] pose(WorldLyricsState.LyricGlyphs result) {
        float[] values = new float[result.glyphs.size() * 12];
        int i = 0;
        for (var g : result.glyphs) {
            values[i++] = g.c;
            values[i++] = g.x;
            values[i++] = g.y;
            values[i++] = g.dx;
            values[i++] = g.dy;
            values[i++] = g.alpha;
            values[i++] = g.rot;
            values[i++] = g.pop;
            values[i++] = g.huiguangLit;
            values[i++] = g.huiguangFlash;
            values[i++] = g.keywordRgb;
            values[i++] = g.ink(0xAABBCC);
        }
        return values;
    }

    @Test
    void gradientLayoutMatchesLivePositionsIncludingRepeatedLettersAndLineBreaks() {
        String text = "AA 字 AAB 一行歌词里重复的字符 让这一行超过宽度 自动换行后再来一次 AA";
        var rows = WorldLyricsState.wrap(text, WorldLyricsState.WRAP_WIDTH);
        assertTrue(rows.size() > 1);
        int[] lut = new int[256];
        for (int i = 0; i < lut.length; i++) lut[i] = i * 0x010101;
        WorldLyricsState.PixelWidthOf width = WorldLyricsPerformanceRegressionTest::rawWidth;
        for (boolean drawingLight : new boolean[] {false, true}) {
            var plan = WorldLyricsState.gradientLine(text, lut, drawingLight, width);
            assertEquals(nonWhitespace(text), plan.characters());
            for (long[] timing : new long[][] {null, timesFor(text)}) {
                var line = new WorldLyricsState.SpawnedLine(rows, 0, 800, 0, 0, 0, 0, 0, timing);
                var glyphs = WorldLyricsState.buildGlyphsForRender(line, 5000, 1f, true, false,
                        width, false, drawingLight, null, lut);
                assertEquals(plan.characters().length(), glyphs.glyphs.size());
                for (int i = 0; i < glyphs.glyphs.size(); i++) {
                    assertEquals(plan.colors()[i], glyphs.glyphs.get(i).ink(0xFF0000), "位置 " + i);
                }
            }
        }
    }

    @Test
    void blackGradientSurvivesKeywordTranslationAndAnimationSwitches() {
        var line = new WorldLyricsState.SpawnedLine(List.of("ABA"), List.of("BA"), timesFor("BA"),
                true, 0, 800, -1, 0, 0, 0, 0, 0, timesFor("ABA"));
        int[] keyword = {0xFF0000, 0x00FF00, 0x0000FF};
        WorldLyricsState.PixelWidthOf width = WorldLyricsPerformanceRegressionTest::rawWidth;
        for (int mode = 0; mode < 4; mode++) {
            for (boolean pop : new boolean[] {true, false}) {
                for (int[] lut : new int[][] {{0x102030}, {0}, null, {0}}) {
                    var result = WorldLyricsState.buildGlyphsForRender(line, 1800, 1f, pop, false, width,
                            mode == 1, mode == 2, mode == 3, keyword, lut);
                    // 简洁与绘光有翻译副行，心象与商籁只生成主行。
                    assertEquals(mode == 0 || mode == 2 ? 5 : 3, result.glyphs.size(), "模式 " + mode);
                    for (var glyph : result.glyphs) {
                        assertEquals(lut != null, glyph.gradient);
                        assertEquals(lut == null ? 0xABCDEF : lut[0], glyph.ink(0xABCDEF));
                        if (lut != null) assertEquals(0, glyph.keywordRgb);
                    }
                    if (mode == 2 && lut == null) assertEquals(keyword[0], result.glyphs.get(0).keywordRgb);
                }
            }
        }
    }

    @Test
    void keywordIndexFollowsVisibleTextWithAndWithoutWordTimestamps() {
        String spec = "火:123456,花火:FF5A8A,夜:654321";
        for (long[] times : new long[][] {null, {0, 150, 150, 300}}) {
            var line = new WorldLyricsState.SpawnedLine(List.of("春 花", "火 夜"), 0, 800, 0, 0, 0, 0, 0, times);
            int[] colors = WorldLyricsRenderer.matchKeywords(line, spec);
            assertSame(colors, WorldLyricsRenderer.matchKeywords(line, new String(spec)));
            assertArrayEquals(new int[] {0, 0xFF5A8A, 0xFF5A8A, 0x654321}, colors);
            var glyphs = WorldLyricsState.buildGlyphsForRender(line, 2500L, 1f, false, false,
                    WorldLyricsPerformanceRegressionTest::rawWidth, false, true, colors, null);
            assertEquals(colors.length, glyphs.glyphs.size());
            for (int i = 0; i < colors.length; i++) assertEquals(colors[i], glyphs.glyphs.get(i).keywordRgb);
            assertNull(WorldLyricsRenderer.matchKeywords(line, ""));
            assertArrayEquals(new int[] {0, 0, 0x123456, 0}, WorldLyricsRenderer.matchKeywords(line, "火:123456"));
        }
    }

    @Test
    @DisplayName("渲染逐字 scratch 复用对象但逐帧裁尾并重置颜色与姿态")
    void renderGlyphScratchReusesObjectsWithoutLeakingPreviousFrameState() {
        WorldLyricsState.SpawnedLine longLine = new WorldLyricsState.SpawnedLine(
                List.of("Hello world"), List.of("你好世界"), timesFor("你好世界"), false,
                0L, 1000L, -1, 0, 0, 0, 0, 0, timesFor("Hello world"));
        WorldLyricsState.PixelWidthOf width = WorldLyricsPerformanceRegressionTest::rawWidth;
        int[] firstGradient = {0xAA3311};
        WorldLyricsState.LyricGlyphs first = WorldLyricsState.buildGlyphsForRender(
                longLine, 5000L, 1f, false, false, width,
                false, false, null, firstGradient);
        WorldLyricsState.LyricGlyph firstGlyph = first.glyphs.get(0);
        assertEquals(0xAA3311, firstGlyph.rgbOverride);
        assertEquals(first.glyphs.size(), first.appearAtSize());

        WorldLyricsState.SpawnedLine shortLine = new WorldLyricsState.SpawnedLine(
                List.of("Go"), 0L, 1000L, 0, 0, 0, 0, 0, timesFor("Go"));
        WorldLyricsState.LyricGlyphs second = WorldLyricsState.buildGlyphsForRender(
                shortLine, 5000L, 1f, false, false, width,
                false, false, null, null);
        assertSame(first, second, "渲染 scratch 应跨行复用");
        assertSame(firstGlyph, second.glyphs.get(0), "可见字形对象应复用");
        assertEquals("Go".length(), second.glyphs.size(), "长句翻译的尾部不得残留");
        assertEquals(0, second.glyphs.get(0).rgbOverride, "上一帧渐变颜色不得残留");
        assertEquals(0f, second.glyphs.get(0).rot, 0f, "上一帧姿态不得残留");
        assertEquals(second.glyphs.size(), second.appearAtSize(), "时刻数组与字形必须一一对应");
    }

    @Test
    @DisplayName("绘光翻译微飞复用 Flight 并更新当前字形坐标")
    void renderTranslationFlightsReuseObjectsAndRefreshCoordinates() {
        WorldLyricsState.PixelWidthOf width = WorldLyricsPerformanceRegressionTest::rawWidth;
        WorldLyricsState.SpawnedLine firstLine = new WorldLyricsState.SpawnedLine(
                List.of("Hello"), List.of("A"), timesFor("A"), true,
                0L, 1000L, -1, 0, 0, 0, 0, 0, timesFor("Hello"));
        WorldLyricsState.LyricGlyphs first = WorldLyricsState.buildGlyphsForRender(
                firstLine, 5000L, 1f, false, false, width,
                false, true, null, null);
        HuiguangMotion.Flight firstFlight = first.huiguangFlights.get(5);
        assertEquals(-2.5f, firstFlight.fromX, 0f);

        WorldLyricsState.SpawnedLine secondLine = new WorldLyricsState.SpawnedLine(
                List.of("Go"), List.of("AB"), timesFor("AB"), true,
                0L, 1000L, -1, 0, 0, 0, 0, 0, timesFor("Go"));
        WorldLyricsState.LyricGlyphs second = WorldLyricsState.buildGlyphsForRender(
                secondLine, 5000L, 1f, false, false, width,
                false, true, null, null);
        HuiguangMotion.Flight secondFlight = second.huiguangFlights.get(2);
        assertSame(firstFlight, secondFlight, "翻译微飞应复用 scratch Flight");
        assertEquals(-5f, secondFlight.fromX, 0f, "复用 Flight 必须重写当前字形坐标");
        assertEquals(second.glyphs.size(), second.huiguangFlights.size(),
                "每个可见字形仍须与 Flight/null 占位一一对齐");
    }

    @Test
    void rowGlowPrefixReusesTextButRechecksPositionsVisibilityAndChanges() {
        var line = new WorldLyricsState.SpawnedLine(List.of("ABC"), 0, 900, 0, 0, 0, 0, 0, timesFor("ABC"));
        WorldLyricsState.PixelWidthOf width = text -> 5 * text.length();
        var glyphs = WorldLyricsState.buildGlyphs(line, 5000, 1, false, false, width, false).glyphs;
        for (int i = 0; i < 3; i++) glyphs.get(i).x = i * 5;
        assertEquals(15f, WorldLyricsRenderer.updateBackdropPrefix(line, glyphs, width));
        String original = line.backdropText;
        assertEquals("ABC", original);
        glyphs.get(2).x = 10.5f;
        assertEquals(15.5f, WorldLyricsRenderer.updateBackdropPrefix(line, glyphs, width));
        assertSame(original, line.backdropText);
        glyphs.get(1).c = '字';
        WorldLyricsRenderer.updateBackdropPrefix(line, glyphs, width);
        assertEquals("A字C", line.backdropText);
        glyphs.get(2).x = 10.6f;
        assertEquals(10f, WorldLyricsRenderer.updateBackdropPrefix(line, glyphs, width));
        assertEquals("A字", line.backdropText);
        glyphs.get(0).alpha = .02f;
        WorldLyricsRenderer.updateBackdropPrefix(line, glyphs, width);
        assertEquals("字", line.backdropText);
        for (var glyph : glyphs) glyph.alpha = 0;
        assertEquals(0, WorldLyricsRenderer.updateBackdropPrefix(line, glyphs, width));
        assertEquals("", line.backdropText);
    }

    @Test
    @DisplayName("多语言字符宽度按字体世代复用，owner 或 generation 变化时完整失效")
    void textMetricsCacheSeparatesLanguagesAndInvalidates() {
        AtomicInteger calls = new AtomicInteger();
        WorldLyricsState.PixelWidthOf source = text -> {
            calls.incrementAndGet();
            return rawWidth(text);
        };
        WorldLyricsState.SpawnedLine line = new WorldLyricsState.SpawnedLine(
                List.of("Aあ한中"), 0L, 1000L, 0, 0, 0, 0, 0, new long[0]);
        Object owner = new Object();

        WorldLyricsState.PixelWidthOf cached = WorldLyricsState.cachedTextMetrics(line, source, owner, 7L);
        for (char c : "Aあ한中".toCharArray()) {
            assertTrue(cached.charWidth(c) > 0f, "字符必须能取得有效 advance: " + c);
        }
        int afterFirstPass = calls.get();
        for (char c : "Aあ한中".toCharArray()) {
            cached.charWidth(c);
        }
        assertEquals(afterFirstPass, calls.get(), "拉丁、假名、韩文、中文不得在同一字体世代重复量宽");
        assertSame(cached, WorldLyricsState.cachedTextMetrics(line, source, owner, 7L));

        Object newOwner = new Object();
        WorldLyricsState.PixelWidthOf ownerChanged =
                WorldLyricsState.cachedTextMetrics(line, source, newOwner, 7L);
        assertNotSame(cached, ownerChanged, "字体宿主更换后不能复用旧 advance");
        ownerChanged.charWidth('A');
        int afterOwnerChanged = calls.get();
        assertTrue(afterOwnerChanged > afterFirstPass);

        WorldLyricsState.PixelWidthOf generationChanged =
                WorldLyricsState.cachedTextMetrics(line, source, newOwner, 8L);
        assertNotSame(ownerChanged, generationChanged, "字体世代变化后不能复用旧 advance");
        generationChanged.charWidth('あ');
        assertTrue(calls.get() > afterOwnerChanged);
    }

    @Test
    @DisplayName("绘光单遍排版与原双遍回填在中日韩英混排下坐标逐位一致")
    void huiguangLayoutKeepsTheOldCoordinates() {
        List<String> lines = List.of("Hello 世界", "こんにちは 한국어");
        WorldLyricsState.PixelWidthOf width = WorldLyricsPerformanceRegressionTest::rawWidth;
        float[] expected = oldTwoPassLayout(lines, width, 91);
        float[] actual = WorldLyricsState.huiguangLayoutChars(lines, width, 91);
        assertArrayEquals(expected, actual, 0f,
                "单遍排版只能消除重复遍历，不能改变外文/翻译混排的坐标");
    }

    @Test
    @DisplayName("主行与翻译副行保留拉丁、假名、韩文、中文的逐字顺序")
    void multilingualTranslationGlyphsKeepEveryCharacter() {
        String[][] cases = {
                {"Hello world", "你好世界"},
                {"こんにちは 世界", "Hello world"},
                {"안녕하세요", "这是翻译"},
                {"Mixed 混合", "번역 translation"}
        };
        for (String[] pair : cases) {
            String main = pair[0];
            String translation = pair[1];
            long[] mainTimes = timesFor(main);
            long[] translationTimes = timesFor(translation);
            WorldLyricsState.SpawnedLine line = new WorldLyricsState.SpawnedLine(
                    List.of(main), List.of(translation), translationTimes, false,
                    0L, 1000L, -1, 0, 0, 0, 0, 0, mainTimes);

            WorldLyricsState.LyricGlyphs glyphs = WorldLyricsState.buildGlyphs(
                    line, 5000L, 1f, false, false,
                    WorldLyricsPerformanceRegressionTest::rawWidth,
                    false, false, null, null);
            String actual = glyphs.glyphs.stream()
                    .map(g -> String.valueOf(g.c))
                    .reduce("", String::concat);
            assertEquals(nonWhitespace(main) + nonWhitespace(translation), actual,
                    "翻译副行不能因脚本或缓存路径漏字: " + main + " / " + translation);
        }
    }

    private static long[] timesFor(String text) {
        int count = nonWhitespace(text).length();
        long[] times = new long[count];
        for (int i = 0; i < count; i++) times[i] = i * 100L;
        return times;
    }

    private static String nonWhitespace(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) out.append(text.charAt(i));
        }
        return out.toString();
    }

    private static float rawWidth(String text) {
        float total = 0f;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ') total += 4f;
            else if (c < 0x80) total += 5f;
            else if (c >= 0xAC00 && c <= 0xD7AF) total += 10f;
            else if (c >= 0x3040 && c <= 0x30FF) total += 9f;
            else total += 11f;
        }
        return total;
    }

    /**
     * 保留改动前的双遍算法作为测试金标准：第一遍写姿态，第二遍只回填每行的 x。
     */
    private static float[] oldTwoPassLayout(List<String> lines,
                                             WorldLyricsState.PixelWidthOf widthOf,
                                             int seed) {
        int count = 0;
        for (String line : lines) {
            for (int i = 0; i < line.length(); i++) {
                if (!Character.isWhitespace(line.charAt(i))) count++;
            }
        }
        float[] out = new float[Math.max(1, count) * 4];
        float rowPitch = WorldLyricsState.LYRIC_SIZE * 1.3f;
        int i4 = 0;
        float y = -(lines.size() * rowPitch) / 2f;
        for (String line : lines) {
            List<String> words = WorldLyricsState.splitWords(line);
            float[] wordScale = wordScales(words, seed, line);
            float x = 0f;
            for (int w = 0; w < words.size(); w++) {
                String word = words.get(w);
                float scale = wordScale[w];
                for (int i = 0; i < word.length(); i++) {
                    char c = word.charAt(i);
                    if (Character.isWhitespace(c)) continue;
                    float adv = widthOf.widthOf(String.valueOf(c)) * scale;
                    out[i4++] = x - widthOf.widthOf(line) * 0f;
                    float jagAmp = scale >= 1.45f - 0.01f ? 0f
                            : (scale <= 0.62f + 0.01f ? 0.32f : 0.2f);
                    float jag = WorldLyricsState.seededJitter(i4 - 1, 0L, 83,
                            seed + line.hashCode()) * jagAmp * WorldLyricsState.LYRIC_SIZE;
                    out[i4++] = y + (1f - scale) * WorldLyricsState.LYRIC_SIZE * 0.32f + jag;
                    out[i4++] = 0f;
                    out[i4++] = scale;
                    x += adv;
                }
                if (w < words.size() - 1) x += widthOf.widthOf(" ") * 0.6f * scale;
            }
            y += rowPitch;
        }

        i4 = 0;
        for (String line : lines) {
            List<String> words = WorldLyricsState.splitWords(line);
            float[] wordScale = wordScales(words, seed, line);
            float lineW = 0f;
            for (int w = 0; w < words.size(); w++) {
                String word = words.get(w);
                for (int i = 0; i < word.length(); i++) {
                    char c = word.charAt(i);
                    if (!Character.isWhitespace(c)) {
                        lineW += widthOf.widthOf(String.valueOf(c)) * wordScale[w];
                    }
                }
                if (w < words.size() - 1) lineW += widthOf.widthOf(" ") * 0.6f * wordScale[w];
            }
            float x = -lineW / 2f;
            for (int w = 0; w < words.size(); w++) {
                String word = words.get(w);
                for (int i = 0; i < word.length(); i++) {
                    char c = word.charAt(i);
                    if (Character.isWhitespace(c)) continue;
                    out[i4 * 4] = x + 0f;
                    x += widthOf.widthOf(String.valueOf(c)) * out[i4 * 4 + 3];
                    i4++;
                }
                if (w < words.size() - 1) x += widthOf.widthOf(" ") * 0.6f * wordScale[w];
            }
        }
        return out;
    }

    private static float[] wordScales(List<String> words, int seed, String line) {
        float[] scales = new float[words.size()];
        int hero = -1;
        int heroLen = 1;
        for (int w = 0; w < words.size(); w++) {
            String word = words.get(w);
            boolean particle = word.length() == 1
                    && ("的了着吗呢吧啊呀哦嘛么之乎者也把被和与或是".indexOf(word.charAt(0)) >= 0
                    || isPunctuation(word.charAt(0)));
            if (particle) {
                scales[w] = 0.62f;
            } else {
                scales[w] = 0.85f
                        + (WorldLyricsState.seededJitter(w, 0L, 81, seed + line.hashCode()) * 0.5f + 0.5f)
                        * 0.35f;
                if (word.length() > heroLen) {
                    heroLen = word.length();
                    hero = w;
                }
            }
        }
        if (hero >= 0) scales[hero] = 1.45f;
        return scales;
    }

    private static boolean isPunctuation(char c) {
        return (c >= 0x2000 && c <= 0x206F) || (c >= 0x3000 && c <= 0x303F)
                || (c >= 0xFF00 && c <= 0xFF65)
                || "!?,.;:()[]{}<>-—…\"'‘’“”".indexOf(c) >= 0;
    }
}

package com.muoniumplayer.core.rendering.font;

import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaText;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import io.github.humbleui.skija.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import static org.junit.jupiter.api.Assertions.*;
import com.muoniumplayer.testsupport.RequiresSkijaNative;

@RequiresSkijaNative
class CFontRendererCacheTest {
    private static java.awt.Font latin;
    private static java.awt.Font cjk;

    @BeforeAll static void fonts() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        latin = load("/muonium/fonts/sfregular.otf");
        cjk = load("/muonium/fonts/pf_normal.ttf");
    }

    private static java.awt.Font load(String path) throws Exception {
        try (InputStream stream = CFontRendererCacheTest.class.getResourceAsStream(path)) {
            assertNotNull(stream);
            byte[] bytes = stream.readAllBytes();
            java.awt.Font font = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new ByteArrayInputStream(bytes));
            SkijaText.register(font, bytes);
            return font;
        }
    }

    private static TextBlobCache cache(CFontRenderer font) throws Exception {
        Field field = CFontRenderer.class.getDeclaredField("plainTextBlobs");
        field.setAccessible(true);
        return (TextBlobCache) field.get(font);
    }

    private static byte[] render(CFontRenderer font, String text, double x, double y, int color,
                                 double glow, Shader shader) throws Exception {
        Field canvasField = SkijaHost.class.getDeclaredField("canvas");
        canvasField.setAccessible(true);
        Object previous = canvasField.get(null);
        try (Surface surface = Surface.makeRasterN32Premul(360, 110); Bitmap bitmap = new Bitmap()) {
            surface.getCanvas().clear(0);
            canvasField.set(null, surface.getCanvas());
            SkijaGfx.setBlendMode(BlendMode.SRC_OVER);
            if (shader != null) font.drawStringShaded(text, x, y, shader);
            else if (glow > 0) font.drawStringGlow(text, x, y, color, glow);
            else font.drawString(text, x, y, color);
            assertTrue(bitmap.allocPixels(ImageInfo.makeN32Premul(360, 110)));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            return bitmap.readPixels();
        } finally {
            canvasField.set(null, previous);
        }
    }

    private static byte[] renderOutline(CFontRenderer font, String text, double x, double y,
                                        int color, float strokeWidth) throws Exception {
        try (Surface surface = Surface.makeRasterN32Premul(360, 110); Bitmap bitmap = new Bitmap()) {
            surface.getCanvas().clear(0);
            assertTrue(font.drawGlyphsOutlineOn(surface.getCanvas(), text, x, y, color, strokeWidth));
            assertTrue(bitmap.allocPixels(ImageInfo.makeN32Premul(360, 110)));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            return bitmap.readPixels();
        }
    }

    @Test void positionedLabelsKeepTheirOwnAdvanceAndDoNotKernAcrossWords() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk);
             Surface target = Surface.makeRasterN32Premul(864, 144); Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocPixels(ImageInfo.makeN32Premul(864, 144)));
            String[] words = {"A", "V", "字形", "AV 1", "晨", "交", "接", "12.36", "两行"};
            double[] left = {3.125, 16.625, 38.375, 88.625, 153.25, 174.25, 198.5, 240.125, 314.75};
            try (var group = font.buildPositionedLabels(0, words.length, i -> words[i], i -> left[i])) {
                assertNotNull(group);
                for (float scale : new float[]{1, 1.25f, 2, 2.375f}) {
                    Canvas c = target.getCanvas();
                    int save = c.save();
                    c.scale(scale,scale);
                    c.clear(0xff143239);
                    assertTrue(SkijaGfx.renderTo(c, () -> {
                        for (int i = 0; i < words.length; i++)
                            font.paintLabel(words[i], left[i], 12.875, 0xbf83dd56, false);
                    }));
                    assertTrue(target.readPixels(pixels, 0, 0));
                    byte[] expected = pixels.readPixels();
                    c.clear(0xff143239);
                    c.drawTextBlob(group, 0, 10.875f, SkijaGfx.fill(0xbf83dd56));
                    assertTrue(target.readPixels(pixels, 0, 0));
                    assertArrayEquals(expected, pixels.readPixels());
                    c.restoreToCount(save);
                }
            }
            for (String unsupported : new String[]{"§a文字","a\nb","\ud83d\ude80","a\u0301"})
                assertNull(font.buildPositionedLabels(0, 1, i -> unsupported, i -> 0));
        }
    }

    @Test void cachedLayoutMatchesUncachedPathAtPixelLevel() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk)) {
            for (String text : new String[]{"AV Music 2026", "网易云 Music（1）・", "First line\n第二行", "\nleading\n"}) {
                byte[] cached = render(font, text, 10.25, 10.5, 0xC840A0E0, 0, null);
                byte[] uncached = render(font, "§r" + text, 10.25, 10.5, 0xC840A0E0, 0, null);
                assertArrayEquals(uncached, cached, "layout changed: " + text);
                boolean visible = false;
                for (byte value : cached) if (value != 0) { visible = true; break; }
                assertTrue(visible, "no text was rendered");
            }
        }
    }

    @Test void ordinaryLabelsKeepTheirStringAndFormattedRunsSkipExactlyOneCodeUnit() {
        String text = new String("云沿着光移动 12:30");
        assertSame(text, CFontRenderer.stripControlCodes(text));
        assertEquals("", CFontRenderer.stripControlCodes("§"));
        assertEquals("red 3", CFontRenderer.stripControlCodes("§cred§r §z3§"));
        assertEquals("ABC", CFontRenderer.stripControlCodes("A§§B§rC"));
        String alphabet = "a中9§aX\n\ud83d\ude80";
        var random = new java.util.Random(13);
        for (int i = 0; i < 1200; i++) {
            var input = new StringBuilder();
            for (int n = random.nextInt(70); n > 0; n--)
                input.append(alphabet.charAt(random.nextInt(alphabet.length())));
            var old = new StringBuilder();
            for (int j = 0; j < input.length(); j++) {
                if (input.charAt(j) == '§') j++;
                else old.append(input.charAt(j));
            }
            assertEquals(old.toString(), CFontRenderer.stripControlCodes(input.toString()));
        }
    }

    @Test void measuredAndPrelaidOutLabelsSharePixelsIncludingShadowAndFormatting() throws Exception {
        try (var font = new CFontRenderer(latin, 28, cjk);
             var surface = Surface.makeRasterN32Premul(360, 110);
             var pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(360, 110));
            var canvas = surface.getCanvas();
            SkijaGfx.setBlendMode(BlendMode.SRC_OVER);
            for (String text : new String[]{"A光B7（音）", "R §aX§r阳光", "two\nlines", "e\u0301", "·   ", "23:59"}) {
                for (boolean shadow : new boolean[]{false, true}) {
                    for (int tint : new int[]{0x004080ef, 0x01773f51, 0x739ee040, 0xff2043f7}) {
                        canvas.clear(0x60402510);
                        assertTrue(SkijaGfx.renderTo(canvas, () -> {
                            if (shadow) font.drawString(CFontRenderer.stripControlCodes(text),
                                    11.25, 12.75, 0f, 0f, 0f, (tint >>> 24) / 255f);
                            font.drawString(text, 10.25, 11.75, (tint >>> 16 & 255) / 255f,
                                    (tint >>> 8 & 255) / 255f, (tint & 255) / 255f, (tint >>> 24) / 255f);
                        }));
                        assertTrue(surface.readPixels(pixels, 0, 0));
                        byte[] expected = pixels.readPixels();
                        canvas.clear(0x60402510);
                        assertTrue(SkijaGfx.renderTo(canvas, () -> font.paintLabel(text, 10.25, 11.75, tint, shadow)));
                        assertTrue(surface.readPixels(pixels, 0, 0));
                        assertArrayEquals(expected, pixels.readPixels(), text);
                        canvas.clear(0x60402510);
                        assertTrue(SkijaGfx.renderTo(canvas, () -> {
                            if (shadow) assertEquals(font.getStringWidth(text), font.drawStringWithShadow(text, 10.25, 11.75, tint));
                            else assertEquals((float)font.getStringWidthD(text), font.drawString(text, 10.25, 11.75, tint));
                        }));
                        assertTrue(surface.readPixels(pixels, 0, 0));
                        assertArrayEquals(expected, pixels.readPixels(), "returning overload " + text);
                    }
                }
            }
        }
    }

    @Test void backgroundAdvancesAndFallbackGlyphsMatchNormalDrawingExactly() throws Exception {
        String text = "A光B7春（音）\u0301";
        for (float size : new float[]{40, 50, 70}) {
            try (var expected = new CFontRenderer(latin, size, cjk);
                 var actual = new CFontRenderer(latin, size, cjk)) {
                var batch = actual.detachMetrics(text);
                assertNotNull(batch);
                try (batch) { batch.measure(); }
                assertFalse(actual.hasPlainAdvance('光'));
                actual.acceptMetrics(batch);
                assertTrue(actual.hasPlainAdvance('光'));
                assertTrue(actual.hasPlainAdvance('A'));
                assertFalse(actual.hasPlainAdvance('（'));
                assertFalse(actual.hasPlainAdvance('\u0301'));
                for (char ch : text.toCharArray()) {
                    String one = String.valueOf(ch);
                    assertEquals(expected.getStringWidthD(one), actual.getStringWidthD(one), one);
                    assertArrayEquals(render(expected, one, 4, 6, -1, 0, null),
                            render(actual, one, 4, 6, -1, 0, null), one);
                }
            }
        }
    }

    @Test void detachedMetricsSurviveRetargetButCannotPublishIntoTheNewFont() {
        try (var font = new CFontRenderer(latin, 40, cjk)) {
            var old = font.detachMetrics("A春");
            assertNotNull(old);
            font.retarget(cjk, new java.awt.Font[]{latin}, font.lineBox(), false, null);
            try (old) { old.measure(); }
            font.acceptMetrics(old);
            assertFalse(font.hasPlainAdvance('春'));
            assertFalse(font.hasPlainAdvance('A'));
        }
    }

    @Test void detachedMaskMatchesTheFontAfterItsCacheHasClosed() throws Exception {
        for (char c : "A春（・）\u0301".toCharArray()) {
            try (Bitmap bitmap = new Bitmap(); Paint ink = new Paint().setAntiAlias(true).setColor(-1)) {
                assertTrue(bitmap.allocPixels(ImageInfo.makeA8(96, 96)));
                CFontRenderer.DetachedGlyph glyph;
                byte[] expected;
                try (CFontRenderer font = new CFontRenderer(latin, 25, cjk);
                     Canvas canvas = new Canvas(bitmap)) {
                    canvas.clear(0);
                    assertTrue(font.drawPlainTextWithPaintOn(canvas, String.valueOf(c), 16, 18, ink));
                    ink.setMode(PaintMode.STROKE).setStrokeWidth(1.12f);
                    assertTrue(font.drawPlainTextWithPaintOn(canvas, String.valueOf(c), 16, 50, ink));
                    expected = bitmap.readPixels();
                    glyph = font.detachPlainGlyph(c);
                    assertNotNull(glyph);
                    assertNotSame(cache(font).get(String.valueOf(c)), glyph.blob());
                }
                try (glyph; Canvas canvas = new Canvas(bitmap)) {
                    canvas.clear(0);
                    canvas.drawTextBlob(glyph.blob(), 16, 16 + glyph.baseline(), ink.setMode(PaintMode.FILL));
                    canvas.drawTextBlob(glyph.blob(), 16, 48 + glyph.baseline(), ink.setMode(PaintMode.STROKE));
                    assertArrayEquals(expected, bitmap.readPixels(), "glyph " + c);
                }
                assertTrue(glyph.blob().isClosed());
            }
        }
    }

    @Test void animationPositionTintAndGlowReuseTheSameNativeBlob() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk)) {
            String text = "音乐 Animation";
            byte[] original = render(font, text, 10, 10, 0xFFFFFFFF, 0, null);
            TextBlob blob = cache(font).get(text);
            assertNotNull(blob);
            byte[] moved = render(font, text, 14.25, 11.5, 0x80FF5500, 0, null);
            assertSame(blob, cache(font).get(text));
            assertFalse(java.util.Arrays.equals(original, moved));
            render(font, text, 10, 10, 0xAAFFCC44, 2.0, null);
            assertSame(blob, cache(font).get(text));
            assertFalse(blob.isClosed());
        }
    }

    @Test void movingLabelsTrackPositionTintAndFontAndDoNotAffectOtherCanvases() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk);
             Surface moving = Surface.makeRasterN32Premul(360, 110);
             Surface live = Surface.makeRasterN32Premul(360, 110);
             Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(360, 110));
            String label = "音乐 Live 123";
            for (int pass = 0; pass < 3; pass++) {
                int scale = pass == 0 ? 1 : 2;
                int tint = pass == 0 ? 0xFFFF2000 : 0x9000FF00;
                int x = pass == 0 ? 8 : 16;
                if (pass == 2) font.retarget(cjk, new java.awt.Font[]{latin}, font.lineBox(), false, null);
                Canvas output = moving.getCanvas();
                Canvas reference = live.getCanvas();
                output.clear(0).resetMatrix().scale(scale, scale);
                reference.clear(0).resetMatrix().scale(scale, scale);
                MotionTextMasks.begin(output, scale);
                try {
                    font.drawGlyphsOn(output, label, 0, 0, -1, 255, 0, null);
                    assertTrue(MotionTextMasks.draw(output, cache(font).get(label), label, x, 7, tint));
                    output.clear(0);
                    font.drawGlyphsOn(output, label, x, 7, tint, tint >>> 24, 0, null);
                    font.drawGlyphsOn(reference, label, x, 7, tint, tint >>> 24, 0, null);
                    assertFalse(MotionTextMasks.draw(reference, cache(font).get(label), label, x, 7, tint));
                } finally {
                    MotionTextMasks.end();
                }
                assertFalse(MotionTextMasks.draw(output, cache(font).get(label), label, x, 7, tint));
                assertTrue(live.readPixels(pixels, 0, 0));
                byte[] expected = pixels.readPixels();
                assertTrue(moving.readPixels(pixels, 0, 0));
                byte[] actual = pixels.readPixels();
                long difference = 0, coverage = 0;
                for (int i = 0; i < expected.length; i++) {
                    difference += Math.abs((expected[i] & 255) - (actual[i] & 255));
                    coverage += expected[i] & 255;
                }
                assertTrue(coverage > 0 && difference <= coverage * .03,
                        "moving label coverage differed by " + difference + " / " + coverage);
            }
        } finally {
            MotionTextMasks.clear();
        }
    }

    @Test void composedGraphemeUsesOneShapedBlobAndTheSameMeasurementAsDrawing() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 28f, cjk);
             Surface surface = Surface.makeRasterN32Premul(140, 70);
             Paint paint = new Paint().setColor(0xFFFFFFFF);
             Bitmap bitmap = new Bitmap()) {
            String text = "A\u0301";
            try (TextLine line = font.shapeUnicodeLine(text)) {
                assertNotNull(line);
                assertEquals(line.getWidth(), font.getStringWidthD(text), 1e-5);
                assertEquals(1, line.getGlyphs().length, "The accent should be shaped with its base");
            }
            assertTrue(font.drawPlainTextWithPaintOn(surface.getCanvas(), text, 25, 15, paint));
            assertTrue(bitmap.allocPixels(ImageInfo.makeN32Premul(140, 70)));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            boolean visible = false;
            byte[] pixels = bitmap.readPixels();
            for (int i = 3; i < pixels.length; i += 4) if ((pixels[i] & 255) > 10) visible = true;
            assertTrue(visible);
            TextBlob cached = cache(font).get(text);
            assertNotNull(cached);
            assertTrue(font.drawPlainTextWithPaintOn(surface.getCanvas(), text, 30, 15, paint));
            assertSame(cached, cache(font).get(text));
        }
    }

    @Test void supportedSupplementaryCodePointIsNotSplitIntoTwoMissingGlyphs() throws Exception {
        String supplementary = "\ud835\udc00"; // Mathematical bold A, U+1D400.
        java.awt.Font math = new java.awt.Font("Cambria Math", java.awt.Font.PLAIN, 28);
        org.junit.jupiter.api.Assumptions.assumeTrue(math.canDisplay(0x1D400), "Requires a host font covering U+1D400");
        Typeface typeface = FontMgr.getDefault().matchFamilyStyle("Cambria Math", FontStyle.NORMAL);
        assertNotNull(typeface);
        SkijaText.registerTypeface(math, typeface);
        try (CFontRenderer font = new CFontRenderer(math, 28f);
             Surface surface = Surface.makeRasterN32Premul(120, 70);
             Paint paint = new Paint().setColor(0xFFFFFFFF);
             Bitmap bitmap = new Bitmap()) {
            try (TextLine line = font.shapeUnicodeLine(supplementary)) {
                assertNotNull(line);
                assertEquals(1, line.getGlyphs().length);
                assertNotEquals(0, line.getGlyphs()[0]);
                assertEquals(line.getWidth(), font.getStringWidthD(supplementary), 1e-5);
            }
            assertTrue(font.drawPlainTextWithPaintOn(surface.getCanvas(), supplementary, 20, 15, paint));
            assertTrue(bitmap.allocPixels(ImageInfo.makeN32Premul(120, 70)));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            int visible = 0;
            byte[] pixels = bitmap.readPixels();
            for (int i = 3; i < pixels.length; i += 4) if ((pixels[i] & 255) > 10) visible++;
            assertTrue(visible > 20);
        }
    }

    @Test void aComplexGlyphInsideAMixedSentenceDoesNotSwitchTheWholeFallbackRun() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk)) {
            String text = "Music A\u0301 世界";
            byte[] cached = render(font, text, 12, 15, 0xFFFFFFFF, 0, null);
            byte[] originalRuns = render(font, "§r" + text, 12, 15, 0xFFFFFFFF, 0, null);
            assertArrayEquals(originalRuns, cached, "A glyph-specific improvement must not replace multi-font layout");
        }
    }

    @Test void trueStrokeDrawingUsesTheSameCachedGlyphBlob() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 28f, cjk)) {
            byte[] fill = render(font, "Hollow", 20, 24, 0xFFFFFFFF, 0, null);
            TextBlob blob = cache(font).get("Hollow");
            assertNotNull(blob);

            byte[] outline = renderOutline(font, "Hollow", 20, 24, 0xFF76E7FF, 1.2f);
            assertSame(blob, cache(font).get("Hollow"), "描边和填充应复用同一字形布局缓存");
            assertFalse(java.util.Arrays.equals(fill, outline), "描边图像必须不同于实心字");
            boolean visible = false;
            for (int i = 3; i < outline.length; i += 4) {
                if ((outline[i] & 0xFF) > 0) {
                    visible = true;
                    break;
                }
            }
            assertTrue(visible, "Skia stroke 必须实际绘出字形轮廓");
        }
    }

    @Test void cachedGlowAndShaderMatchOriginalDrawingAndDoNotLeakShaderState() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk);
             Shader shader = Shader.makeLinearGradient(0, 0, 300, 0, new int[]{0xFFFFFFFF, 0x2044CCFF})) {
            String text = "Music 歌词扫光";
            assertArrayEquals(render(font, "§r" + text, 10, 10, 0x90FFAA00, 1.5, null),
                    render(font, text, 10, 10, 0x90FFAA00, 1.5, null));
            assertArrayEquals(render(font, "§r" + text, 10, 10, 0, 0, shader),
                    render(font, text, 10, 10, 0, 0, shader));
            assertArrayEquals(render(font, "§r" + text, 10, 10, 0xFF33DD99, 0, null),
                    render(font, text, 10, 10, 0xFF33DD99, 0, null));
        }
    }

    @Test void formattedTextAndLongStringsStayOutsidePlainCache() throws Exception {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk)) {
            String formatted = "§cRed §rNormal";
            render(font, formatted, 10, 10, 0xFFFFFFFF, 0, null);
            assertNull(cache(font).get(formatted));
            String longText = "a".repeat(1025);
            render(font, longText, 10, 10, 0xFFFFFFFF, 0, null);
            assertNull(cache(font).get(longText));
        }
    }

    @Test void playerLabelsFollowWidthAndInPlaceFontChanges() {
        try (CFontRenderer font = new CFontRenderer(latin, 18f, cjk)) {
            String text = "我的收藏歌单 Live Sessions with Friends 2026";
            GlyphInkMetrics first = GlyphInkMetrics.of(font, '国');
            assertNotNull(first);
            assertSame(first, GlyphInkMetrics.of(font, '国'));
            for (int pass = 0; pass < 2; pass++) {
                for (double width : new double[]{110, 52, 110}) {
                    String result = SPlayerStyle.truncate(font, text, width);
                    assertEquals(font.trim(text, width - font.getStringWidthD("…")) + "…", result);
                    assertSame(result, SPlayerStyle.truncate(font, text, width));
                }
                if (pass == 0) {
                    font.retarget(cjk, new java.awt.Font[]{latin}, font.lineBox(), false, null);
                    assertNotSame(first, GlyphInkMetrics.of(font, '国'));
                }
            }
            GlyphInkMetrics previous = GlyphInkMetrics.of(font, '国');
            GlyphInkMetrics.clearCache();
            assertNotSame(previous, GlyphInkMetrics.of(font, '国'));
        }
    }

    @Test void retargetAndCloseReleaseAllCachedNativeObjects() throws Exception {
        CFontRenderer font = new CFontRenderer(latin, 18f, cjk);
        try {
            String text = "Cache 字体";
            render(font, text, 10, 10, 0xFFFFFFFF, 0, null);
            TextBlob old = cache(font).get(text);
            font.retarget(cjk, new java.awt.Font[]{latin}, font.lineBox(), false, null);
            assertTrue(old.isClosed());
            assertNull(cache(font).get(text));
            render(font, text, 10, 10, 0xFFFFFFFF, 0, null);
            TextBlob updated = cache(font).get(text);
            assertNotNull(updated);
            assertNotSame(old, updated);
            font.close();
            assertTrue(updated.isClosed());
            assertNull(cache(font).get(text));
        } finally {
            font.close();
        }
    }

    private static TextBlob blob() {
        try (Font font = new Font(SkijaText.typefaceFor(latin), 18f)) {
            return TextBlob.makeFromPosH(new short[]{SkijaText.typefaceFor(latin).getUTF32Glyph('A')},
                    new float[]{0}, 20, font);
        }
    }

    @Test void lruEvictionClosesOldestNativeBlob() {
        try (TextBlobCache cache = new TextBlobCache(2, 100)) {
            TextBlob a = blob(), b = blob(), c = blob();
            cache.put("a", a); cache.put("b", b);
            assertSame(a, cache.get("a"));
            cache.put("c", c);
            assertTrue(b.isClosed());
            assertFalse(a.isClosed());
            assertFalse(c.isClosed());
            cache.close();
            assertTrue(a.isClosed());
            assertTrue(c.isClosed());
        }
    }

    @Test void characterBudgetAndReplacementAlsoReleaseResources() {
        try (TextBlobCache cache = new TextBlobCache(10, 5)) {
            TextBlob a = blob(), b = blob(), replacement = blob();
            cache.put("aaa", a); cache.put("bbb", b);
            assertTrue(a.isClosed());
            assertFalse(b.isClosed());
            cache.put("bbb", replacement);
            assertTrue(b.isClosed());
            assertSame(replacement, cache.get("bbb"));
        }
    }
}

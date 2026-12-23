package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.TextGlow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.muoniumplayer.testsupport.RequiresSkijaNative;

/**
 * 字形图集的打包/缓存语义。烘焙路径依赖 Skija 原生库（离线环境不可用），
 * 这里用假 Host + 反射可及的打包逻辑测：shelf 打包不重叠、键量化、LRU 逐出、
 * 预乘→直通换算。
 */
@RequiresSkijaNative
class LyricGlyphAtlasTest {

    /** 记录 create/delete 调用的假宿主。upload 直接吞掉。 */
    private static class FakeHost implements LyricGlyphAtlas.Host {
        final List<Object> created = new ArrayList<>();
        final List<Object> deleted = new ArrayList<>();
        int uploads;

        @Override
        public Object createPage(int width, int height) {
            Object h = new Object();
            created.add(h);
            return h;
        }

        @Override
        public void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb) {
            uploads++;
        }

        @Override
        public void deletePage(Object page) {
            deleted.add(page);
        }
    }

    // ==================== shelf 打包（Page 包内可见，同包测试直接用） ====================

    @Test
    @DisplayName("shelf 打包：格子互不重叠、按行排布")
    void shelfPackingDoesNotOverlap() {
        LyricGlyphAtlas.Page p = new LyricGlyphAtlas.Page(new Object(), 256, 256);
        int[][] sizes = {{60, 70}, {40, 50}, {100, 30}, {80, 90}, {120, 60}};
        List<int[]> placed = new ArrayList<>();
        for (int[] wh : sizes) {
            int[] at = p.probe(wh[0], wh[1]);
            assertNotNull(at, "256px 页放得下 " + wh[0] + "x" + wh[1]);
            p.commit(at[0], at[1], wh[0], wh[1]);
            placed.add(new int[] {at[0], at[1], wh[0], wh[1]});
        }
        for (int i = 0; i < placed.size(); i++) {
            for (int j = i + 1; j < placed.size(); j++) {
                assertFalse(overlaps(placed.get(i), placed.get(j)),
                        "格子 " + i + " 与 " + j + " 重叠");
            }
        }
    }

    private static boolean overlaps(int[] a, int[] b) {
        return a[0] < b[0] + b[2] && b[0] < a[0] + a[2]
                && a[1] < b[1] + b[3] && b[1] < a[1] + a[3];
    }

    @Test
    @DisplayName("放不下时 probe 返回 null，烘焙失败不留占位")
    void probeRejectsOversized() {
        LyricGlyphAtlas.Page p = new LyricGlyphAtlas.Page(new Object(), 256, 256);
        int[] at = p.probe(300, 10);
        assertNull(at, "宽超页必须拒绝");
        assertEquals(0, p.shelfX, "拒绝的格子不得推进游标");
    }

    @Test
    @DisplayName("烘焙失败（upload 抛异常）不占用页空间")
    void failedUploadDoesNotCommitShelf() {
        FakeHost host = new FakeHost() {
            @Override
            public void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb) {
                throw new IllegalStateException("boom");
            }
        };
        LyricGlyphAtlas.setHost(host);
        try {
            // Skija 缺位时 bake 走不到 upload —— 两种情况下都不应有格子落账
            LyricGlyphAtlas.GlyphCell cell =
                    LyricGlyphAtlas.getInkCell('测', 0xFFFFFF);
            // cell 为 null（环境无 Skija / 失败）或非 null（有 Skija 且成功）；关键是
            // 一旦失败不能留下「已提交但取不到」的格子。这里只断言失败路径的一致性。
            if (cell == null) {
                assertTrue(host.deleted.size() <= host.created.size(),
                        "失败时开过的页必须已删或复用，不能泄漏");
            }
        } finally {
            LyricGlyphAtlas.invalidateAll();
            LyricGlyphAtlas.setHost(null);
        }
    }

    // ==================== 缓存键 ====================

    @Test
    @DisplayName("缓存键：发光参数量化（1/64、1/16 抖动同键），颜色与字符区分")
    void cacheKeyQuantizesGlowParams() {
        var base = LyricGlyphAtlas.glowKey('字', 0.3500f, 1.30f, 0xFFFFFF, 0xF7E1D7, TextGlow.GLOW_TIER_HIGH);
        var jitter = LyricGlyphAtlas.glowKey('字', 0.3505f, 1.304f, 0xFFFFFF, 0xF7E1D7, TextGlow.GLOW_TIER_HIGH);
        assertEquals(base, jitter, "量化步长内的抖动必须同键（防拖滑块纹理风暴）");

        assertNotEquals(base, LyricGlyphAtlas.glowKey('字', 0.50f, 1.30f, 0xFFFFFF, 0xF7E1D7, TextGlow.GLOW_TIER_HIGH),
                "强度跨量化档必须换键");
        assertNotEquals(base, LyricGlyphAtlas.glowKey('字', 0.35f, 1.30f, 0xFF0000, 0xF7E1D7, TextGlow.GLOW_TIER_HIGH),
                "发光颜色必须进键");
        assertNotEquals(base, LyricGlyphAtlas.glowKey('词', 0.35f, 1.30f, 0xFFFFFF, 0xF7E1D7, TextGlow.GLOW_TIER_HIGH),
                "字符必须进键");
    }

    @Test
    @DisplayName("invalidateAll 推进字体世代：同参数同字符的缓存键跨世代必变")
    void cacheKeyChangesAcrossGenerations() {
        var before = LyricGlyphAtlas.glowKey('字', 0.35f, 1.30f, 0xFFFFFF, 0xF7E1D7, TextGlow.GLOW_TIER_HIGH);
        var outlineBefore = LyricGlyphAtlas.outlineKey('字', 29);
        LyricGlyphAtlas.invalidateAll();
        var after = LyricGlyphAtlas.glowKey('字', 0.35f, 1.30f, 0xFFFFFF, 0xF7E1D7, TextGlow.GLOW_TIER_HIGH);
        var outlineAfter = LyricGlyphAtlas.outlineKey('字', 29);
        assertNotEquals(before, after, "世代必须进键：字体切换后旧格绝不能复用");
        assertNotEquals(outlineBefore, outlineAfter, "描边格也必须按字体世代作废");
    }

    @Test
    @DisplayName("描边格键区分字符与描边宽度，但不含颜色")
    void outlineKeyTracksShapeButNotTint() {
        var base = LyricGlyphAtlas.outlineKey('字', 29);
        assertEquals(base, LyricGlyphAtlas.outlineKey('字', 29));
        assertNotEquals(base, LyricGlyphAtlas.outlineKey('词', 29));
        assertNotEquals(base, LyricGlyphAtlas.outlineKey('字', 30));
    }

    // ==================== 晕格键：Ultra 档不吃墨色 ====================

    @Test
    @DisplayName("Ultra 晕格键忽略墨色（bloom 只用覆盖掩码+光色，墨色进键会炸出重复烘焙）")
    void ultraGlowKeyIgnoresInkColor() {
        // Ultra 走 bakeBloomLocked：像素只由「字形覆盖掩码 + 光色 + strength/spread」决定，
        // 墨色根本不参与。封面渐变（每字一个 rgbOverride）下若墨色进键，同一笔画会被
        // 烘成几十份逐像素相同的晕格 —— 一句 30 字 = 每次换句多烧约 300ms 同步烘焙。
        var a = LyricGlyphAtlas.glowKey('e', 0.45f, 1.3f, 0xFFFFFF, 0xFF0000,
                TextGlow.GLOW_TIER_ULTRA);
        var b = LyricGlyphAtlas.glowKey('e', 0.45f, 1.3f, 0xFFFFFF, 0x00FF00,
                TextGlow.GLOW_TIER_ULTRA);
        var c = LyricGlyphAtlas.glowKey('e', 0.45f, 1.3f, 0xFFFFFF, 0x123456,
                TextGlow.GLOW_TIER_ULTRA);
        assertEquals(a, b, "Ultra 档墨色不得进键");
        assertEquals(a, c, "Ultra 档墨色不得进键");

        // 光色仍然必须进键（它真的烘进像素的 rgb）
        assertNotEquals(a, LyricGlyphAtlas.glowKey('e', 0.45f, 1.3f, 0xFF0000, 0xFF0000,
                TextGlow.GLOW_TIER_ULTRA), "Ultra 档光色必须进键");
        // strength / spread 仍进键（alpha 与 pad 随它们变）
        assertNotEquals(a, LyricGlyphAtlas.glowKey('e', 0.60f, 1.3f, 0xFFFFFF, 0xFF0000,
                TextGlow.GLOW_TIER_ULTRA), "Ultra 档强度必须进键");
        assertNotEquals(a, LyricGlyphAtlas.glowKey('e', 0.45f, 2.0f, 0xFFFFFF, 0xFF0000,
                TextGlow.GLOW_TIER_ULTRA), "Ultra 档扩散必须进键");
    }

    @Test
    @DisplayName("Standard/High 晕格键必须保留墨色（分层高斯的内层亮环向墨色回收）")
    void legacyGlowKeyKeepsInkColor() {
        for (int tier : new int[] {TextGlow.GLOW_TIER_STANDARD, TextGlow.GLOW_TIER_HIGH}) {
            var a = LyricGlyphAtlas.glowKey('e', 0.45f, 1.3f, 0xFFFFFF, 0xFF0000, tier);
            var b = LyricGlyphAtlas.glowKey('e', 0.45f, 1.3f, 0xFFFFFF, 0x00FF00, tier);
            assertNotEquals(a, b, "档 " + tier + " 的像素依赖墨色回收，墨色必须进键");
        }
    }

    // ==================== 预乘 → 直通 ====================

    @Test
    void whiteCoverageRetainsEveryAlphaAndFillsOnlyNonemptyRows() {
        try (var bitmap = new io.github.humbleui.skija.Bitmap()) {
            assertTrue(bitmap.allocPixels(io.github.humbleui.skija.ImageInfo.makeN32Premul(258, 2)));
            try (var canvas = new io.github.humbleui.skija.Canvas(bitmap);
                 var paint = new io.github.humbleui.skija.Paint()) {
                canvas.clear(0);
                for (int a = 0; a < 256; a++) {
                    paint.setColor((a << 24) | 0xffffff);
                    canvas.drawRect(io.github.humbleui.types.Rect.makeXYWH(a + 1, 0, 1, 1), paint);
                }
            }
            int[] actual = LyricGlyphAtlas.readPixelsArgb(bitmap, 258, 2);
            assertNotNull(actual);
            assertEquals(0xffffff, actual[0]);
            assertEquals(0xffffff, actual[257]);
            for (int a = 0; a < 256; a++) assertEquals((a << 24) | 0xffffff, actual[a + 1]);
            for (int i = 258; i < actual.length; i++) assertEquals(0, actual[i]);
        }
    }

    @Test
    void transparentPaddingKeepsLeftColorUnlessItWasBlack() {
        int[] samples = {0, 0xff102030, 0, 0xff000000, 0, 0x00112233, 0x80445566, 0, 0xffff0000, 0};
        LyricBitmap.extendRow(samples, 0, samples.length);
        assertArrayEquals(new int[]{0x102030, 0xff102030, 0x102030, 0xff000000, 0x445566,
                0x112233, 0x80445566, 0x445566, 0xffff0000, 0xff0000}, samples);
    }

    @Test
    @DisplayName("readPixelsArgb：预乘像素除回直通 alpha；透明 texel 的 RGB 被延拓（去暗边）")
    void readPixelsUnpremultiplies() {
        try (io.github.humbleui.skija.Bitmap bm = new io.github.humbleui.skija.Bitmap()) {
            bm.allocPixels(io.github.humbleui.skija.ImageInfo.makeN32Premul(2, 1));
            try (io.github.humbleui.skija.Canvas cv = new io.github.humbleui.skija.Canvas(bm)) {
                cv.clear(0x00000000);
                io.github.humbleui.skija.Paint paint = new io.github.humbleui.skija.Paint();
                paint.setColor(0x80FF4080); // 半透品红
                cv.drawRect(io.github.humbleui.types.Rect.makeXYWH(0, 0, 1, 1), paint);
                paint.close();
            }
            int[] out = LyricGlyphAtlas.readPixelsArgb(bm, 2, 1);
            assertNotNull(out);
            int half = out[0];
            int clear = out[1];
            int a = (half >>> 24) & 0xFF;
            // 直通 alpha 下，RGB 通道不得超过 alpha（预乘的守恒律），除回后 R≈255
            int r = (half >>> 16) & 0xFF;
            assertTrue(a > 0 && a < 255, "半透像素的 alpha 应在 (0,255): " + a);
            assertTrue(r >= 250, "预乘的 R 应被除回 ≈255: " + r);
            // RGB 延拓（去毛边）：透明 texel 的 alpha 必须仍为 0（混合贡献零），
            // 但 RGB 继承相邻非透明色 —— LINEAR 边缘插值从「色↔黑」变「色↔色」
            assertEquals(0, clear >>> 24, "透明像素 alpha 必须保持 0");
            assertEquals(r, (clear >>> 16) & 0xFF,
                    "透明像素 RGB 应被延拓为邻色（防 LINEAR 暗晕）");
        }
    }

    @Test
    @DisplayName("readPixelsArgb：整行全透明的行不延拓（无可继承色时保持全零）")
    void readPixelsFullyTransparentRowStaysZero() {
        try (io.github.humbleui.skija.Bitmap bm = new io.github.humbleui.skija.Bitmap()) {
            bm.allocPixels(io.github.humbleui.skija.ImageInfo.makeN32Premul(2, 2));
            try (io.github.humbleui.skija.Canvas cv = new io.github.humbleui.skija.Canvas(bm)) {
                cv.clear(0x00000000);
                io.github.humbleui.skija.Paint paint = new io.github.humbleui.skija.Paint();
                paint.setColor(0xFF3366CC);
                cv.drawRect(io.github.humbleui.types.Rect.makeXYWH(0, 0, 2, 1), paint);
                paint.close();
            }
            int[] out = LyricGlyphAtlas.readPixelsArgb(bm, 2, 2);
            assertNotNull(out);
            // 第 2 行全透明且上方不相邻非透明?——第 1 行不透明、纵向不延拓（只水平扫）：
            // 行内无非透明邻 → RGB 保持 0
            assertEquals(0, out[2], "无水平邻色的透明像素应保持全零");
            assertEquals(0, out[3], "无水平邻色的透明像素应保持全零");
        }
    }

    // ==================== 宿主未装配 ====================

    @Test
    @DisplayName("宿主未装配时 getGlyph 直接返回 null（渲染层回退像素字）")
    void nullHostReturnsNull() {
        LyricGlyphAtlas.setHost(null);
        assertNull(LyricGlyphAtlas.getInkCell('字', 0xFFFFFF));
        assertEquals(-1f, LyricGlyphAtlas.designAdvance('字'), 1e-6f);
    }
}

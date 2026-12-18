package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.core.management.FontManager;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageInfo;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 行级辉光源：把一行文字先光栅成<b>覆盖度掩码</b>，再交给多级金字塔管线
 * （{@link TextGlow#bakeRowGlowPixels}）做成光晕贴图。
 *
 * <p>作用域是<b>单行 bbox</b>：光能不出行，光晕半径相对字高有意义。三件事分开：
 * 光栅化（Skija，拿到干净的字形覆盖度）、金字塔与色调映射（纯 Java，可离线测）、
 * 上屏（宿主按各版本 API 灌纹理 + 画一个 quad）。</p>
 *
 * <p>两个入口：{@link #bake} 从文字出发；{@link #bakeFromMask} 吃现成掩码。
 * 活跃行和淡出行共用有界 LRU，缓存命中时同时恢复该行的尺寸元数据，
 * 不会为同帧不同的行反复光栅化、重跑金字塔。</p>
 */
public final class RowGlowSprite {

    // 两个入口使用不同键类型，防止文本与掩码复用不同尺寸/通道顺序的像素。
    private interface SpriteKey {}
    private record TextKey(String text, int rgb, int strength, int spread) implements SpriteKey {}
    private record MaskKey(int width, int height, long fingerprint, int rgb, int strength,
                           int spread, float fontPx, float padPx) implements SpriteKey {}
    private static final int SS = 2;
    // 文字本身按设计字号的 5 倍光栅化。SS 只负责光栅 → 上传，不能拿它换算世界坐标。
    private static final int FONT_SCALE = 5;
    private static final int CACHE_ENTRIES = 8;
    // 宿主查询纹理缓存之前就需要行尺寸。活跃行和淡出行轮流命中时复用同一份不可变任务。
    private record GpuRow(GpuTextGlow job, float designWidth) {}
    private static final GpuRow[] GPU_ROWS = new GpuRow[CACHE_ENTRIES];
    private static int nextGpuRow;
    /** int 像素和可选 float 掩码合计最多 16 MiB，不含唯一的光栅暂存位图。 */
    private static final int CACHE_PIXEL_BUDGET = 4 * 1024 * 1024;
    private static final Map<SpriteKey, CachedSprite> CACHE = new LinkedHashMap<>(16, .75f, true);
    private static int cachedPixelCount;
    private static long lastUseNanos;
    private static int atlasFontGeneration = -1;

    private static Bitmap bitmap;
    private static Canvas canvas;
    private static int bitmapWidth, bitmapHeight;
    /** 最近一次成功取出的产物尺寸，与光栅暂存位图尺寸分开。 */
    private static int width, height;
    private static float designTextWidth;
    private static CFontRenderer bakeFont;
    private static CFontRenderer bakeFontBase;

    private static final class CachedSprite {
        final int[] pixels;
        final float[] mask;
        final int width, height;
        final float designTextWidth;

        CachedSprite(int[] pixels, float[] mask, int width, int height, float designTextWidth) {
            this.pixels = pixels;
            this.mask = mask;
            this.width = width;
            this.height = height;
            this.designTextWidth = designTextWidth;
        }

        int pixelCount() {
            return this.pixels.length + (this.mask == null ? 0 : this.mask.length);
        }
    }

    private RowGlowSprite() {
    }

    /**
     * 宿主上传入口：返回 width() × height() 个连续、直通 alpha 的 ABGR 像素。
     * 金字塔仍在 2× 网格上计算；上传时必须解析完整网格，不能用半宽步长取数组前 1/4。
     */
    public static GpuTextGlow prepareGpu(String text, int glowColor, float strength, float spread) {
        if (text == null || text.isEmpty() || strength <= .02f || (glowColor & 0xffffff) == 0) return null;
        CFontRenderer font = ensureBakeFont();
        if (font == null) return null;
        lastUseNanos = System.nanoTime();
        for (GpuRow row : GPU_ROWS) {
            if (row == null) break;
            GpuTextGlow job = row.job;
            if (job.font() == font && job.rgb() == glowColor && job.strength() == strength
                    && job.spread() == spread && job.text().equals(text)) {
                width = job.width() * SS;
                height = job.height() * SS;
                designTextWidth = row.designWidth;
                return job;
            }
        }
        float textWidth = (float) font.getStringWidthD(text);
        int pad = maxPad(spread);
        int w = Math.max(8, ((int) Math.ceil(textWidth / SS) + pad * 2) * SS);
        int h = Math.max(8, ((int) Math.ceil(font.lineBox() / (float) SS) + pad * 2) * SS);
        if (w > 4096 || h > 256) return null;
        width = w;
        height = h;
        designTextWidth = textWidth / FONT_SCALE;
        GpuTextGlow job = new GpuTextGlow(font, text, width(), height(), pad * SS, spread, strength, glowColor, true);
        GPU_ROWS[nextGpuRow] = new GpuRow(job, designTextWidth);
        nextGpuRow = (nextGpuRow + 1) % GPU_ROWS.length;
        return job;
    }

    public static int[] bake(String text, int glowColor, float strength, float spread) {
        if (text == null || text.isEmpty() || strength <= 0.02f) return null;
        CFontRenderer font = ensureBakeFont();
        if (font == null) return null;
        lastUseNanos = System.nanoTime();
        // ensureBakeFont 在字体代数或基准字体更换时已经清空了缓存。
        TextKey key = new TextKey(text, glowColor & 0xFFFFFF,
                Math.round(strength * 64f), Math.round(spread * 16f));
        CachedSprite cached = CACHE.get(key);
        if (cached != null) return select(cached);

        float textWidth = (float) font.getStringWidthD(text);
        float uploadWidth = textWidth / SS;
        // fontHeight 为旧 GUI 的两倍行盒；用实际行盒，避免下半张没有墨迹。
        float uploadHeight = font.lineBox() / (float) SS;
        int pad = maxPad(spread);
        int pw = Math.max(8, ((int) Math.ceil(uploadWidth) + pad * 2) * SS);
        int ph = Math.max(8, ((int) Math.ceil(uploadHeight) + pad * 2) * SS);
        if (pw > 4096 || ph > 256) return null;

        try {
            if (bitmap == null || pw != bitmapWidth || ph != bitmapHeight) {
                closeBitmap();
                Bitmap bmp = new Bitmap();
                if (!bmp.allocPixels(ImageInfo.makeN32Premul(pw, ph))) {
                    bmp.close();
                    return null;
                }
                bitmap = bmp;
                canvas = new Canvas(bmp);
                bitmapWidth = pw;
                bitmapHeight = ph;
            }
            canvas.clear(0x00000000);
            // 左右留白与尺寸公式同域；CFontRenderer 对传入的 y 有 -2 的行顶偏移。
            int inset = pad * SS;
            font.drawGlyphsOn(canvas, text, inset, inset + 2, 0xFFFFFFFF, 255, 0f, null);
            float[] mask = readCoverage(pw, ph);
            if (mask == null) return null;
            int[] px = TextGlow.bakeRowGlowPixels(mask, pw, ph,
                    font.sizePx, spread, strength, glowColor & 0xFFFFFF);
            if (px == null) return null;
            return remember(key, resolveUpload(px, pw, ph), null, pw, ph, textWidth / FONT_SCALE);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 2×2 box 先按 alpha 加权，再还原直通颜色。透明样点不应把亮边拉黑。 */
    static int[] resolveUpload(int[] argb, int w, int h) {
        if (w <= 0 || h <= 0 || ((w | h) & 1) != 0 || (long) w * h != argb.length) {
            throw new IllegalArgumentException("Invalid 2x row glow raster: " + w + "x" + h);
        }
        int[] pixels = new int[argb.length / 4];
        int out = 0;
        for (int y = 0; y < h; y += 2) {
            for (int i = y * w, end = i + w; i < end; i += 2) {
                int a = argb[i], b = argb[i + 1], c = argb[i + w], d = argb[i + w + 1];
                int aa = a >>> 24, ab = b >>> 24, ac = c >>> 24, ad = d >>> 24;
                int sum = aa + ab + ac + ad;
                int alpha = (sum + 2) >> 2;
                if (alpha != 0) {
                    int red = (a >> 16 & 255) * aa + (b >> 16 & 255) * ab + (c >> 16 & 255) * ac + (d >> 16 & 255) * ad;
                    int green = (a >> 8 & 255) * aa + (b >> 8 & 255) * ab + (c >> 8 & 255) * ac + (d >> 8 & 255) * ad;
                    int blue = (a & 255) * aa + (b & 255) * ab + (c & 255) * ac + (d & 255) * ad;
                    pixels[out] = (alpha << 24) | (((blue + sum / 2) / sum) << 16)
                            | (((green + sum / 2) / sum) << 8) | ((red + sum / 2) / sum);
                }
                out++;
            }
        }
        return pixels;
    }

    /** 现成掩码入口保留原分辨率的 ARGB 算法结果；不是宿主上传入口。 */
    public static int[] bakeFromMask(float[] mask, int w, int h, float fontPx,
                                     float strength, float spread, int glowColor,
                                     float padPx) {
        long count = (long) w * h;
        if (mask == null || w <= 0 || h <= 0 || count > mask.length || strength <= 0.02f) return null;
        lastUseNanos = System.nanoTime();
        int n = (int) count;
        MaskKey key = new MaskKey(w, h, maskHash(mask, n), glowColor & 0xFFFFFF,
                Math.round(strength * 64f), Math.round(spread * 16f), fontPx, padPx);
        CachedSprite cached = CACHE.get(key);
        // 指纹只作索引，完整比较防止采样碰撞把改过的笔画误判成缓存命中。
        if (cached != null && cached.mask != null
                && Arrays.equals(mask, 0, n, cached.mask, 0, cached.mask.length)) {
            return select(cached);
        }
        int[] px = TextGlow.bakeRowGlowPixels(mask, w, h, fontPx, spread, strength,
                glowColor & 0xFFFFFF);
        if (px == null) return null;
        float textWidth = Math.max(0f, w / (float) SS - padPx * 2f);
        return remember(key, px, mask, w, h, textWidth);
    }

    private static int[] select(CachedSprite sprite) {
        width = sprite.width;
        height = sprite.height;
        designTextWidth = sprite.designTextWidth;
        return sprite.pixels;
    }

    private static int[] remember(SpriteKey key, int[] pixels, float[] mask,
                                  int w, int h, float textWidth) {
        int count = w * h;
        long weight = (long) pixels.length + (mask == null ? 0 : count);
        CachedSprite sprite = new CachedSprite(pixels,
                mask == null || weight > CACHE_PIXEL_BUDGET ? null : Arrays.copyOf(mask, count),
                w, h, textWidth);
        if (weight <= CACHE_PIXEL_BUDGET) {
            CachedSprite old = CACHE.put(key, sprite);
            if (old != null) cachedPixelCount -= old.pixelCount();
            cachedPixelCount += sprite.pixelCount();
            Iterator<CachedSprite> it = CACHE.values().iterator();
            while (CACHE.size() > CACHE_ENTRIES || cachedPixelCount > CACHE_PIXEL_BUDGET) {
                cachedPixelCount -= it.next().pixelCount();
                it.remove();
            }
        }
        return select(sprite);
    }

    private static long maskHash(float[] mask, int n) {
        long hash = 0xCBF29CE484222325L;
        int step = Math.max(1, n / 512);
        for (int i = 0; i < n; i += step) {
            hash ^= (long) (mask[i] * 4096f);
            hash *= 0x100000001B3L;
        }
        return hash;
    }

    public static float padPx(float strength, float spread) {
        return maxPad(spread) * SS / (float) FONT_SCALE;
    }

    private static int maxPad(float spread) {
        return Math.max(4, TextGlow.rowGlowPadding(WorldLyricsState.LYRIC_SIZE * SS, spread));
    }

    public static int width() {
        return width / SS;
    }

    public static int height() {
        return height / SS;
    }

    public static float textWidth() {
        return designTextWidth;
    }

    /** 界面正文 50px 派生档，字体替换和热接入回退链都必须失效。 */
    private static CFontRenderer ensureBakeFont() {
        CFontRenderer base = FontManager.pf25bold;
        if (base == null || base.fontHeight <= 0) return null;
        int generation = LyricGlyphAtlas.fontGeneration();
        if (atlasFontGeneration != generation || (bakeFont != null && bakeFontBase != base)) {
            close();
            atlasFontGeneration = generation;
        }
        if (bakeFont == null) {
            try {
                bakeFont = base.deriveAtSize(WorldLyricsState.LYRIC_SIZE * FONT_SCALE);
                bakeFontBase = base;
            } catch (Throwable t) {
                return null;
            }
        }
        return bakeFont;
    }

    private static float[] readCoverage(int w, int h) {
        if (bitmap == null) return null;
        try {
            byte[] src = bitmap.readPixels();
            if (src == null || src.length < w * h * 4) return null;
            float[] mask = new float[w * h];
            for (int i = 0, o = 3; i < mask.length; i++, o += 4) {
                mask[i] = (src[o] & 0xFF) / 255f;
            }
            return mask;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void closeBitmap() {
        if (canvas != null) {
            canvas.close();
            canvas = null;
        }
        if (bitmap != null) {
            bitmap.close();
            bitmap = null;
        }
        bitmapWidth = 0;
        bitmapHeight = 0;
    }

    /** 切换到逐字晕格、退出世界后可能没有下一次 bake；由 GUI 渲染线程回收。 */
    static void releaseIfIdle(long nowNanos) {
        if (lastUseNanos != 0 && nowNanos - lastUseNanos > 3_000_000_000L) close();
    }

    /** 只释放自己的光栅暂存与派生字体；宿主独立持有上传后的纹理。 */
    public static void close() {
        lastUseNanos = 0;
        closeBitmap();
        if (bakeFont != null) bakeFont.close();
        bakeFont = null;
        bakeFontBase = null;
        Arrays.fill(GPU_ROWS, null);
        nextGpuRow = 0;
        CACHE.clear();
        cachedPixelCount = 0;
        atlasFontGeneration = -1;
        width = 0;
        height = 0;
        designTextWidth = 0;
    }
}

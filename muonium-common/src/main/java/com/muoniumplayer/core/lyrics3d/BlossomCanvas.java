package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.utils.logging.LogManager;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;
import java.util.LinkedHashMap;

/** 花信沿用世界歌词逐行画布。缓存花叶图集和无色字形遮罩，字体与目标纹理分别借自图集和宿主。 */
final class BlossomCanvas {
    private static final int TILE = 148;
    private static final int HALO = BlossomSprites.COUNT;
    private static Image atlas;
    private static Shader texture;
    private static final int BATCH_QUADS = 256;
    private static final Mesh FULL = new Mesh(BATCH_QUADS);
    private static final Mesh[] TAILS = new Mesh[BATCH_QUADS];
    private static final float[][] CORNERS = new float[HALO + 1][4];
    private static final float[] WHITE = {2, 2, 2, 2};
    private int used;
    private static boolean failed;
    // 旋转和逐字缩放时靠仅含覆盖率的字形图复用描边，渐变、亮度和透明度仍逐帧计算。
    private record Mask(Image image, Rect source, Rect target) {}
    private static final LinkedHashMap<Integer, Mask> MASKS = new LinkedHashMap<>(128, .75f, true);
    private static int generation = -1;
    private static String upcoming;
    private static int warmIndex, warmOutlined;
    private static long lastUse;

    private static void clearMasks() {
        for (Mask mask : MASKS.values()) mask.image.close();
        MASKS.clear();
        upcoming = null;
        warmIndex = 0;
    }

    private static void checkFont() {
        int current = LyricGlyphAtlas.fontGeneration();
        if (generation != current) {
            clearMasks();
            generation = current;
        }
    }

    private static Mask mask(CFontRenderer font, char c, boolean outline, float bake) {
        int key = c + (outline ? 65536 : 0);
        Mask cached = MASKS.get(key);
        if (cached != null) return cached;
        int pad = (int) Math.ceil(3 * bake);
        int width = (int) Math.ceil(font.getStringWidthD(String.valueOf(c))) + 2 * pad;
        int height = (int) Math.ceil(WorldLyricsState.LYRIC_SIZE * bake) + 2 * pad;
        if (width > 256 || height > 256) return null;
        try (Bitmap bitmap = new Bitmap(); Paint ink = new Paint().setColor(-1).setAntiAlias(true)) {
            if (!bitmap.allocPixels(ImageInfo.makeA8(width, height))) return null;
            if (outline) ink.setMode(PaintMode.STROKE).setStrokeWidth(.16f * bake);
            try (Canvas target = new Canvas(bitmap)) {
                target.clear(0);
                if (!font.drawPlainTextWithPaintOn(target, String.valueOf(c), pad, pad + 2, ink)) return null;
            }
            bitmap.setImmutable();
            Image image = Image.makeRasterFromBitmap(bitmap);
            if (image == null) return null;
            Mask result = new Mask(image, Rect.makeWH(width, height), Rect.makeXYWH(-pad, -pad, width, height));
            MASKS.put(key, result);
            if (MASKS.size() > 256) MASKS.remove(MASKS.keySet().iterator().next()).image.close();
            return result;
        }
    }

    /** 普通译文只用填充。正文和特效译文还要描边，按显示次序分帧准备。 */
    static void prewarm(String text, int outlined, long now) {
        if (failed || text == null || text.length() > 512) return;
        lastUse = now;
        checkFont();
        if (text != upcoming || outlined != warmOutlined) {
            upcoming = text;
            warmOutlined = outlined;
            warmIndex = 0;
        }
        if (warmIndex >= text.length() + outlined) return;
        CFontRenderer font = LyricGlyphAtlas.canvasFont();
        if (font == null) return;
        try {
            if (texture == null) {
                prepareAtlas();
                return;
            }
            long start = System.nanoTime();
            int made = 0;
            for (int i = 0; i < 32 && warmIndex < text.length() + outlined; i++) {
                int index = warmIndex++;
                char c = text.charAt(index < 2 * outlined ? index / 2 : index - outlined);
                if (Character.isWhitespace(c) || Character.isSurrogate(c)) continue;
                boolean outline = index < 2 * outlined && index % 2 != 0;
                if (MASKS.containsKey((int) c + (outline ? 65536 : 0))) continue;
                if (!outline) LyricGlyphAtlas.designAdvance(c);
                mask(font, c, outline, LyricGlyphAtlas.bakeScale());
                if (++made >= 2 || System.nanoTime() - start >= 250_000L) break;
            }
        } catch (RuntimeException | LinkageError error) {
            disable(error);
        }
    }

    private static void disable(Throwable error) {
        release();
        failed = true;
        LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("花信画布不可用，回退逐字歌词", error);
    }

    static void releaseIdle(long now) {
        if ((atlas != null || !MASKS.isEmpty()) && now - lastUse > 30_000_000_000L) release();
    }
    private final Canvas canvas;
    private final CFontRenderer font;
    private final WorldLyricsState.PixelWidthOf widths;
    private final float bake;
    private final Paint paint;
    private final WorldLyricsSettings settings;

    BlossomCanvas(Canvas canvas, CFontRenderer font, WorldLyricsState.PixelWidthOf widths,
                  float bake, Paint paint, WorldLyricsSettings settings) {
        this.canvas = canvas;
        this.font = font;
        this.widths = widths;
        this.bake = bake;
        this.paint = paint;
        this.settings = settings;
    }

    static void release() {
        if (!MASKS.isEmpty() || upcoming != null) clearMasks();
        if (texture != null) texture.close();
        if (atlas != null) atlas.close();
        texture = null;
        atlas = null;
        failed = false;
    }

    static boolean render(WorldLyricsRenderer.Host host, WorldLyricsState.Row row, WorldLyricsState.PixelWidthOf widths,
                          WorldLyricsSettings settings, int rgb, int[] palette, float night,
                          long position, long now, int slot) {
        if (failed || slot >= 4 || !host.supportsGpuTrailCanvas()) return false;
        lastUse = now;
        checkFont();
        var line = row.floating;
        var glyphs = WorldLyricsState.blossomLayout(line, widths, palette);
        if (glyphs == null || glyphs.glyphs.isEmpty() || line.lines.size() > 16) return false;
        for (String text : line.lines) if (text.length() > 160) return false;
        var font = LyricGlyphAtlas.canvasFont();
        if (font == null) return false;
        float exit = row.active ? -1 : Math.max(0f, (now - line.fadeStartNanos) / 1_000_000f);
        glyphs.huiguangElapsedMs = position - line.startMs - (long) Math.max(0, exit);
        float halfWidth = 0;
        for (String text : line.lines) halfWidth = Math.max(halfWidth, widths.widthOf(text) * .5f);
        if (line.translationLines != null) {
            for (String text : line.translationLines) halfWidth = Math.max(halfWidth, widths.widthOf(text) * .5f);
        }
        int x = (int) Math.ceil(halfWidth) + 44;
        int y = line.lines.size() * 10 + 26;
        int height = 2 * y + (line.translationLines == null ? 0 : 24 + 12 * line.translationLines.size());
        int scale = Math.min(LyricGlyphAtlas.bakeScale(), Math.min(2048 / (2 * x), 1024 / height));
        if (scale < 1) return false;
        int w = x * 2 * scale, h = height * scale;
        try (PictureRecorder recorder = new PictureRecorder(); Paint paint = new Paint().setAntiAlias(true)) {
            Canvas canvas = recorder.beginRecording(Rect.makeWH(w, h));
            canvas.scale(scale, scale);
            canvas.translate(x, y);
            BlossomCanvas painter = new BlossomCanvas(canvas, font, widths, LyricGlyphAtlas.bakeScale(), paint, settings);
            BlossomRenderer.draw(painter, glyphs, widths, settings, rgb, palette == null
                    && settings.coverPalette() == null && !settings.colorCustom, night, 1f, exit,
                    line.huiguangLinger ? BlossomMotion.EXIT_MS : BlossomMotion.EXIT_QUICK_MS);
            painter.flush();
            try (Picture picture = recorder.finishRecordingAsPicture()) {
                return host.drawGpuTrailCanvas(picture, w, h, -x, -y, x * 2, height, row.alpha, slot);
            }
        } catch (RuntimeException | LinkageError error) {
            disable(error);
            return false;
        }
    }

    /** 一张灰度图集承载花叶、光晕和藤条。各格留两像素，双线性采样不会串色。 */
    private static void prepareAtlas() {
        if (texture != null) return;
        try (Surface surface = Surface.makeRasterN32Premul(4 * TILE, 3 * TILE);
             Paint fill = new Paint().setColor(-1)) {
            Canvas c = surface.getCanvas();
            c.clear(0);
            c.drawRect(Rect.makeWH(5, 5), fill);
            for (int id = 0; id <= HALO; id++) {
                int x = (id + 1) % 4 * TILE + 2, y = (id + 1) / 4 * TILE + 2;
                int size = id == HALO ? 64 : BlossomSprites.pixels(id);
                CORNERS[id][0] = x;
                CORNERS[id][1] = y;
                CORNERS[id][2] = x + size;
                CORNERS[id][3] = y + size;
                c.save();
                c.translate(x, y);
                c.scale(size, size);
                if (id == HALO) {
                    try (Shader mask = Shader.makeRadialGradient(.5f, .5f, .5f, new int[]{-1, 0xffffff}, null)) {
                        c.drawCircle(.5f, .5f, .5f, fill.setShader(mask));
                    }
                } else BlossomSprites.draw(c, id);
                c.restore();
            }
            atlas = surface.makeImageSnapshot();
            texture = atlas.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null);
        }
    }

    // Skija 的 drawTriangles 会先把两份 Point[] 展平。录制时直接写入同序的三角形，
    // 按实际顶点数提交，尾批次也不分配数组。Skia 在返回前已复制数据。
    private static final class Mesh {
        final float[] xy, uv;
        final int[] colors;

        Mesh(int quads) {
            xy = new float[quads * 12];
            uv = new float[quads * 12];
            colors = new int[quads * 6];
        }

        void vertex(int i, float x, float y, float u, float v, int color) {
            xy[i * 2] = x;
            xy[i * 2 + 1] = y;
            uv[i * 2] = u;
            uv[i * 2 + 1] = v;
            colors[i] = color;
        }

        void copyFrom(Mesh src, int offset) {
            System.arraycopy(src.xy, offset * 12, xy, 0, xy.length);
            System.arraycopy(src.uv, offset * 12, uv, 0, uv.length);
            System.arraycopy(src.colors, offset * 6, colors, 0, colors.length);
        }
    }

    // 遇到文字时先发出之前的装饰，保持遮挡顺序。
    private void flush() {
        if (used == 0) return;
        paint.setColor(-1).setShader(texture);
        // 大尾批次只保留 64 的倍数，零头最多再提交一次。所有顶点数组合计约 320 KiB。
        for (int offset = 0; offset < used;) {
            int count = used - offset;
            if (count > 64) count &= ~63;
            Mesh mesh = FULL;
            if (count < BATCH_QUADS) {
                if (TAILS[count] == null) TAILS[count] = new Mesh(count);
                mesh = TAILS[count];
                mesh.copyFrom(FULL, offset);
            }
            Canvas._nDrawVertices(canvas._ptr, 0, mesh.xy, mesh.colors, mesh.uv, null,
                    BlendMode.MODULATE.ordinal(), paint._ptr);
            offset += count;
        }
        paint.setShader(null);
        used = 0;
    }

    private void quad(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                      float[] uv, int top, int bottom) {
        if (used == BATCH_QUADS) flush();
        int i = used++ * 6;
        FULL.vertex(i,     ax, ay, uv[0], uv[1], top);
        FULL.vertex(i + 1, bx, by, uv[0], uv[3], bottom);
        FULL.vertex(i + 2, cx, cy, uv[2], uv[3], bottom);
        FULL.vertex(i + 3, ax, ay, uv[0], uv[1], top);
        FULL.vertex(i + 4, cx, cy, uv[2], uv[3], bottom);
        FULL.vertex(i + 5, dx, dy, uv[2], uv[1], top);
    }

    void sprite(int id, float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                int top, int bottom) {
        if ((top >>> 24) + (bottom >>> 24) < 2) return;
        prepareAtlas();
        quad(ax, ay, bx, by, cx, cy, dx, dy, CORNERS[id], top, bottom);
    }

    void drawStrip(float[] xs, float[] ys, int[] colors, int n, float width) {
        prepareAtlas();
        float ax = 0, ay = 0, bx = 0, by = 0;
        for (int i = 0; i < n; i++) {
            int next = Math.min(n - 1, i + 1), prev = Math.max(0, i - 1);
            float dx = xs[next] - xs[prev], dy = ys[next] - ys[prev];
            float scale = width * .5f / Math.max(.0001f, (float) Math.sqrt(dx * dx + dy * dy));
            float lx = xs[i] - dy * scale, ly = ys[i] + dx * scale;
            float rx = xs[i] + dy * scale, ry = ys[i] - dx * scale;
            if (i > 0) quad(ax, ay, lx, ly, rx, ry, bx, by, WHITE, colors[i - 1], colors[i]);
            ax = lx;
            ay = ly;
            bx = rx;
            by = ry;
        }
    }

    void drawHalo(float x, float y, float size, int color) {
        float r = size * .5f;
        sprite(HALO, x - r, y - r, x - r, y + r, x + r, y + r, x + r, y - r, color, color);
    }

    void drawStar(float x, float y, float size, float angle, int color) {
        flush();
        canvas.save();
        canvas.translate(x, y);
        canvas.rotate(angle);
        paint.setColor(color).setStrokeWidth(.26f);
        canvas.drawLine(-size / 2, 0, size / 2, 0, paint);
        canvas.drawLine(0, -size / 2, 0, size / 2, paint);
        canvas.restore();
    }

    private void glyph(char c, float x, float y, float rot, float scale, int color, Shader shader,
                       boolean outline, Rect clip) {
        flush();
        float half = widths.charWidth(c) * .5f, mid = WorldLyricsState.LYRIC_SIZE * .5f;
        canvas.save();
        try {
            canvas.translate(x + half, y + mid);
            canvas.rotate(rot);
            canvas.scale(scale, scale);
            canvas.translate(-half, -mid);
            if (clip != null) canvas.clipRect(clip);
            canvas.scale(1 / bake, 1 / bake);
            paint.setColor(color).setShader(shader);
            Mask mask = mask(font, c, outline, bake);
            if (mask != null) {
                canvas.drawImageRect(mask.image, mask.source, mask.target, SamplingMode.LINEAR, paint, true);
            } else {
                paint.setMode(outline ? PaintMode.STROKE : PaintMode.FILL).setStrokeWidth(.16f * bake);
                font.drawPlainTextWithPaintOn(canvas, String.valueOf(c), 0, 2, paint);
            }
        } finally {
            paint.setShader(null).setMode(PaintMode.FILL);
            canvas.restore();
        }
    }

    void drawSmoothGlyph(char c, float x, float y, float size, int rgb, float alpha, float rot, float dx, float dy,
                         float scale, float boost, boolean glow, int glowRgb, int ink) {
        if (glow) drawHalo(x + widths.charWidth(c) * .5f, y + size * .5f, size * (1 + settings.glowSpread),
                BlossomRenderer.argb(glowRgb, alpha * boost * settings.glowStrength));
        glyph(c, x, y, rot, scale, BlossomRenderer.argb(rgb, alpha), null, false, null);
    }

    void drawOutlineGlyph(char c, float x, float y, int rgb, float alpha, float rot, float scale) {
        glyph(c, x, y, rot, scale, BlossomRenderer.argb(rgb, alpha), null, true, null);
    }

    void drawGlyphPart(char c, float x, float y, int top, int bottom, float rot, float scale,
                       float left, float upper, float right, float lower) {
        try (Shader shade = Shader.makeLinearGradient(0, upper * bake, 0, lower * bake, new int[]{top, bottom}, null)) {
            glyph(c, x, y, rot, scale, -1, shade, false, Rect.makeLTRB(left, upper, right, lower));
        }
    }

    void bloomGlyph(char c, float x, float y, float rot, float scale, float progress, float alpha,
                    int high, int half, int low) {
        float size = WorldLyricsState.LYRIC_SIZE * bake;
        float radius = (float) Math.hypot(widths.charWidth(c) * bake * .5f, size * .6f) * 1.45f * progress;
        try (Shader color = Shader.makeLinearGradient(0, 0, 0, size,
                     new int[]{high | 0xff000000, half | 0xff000000, low | 0xff000000}, new float[]{0, .45f, 1});
             Shader mask = progress >= .999f ? null : Shader.makeRadialGradient(widths.charWidth(c) * bake * .5f,
                     size * .55f, radius, new int[]{-1,-1,0x00ffffff}, new float[]{0, .66f, 1});
             Shader bloom = mask == null ? null : Shader.makeBlend(BlendMode.MODULATE, color, mask)) {
            glyph(c, x, y, rot, scale, BlossomRenderer.argb(0xffffff, alpha), bloom == null ? color : bloom, false, null);
        }
    }
}

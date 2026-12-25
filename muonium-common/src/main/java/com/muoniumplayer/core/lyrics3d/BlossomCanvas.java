package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.utils.logging.LogManager;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;
import io.github.humbleui.types.Point;
import java.util.Arrays;
import java.util.LinkedHashMap;

/** 花信沿用世界歌词逐行画布。缓存花叶图集和无色字形遮罩，字体与目标纹理分别借自图集和宿主。 */
final class BlossomCanvas {
    private static final int TILE = 148;
    private static final int HALO = BlossomSprites.COUNT;
    private static Image atlas;
    private static Shader texture;
    private static final int LIMIT = 1536;
    private static final Point[] XY = new Point[LIMIT], UV = new Point[LIMIT];
    private static final int[] COLORS = new int[LIMIT];
    private static final Point[][] CORNERS = new Point[HALO + 1][4];
    private static final Point WHITE = new Point(2, 2);
    private int used;
    private static boolean failed;
    // 旋转和逐字缩放时靠仅含覆盖率的字形图复用描边，渐变、亮度和透明度仍逐帧计算。
    private record Mask(Image image, Rect source, Rect target) {}
    private static final LinkedHashMap<Integer, Mask> MASKS = new LinkedHashMap<>(128, .75f, true);
    private static int generation = -1;
    private static String upcoming;
    private static int warmIndex;
    private static long lastUse;

    private static void clearMasks() {
        for (Mask mask : MASKS.values()) mask.image.close();
        MASKS.clear();
        upcoming = null;
        warmIndex = 0;
    }

    private static Mask mask(CFontRenderer font, char c, boolean outline, float bake) {
        if (generation != LyricGlyphAtlas.fontGeneration()) {
            clearMasks();
            generation = LyricGlyphAtlas.fontGeneration();
        }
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

    /** 预热只占用空闲帧，每帧至多生成一个遮罩。 */
    static void prewarm(String text, long now) {
        if (failed || text == null || text.length() > 128) return;
        lastUse = now;
        if (text != upcoming) {
            upcoming = text;
            warmIndex = 0;
        }
        if (warmIndex >= text.length() * 2) return;
        CFontRenderer font = LyricGlyphAtlas.canvasFont();
        if (font == null) return;
        for (int i = 0; i < 16 && warmIndex < text.length() * 2; i++) {
            int index = warmIndex++;
            char c = text.charAt(index / 2);
            if (Character.isWhitespace(c) || Character.isSurrogate(c)) continue;
            boolean outline = index % 2 != 0;
            if (MASKS.containsKey((int) c + (outline ? 65536 : 0))) continue;
            try {
                mask(font, c, outline, LyricGlyphAtlas.bakeScale());
            } catch (RuntimeException | LinkageError error) {
                disable(error);
            }
            return;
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
                CORNERS[id][0] = new Point(x, y);
                CORNERS[id][1] = new Point(x, y + size);
                CORNERS[id][2] = new Point(x + size, y + size);
                CORNERS[id][3] = new Point(x + size, y);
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

    // 仅合并连续装饰，遇到文字时先发出前景之前的批次，避免改变遮挡顺序。
    private void flush() {
        if (used == 0) return;
        paint.setColor(-1).setShader(texture);
        canvas.drawTriangles(Arrays.copyOf(XY, used), Arrays.copyOf(COLORS, used), Arrays.copyOf(UV, used),
                null, BlendMode.MODULATE, paint);
        paint.setShader(null);
        used = 0;
    }

    private void vertex(Point xy, Point uv, int color) {
        XY[used] = xy;
        UV[used] = uv;
        COLORS[used++] = color;
    }

    private void quad(Point a, Point b, Point c, Point d, Point[] uv, int top, int bottom) {
        if (used == LIMIT) flush();
        vertex(a, uv == null ? WHITE : uv[0], top);
        vertex(b, uv == null ? WHITE : uv[1], bottom);
        vertex(c, uv == null ? WHITE : uv[2], bottom);
        vertex(a, uv == null ? WHITE : uv[0], top);
        vertex(c, uv == null ? WHITE : uv[2], bottom);
        vertex(d, uv == null ? WHITE : uv[3], top);
    }

    void sprite(int id, float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                int top, int bottom) {
        if ((top >>> 24) + (bottom >>> 24) < 2) return;
        prepareAtlas();
        quad(new Point(ax, ay), new Point(bx, by), new Point(cx, cy), new Point(dx, dy), CORNERS[id], top, bottom);
    }

    void drawStrip(float[] xs, float[] ys, int[] colors, int n, float width) {
        prepareAtlas();
        Point a = null, b = null;
        for (int i = 0; i < n; i++) {
            int next = Math.min(n - 1, i + 1), prev = Math.max(0, i - 1);
            float dx = xs[next] - xs[prev], dy = ys[next] - ys[prev];
            float scale = width * .5f / Math.max(.0001f, (float) Math.sqrt(dx * dx + dy * dy));
            Point left = new Point(xs[i] - dy * scale, ys[i] + dx * scale);
            Point right = new Point(xs[i] + dy * scale, ys[i] - dx * scale);
            if (i > 0) quad(a, left, right, b, null, colors[i - 1], colors[i]);
            a = left;
            b = right;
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

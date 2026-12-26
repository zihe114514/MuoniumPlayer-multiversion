package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.utils.logging.LogManager;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;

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
    private static boolean failed, directFailed;
    // 旋转和逐字缩放时靠仅含覆盖率的字形图复用描边，渐变、亮度和透明度仍逐帧计算。
    private static final BlossomMasks MASKS = new BlossomMasks();
    private record Gradient(int high, int middle, int low, Shader shader) {}
    private static final Gradient[] GRADIENTS = new Gradient[128];
    private record Band(int top, int bottom, float y0, float y1, Shader shader) {}
    private static final Band[] BANDS = new Band[256];
    private static boolean haveGradients;
    private static final ActiveCanvas ACTIVE = new ActiveCanvas();
    private static int generation = -1;
    private static long lastUse;

    private static void clearMasks() {
        MASKS.clear();
        for (int i = 0; i < BANDS.length; i++) {
            if (BANDS[i] != null) BANDS[i].shader.close();
            BANDS[i] = null;
        }
        for (int i = 0; i < GRADIENTS.length; i++) {
            Gradient g = GRADIENTS[i];
            if (g != null) g.shader.close();
            GRADIENTS[i] = null;
        }
        haveGradients = false;
        directFailed = false;
        ACTIVE.clear();
    }

    private static void checkFont() {
        int current = LyricGlyphAtlas.fontGeneration();
        if (generation != current) {
            clearMasks();
            generation = current;
        }
    }

    /** 普通译文只用填充。正文和特效译文还要描边，按显示次序分帧准备。 */
    static void prewarm(String text, int outlined, long now) {
        if (failed || text == null || text.length() > 512) return;
        lastUse = now;
        checkFont();
        CFontRenderer font = LyricGlyphAtlas.canvasFont();
        if (font == null) return;
        try {
            if (texture == null) {
                prepareAtlas();
                return;
            }
            MASKS.prewarm(font, text, outlined);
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
        if ((atlas != null || !MASKS.isEmpty() || haveGradients || ACTIVE.host != null)
                && now - lastUse > 30_000_000_000L) release();
    }
    private final Canvas canvas;
    private final CFontRenderer font;
    private final WorldLyricsState.PixelWidthOf widths;
    private final float bake;
    private final Paint paint;
    private final WorldLyricsSettings settings;
    private boolean glyphOpen, scaled;
    private char currentChar;
    private float currentX, currentY, currentAngle, currentScale;
    private float left = Float.POSITIVE_INFINITY, top = Float.POSITIVE_INFINITY;
    private float right = Float.NEGATIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
    private boolean unbounded;
    private static Picture submitted;
    private static HuiguangTrailCanvas.InkBounds submittedBounds;
    private static int submittedWidth, submittedHeight;

    private void include(float x, float y) {
        left = Math.min(left, x);
        top = Math.min(top, y);
        right = Math.max(right, x);
        bottom = Math.max(bottom, y);
    }

    // Coordinates describe only the final conversion. The Skia clip, resolution, UVs and plane stay fixed.
    private HuiguangTrailCanvas.InkBounds bounds(int x, int y, int scale, int w, int h) {
        if (unbounded || !(left < right && top < bottom)) return null;
        int l = Math.max(0, (int) Math.floor((x + left) * scale) - 2);
        int t = Math.max(0, (int) Math.floor((y + top) * scale) - 2);
        int r = Math.min(w, (int) Math.ceil((x + right) * scale) + 2);
        int b = Math.min(h, (int) Math.ceil((y + bottom) * scale) + 2);
        if (l >= r || t >= b || w * h - (r - l) * (b - t) < 131072) return null;
        return new HuiguangTrailCanvas.InkBounds(l, t, r - l, b - t);
    }

    static HuiguangTrailCanvas.InkBounds inkBounds(Picture picture, int w, int h) {
        return submitted == picture && submittedWidth == w && submittedHeight == h ? submittedBounds : null;
    }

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
        if (atlas != null || !MASKS.isEmpty() || haveGradients || ACTIVE.host != null) clearMasks();
        if (texture != null) texture.close();
        if (atlas != null) atlas.close();
        texture = null;
        atlas = null;
        directFailed = false;
        failed = false;
    }

    /** Repeat submissions at exactly the same song position may borrow the host texture.
     * Fading rows use wall time, and must invalidate a slot before overwriting it. */
    private static final class ActiveCanvas {
        WorldLyricsRenderer.Host host;
        WorldLyricsState.LyricGlyphs layout;
        long position;
        int slot, rgb, glowMode, glowRgb, flags;
        float strength, spread, night;

        void clear() {
            host = null;
            layout = null;
        }

        boolean matches(WorldLyricsRenderer.Host current, WorldLyricsState.LyricGlyphs glyphs, long time,
                        int index, int color, int state, float light, WorldLyricsSettings settings) {
            return host == current && layout == glyphs && slot == index && position == time && rgb == color
                    && flags == state && night == light && glowMode == settings.glowColorMode
                    && glowRgb == settings.glowColorRgb && strength == settings.glowStrength && spread == settings.glowSpread;
        }

        void store(WorldLyricsRenderer.Host current, WorldLyricsState.LyricGlyphs glyphs, long time,
                   int index, int color, int state, float light, WorldLyricsSettings settings) {
            host = current;
            layout = glyphs;
            slot = index;
            position = time;
            rgb = color;
            flags = state;
            night = light;
            glowMode = settings.glowColorMode;
            glowRgb = settings.glowColorRgb;
            strength = settings.glowStrength;
            spread = settings.glowSpread;
        }
    }

    static boolean render(WorldLyricsRenderer.Host host, WorldLyricsState.Row row, WorldLyricsState.PixelWidthOf widths,
                          WorldLyricsSettings settings, int rgb, int[] palette, float night,
                          long position, long now, int slot) {
        if (failed || slot >= 4 || !host.supportsGpuTrailCanvas()) return false;
        lastUse = now;
        checkFont();
        MASKS.collect();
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
        boolean plain = palette == null && settings.coverPalette() == null && !settings.colorCustom;
        int flags = (plain ? 1 : 0) | (settings.glowEnabled ? 2 : 0) | (settings.translationEffects ? 4 : 0)
                | (HudConfig.worldLyricsBlossomPetals ? 8 : 0) | (HudConfig.worldLyricsBlossomButterfly ? 16 : 0);
        if (row.active && ACTIVE.matches(host, glyphs, position, slot, rgb, flags, night, settings)
                && host.reuseTrailCanvas(w, h, -x, -y, x * 2, height, row.alpha, slot)) return true;
        if (slot == ACTIVE.slot) ACTIVE.clear();
        try {
            WorldLyricsRenderer.BlossomDraw draw = canvas -> {
                canvas.scale(scale, scale);
                canvas.translate(x, y);
                try (Paint paint = new Paint().setAntiAlias(true)) {
                    BlossomCanvas painter = new BlossomCanvas(canvas, font, widths, LyricGlyphAtlas.bakeScale(), paint, settings);
                    BlossomRenderer.draw(painter, glyphs, widths, settings, rgb, plain, night, 1f, exit,
                            line.huiguangLinger ? BlossomMotion.EXIT_MS : BlossomMotion.EXIT_QUICK_MS);
                    painter.flush();
                    return painter.bounds(x, y, scale, w, h);
                }
            };
            boolean accepted = false;
            if (!directFailed && host instanceof WorldLyricsRenderer.BlossomHost direct) {
                try {
                    accepted = direct.drawBlossomCanvas(draw, w, h, -x, -y, x * 2, height, row.alpha, slot);
                } catch (WorldLyricsRenderer.BlossomHost.DrawFailed error) {
                    directFailed = true;
                    LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("花信直绘失败，改用录制画布", error);
                }
            }
            if (!accepted) accepted = record(host, draw, w, h, x, y, height, row.alpha, slot);
            if (accepted && row.active) ACTIVE.store(host, glyphs, position, slot, rgb, flags, night, settings);
            return accepted;
        } catch (RuntimeException | LinkageError error) {
            disable(error);
            return false;
        }
    }

    private static boolean record(WorldLyricsRenderer.Host host, WorldLyricsRenderer.BlossomDraw draw, int w, int h,
                                  int x, int y, int height, float alpha, int slot) {
        try (PictureRecorder recorder = new PictureRecorder()) {
            var bounds = draw.draw(recorder.beginRecording(Rect.makeWH(w, h)));
            try (Picture picture = recorder.finishRecordingAsPicture()) {
                submittedWidth = w;
                submittedHeight = h;
                submittedBounds = bounds;
                submitted = picture;
                return host.drawGpuTrailCanvas(picture, w, h, -x, -y, x * 2, height, alpha, slot);
            } finally {
                submitted = null;
                submittedBounds = null;
            }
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
        final short[] indices;

        Mesh(int quads) {
            xy = new float[quads * 8];
            uv = new float[quads * 8];
            colors = new int[quads * 4];
            indices = new short[quads * 6];
            for (int i = 0; i < quads; i++) {
                int offset = i * 6, vertex = i * 4;
                indices[offset] = indices[offset + 3] = (short) vertex;
                indices[offset + 1] = (short) (vertex + 1);
                indices[offset + 2] = indices[offset + 4] = (short) (vertex + 2);
                indices[offset + 5] = (short) (vertex + 3);
            }
        }

        void vertex(int i, float x, float y, float u, float v, int color) {
            xy[i * 2] = x;
            xy[i * 2 + 1] = y;
            uv[i * 2] = u;
            uv[i * 2 + 1] = v;
            colors[i] = color;
        }

        void copyFrom(Mesh src, int offset) {
            System.arraycopy(src.xy, offset * 8, xy, 0, xy.length);
            System.arraycopy(src.uv, offset * 8, uv, 0, uv.length);
            System.arraycopy(src.colors, offset * 4, colors, 0, colors.length);
        }
    }

    // 遇到文字时先发出之前的装饰，保持遮挡顺序。
    private void flush() {
        if (glyphOpen) {
            canvas.restore();
            glyphOpen = false;
        }
        if (used == 0) return;
        paint.setColor(-1).setShader(texture);
        // 大尾批次只保留 64 的倍数，零头最多再提交一次。含索引合计不超过 245 KiB。
        for (int offset = 0; offset < used;) {
            int count = used - offset;
            if (count > 64) count &= ~63;
            Mesh mesh = FULL;
            if (count < BATCH_QUADS) {
                if (TAILS[count] == null) TAILS[count] = new Mesh(count);
                mesh = TAILS[count];
                mesh.copyFrom(FULL, offset);
            }
            Canvas._nDrawVertices(canvas._ptr, 0, mesh.xy, mesh.colors, mesh.uv, mesh.indices,
                    BlendMode.MODULATE.ordinal(), paint._ptr);
            offset += count;
        }
        paint.setShader(null);
        used = 0;
    }

    private void quad(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                      float[] uv, int top, int bottom) {
        if (used == BATCH_QUADS) flush();
        int i = used++ * 4;
        FULL.vertex(i,     ax, ay, uv[0], uv[1], top);
        FULL.vertex(i + 1, bx, by, uv[0], uv[3], bottom);
        FULL.vertex(i + 2, cx, cy, uv[2], uv[3], bottom);
        FULL.vertex(i + 3, dx, dy, uv[2], uv[1], top);
    }

    void sprite(int id, float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                int top, int bottom) {
        if ((top >>> 24) + (bottom >>> 24) < 2) return;
        include(ax, ay);
        include(bx, by);
        include(cx, cy);
        include(dx, dy);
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
            include(lx, ly);
            include(rx, ry);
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
        float radius = Math.abs(size) * .5f + .26f;
        include(x - radius, y - radius);
        include(x + radius, y + radius);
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
        float half = widths.charWidth(c) * .5f, mid = WorldLyricsState.LYRIC_SIZE * .5f;
        // 相邻的填充、点亮和描边常用同一个变换。装饰插入时必须先结束当前字。
        // 裁剪框按设计坐标计算，不能挪到烘焙像素变换之后。
        if (!glyphOpen || used != 0 || currentChar != c || currentX != x || currentY != y
                || currentAngle != rot || currentScale != scale || (clip != null && scaled)) {
            flush();
            currentChar = c;
            currentX = x;
            currentY = y;
            currentAngle = rot;
            currentScale = scale;
            canvas.save();
            canvas.translate(x + half, y + mid);
            if (rot != 0) canvas.rotate(rot);
            if (scale != 1f) canvas.scale(scale, scale);
            canvas.translate(-half, -mid);
            glyphOpen = true;
            scaled = false;
        }
        if (clip != null) {
            canvas.save();
            canvas.clipRect(clip);
            canvas.scale(1 / bake, 1 / bake);
        } else if (!scaled) {
            canvas.scale(1 / bake, 1 / bake);
            scaled = true;
        }
        try {
            paint.setColor(color);
            if (shader != null) paint.setShader(shader);
            var mask = MASKS.get(font, c, outline, bake);
            if (mask != null) {
                // The rotated A8 rectangle stays inside the circle through its furthest corner.
                float dx = Math.max(half + mask.pad() / bake, (mask.width() - mask.pad()) / bake - half);
                float dy = Math.max(mid + mask.pad() / bake, (mask.height() - mask.pad()) / bake - mid);
                float radius = (float) Math.sqrt(dx * dx + dy * dy) * Math.abs(scale);
                include(x + half - radius, y + mid - radius);
                include(x + half + radius, y + mid + radius);
                // Each mask occupies the entire A8 image, including its transparent padding.
                canvas.drawImageRect(mask.image(), mask.source(), mask.target(), SamplingMode.LINEAR, paint, false);
            } else {
                unbounded = true;
                paint.setMode(outline ? PaintMode.STROKE : PaintMode.FILL).setStrokeWidth(.16f * bake);
                try {
                    font.drawPlainTextWithPaintOn(canvas, String.valueOf(c), 0, 2, paint);
                } finally {
                    paint.setMode(PaintMode.FILL);
                }
            }
        } finally {
            if (shader != null) paint.setShader(null);
            if (clip != null) canvas.restore();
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
        if (((top | bottom) >>> 24) == 0) return;
        float y0 = upper * bake, y1 = lower * bake;
        int hash = ((top * 31 + bottom) * 31 + Float.floatToIntBits(y0)) * 31 + Float.floatToIntBits(y1);
        int slot = (hash ^ (hash >>> 13) ^ (hash >>> 24)) & (BANDS.length - 1);
        Band band = BANDS[slot];
        if (band == null || band.top != top || band.bottom != bottom || band.y0 != y0 || band.y1 != y1) {
            Shader shade = Shader.makeLinearGradient(0, y0, 0, y1, new int[]{top, bottom}, null);
            if (band != null) band.shader.close();
            BANDS[slot] = band = new Band(top, bottom, y0, y1, shade);
            haveGradients = true;
        }
        glyph(c, x, y, rot, scale, -1, band.shader, false, Rect.makeLTRB(left, upper, right, lower));
    }

    void bloomGlyph(char c, float x, float y, float rot, float scale, float progress, float alpha,
                    int high, int half, int low) {
        float size = WorldLyricsState.LYRIC_SIZE * bake;
        float radius = (float) Math.hypot(widths.charWidth(c) * bake * .5f, size * .6f) * 1.45f * progress;
        // The gradient follows the glyph's local coordinates. Only the reveal radius changes each frame.
        int hash = (high * 31 + half) * 31 + low;
        int index = (hash ^ (hash >>> 16)) & (GRADIENTS.length - 1);
        Gradient gradient = GRADIENTS[index];
        if (gradient == null || gradient.high != high || gradient.middle != half || gradient.low != low) {
            Shader shader = Shader.makeLinearGradient(0, 0, 0, size,
                    new int[]{high | 0xff000000, half | 0xff000000, low | 0xff000000}, new float[]{0, .45f, 1});
            if (gradient != null) gradient.shader.close();
            GRADIENTS[index] = gradient = new Gradient(high, half, low, shader);
            haveGradients = true;
        }
        Shader color = gradient.shader;
        try (Shader mask = progress >= .999f ? null : Shader.makeRadialGradient(widths.charWidth(c) * bake * .5f,
                     size * .55f, radius, new int[]{-1,-1,0x00ffffff}, new float[]{0, .66f, 1});
             Shader bloom = mask == null ? null : Shader.makeBlend(BlendMode.MODULATE, color, mask)) {
            glyph(c, x, y, rot, scale, BlossomRenderer.argb(0xffffff, alpha), bloom == null ? color : bloom, false, null);
        }
    }
}

package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.utils.logging.LogManager;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;

/** 花信沿用世界歌词逐行画布。缓存花叶图集和无色字形遮罩，字体与目标纹理分别借自图集和宿主。 */
final class BlossomCanvas extends BlossomPainter {
    static final int TILE = 148;
    private static final int HALO = BlossomSprites.COUNT;
    private static Image atlas;
    private static Shader texture;
    private static final int MAX_VERTICES = 2048;
    private static final int MAX_QUADS = MAX_VERTICES / 2;
    private static final Mesh FULL = new Mesh(MAX_VERTICES);
    private static final short[] INDICES = new short[MAX_QUADS * 6];
    private static final Mesh[] VERTEX_TAILS = new Mesh[MAX_VERTICES + 1];
    private static final short[][] INDEX_TAILS = new short[MAX_QUADS + 1][];
    private static final float[][] CORNERS = new float[HALO + 1][4];
    private int used, vertices;
    private static boolean failed, directFailed;
    // 旋转和逐字缩放时靠仅含覆盖率的字形图复用描边，渐变、亮度和透明度仍逐帧计算。
    static final BlossomMasks MASKS = new BlossomMasks();
    private record Gradient(int high, int middle, int low, Shader shader) {}
    private static final Gradient[] GRADIENTS = new Gradient[128];
    private record Reveal(Gradient color, float center, float radius, Shader shader) {}
    private static final Reveal[] REVEALS = new Reveal[128];
    private record Band(int top, int bottom, float y0, float y1, Shader shader) {}
    private static final Band[] BANDS = new Band[256];
    // 花信仅在渲染线程同步绘制，concat 调用即消费矩阵。避免每次变换创建 Matrix33 和 float[9]。
    private static final float[] AFFINE = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    private static final Matrix33 TRANSFORM = new Matrix33(AFFINE);
    private static boolean haveGradients;
    private static final ActiveCanvas ACTIVE = new ActiveCanvas();
    private static final Subtitles[] SUBTITLES = new Subtitles[4];
    private static int nextSubtitle;
    private static int generation = -1;
    private static long lastUse;

    private static void clearMasks() {
        for (int i = 0; i < SUBTITLES.length; i++) {
            if (SUBTITLES[i] != null) SUBTITLES[i].close();
            SUBTITLES[i] = null;
        }
        nextSubtitle = 0;
        MASKS.clear();
        for (int i = 0; i < REVEALS.length; i++) {
            if (REVEALS[i] != null) REVEALS[i].shader.close();
            REVEALS[i] = null;
        }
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
    static void prewarm(String text, int outlined, long now, long leadMs) {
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
            MASKS.prewarm(font, text, outlined, leadMs);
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
        if ((atlas != null || !MASKS.isEmpty() || haveGradients || ACTIVE.host != null || SUBTITLES[0] != null)
                && now - lastUse > 30_000_000_000L) release();
    }
    private final Canvas canvas;
    private final CFontRenderer font;
    private final WorldLyricsState.PixelWidthOf widths;
    private final float bake;
    private final Paint paint;
    private final WorldLyricsSettings settings;
    private final boolean fading;
    private boolean glyphOpen, scaled;
    private float rotatedX, rotatedY;
    private boolean maskIncluded;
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
                  float bake, Paint paint, WorldLyricsSettings settings, boolean fading) {
        this.canvas = canvas;
        this.font = font;
        this.widths = widths;
        this.bake = bake;
        this.paint = paint;
        this.settings = settings;
        this.fading = fading;
    }

    static void release() {
        if (atlas != null || !MASKS.isEmpty() || haveGradients || ACTIVE.host != null || SUBTITLES[0] != null) clearMasks();
        if (texture != null) texture.close();
        if (atlas != null) atlas.close();
        texture = null;
        atlas = null;
        directFailed = false;
        failed = false;
    }

    /** 普通译文的字位、光晕和色调不随正文进度改变。保留指令和覆盖范围，仍按原顺序逐层合成。 */
    private static final class Subtitles {
        final WorldLyricsState.LyricGlyphs layout;
        final int ink, glowMode, glowRgb;
        final boolean plain, glow;
        final float night, opacity, down, strength, spread;
        Picture picture;
        float left, top, right, bottom;

        Subtitles(WorldLyricsState.LyricGlyphs layout, WorldLyricsSettings settings,
                  int ink, boolean plain, float night, float opacity, float down) {
            this.layout = layout;
            this.ink = ink;
            this.plain = plain;
            this.night = night;
            this.opacity = opacity;
            this.down = down;
            glow = settings.glowEnabled;
            glowMode = settings.glowColorMode;
            glowRgb = settings.glowColorRgb;
            strength = settings.glowStrength;
            spread = settings.glowSpread;
        }

        boolean matches(WorldLyricsSettings settings, int ink, boolean plain, float night, float opacity, float down) {
            return this.ink == ink && this.plain == plain && this.night == night && this.opacity == opacity
                    && this.down == down && glow == settings.glowEnabled && glowMode == settings.glowColorMode
                    && glowRgb == settings.glowColorRgb && strength == settings.glowStrength && spread == settings.glowSpread;
        }

        void close() {
            if (picture != null) picture.close();
            picture = null;
        }
    }

    void subtitles(WorldLyricsState.LyricGlyphs layout, int first, int ink, boolean plain,
                   float night, float opacity, float down) {
        if (layout.glyphs.size() - first > 64) {
            BlossomRenderer.simpleTranslation(this, layout, first, settings, ink, plain, opacity, down);
            return;
        }
        int slot = 0;
        while (slot < SUBTITLES.length && SUBTITLES[slot] != null && SUBTITLES[slot].layout != layout) slot++;
        if (slot == SUBTITLES.length || SUBTITLES[slot] == null) slot = nextSubtitle++ & 3;
        Subtitles layer = SUBTITLES[slot];
        if (layer == null || layer.layout != layout || !layer.matches(settings, ink, plain, night, opacity, down)) {
            if (layer != null) layer.close();
            SUBTITLES[slot] = new Subtitles(layout, settings, ink, plain, night, opacity, down);
            // 换句首帧和连续调色时直接画，确认稳定后才录制。
            BlossomRenderer.simpleTranslation(this, layout, first, settings, ink, plain, opacity, down);
            return;
        }
        flush();
        if (layer.picture == null) {
            Size size = layout.blossomSize;
            try (PictureRecorder recorder = new PictureRecorder(); Paint local = new Paint().setAntiAlias(true)) {
                Canvas target = recorder.beginRecording(Rect.makeLTRB(-size.x, -size.y, size.x, size.planeHeight - size.y));
                BlossomCanvas painter = new BlossomCanvas(target, font, widths, bake, local, settings, fading);
                BlossomRenderer.simpleTranslation(painter, layout, first, settings, ink, plain, opacity, down);
                painter.flush();
                layer.left = painter.left;
                layer.top = painter.top;
                layer.right = painter.right;
                layer.bottom = painter.bottom;
                layer.picture = recorder.finishRecordingAsPicture();
                if (painter.unbounded) {
                    unbounded = true;
                    try {
                        canvas.drawPicture(layer.picture);
                    } finally {
                        layer.close();
                    }
                    return;
                }
            }
        }
        if (layer.left < layer.right) {
            include(layer.left, layer.top);
            include(layer.right, layer.bottom);
        }
        canvas.drawPicture(layer.picture);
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

    record Size(int x, int y, int planeHeight, int scale) {
        int width() { return 2 * x * scale; }
        int height() { return planeHeight * scale; }
    }

    static Size size(WorldLyricsState.SpawnedLine line, WorldLyricsState.PixelWidthOf widths) {
        if (line.lines.size() > 16) return null;
        for (String text : line.lines) if (text.length() > 160) return null;
        float halfWidth = 0;
        for (String text : line.lines) halfWidth = Math.max(halfWidth, widths.widthOf(text) * .5f);
        if (line.translationLines != null) {
            for (String text : line.translationLines) halfWidth = Math.max(halfWidth, widths.widthOf(text) * .5f);
        }
        int x = (int) Math.ceil(halfWidth) + 44;
        int y = line.lines.size() * 10 + 26;
        int height = 2 * y + (line.translationLines == null ? 0 : 24 + 12 * line.translationLines.size());
        int scale = Math.min(LyricGlyphAtlas.bakeScale(), Math.min(2048 / (2 * x), 1024 / height));
        return scale < 1 ? null : new Size(x, y, height, scale);
    }

    static boolean render(WorldLyricsRenderer.Host host, WorldLyricsState.Row row, WorldLyricsState.PixelWidthOf widths,
                          WorldLyricsSettings settings, int rgb, int[] palette, float night,
                          long position, long now, int slot) {
        if (failed || !host.supportsGpuTrailCanvas() || slot >= 4 && !(host instanceof LyricScene)) return false;
        lastUse = now;
        checkFont();
        MASKS.collect();
        var line = row.floating;
        var glyphs = WorldLyricsState.blossomLayout(line, widths, palette);
        if (glyphs == null || glyphs.glyphs.isEmpty() || glyphs.blossomSize == null) return false;
        var font = LyricGlyphAtlas.canvasFont();
        if (font == null) return false;
        float exit = row.active ? -1 : Math.max(0f, (now - line.fadeStartNanos) / 1_000_000f);
        glyphs.huiguangElapsedMs = position - line.startMs - (long) Math.max(0, exit);
        Size size = glyphs.blossomSize;
        int x = size.x, y = size.y, height = size.planeHeight, scale = size.scale;
        // 遮挡判断不改变动画时间，也不把本次跳过的纹理标记为已提交。
        if (host instanceof WorldLyricsRenderer.CanvasVisibility view
                && view.outsideCanvas(-x, -y, x * 2, height)) return true;
        int w = size.width(), h = size.height();
        boolean plain = palette == null && settings.coverPalette() == null && !settings.colorCustom;
        if (host instanceof LyricScene scene) {
            return scene.flowers().draw(glyphs, font, widths, settings, rgb, plain, night, row.alpha, exit,
                    line.huiguangLinger ? BlossomMotion.EXIT_MS : BlossomMotion.EXIT_QUICK_MS);
        }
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
                    BlossomCanvas painter = new BlossomCanvas(canvas, font, widths, LyricGlyphAtlas.bakeScale(), paint, settings, !row.active);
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
    static Image spriteImage() {
        prepareAtlas();
        return atlas;
    }

    static float[] spriteBounds(int id) { return CORNERS[id]; }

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
        Mesh(int count) {
            xy = new float[count * 2];
            uv = new float[count * 2];
            colors = new int[count];
        }

        void vertex(int i, float x, float y, float u, float v, int color) {
            xy[i * 2] = x;
            xy[i * 2 + 1] = y;
            uv[i * 2] = u;
            uv[i * 2 + 1] = v;
            colors[i] = color;
        }

        void copyPrefix(int count) {
            System.arraycopy(FULL.xy, 0, xy, 0, count * 2);
            System.arraycopy(FULL.uv, 0, uv, 0, count * 2);
            System.arraycopy(FULL.colors, 0, colors, 0, count);
            // 未索引的尾部顶点也会影响 Skia 的几何边界，不留下上一行的坐标。
            for (int i = count * 2; i < xy.length; i++) xy[i] = xy[i & 1];
        }
    }

    private void flush() {
        if (glyphOpen) {
            canvas.restore();
            glyphOpen = false;
        }
        if (used == 0) return;
        // 小批次一般只有一个光晕。大批次将顶点和索引独立分桶，尾部只填零面积三角形。
        int v = vertices <= 32 ? vertices : (vertices + 127) & ~127;
        Mesh mesh = FULL;
        if (v != MAX_VERTICES) {
            mesh = VERTEX_TAILS[v];
            if (mesh == null) VERTEX_TAILS[v] = mesh = new Mesh(v);
            mesh.copyPrefix(vertices);
        }
        int q = used <= 16 ? used : (used + 31) & ~31;
        short[] indices = INDEX_TAILS[q];
        if (indices == null) INDEX_TAILS[q] = indices = new short[q * 6];
        System.arraycopy(INDICES, 0, indices, 0, used * 6);
        java.util.Arrays.fill(indices, used * 6, indices.length, (short) 0);
        paint.setColor(-1).setShader(texture);
        Canvas._nDrawVertices(canvas._ptr, 0, mesh.xy, mesh.colors, mesh.uv, indices,
                BlendMode.MODULATE.ordinal(), paint._ptr);
        paint.setShader(null);
        used = vertices = 0;
    }

    private void connect(int a, int b, int c, int d) {
        int at = used++ * 6;
        INDICES[at] = INDICES[at + 3] = (short) a;
        INDICES[at + 1] = (short) b;
        INDICES[at + 2] = INDICES[at + 4] = (short) c;
        INDICES[at + 5] = (short) d;
    }

    private void quad(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                      float[] uv, int top, int bottom) {
        if (vertices + 4 > MAX_VERTICES) flush();
        int i = vertices;
        vertices += 4;
        FULL.vertex(i,     ax, ay, uv[0], uv[1], top);
        FULL.vertex(i + 1, bx, by, uv[0], uv[3], bottom);
        FULL.vertex(i + 2, cx, cy, uv[2], uv[3], bottom);
        FULL.vertex(i + 3, dx, dy, uv[2], uv[1], top);
        connect(i, i + 1, i + 2, i + 3);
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
        if (n < 2) return;
        // 两端 alpha 都为零的段不会覆盖任何像素。保留紧邻有色段的透明端点和原本的法线。
        int first = 0, last = n - 1;
        while (first < last && (colors[first] >>> 24) == 0) first++;
        if (first == last && (colors[first] >>> 24) == 0) return;
        while ((colors[last] >>> 24) == 0) last--;
        if (first > 0) first--;
        if (last < n - 1) last++;
        prepareAtlas();
        // 一条藤最多 160 个采样点。相邻段共用截面的两个顶点，保持原三角形绕序与插值。
        if (vertices + (last - first + 1) * 2 > MAX_VERTICES) flush();
        for (int i = first; i <= last; i++) {
            int next = Math.min(n - 1, i + 1), prev = Math.max(0, i - 1);
            float dx = xs[next] - xs[prev], dy = ys[next] - ys[prev];
            float scale = width * .5f / Math.max(.0001f, (float) Math.sqrt(dx * dx + dy * dy));
            float lx = xs[i] - dy * scale, ly = ys[i] + dx * scale;
            float rx = xs[i] + dy * scale, ry = ys[i] - dx * scale;
            include(lx, ly);
            include(rx, ry);
            int j = vertices;
            vertices += 2;
            FULL.vertex(j, lx, ly, 2, 2, colors[i]);
            FULL.vertex(j + 1, rx, ry, 2, 2, colors[i]);
            if (i > first) connect(j - 2, j, j + 1, j - 1);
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
        place(x, y, angle);
        paint.setColor(color).setStrokeWidth(.26f);
        canvas.drawLine(-size / 2, 0, size / 2, 0, paint);
        canvas.drawLine(0, -size / 2, 0, size / 2, paint);
        canvas.restore();
    }

    private void place(float x, float y, float angle) {
        float sin = 0, cos = 1;
        if (angle != 0) {
            double radians = Math.toRadians(angle);
            double s = Math.sin(radians), c = Math.cos(radians);
            // 和 Skija Matrix33.makeRotate 的轴向吸附阈值保持一致。
            sin = Math.abs(s) <= 1.0 / 4096 ? 0 : (float) s;
            cos = Math.abs(c) <= 1.0 / 4096 ? 0 : (float) c;
        }
        AFFINE[0] = AFFINE[4] = cos;
        AFFINE[1] = -sin;
        AFFINE[3] = sin;
        AFFINE[2] = x;
        AFFINE[5] = y;
        canvas.concat(TRANSFORM);
    }

    private void zoom(float factor) {
        AFFINE[0] = AFFINE[4] = factor;
        AFFINE[1] = AFFINE[2] = AFFINE[3] = AFFINE[5] = 0;
        canvas.concat(TRANSFORM);
    }

    private void glyph(char c, float x, float y, float rot, float scale, int color, Shader shader,
                       boolean outline, Rect clip) {
        glyph(c, x, y, rot, scale, color, shader, outline, clip, false);
    }

    private void glyph(char c, float x, float y, float rot, float scale, int color, Shader shader,
                       boolean outline, Rect clip, boolean bandsFollow) {
        if ((color >>> 24) == 0) return;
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
            place(x + half, y + mid, rot);
            rotatedX = Math.abs(AFFINE[0] * scale);
            rotatedY = Math.abs(AFFINE[3] * scale);
            maskIncluded = false;
            if (scale != 1f) zoom(scale);
            place(-half, -mid, 0);
            glyphOpen = true;
            scaled = false;
        }
        // 译文底色后还有两层设计坐标裁剪。只撤回烘焙缩放，保留原始字形矩阵。
        boolean local = clip != null || (bandsFollow && !scaled);
        if (local) {
            canvas.save();
            if (clip != null) canvas.clipRect(clip);
            zoom(1 / bake);
        } else if (!scaled) {
            zoom(1 / bake);
            scaled = true;
        }
        try {
            paint.setColor(color);
            if (shader != null) paint.setShader(shader);
            var mask = MASKS.get(font, c, outline, bake);
            if (mask != null) {
                // 填充和描边尺寸相同。只投影一次完整 A8 矩形，含透明留白，转换范围仍外扩两像素。
                if (!maskIncluded) {
                    float dx = Math.max(half + mask.pad() / bake, (mask.width() - mask.pad()) / bake - half);
                    float dy = Math.max(mid + mask.pad() / bake, (mask.height() - mask.pad()) / bake - mid);
                    float ex = dx * rotatedX + dy * rotatedY, ey = dy * rotatedX + dx * rotatedY;
                    include(x + half - ex, y + mid - ey);
                    include(x + half + ex, y + mid + ey);
                    maskIncluded = true;
                }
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
            if (local) canvas.restore();
        }
    }

    void drawSmoothGlyph(char c, float x, float y, float size, int rgb, float alpha, float rot,
                         float scale, float boost, boolean glow, int glowRgb, boolean bandsFollow) {
        if (glow) drawHalo(x + widths.charWidth(c) * .5f, y + size * .5f, size * (1 + settings.glowSpread),
                BlossomRenderer.argb(glowRgb, alpha * boost * settings.glowStrength));
        glyph(c, x, y, rot, scale, BlossomRenderer.argb(rgb, alpha), null, false, null, bandsFollow);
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
        int tint = BlossomRenderer.argb(0xffffff, alpha);
        if (progress >= .999f) {
            glyph(c, x, y, rot, scale, tint, gradient.shader, false, null);
            return;
        }
        float center = widths.charWidth(c) * bake * .5f;
        if (fading) {
            // 退场时唱词时间通常冻结，位移、旋转和透明度仍逐帧改变。只借用完全相同的局部着色器。
            int slot = ((hash * 31 + Float.floatToIntBits(radius)) * 0x9E3779B9) >>> 25;
            Reveal entry = REVEALS[slot];
            if (entry == null || entry.color != gradient || entry.center != center || entry.radius != radius) {
                Shader shader = reveal(gradient.shader, center, size, radius);
                if (entry != null) entry.shader.close();
                REVEALS[slot] = entry = new Reveal(gradient, center, radius, shader);
            }
            glyph(c, x, y, rot, scale, tint, entry.shader, false, null);
        } else {
            try (Shader bloom = reveal(gradient.shader, center, size, radius)) {
                glyph(c, x, y, rot, scale, tint, bloom, false, null);
            }
        }
    }

    private static Shader reveal(Shader color, float center, float size, float radius) {
        try (Shader mask = Shader.makeRadialGradient(center, size * .55f, radius,
                new int[]{-1,-1,0x00ffffff}, new float[]{0, .66f, 1})) {
            return Shader.makeBlend(BlendMode.MODULATE, color, mask);
        }
    }
}

package com.muoniumplayer.core.lyrics3d;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.Rect;

import java.lang.ref.WeakReference;

/**
 * 绘光拖尾画布：同一套四层描边、圆头圆接、沿程渐变和 2× 超采样。
 * CPU 路径直接光栅化；支持同步提交的 GPU 宿主借用整行数值，其他宿主沿用 Picture 回放。
 * 只在飞行窗口内工作，所有方法由渲染线程串行调用。
 */
public final class HuiguangTrailCanvas {

    private HuiguangTrailCanvas() {
    }

    private static Bitmap bitmap;
    private static Canvas bitmapCanvas;
    private static Canvas canvas;
    private static PictureRecorder recorder;
    private static boolean recording;
    private static boolean rasterReady;
    private static int bitmapWidth, bitmapHeight;
    private static int width, height;
    private static float planeW, planeH;
    private static float offX, offY;
    private static final float SS = 2f;
    private static final float OUTER_STROKE = 0.62f;
    private static float left, top, right, bottom;
    private static WeakReference<Picture> lastPicture;
    private static Strokes strokes;

    /** 同步借用的单行轨迹。原始笔画全部保留，GPU 可见索引不参与 Skia 的绘制或回退。 */
    public static final class Strokes implements WorldLyricsRenderer.CanvasDraw {
        private static final int LIMIT = 64;
        private final float[][] paths = new float[LIMIT][];
        private final int[] colors = new int[LIMIT];
        private final int[] visible = new int[LIMIT];
        private final int[] bounds = new int[LIMIT * 4];
        private int count, total;
        private int pixels;

        private Strokes() {}

        private void reset() {
            count = total = pixels = 0;
        }

        public int count() { return count; }
        public int argb(int index) { return colors[visible[index]]; }
        public float[] points(int index) { return paths[visible[index]]; }
        public int left(int index) { return bounds[index * 4]; }
        public int top(int index) { return bounds[index * 4 + 1]; }
        public int right(int index) { return bounds[index * 4 + 2]; }
        public int bottom(int index) { return bounds[index * 4 + 3]; }

        private void record(float[] xy, int rgb, float alpha, float fontPx,
                            float x0, float y0, float x1, float y1) {
            if (total == LIMIT || xy.length != TRACK.length || fontPx != 10f) {
                count = -1;
                return;
            }
            int path = total++;
            if (paths[path] == null) paths[path] = new float[xy.length];
            if (paths[path] != xy) System.arraycopy(xy, 0, paths[path], 0, xy.length);
            colors[path] = ((int) (Math.min(1f, alpha) * 255f) << 24) | (rgb & 0xffffff);
            if (count < 0) return;
            // Keep the general Skia stroker for unusual widths, invalid samples or
            // excessive fragment work. Never truncate a path or a partially filled batch.
            // Coincident endpoints select the solid, white-core brush in drawStroke.
            // That distinct brush always goes through Skia, including closed loops.
            if (xy.length != 42 || SS != 2f
                    || (Math.abs(xy[40] - xy[0]) < .01f && Math.abs(xy[41] - xy[1]) < .01f)
                    || !(x1 - x0 < 1600 && y1 - y0 < 1600)
                    || !Float.isFinite(x0 + y0 + x1 + y1)) {
                count = -1;
                return;
            }
            int i = count * 4;
            bounds[i] = Math.max(0, (int) Math.floor(x0 - 7));
            bounds[i + 1] = Math.max(0, (int) Math.floor(y0 - 7));
            bounds[i + 2] = Math.min(width, (int) Math.ceil(x1 + 7));
            bounds[i + 3] = Math.min(height, (int) Math.ceil(y1 + 7));
            if (bounds[i + 2] <= bounds[i] || bounds[i + 3] <= bounds[i + 1]) return;
            pixels += (bounds[i + 2] - bounds[i]) * (bounds[i + 3] - bounds[i + 1]);
            if (pixels > 1_048_576) {
                count = -1;
                return;
            }
            visible[count++] = path;
        }

        /** 与普通 Picture 录制使用同一个 Skia 笔刷。闭合曲线和超出分块像素预算的行也完整绘制。 */
        @Override public InkBounds draw(Canvas target) {
            if (this != strokes) throw new IllegalStateException("Expired trail batch");
            for (int i = 0; i < total; i++) {
                prepareBrush();
                drawStroke(target, stroke, builder, paths[i], colors[i], WorldLyricsState.LYRIC_SIZE, COLORS);
            }
            return currentBounds();
        }

        public InkBounds inkBounds() { return currentBounds(); }

        /** 只有同步提交被拒绝时才创建完整 Picture，不重新计算运动或渐变端点。 */
        Picture fallbackPicture() {
            if (this != strokes) throw new IllegalStateException("Expired trail batch");
            if (recorder == null) recorder = new PictureRecorder();
            canvas = recorder.beginRecording(Rect.makeWH(width, height));
            recording = true;
            try {
                draw(canvas);
                return finishRecording();
            } finally {
                if (recording) abandonRecording();
            }
        }
    }

    /** 渲染线程暂存的稀疏网格。首个 vec4 为原点、分块边长的指数和列数。
     * 每笔 14 个 vec4，依次为 21 点、颜色、四层透明度和裁剪范围。 */
    public static final class TileGrid {
        public static final int STRIDE = 14 * 4;
        public static final int MAX_TILES = 2048;
        public static final int PATH_FLOATS = 4 + Strokes.LIMIT * STRIDE;
        private final float[] paths = new float[PATH_FLOATS];
        private final int[] masks = new int[2 * MAX_TILES];
        private int left, top, right, bottom;
        private int pathLength, maskLength;

        public int left() { return left; }
        public int top() { return top; }
        public int width() { return right - left; }
        public int height() { return bottom - top; }

        /** 仅上传有效前缀。掩码按 uvec4 补全，着色器只访问实际网格。 */
        public void writePaths(java.nio.FloatBuffer out) { out.put(paths, 0, pathLength); }
        public void writeMasks(java.nio.IntBuffer out) { out.put(masks, 0, maskLength); }

        /** 单个空分块，仅在窗口预热时绑定实际管线，不读写任何歌词笔画。 */
        public void emptyTile() {
            left = top = 0;
            right = bottom = 1;
            paths[0] = paths[1] = paths[2] = 0;
            paths[3] = 1;
            pathLength = maskLength = 4;
            java.util.Arrays.fill(masks, 0, 4, 0);
        }

        /** 在同一行上使用 32 或 64 位掩码，每一位都对应原始混合次序中的一笔。 */
        public boolean pack(Strokes strokes, boolean wide) {
            int count = strokes.count();
            if (count <= 0 || count > (wide ? 64 : 32)) return false;
            int words = wide ? 2 : 1;
            pathLength = 4 + count * STRIDE;
            left = top = Integer.MAX_VALUE;
            right = bottom = 0;
            for (int i = 0; i < count; i++) {
                left = Math.min(left, strokes.left(i));
                top = Math.min(top, strokes.top(i));
                right = Math.max(right, strokes.right(i));
                bottom = Math.max(bottom, strokes.bottom(i));
            }
            int shift = 3, columns, size;
            while (true) {
                columns = ((right - left - 1) >> shift) + 1;
                size = columns * (((bottom - top - 1) >> shift) + 1);
                if (size <= MAX_TILES) break;
                shift++;
            }
            maskLength = (size * words + 3) & ~3;
            java.util.Arrays.fill(masks, 0, maskLength, 0);
            paths[0] = left;
            paths[1] = top;
            paths[2] = shift;
            paths[3] = columns;
            for (int i = 0; i < count; i++) {
                int base = 4 + i * STRIDE;
                float[] xy = strokes.points(i);
                System.arraycopy(xy, 0, paths, base, 42);
                int argb = strokes.argb(i), a = argb >>> 24;
                paths[base + 44] = (argb >> 16 & 255) / 255f;
                paths[base + 45] = (argb >> 8 & 255) / 255f;
                paths[base + 46] = (argb & 255) / 255f;
                paths[base + 47] = a / 255f;
                // 保留各自原有的透明度运算顺序。GL 实例路径会在 CPU 端乘入笔画强度。
                float scale = paths[base + 47] / 255f;
                int outer = (int) (a * .30f), inner = (int) (a * .85f), core = (int) (a * .95f);
                paths[base + 48] = paths[base + 49] = wide ? outer / 255f : outer * scale;
                paths[base + 50] = wide ? inner / 255f : inner * scale;
                paths[base + 51] = wide ? core / 255f : core * scale;
                paths[base + 52] = strokes.left(i);
                paths[base + 53] = strokes.top(i);
                paths[base + 54] = strokes.right(i);
                paths[base + 55] = strokes.bottom(i);
                // 相邻五段组共用端点，最外层圆头与抗锯齿最多需要 6.91 个像素。
                for (int p = 0; p < 40; p += 10) {
                    float x0 = xy[p], x1 = x0, y0 = xy[p + 1], y1 = y0;
                    for (int j = p + 2; j <= p + 10; j += 2) {
                        x0 = Math.min(x0, xy[j]);
                        y0 = Math.min(y0, xy[j + 1]);
                        x1 = Math.max(x1, xy[j]);
                        y1 = Math.max(y1, xy[j + 1]);
                    }
                    int xMin = Math.max(0, ((int) Math.floor(x0 - 7) - left) >> shift);
                    int yMin = Math.max(0, ((int) Math.floor(y0 - 7) - top) >> shift);
                    int xMax = (Math.min(right, (int) Math.ceil(x1 + 7)) - left - 1) >> shift;
                    int yMax = (Math.min(bottom, (int) Math.ceil(y1 + 7)) - top - 1) >> shift;
                    for (int y = yMin; y <= yMax; y++) {
                        int row = y * columns;
                        for (int x = xMin; x <= xMax; x++)
                            masks[words * (row + x) + (i >>> 5)] |= 1 << (i & 31);
                    }
                }
            }
            return true;
        }
    }

    /** 只有已知整行都能容纳的标准笔画才进入批次。长行从第一笔起就用普通录制。 */
    static Strokes beginStrokes(float w, float h, float x, float y, int maximum) {
        if (maximum < 1 || maximum > Strokes.LIMIT || WorldLyricsState.LYRIC_SIZE != 10f
                || !setBounds(w, h, x, y)) return null;
        abandonRecording();
        rasterReady = false;
        if (strokes == null) strokes = new Strokes();
        strokes.reset();
        return strokes;
    }

    public static Strokes strokes(Picture picture, int w, int h) {
        return strokes != null && strokes.count > 0 && lastPicture != null && picture == lastPicture.get()
                && w == width && h == height ? strokes : null;
    }
    private static final int MIN_SAVED_PIXELS = 128 * 1024;

    /** 录制坐标中的保守像素范围。批量提交只保留整数边界，不持有 Picture。 */
    public record InkBounds(int x, int y, int width, int height) {}

    public static InkBounds inkBounds(Picture picture, int w, int h) {
        if (picture == null) return null;
        if (lastPicture == null || picture != lastPicture.get()) return BlossomCanvas.inkBounds(picture, w, h);
        if (w != width || h != height) return null;
        return currentBounds();
    }

    private static InkBounds currentBounds() {
        if (!(left < right && top < bottom)) return null;
        int x = Math.max(0, (int) Math.floor(left));
        int y = Math.max(0, (int) Math.floor(top));
        int r = Math.min(width, (int) Math.ceil(right));
        int b = Math.min(height, (int) Math.ceil(bottom));
        // 小图或密集笔画不值得为局部转换多做一次清屏。
        int area = (r - x) * (b - y);
        if (r <= x || b <= y || area > width * height / 2 || width * height - area < MIN_SAVED_PIXELS) return null;
        return new InkBounds(x, y, r - x, b - y);
    }

    /** CPU 光栅化入口；位图尺寸和本次命令录制尺寸独立记账。 */
    public static boolean begin(float w, float h, float x, float y) {
        if (!setBounds(w, h, x, y)) return false;
        abandonRecording();
        if (!ensureBitmap()) return false;
        canvas = bitmapCanvas;
        canvas.clear(0x00000000);
        rasterReady = true;
        return true;
    }

    /** 只录制路径，不光栅化、不读取像素；结束后宿主持有返回的 Picture。 */
    public static boolean beginRecording(float w, float h, float x, float y) {
        if (!setBounds(w, h, x, y)) return false;
        abandonRecording();
        try {
            if (recorder == null) recorder = new PictureRecorder();
            canvas = recorder.beginRecording(Rect.makeWH(width, height));
            if (strokes == null) strokes = new Strokes();
            strokes.reset();
            recording = true;
            rasterReady = false;
            // GPU replay 和 CPU rasterize 都在回放前清空目标，命令中无需再清一次。
            return true;
        } catch (Throwable failure) {
            abandonRecording();
            return false;
        }
    }

    public static Picture finishRecording() {
        if (!recording || recorder == null) return null;
        try {
            Picture picture = recorder.finishRecordingAsPicture();
            lastPicture = new WeakReference<>(picture);
            return picture;
        } finally {
            recording = false;
            canvas = null;
        }
    }

    /** GPU 失败后的同帧回退；重放原命令，轨迹和 alpha 不再计算第二次。 */
    public static boolean rasterize(Picture picture) {
        if (picture == null || recording || !ensureBitmap()) return false;
        bitmapCanvas.clear(0x00000000);
        bitmapCanvas.drawPicture(picture);
        if (lastPicture == null || picture != lastPicture.get()) {
            left = top = 0;
            right = width;
            bottom = height;
        }
        rasterReady = true;
        return true;
    }

    private static boolean setBounds(float w, float h, float x, float y) {
        if (!Float.isFinite(w) || !Float.isFinite(h) || !Float.isFinite(x) || !Float.isFinite(y)
                || w <= 0f || h <= 0f || w * SS > 1600f || h * SS > 1600f) return false;
        width = Math.max(8, (int) Math.ceil(w * SS));
        height = Math.max(8, (int) Math.ceil(h * SS));
        planeW = w;
        planeH = h;
        offX = x;
        offY = y;
        left = top = Float.POSITIVE_INFINITY;
        right = bottom = Float.NEGATIVE_INFINITY;
        return true;
    }

    private static boolean ensureBitmap() {
        if (width <= 0 || height <= 0) return false;
        if (bitmap != null && bitmapWidth == width && bitmapHeight == height) return true;
        closeBitmap();
        Bitmap made = new Bitmap();
        try {
            if (!made.allocPixels(ImageInfo.makeN32Premul(width, height))) {
                made.close();
                return false;
            }
            bitmapCanvas = new Canvas(made);
            bitmap = made;
            bitmapWidth = width;
            bitmapHeight = height;
            return true;
        } catch (Throwable failure) {
            made.close();
            bitmapCanvas = null;
            return false;
        }
    }

    private static void abandonRecording() {
        lastPicture = null;
        if (recording && recorder != null) {
            recorder.close();
            recorder = null;
        }
        recording = false;
        canvas = null;
    }

    public static float offX() {
        return offX;
    }

    public static float offY() {
        return offY;
    }

    public static float planeW() {
        return planeW;
    }

    public static float planeH() {
        return planeH;
    }

    public static float superSample() {
        return SS;
    }

    private static Paint stroke;
    private static PathBuilder builder;
    private static final float[] TRACK = new float[(HuiguangMotion.TRACK_SAMPLES + 1) * 2];
    private static final int[] COLORS = {0, 0};
    private static final float[] STOPS = {0f, 1f};

    private static Paint strokePaint() {
        return new Paint().setAntiAlias(true).setMode(PaintMode.STROKE)
                .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND);
    }

    /** Isolated recording for the first gradient and stroke programs. Do not disturb a live slot. */
    public static Picture prepareStroke() {
        try (var recording = new PictureRecorder(); var paint = strokePaint(); var path = new PathBuilder()) {
            Canvas target = recording.beginRecording(Rect.makeWH(64, 64));
            drawStroke(target, paint, path, new float[]{8, 36, 17, 14, 36, 27, 55, 48},
                    0x9980C0FF, 10f, new int[2]);
            return recording.finishRecordingAsPicture();
        }
    }

    /** 21 点轨迹的一笔四层描边；GPU 和 CPU 不分叉绘制参数。 */
    public static void strokeTrail(float[] xs, float[] ys, int count,
                                   int rgb, float alpha, float fontPx) {
        if (canvas == null || count < 2 || alpha <= 0.01f) return;
        prepareBrush();
        float[] points = count * 2 == TRACK.length ? TRACK : new float[count * 2];
        transform(xs, ys, count, rgb, alpha, fontPx, points, recording, 0, 0);
        int argb = (int) (Math.min(1f, alpha) * 255f) << 24 | rgb & 0xffffff;
        drawStroke(canvas, stroke, builder, points, argb, fontPx, COLORS);
    }

    private static void prepareBrush() {
        if (stroke == null) stroke = strokePaint();
        if (builder == null) builder = new PathBuilder();
        else builder.reset();
    }

    static void appendStroke(float[] xs, float[] ys, float dx, float dy, int rgb, float alpha) {
        if (alpha <= .01f) return;
        int index = strokes.total;
        if (index >= Strokes.LIMIT) throw new IllegalStateException("Too many strokes in one trail batch");
        float[] points = strokes.paths[index];
        if (points == null) strokes.paths[index] = points = new float[TRACK.length];
        transform(xs, ys, TRACK.length / 2, rgb, alpha, WorldLyricsState.LYRIC_SIZE, points, true, dx, dy);
    }

    private static void transform(float[] xs, float[] ys, int count, int rgb, float alpha, float fontPx,
                                  float[] points, boolean collect, float dx, float dy) {
        boolean measure = collect || width * height >= MIN_SAVED_PIXELS;
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            float cx = (xs[i] + dx - offX) * SS;
            float cy = (ys[i] + dy - offY) * SS;
            points[2 * i] = cx;
            points[2 * i + 1] = cy;
            if (measure) {
                minX = Math.min(minX, cx);
                minY = Math.min(minY, cy);
                maxX = Math.max(maxX, cx);
                maxY = Math.max(maxY, cy);
            }
        }
        if (measure) {
            // 折线的圆接、圆头最多伸出半个外描边宽度，再留 2 个物理像素给 AA。
            float pad = fontPx * OUTER_STROKE * SS * .5f + 2f;
            left = Math.min(left, minX - pad);
            top = Math.min(top, minY - pad);
            right = Math.max(right, maxX + pad);
            bottom = Math.max(bottom, maxY + pad);
        }
        if (collect) strokes.record(points, rgb, alpha, fontPx, minX, minY, maxX, maxY);
    }

    private static void drawStroke(Canvas canvas, Paint stroke, PathBuilder builder, float[] points,
                                   int argb, float fontPx, int[] colors) {
        float tailX = points[0], tailY = points[1];
        float headX = points[points.length - 2], headY = points[points.length - 1];
        boolean flat = Math.abs(headX - tailX) < 0.01f && Math.abs(headY - tailY) < 0.01f;
        int ai = argb >>> 24;
        int rgb = argb & 0xffffff;
        colors[1] = argb;
        try (Shader grad = flat ? null : Shader.makeLinearGradient(tailX, tailY, headX, headY, colors, STOPS);
             Path path = builder.addPolygon(points, false).snapshot()) {
            stroke.setShader(grad);
            stroke.setColor(((int) (ai * 0.30f) << 24) | rgb);
            stroke.setStrokeWidth(fontPx * OUTER_STROKE * SS);
            canvas.drawPath(path, stroke);
            stroke.setStrokeWidth(fontPx * 0.40f * SS);
            canvas.drawPath(path, stroke);
            stroke.setColor(((int) (ai * 0.85f) << 24) | rgb);
            stroke.setStrokeWidth(fontPx * 0.26f * SS);
            canvas.drawPath(path, stroke);
            stroke.setColor(((int) (ai * 0.95f) << 24) | 0xFFFFFF);
            stroke.setStrokeWidth(fontPx * 0.09f * SS);
            canvas.drawPath(path, stroke);
        } finally {
            stroke.setShader(null);
        }
    }

    /** CPU 回退的直通 ARGB，数组尺寸始终恰好为实际画布。 */
    public static int[] readPixelsArgb() {
        return readPixels(false);
    }

    /** CPU 回退的直通 ABGR，与 NativeImage 的 RGBA 内存序一致。 */
    public static int[] readPixelsAbgr() {
        return readPixels(true);
    }

    private static int[] readPixels(boolean abgr) {
        if (!rasterReady || bitmap == null || recording || bitmapWidth != width || bitmapHeight != height) return null;
        try {
            if (width * height >= MIN_SAVED_PIXELS && left < right && top < bottom) {
                return LyricBitmap.straight(bitmap, width, height, abgr,
                        Math.max(0, (int) Math.floor(left)), Math.max(0, (int) Math.floor(top)),
                        Math.min(width, (int) Math.ceil(right)), Math.min(height, (int) Math.ceil(bottom)));
            }
            return LyricBitmap.straight(bitmap, width, height, abgr, 0, 0, width, height);
        } catch (Throwable failure) {
            return null;
        }
    }

    public static int canvasWidth() {
        return width;
    }

    public static int canvasHeight() {
        return height;
    }

    private static void closeBitmap() {
        if (bitmapCanvas != null) bitmapCanvas.close();
        if (bitmap != null) bitmap.close();
        bitmapCanvas = null;
        bitmap = null;
        bitmapWidth = bitmapHeight = 0;
        rasterReady = false;
    }

    public static void close() {
        abandonRecording();
        if (recorder != null) recorder.close();
        recorder = null;
        if (builder != null) builder.close();
        builder = null;
        if (stroke != null) stroke.close();
        stroke = null;
        closeBitmap();
        strokes = null;
        width = height = 0;
    }
}

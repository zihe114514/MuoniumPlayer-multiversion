package com.muoniumplayer.compat.d3d12;

import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.FilterTileMode;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Matrix33;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.RuntimeEffect;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.Point;

/** Camera-relative quads from LyricPresentRenderer. Only used for the final on-top pass. */
public final class DxLyrics implements AutoCloseable {
    private static final int BATCH = 128;
    private static final int[] ORDER = {0, 1, 2, 0, 2, 3};

    /** Native Skia uses the array lengths. All buffers have an exact, bounded vertex count. */
    private static final class Mesh {
        final float[] xy, uv;
        final int[] colors;
        final short[] indices;

        Mesh(int quads) {
            xy = new float[quads * 8];
            uv = new float[quads * 8];
            colors = new int[quads * 4];
            indices = new short[quads * 6];
            for (int i = 0, k = 0; i < quads; i++)
                for (int vertex : ORDER) indices[k++] = (short)(i * 4 + vertex);
        }

        void submit(Canvas canvas, Paint paint) {
            // Same ABI as Canvas.drawTriangles and the fluid mesh. Skia copies the spans synchronously.
            try {
                Canvas._nDrawVertices(canvas._ptr, 0, xy, colors, uv, indices, BlendMode.MODULATE.ordinal(), paint._ptr);
            } finally {
                java.lang.ref.Reference.reachabilityFence(paint);
                java.lang.ref.Reference.reachabilityFence(canvas);
            }
        }
    }

    private final Mesh[] meshes = new Mesh[BATCH + 1];
    private final float[] projected = new float[BATCH * 8];
    private float a, b, c;
    private boolean tilted;
    private static final Point[] TRIANGLE = {new Point(0, 0), new Point(1, 0), new Point(0, 1)};
    // GL pages store straight alpha. Multiply after bilinear filtering, just as SRC_ALPHA does.
    private final RuntimeEffect effect = RuntimeEffect.makeForShader("""
            uniform shader page;
            half4 main(float2 uv) {
                half4 pixel = page.eval(uv);
                return half4(pixel.rgb * pixel.a, pixel.a);
            }
            """);
    // A page and its alternating light/ink runs, or two adjacent pages, share one draw.
    // Encode page and blend with the signs of the texture coordinates. Adding an atlas-sized
    // offset would reduce subtexel precision, particularly for small masks on overlapping quads.
    // On an opaque target SRC_OVER with zero source alpha adds RGB exactly like PLUS.
    private static final String PAGES = """
            uniform shader p0;
            uniform shader p1;
            half4 main(float2 st) {
                float2 texel = abs(st);
                half4 pixel;
                if (st.y < 0.0) pixel = p1.eval(texel);
                else pixel = p0.eval(texel);
                return half4(pixel.rgb * pixel.a, st.x < 0.0 ? 0.0 : pixel.a);
            }
            """;
    private RuntimeEffect pagesEffect;
    private final Image[] pages = new Image[2];
    // Only the paint retains native shader references. The page owner calls forget before release.
    private Image primary, secondary;
    private int pageWidth, pageHeight;
    private boolean mixed;
    private BlendMode blend;
    private final Matrix33 planeTransform = new Matrix33(1, 0, 0, 0, 1, 0, 0, 0, 1);
    private final Matrix33 triangleTransform = new Matrix33(1, 0, 0, 0, 1, 0, 0, 0, 1);
    private float[] pageCoords = new float[0];
    private final Data empty = Data.makeEmpty();
    private final Paint paint = new Paint().setAntiAlias(false);
    private final float[] x = new float[4], y = new float[4], w = new float[4];
    private final Point[] coords = new Point[4], triangleUv = new Point[3];
    private final int[] triangleColors = new int[3];

    public static boolean project(float[] m, float[] v, int start, int width, int height,
                                  float[] xs, float[] ys, float[] ws) {
        for (int i = 0; i < 4; i++) {
            int j = start + i * 9;
            float px = v[j], py = v[j + 1], pz = v[j + 2];
            float cx = m[0]*px + m[4]*py + m[8]*pz + m[12];
            float cy = m[1]*px + m[5]*py + m[9]*pz + m[13];
            float cz = m[2]*px + m[6]*py + m[10]*pz + m[14];
            float cw = m[3]*px + m[7]*py + m[11]*pz + m[15];
            // Leave near/far plane crossings to the original clipper. Never divide by an invalid W.
            if (!(cw > 1e-6f) || !Float.isFinite(cw) || !Float.isFinite(cx) || !Float.isFinite(cy)
                    || !(cz >= -cw && cz <= cw)) return false;
            xs[i] = (cx + cw) * (0.5f * width);
            ys[i] = (cw - cy) * (0.5f * height);
            ws[i] = cw;
        }
        return true;
    }

    private static int argb(float[] v, int j) {
        return (Math.round(255 * v[j + 6]) << 24) | (Math.round(255 * v[j + 3]) << 16)
                | (Math.round(255 * v[j + 4]) << 8) | Math.round(255 * v[j + 5]);
    }

    public boolean segment(Canvas canvas, Image page, float[] matrix, int width, int height,
                           float[] v, int start, int count, boolean glow) {
        bind(page, null, false, glow ? BlendMode.PLUS : BlendMode.SRC_OVER);
        return mesh(canvas, matrix, width, height, v, start, count, pageWidth, pageHeight);
    }

    private void bind(Image first, Image second, boolean combined, BlendMode next) {
        if (primary != first || secondary != second || mixed != combined) {
            try (Shader s0 = first.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null);
                 Shader s1 = second == null ? null :
                         second.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null);
                 Shader shader = combined ? pagesEffect.makeShader(empty, new Shader[]{s0, s1 == null ? s0 : s1})
                         : effect.makeShader(empty, new Shader[]{s0})) {
                pageWidth = first.getWidth();
                pageHeight = first.getHeight();
                paint.setShader(shader);
                primary = first;
                secondary = second;
                mixed = combined;
            }
        }
        if (blend != next) {
            paint.setBlendMode(next);
            blend = next;
        }
    }

    void forget(Image page) {
        if (primary == page || secondary == page) {
            paint.setShader(null);
            primary = secondary = null;
        }
    }

    /** Batches only contiguous, fully accounted segments on the GL window's opaque copy. */
    boolean opaque(Canvas canvas, float[] v, float[] matrix, int width, int height,
                   int count, int[] starts, int[] sizes, boolean[] additive,
                   java.util.function.IntFunction<Image> resolve) {
        if (pagesEffect == null) pagesEffect = RuntimeEffect.makeForShader(PAGES);
        int length = v.length / 36 * 8;
        if (pageCoords.length < length) pageCoords = new float[length];
        try {
            for (int i = 0; i < count;) {
                int begin = starts[i], end = begin, used = 0;
                while (i < count && starts[i] == end) {
                    Image image = resolve.apply(i);
                    if (image == null) return false;
                    int slot = 0;
                    while (slot < used && pages[slot] != image) ++slot;
                    if (slot == pages.length) break;
                    int w = image.getWidth(), h = image.getHeight();
                    if (!coordinates(v, end, sizes[i], w, h, slot, additive[i])) {
                        if (end != begin) break;
                        if (!segment(canvas, image, matrix, width, height, v, end, sizes[i], additive[i])) return false;
                        i++;
                        break;
                    }
                    if (slot == used) pages[used++] = image;
                    end += sizes[i++];
                }
                if (end > begin && !submitPages(canvas, matrix, width, height, v, begin, end - begin, used))
                    return false;
            }
            return true;
        } finally {
            java.util.Arrays.fill(pages, null);
        }
    }

    private boolean coordinates(float[] v, int start, int count, int w, int h, int page, boolean glow) {
        int out = start * 8;
        for (int i = start * 36 + 7, end = (start + count) * 36; i < end; i += 9) {
            float u = v[i], t = v[i+1];
            if (!(u >= 0 && u <= 1 && t >= 0 && t <= 1)) return false;
            // Keep zero edges in the first texel's clamp footprint, with a nonzero tag.
            float x = u*w, y = t*h;
            pageCoords[out++] = glow ? -Math.max(1e-12f, x) : x;
            pageCoords[out++] = page == 0 ? y : -Math.max(1e-12f, y);
        }
        return true;
    }

    private boolean submitPages(Canvas canvas, float[] matrix, int width, int height, float[] v,
                                int start, int count, int used) {
        bind(pages[0], used == 1 ? null : pages[1], true, BlendMode.SRC_OVER);
        return mesh(canvas, matrix, width, height, v, start, count, 0, 0);
    }

    private boolean mesh(Canvas canvas, float[] matrix, int width, int height,
                         float[] v, int start, int count, int pw, int ph) {
        int run = start;
        for (int n = start; n < start + count; n++) {
            int offset = n * 36;
            if (!project(matrix, v, offset, width, height, x, y, w)) return false;
            boolean flat = w[0] == w[1] && w[0] == w[2] && w[0] == w[3];
            if (n > run && (n - run == BATCH || flat == tilted || tilted && !onPlane())) {
                flush(canvas, v, run, n - run, pw, ph);
                run = n;
            }
            if (n == run) {
                tilted = !flat;
                if (tilted && !plane()) {
                    // Non-planar or nearly edge-on geometry retains the per-triangle mapping.
                    for (int k = 0; k < 4; k++) {
                        int j = offset + k * 9;
                        int uv = n * 8 + k * 2;
                        coords[k] = pw == 0 ? new Point(pageCoords[uv], pageCoords[uv + 1])
                                : new Point(v[j + 7] * pw, v[j + 8] * ph);
                    }
                    int color = argb(v, offset);
                    perspective(canvas, 1, 2, color);
                    perspective(canvas, 2, 3, color);
                    run++;
                    continue;
                }
            }
            int at = (n - run) * 8;
            for (int k = 0; k < 4; k++) {
                projected[at++] = flat ? x[k] / w[k] : x[k];
                projected[at++] = flat ? y[k] / w[k] : y[k];
            }
        }
        if (start + count > run) flush(canvas, v, run, start + count - run, pw, ph);
        return true;
    }

    // Homogeneous screen coordinates of a billboard satisfy W = aX + bY + c.
    // Derive the mapping from three corners, then validate the fourth and every later quad.
    private boolean plane() {
        double dx = (double)x[1] - x[0], dy = (double)y[1] - y[0], dw = (double)w[1] - w[0];
        double ex = (double)x[2] - x[0], ey = (double)y[2] - y[0], ew = (double)w[2] - w[0];
        double det = dx * ey - dy * ex;
        if (!(Math.abs(det) > 1e-9)) return false;
        a = (float)((dw * ey - dy * ew) / det);
        b = (float)((dx * ew - dw * ex) / det);
        c = (float)(w[0] - (double)a * x[0] - (double)b * y[0]);
        return c > 1e-6f && Float.isFinite(c) && onPlane();
    }

    private boolean onPlane() {
        for (int i = 0; i < 4; ++i) {
            float predicted = a * x[i] + b * y[i] + c;
            // Bound both perspective interpolation error and screen-space drift (<1/1024 px).
            float error = Math.abs(predicted - w[i]);
            if (!(predicted > 0 && error <= w[i] * 1e-6f
                    && error * Math.max(Math.abs(x[i]), Math.abs(y[i])) <= w[i] * predicted / 1024f)) return false;
        }
        return true;
    }

    private void flush(Canvas canvas, float[] v, int start, int count, int width, int height) {
        Mesh mesh = meshes[count];
        if (mesh == null) meshes[count] = mesh = new Mesh(count);
        System.arraycopy(projected, 0, mesh.xy, 0, count * 8);
        for (int i = 0, p = 0, k = 0; i < count; ++i) {
            int j = (start + i) * 36;
            int color = argb(v, j);
            for (int corner = 0; corner < 4; corner++, j += 9) {
                mesh.colors[k++] = color;
                if (width != 0) {
                    mesh.uv[p++] = v[j + 7] * width;
                    mesh.uv[p++] = v[j + 8] * height;
                }
            }
        }
        if (width == 0) System.arraycopy(pageCoords, start * 8, mesh.uv, 0, count * 8);
        if (!tilted) {
            mesh.submit(canvas, paint);
            return;
        }
        int save = canvas.save();
        try {
            // Skija copies the nine entries during concat, including on a recording canvas.
            float[] m = planeTransform.getMat();
            m[6] = a;
            m[7] = b;
            m[8] = c;
            canvas.concat(planeTransform);
            mesh.submit(canvas, paint);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    private void perspective(Canvas canvas, int a, int b, int color) {
        int save = canvas.save();
        try {
            float[] m = triangleTransform.getMat();
            m[0] = x[a] - x[0]; m[1] = x[b] - x[0]; m[2] = x[0];
            m[3] = y[a] - y[0]; m[4] = y[b] - y[0]; m[5] = y[0];
            m[6] = w[a] - w[0]; m[7] = w[b] - w[0]; m[8] = w[0];
            canvas.concat(triangleTransform);
            triangleUv[0] = coords[0];
            triangleUv[1] = coords[a];
            triangleUv[2] = coords[b];
            java.util.Arrays.fill(triangleColors, color);
            canvas.drawTriangles(TRIANGLE, triangleColors, triangleUv, null, BlendMode.MODULATE, paint);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    @Override public void close() {
        paint.close();
        primary = secondary = null;
        if (pagesEffect != null) pagesEffect.close();
        empty.close();
        effect.close();
    }
}

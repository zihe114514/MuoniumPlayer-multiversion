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
    private static final int[] ORDER = {0, 1, 2, 0, 2, 3};
    private static final Point[] TRIANGLE = {new Point(0, 0), new Point(1, 0), new Point(0, 1)};
    // GL pages store straight alpha. Multiply after bilinear filtering, just as SRC_ALPHA does.
    private final RuntimeEffect effect = RuntimeEffect.makeForShader("""
            uniform shader page;
            half4 main(float2 uv) {
                half4 pixel = page.eval(uv);
                return half4(pixel.rgb * pixel.a, pixel.a);
            }
            """);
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
        try (Shader source = page.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null);
             Shader shader = effect.makeShader(empty, new Shader[]{source})) {
            paint.setShader(shader).setBlendMode(glow ? BlendMode.PLUS : BlendMode.SRC_OVER);
            Point[] pos = new Point[count * 6], uv = new Point[count * 6];
            int[] colors = new int[count * 6];
            int used = 0;
            for (int n = start; n < start + count; n++) {
                int offset = n * 36;
                if (!project(matrix, v, offset, width, height, x, y, w)) return false;
                int color = argb(v, offset);
                for (int k = 0; k < 4; k++) {
                    int j = offset + k * 9;
                    coords[k] = new Point(v[j + 7] * page.getWidth(), v[j + 8] * page.getHeight());
                }
                if (w[0] == w[1] && w[0] == w[2] && w[0] == w[3]) {
                    for (int index : ORDER) {
                        pos[used] = new Point(x[index] / w[index], y[index] / w[index]);
                        uv[used] = coords[index];
                        colors[used++] = color;
                    }
                } else {
                    // Preserve order on a texture page mixing affine and perspective triangles.
                    if (used != 0) {
                        triangles(canvas, pos, colors, uv, used);
                        used = 0;
                    }
                    perspective(canvas, 1, 2, color);
                    perspective(canvas, 2, 3, color);
                }
            }
            if (used != 0) triangles(canvas, pos, colors, uv, used);
            return true;
        } finally {
            paint.setShader(null);
        }
    }

    private void triangles(Canvas canvas, Point[] pos, int[] colors, Point[] uv, int used) {
        if (used < pos.length) {
            pos = java.util.Arrays.copyOf(pos, used);
            colors = java.util.Arrays.copyOf(colors, used);
            uv = java.util.Arrays.copyOf(uv, used);
        }
        canvas.drawTriangles(pos, colors, uv, null, BlendMode.MODULATE, paint);
    }

    private void perspective(Canvas canvas, int a, int b, int color) {
        int save = canvas.save();
        try {
            canvas.concat(new Matrix33(x[a]-x[0], x[b]-x[0], x[0],
                    y[a]-y[0], y[b]-y[0], y[0], w[a]-w[0], w[b]-w[0], w[0]));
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
        empty.close();
        effect.close();
    }
}

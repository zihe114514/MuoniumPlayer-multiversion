package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import io.github.humbleui.skija.Picture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;

/** Four round strokes in one pass per flight. Only the current 21-point, 2x recording
 * can take this path. Other pictures use the original Skia replay. */
final class GlTrailStrokes {
    private GlTrailStrokes() {}

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("muonium.lyrics3d.directTrails"));
    // 每笔 18 个 vec4，含 21 点、四个分段范围、四层透明度、颜色、表面高度和裁剪矩形。
    private static final int BATCH = 8;
    private static final int STRIDE = 18 * 4;
    private static final String VERTEX = """
        #version 150
        uniform vec4 paths[144];
        flat out int pathBase;
        void main() {
            pathBase = gl_InstanceID * 18;
            vec4 bounds = paths[pathBase + 17];
            gl_Position = vec4(gl_VertexID < 2 ? bounds.x : bounds.z,
                               (gl_VertexID & 1) == 0 ? bounds.y : bounds.w, 0.0, 1.0);
        }
        """;
    private static final String FRAGMENT = """
        #version 150
        uniform vec4 paths[144];
        flat in int pathBase;
        out vec4 fragColor;
        vec2 samplePoint(int i) {
            vec4 pair = paths[pathBase + i / 2];
            return (i & 1) == 0 ? pair.xy : pair.zw;
        }
        void main() {
            vec4 layers = paths[pathBase + 15];
            vec3 ink = paths[pathBase + 16].rgb;
            float surfaceH = paths[pathBase + 16].a;
            vec2 p = vec2(gl_FragCoord.x, surfaceH - gl_FragCoord.y);
            // Distance to the union of round-ended segments also gives round joins.
            float d2 = 1e12;
            for (int group = 0; group < 4; ++group) {
                vec4 span = paths[pathBase + 11 + group];
                if (any(lessThan(p, span.xy)) || any(greaterThan(p, span.zw))) continue;
                for (int j = 0; j < 5; ++j) {
                    int i = 5 * group + j;
                    vec2 start = samplePoint(i);
                    vec2 a = p - start;
                    vec2 b = samplePoint(i + 1) - start;
                    vec2 v = a - b * clamp(dot(a, b) / max(dot(b, b), 1e-8), 0.0, 1.0);
                    d2 = min(d2, dot(v, v));
                }
            }
            if (d2 > 49.0) discard;
            // Half-widths for a 10px glyph at 2x. One physical pixel of edge coverage.
            vec4 coverage = clamp(vec4(6.2, 4.0, 2.6, 0.9) + (0.5 - sqrt(d2)), 0.0, 1.0);
            vec2 axis = samplePoint(20) - samplePoint(0);
            float t = clamp(dot(p - samplePoint(0), axis) / max(dot(axis, axis), 1e-8), 0.0, 1.0);
            vec4 alpha = coverage * layers * t;
            vec4 color = vec4(0.0);
            for (int i = 0; i < 4; ++i) {
                vec4 src = vec4(ink, 1.0) * alpha[i];
                color = floor((src + color * (1.0 - src.a)) * 255.0 + 0.5) / 255.0;
            }
            fragColor = color;
        }
        """;

    // The worker may link a private program. Only the window thread owns these handles.
    private static int program, paths;
    private static boolean failed;
    private static final float[][] uploads = new float[BATCH + 1][];
    static {
        for (int i = 1; i <= BATCH; i++) uploads[i] = new float[i * STRIDE];
    }

    /** Each consecutive span shares its end point with the next. The outer AA edge
     * reaches 6.7 physical pixels. Keep all four spans in the same uniform upload. */
    private static void pack(float[] xy, float[] uniforms, int offset) {
        System.arraycopy(xy, 0, uniforms, offset, 42);
        for (int first = 0, out = offset + 44; first < 40; first += 10) {
            float x0 = xy[first], y0 = xy[first + 1], x1 = x0, y1 = y0;
            for (int i = first + 2; i <= first + 10; i += 2) {
                x0 = Math.min(x0, xy[i]);
                y0 = Math.min(y0, xy[i + 1]);
                x1 = Math.max(x1, xy[i]);
                y1 = Math.max(y1, xy[i + 1]);
            }
            uniforms[out++] = x0 - 7;
            uniforms[out++] = y0 - 7;
            uniforms[out++] = x1 + 7;
            uniforms[out++] = y1 + 7;
        }
    }

    static int compile() {
        try {
            return SkijaTrailRenderer.linkProgram(VERTEX, FRAGMENT);
        } catch (RuntimeException | LinkageError error) {
            System.err.println("[MuoniumPlayer] 绘光描边着色器不可用，保留 Skia 回放 " + error);
            return -1;
        }
    }

    static void release() {
        if (program > 0) GL20.glDeleteProgram(program);
        program = 0;
        failed = false;
    }

    static boolean draw(SkijaTrailRenderer.Target target, Picture picture, int width, int height) {
        return draw(target, HuiguangTrailCanvas.strokes(picture, width, height));
    }

    static boolean draw(SkijaTrailRenderer.Target target, HuiguangTrailCanvas.Strokes strokes) {
        if (!ENABLED || failed) return false;
        if (strokes == null || strokes.count() <= 0) return false;
        if (program == 0) {
            program = GlGlyphWorker.takeStrokeProgram();
            if (program == 0) program = compile();
            if (program <= 0) {
                failed = true;
                return false;
            }
            paths = GL20.glGetUniformLocation(program, "paths[0]");
            if (paths < 0) {
                failed = true;
                return false;
            }
        }

        SkijaTrailRenderer.bindStrokeTarget(target, program);
        GL11.glClearColor(0, 0, 0, 0);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glEnable(GL11.GL_BLEND);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glViewport(0, 0, target.width, target.height);
        float sx = 2f / target.width, sy = 2f / target.height;
        for (int first = 0; first < strokes.count(); first += BATCH) {
            int n = Math.min(BATCH, strokes.count() - first);
            float[] data = uploads[n];
            for (int j = 0; j < n; j++) {
                int i = first + j, base = j * STRIDE;
                pack(strokes.points(i), data, base);
                int color = strokes.argb(i), a = color >>> 24;
                float scale = (a / 255f) / 255f;
                data[base + 60] = data[base + 61] = (int) (a * .30f) * scale;
                data[base + 62] = (int) (a * .85f) * scale;
                data[base + 63] = (int) (a * .95f) * scale;
                data[base + 64] = (color >> 16 & 255) / 255f;
                data[base + 65] = (color >> 8 & 255) / 255f;
                data[base + 66] = (color & 255) / 255f;
                data[base + 67] = target.height;
                data[base + 68] = strokes.left(i) * sx - 1f;
                data[base + 69] = 1f - strokes.bottom(i) * sy;
                data[base + 70] = strokes.right(i) * sx - 1f;
                data[base + 71] = 1f - strokes.top(i) * sy;
            }
            GL20.glUniform4fv(paths, data);
            GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, n);
        }
        return true;
    }
}

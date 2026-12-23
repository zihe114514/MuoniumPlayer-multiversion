package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import io.github.humbleui.skija.Picture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;

/** Four round strokes in one pass per flight. Only the current 21-point, 2x recording
 * can take this path. Other pictures use the original Skia replay. */
final class GlTrailStrokes {
    private GlTrailStrokes() {}

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("muonium.lyrics3d.directTrails"));
    private static final String FRAGMENT = """
        #version 150
        uniform vec2 points[21];
        uniform vec4 layers;
        uniform vec3 ink;
        uniform float surfaceH;
        out vec4 fragColor;
        void main() {
            vec2 p = vec2(gl_FragCoord.x, surfaceH - gl_FragCoord.y);
            // Distance to the union of round-ended segments also gives round joins.
            float d2 = 1e12;
            for (int i = 0; i < 20; ++i) {
                vec2 a = p - points[i];
                vec2 b = points[i + 1] - points[i];
                vec2 v = a - b * clamp(dot(a, b) / max(dot(b, b), 1e-8), 0.0, 1.0);
                d2 = min(d2, dot(v, v));
            }
            // Half-widths for a 10px glyph at 2x. One physical pixel of edge coverage.
            vec4 coverage = clamp(vec4(6.2, 4.0, 2.6, 0.9) + (0.5 - sqrt(d2)), 0.0, 1.0);
            vec2 axis = points[20] - points[0];
            float t = clamp(dot(p - points[0], axis) / max(dot(axis, axis), 1e-8), 0.0, 1.0);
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
    private static int program, points, layers, ink, surfaceH;
    private static boolean failed;

    static int compile() {
        try {
            return SkijaTrailRenderer.linkProgram(FRAGMENT);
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
        if (!ENABLED || failed) return false;
        var strokes = HuiguangTrailCanvas.strokes(picture, width, height);
        if (strokes == null) return false;
        if (program == 0) {
            program = GlGlyphWorker.takeStrokeProgram();
            if (program == 0) program = compile();
            if (program <= 0) {
                failed = true;
                return false;
            }
            points = GL20.glGetUniformLocation(program, "points[0]");
            layers = GL20.glGetUniformLocation(program, "layers");
            ink = GL20.glGetUniformLocation(program, "ink");
            surfaceH = GL20.glGetUniformLocation(program, "surfaceH");
        }

        SkijaTrailRenderer.bindStrokeTarget(target, program);
        GL11.glClearColor(0, 0, 0, 0);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glEnable(GL11.GL_BLEND);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL20.glUniform1f(surfaceH, target.height);
        for (int i = 0; i < strokes.count(); i++) {
            float[] xy = strokes.points(i);
            int left = strokes.left(i), top = strokes.top(i);
            int right = strokes.right(i), bottom = strokes.bottom(i);
            GL11.glViewport(left, target.height - bottom, right - left, bottom - top);
            int color = strokes.argb(i);
            int a = color >>> 24;
            // For a gradient Skia multiplies the paint opacity by the shader's own head alpha.
            float scale = (a / 255f) / 255f;
            GL20.glUniform2fv(points, xy);
            GL20.glUniform4f(layers, (int) (a * .30f) * scale, (int) (a * .30f) * scale,
                    (int) (a * .85f) * scale, (int) (a * .95f) * scale);
            GL20.glUniform3f(ink, (color >> 16 & 255) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        }
        return true;
    }
}

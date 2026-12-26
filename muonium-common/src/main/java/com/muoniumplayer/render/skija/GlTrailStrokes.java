package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import io.github.humbleui.skija.Picture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** Ordered four-layer compositing. Retain the instanced path for GL 3.2 and long lines. */
final class GlTrailStrokes {
    private GlTrailStrokes() {}

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("muonium.lyrics3d.directTrails"));
    private static final int TILE_PATHS = 32;
    private static final int TILE_FLOATS = 4 + TILE_PATHS * HuiguangTrailCanvas.TileGrid.STRIDE;
    private static final String TILE_FRAGMENT = """
        #version 150
        uniform vec4 records[449];
        uniform uvec4 cells[512];
        out vec4 fragColor;

        // GLSL 1.50 has integer operations but no findLSB. Isolate one bit before
        // decoding its five-bit index. In particular bit 31 stays unsigned.
        int firstPath(uint bits) {
            uint bit = bits & (0u - bits);
            return ((bit & 0xaaaaaaaau) != 0u ? 1 : 0)
                 | ((bit & 0xccccccccu) != 0u ? 2 : 0)
                 | ((bit & 0xf0f0f0f0u) != 0u ? 4 : 0)
                 | ((bit & 0xff00ff00u) != 0u ? 8 : 0)
                 | ((bit & 0xffff0000u) != 0u ? 16 : 0);
        }
        vec4 stroke(int base, vec2 p) {
            vec4 bounds = records[base + 13];
            if (any(lessThan(p, bounds.xy)) || any(greaterThan(p, bounds.zw))) return vec4(0.0);
            vec2 first = records[base].xy;
            vec2 axis = records[base + 10].xy - first;
            float t = clamp(dot(p - first, axis) / max(dot(axis, axis), 1e-8), 0.0, 1.0);
            if (t == 0.0) return vec4(0.0);
            vec2 start = first;
            float d2 = 49.0;
            for (int i = 0; i < 20; ++i) {
                vec4 pair = records[base + (i + 1) / 2];
                vec2 end = (i & 1) == 0 ? pair.zw : pair.xy;
                vec2 a = p - start;
                vec2 b = end - start;
                vec2 v = a - b * clamp(dot(a, b) / max(dot(b, b), 1e-8), 0.0, 1.0);
                d2 = min(d2, dot(v, v));
                start = end;
            }
            if (d2 >= 49.0) return vec4(0.0);
            vec4 coverage = clamp(vec4(6.2, 4.0, 2.6, 0.9) + (0.5 - sqrt(d2)), 0.0, 1.0);
            vec4 alpha = coverage * records[base + 12] * t;
            vec4 ink = vec4(records[base + 11].rgb, 1.0);
            vec4 color = vec4(0.0);
            for (int i = 0; i < 4; ++i) {
                vec4 src = ink * alpha[i];
                color = floor((src + color * (1.0 - src.a)) * 255.0 + 0.5) / 255.0;
            }
            return color;
        }
        void main() {
            ivec4 grid = ivec4(records[0]);
            ivec2 cell = (ivec2(gl_FragCoord.xy) - grid.xy) >> grid.z;
            int index = cell.y * grid.w + cell.x;
            uint bits = cells[index >> 2][index & 3];
            ivec4 q = ivec4(0);
            while (bits != 0u) {
                int path = firstPath(bits);
                ivec4 src = ivec4(floor(stroke(1 + path * 14, gl_FragCoord.xy) * 255.0 + 0.5));
                q = src + (q * (255 - src.a) + 127) / 255;
                bits &= bits - 1u;
            }
            if (q.a == 0) fragColor = vec4(0.0);
            else fragColor = vec4(vec3(min(ivec3(255), (q.rgb * 255 + q.a / 2) / q.a)), float(q.a)) / 255.0;
        }
        """;

    private static final class TileBuffers {
        final HuiguangTrailCanvas.TileGrid grid = new HuiguangTrailCanvas.TileGrid();
        final FloatBuffer data = ByteBuffer.allocateDirect(TILE_FLOATS * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        final IntBuffer cells = ByteBuffer.allocateDirect(HuiguangTrailCanvas.TileGrid.MAX_TILES * 4)
                .order(ByteOrder.nativeOrder()).asIntBuffer();
        final int[] viewport = new int[4], scissor = new int[4], mask = new int[4];
    }

    private static final float[] TRANSPARENT = new float[4];
    private static final int[] DISABLE = {GL11.GL_CULL_FACE, GL11.GL_COLOR_LOGIC_OP,
            GL11.GL_DITHER, GL30.GL_FRAMEBUFFER_SRGB, GL30.GL_RASTERIZER_DISCARD};
    private static TileBuffers buffers;
    private static int tileProgram, tileData, tileCells;

    static int compileTiles() {
        if (GL11.glGetInteger(GL20.GL_MAX_FRAGMENT_UNIFORM_COMPONENTS)
                < TILE_FLOATS + HuiguangTrailCanvas.TileGrid.MAX_TILES) return -1;
        try {
            return SkijaTrailRenderer.linkProgram(TILE_FRAGMENT);
        } catch (RuntimeException | LinkageError error) {
            System.err.println("[MuoniumPlayer] 绘光分块着色器不可用，保留实例绘制 " + error);
            return -1;
        }
    }

    static int tileProgram(int count) {
        if (!ENABLED || count < 1 || count > TILE_PATHS || tileProgram < 0) return 0;
        if (tileProgram == 0) {
            tileProgram = GlGlyphWorker.takeTileProgram();
            if (tileProgram == 0) tileProgram = compileTiles();
            if (tileProgram <= 0) return 0;
            tileData = GL20.glGetUniformLocation(tileProgram, "records[0]");
            tileCells = GL20.glGetUniformLocation(tileProgram, "cells[0]");
            if (tileData < 0 || tileCells < 0) {
                GL20.glDeleteProgram(tileProgram);
                tileProgram = -1;
                return 0;
            }
            buffers = new TileBuffers();
        }
        return tileProgram;
    }

    /** Raw GL only. No sampling, vertex buffers, depth or stencil attachments. Keep read FBO,
     * all sampler bindings, pixel store, blend equations and other draw buffers untouched. */
    static void drawTiles(HuiguangTrailCanvas.Strokes strokes, int width, int height,
                          int fbo, int vao, int texture, Object owner) {
        var grid = buffers.grid;
        if (!grid.pack(strokes, false)) throw new IllegalStateException("Invalid GL stroke count");
        grid.writePaths(buffers.data.clear());
        grid.writeMasks(buffers.cells.clear());
        int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean blend = GL30.glIsEnabledi(GL11.GL_BLEND, 0);
        int[] v = buffers.viewport, s = buffers.scissor, m = buffers.mask;
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, v);
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, s);
        GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 0, m);
        boolean restricted = (m[0] & m[1] & m[2] & m[3]) == 0;
        int enabled = 0;
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
        try {
            SkijaTrailRenderer.attachTrailOutput(texture, owner);
            for (int i = 0; i < DISABLE.length; i++) {
                if (GL11.glIsEnabled(DISABLE[i])) {
                    enabled |= 1 << i;
                    GL11.glDisable(DISABLE[i]);
                }
            }
            if (restricted) GL30.glColorMaski(0, true, true, true, true);
            if (blend) GL30.glDisablei(GL11.GL_BLEND, 0);
            GL20.glUseProgram(tileProgram);
            GL30.glBindVertexArray(vao);
            GL20.glUniform4fv(tileData, buffers.data.flip());
            GL30.glUniform4uiv(tileCells, buffers.cells.flip());
            if (!scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(0, 0, width, height);
            GL30.glClearBufferfv(GL11.GL_COLOR, 0, TRANSPARENT);
            GL11.glViewport(grid.left(), grid.top(), grid.width(), grid.height());
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            SkijaTrailRenderer.detachOutput();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            GL30.glBindVertexArray(prevVao);
            GL20.glUseProgram(prevProgram);
            GL11.glViewport(v[0], v[1], v[2], v[3]);
            GL11.glScissor(s[0], s[1], s[2], s[3]);
            if (!scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (blend) GL30.glEnablei(GL11.GL_BLEND, 0);
            if (restricted) GL30.glColorMaski(0, m[0] != 0, m[1] != 0, m[2] != 0, m[3] != 0);
            for (int i = 0; i < DISABLE.length; i++) {
                if ((enabled & 1 << i) != 0) GL11.glEnable(DISABLE[i]);
            }
        }
    }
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
        if (tileProgram > 0) GL20.glDeleteProgram(tileProgram);
        tileProgram = 0;
        buffers = null;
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

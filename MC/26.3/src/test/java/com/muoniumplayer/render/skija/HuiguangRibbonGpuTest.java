package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.HuiguangMotion;
import com.muoniumplayer.core.lyrics3d.HuiguangRibbon;
import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import com.muoniumplayer.core.lyrics3d.LyricDrawList;
import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.lyrics3d.LyricScene;
import com.muoniumplayer.core.lyrics3d.WorldLyricsSettings;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Picture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.ARBTimerQuery.*;

/** 两路共用相同的 RGBA8 目标和混合方式。只测从笔画到成图，不包括 MC 世界或歌词调度。 */
@RequiresSkijaNative
@EnabledIfSystemProperty(named = "muonium.test.gpuTrails", matches = "true")
class HuiguangRibbonGpuTest {
    private static final int W = 768, H = 384;

    private static Picture sample(int frame, int count) {
        assertTrue(HuiguangTrailCanvas.beginRecording(W / 2f, H / 2f, 0, 0));
        float[] xs = new float[21], ys = new float[21];
        for (int i = 0; i < count; i++) {
            var flight = HuiguangMotion.flight(i, 1083, 52 + i * 6, 54 + i * 2,
                    166 + i * 5, 120 - i, 10, false);
            float strength = HuiguangMotion.trailPointsAndStrength(flight, 350 + frame % 24 * 11, 700, 10, xs, ys);
            if (strength > .05f) HuiguangTrailCanvas.strokeTrail(xs, ys, 21,
                    (0x4aa8fb + i * 0x2d1359) & 0xffffff, strength * .8f, 10);
        }
        return HuiguangTrailCanvas.finishRecording();
    }

    @Test void geometryAndTiledTrailsRetainColorAndEnergy() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (var gpu = new SkijaTrailGpuTest.Gpu(); var pass = new Pass()) {
            int[] old = new int[W * H], mesh = new int[W * H];
            long difference = 0, original = 0, actual = 0;
            for (int i = 0; i < 24; i++) {
                try (Picture picture = sample(i, 24)) {
                    var strokes = HuiguangTrailCanvas.strokes(picture, W, H);
                    assertNotNull(strokes);
                    pass.draw(gpu, strokes, false);
                    pass.read(old);
                    pass.draw(gpu, strokes, true);
                    pass.read(mesh);
                    assertEquals(GL_NO_ERROR, glGetError());
                    for (int j = 0; j < old.length; j++) {
                        for (int shift = 0; shift < 32; shift += 8) {
                            int before = old[j] >>> shift & 255, after = mesh[j] >>> shift & 255;
                            original += before;
                            actual += after;
                            difference += Math.abs(before - after);
                        }
                    }
                }
            }
            double error = (double) difference / original, energy = (double) actual / original;
            System.out.printf(Locale.ROOT, "[Ribbon] normalized RGBA difference=%.5f energy=%.5f%n", error, energy);
            assertTrue(original > 0 && error < .05, "轨迹偏移或颜色变化过大 " + error);
            assertEquals(1, energy, .03);
        }
    }

    @Test void vertexBrightnessKeepsTheFourTintedLayers() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        var settings = WorldLyricsSettings.defaults();
        settings.huiguang = true;
        settings.glowTier = 2;
        settings.useVertexGlow(true);
        try (var gpu = new SkijaTrailGpuTest.Gpu();
             var file = getClass().getResourceAsStream("/muonium/fonts/sfbold.otf")) {
            assertNotNull(file);
            byte[] data = file.readAllBytes();
            var awt = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
            SkijaText.register(awt, data);
            double worst = 0, sum = 0, basisWorst = 0, basisSum = 0;
            int samples = 0;
            try (var font = new CFontRenderer(awt, 40f)) {
                for (int rgb : new int[]{0xffffff, 0xff6020, 0x2840ff, 0x00ee30}) {
                    for (float strength : new float[]{.021f, .1575f, .35f, .4375f}) {
                        var old = new GpuTextGlow(font, "A", 160, 160, 48, 1.3f, strength, rgb, false);
                        var base = new GpuTextGlow(font, "A", 160, 160, 48, 1.3f,
                                settings.glowBakeStrength(strength), rgb, false);
                        assertEquals(.5f, base.strength());
                        assertTrue(SkijaTrailRenderer.renderGlow(old, gpu.texture, 0, 0, gpu.capacityWidth, gpu.capacityHeight));
                        assertTrue(SkijaTrailRenderer.renderGlow(base, gpu.texture, 160, 0, gpu.capacityWidth, gpu.capacityHeight));
                        var basis = new GpuTextGlow(font, "A", 160, 160, 48, 1.3f, .5f, TextGlow.BLOOM_BASIS, false);
                        assertTrue(SkijaTrailRenderer.renderGlow(basis, gpu.texture, 320, 0, gpu.capacityWidth, gpu.capacityHeight));
                        ByteBuffer pixels = gpu.read(480, 160);
                        double gray = ((rgb >>> 16) * .299 + (rgb >>> 8 & 255) * .587 + (rgb & 255) * .114) / 255;
                        for (float opacity : new float[]{.25f, .7f, 1f}) {
                            int alpha = settings.glowVertexAlpha(opacity, strength);
                            for (int y = 0; y < 160; y++) for (int x = 0; x < 160; x++) {
                                int p = (y * 480 + x) * 4, q = p + 160 * 4, k = q + 160 * 4;
                                int a = pixels.get(p + 3) & 255, b = pixels.get(q + 3) & 255;
                                if (a == 0 && b == 0) continue;
                                for (int c = 0; c < 3; c++) {
                                    double delta = Math.abs((pixels.get(p + c) & 255) * a * (int) (opacity * 255)
                                            - (pixels.get(q + c) & 255) * b * alpha) / (255.0 * 255);
                                    worst = Math.max(worst, delta);
                                    sum += delta;
                                    double light = (rgb >>> (16 - c * 8) & 255) / 255.0;
                                    double decoded = light * (pixels.get(k) & 255) / .75
                                            - gray * (pixels.get(k + 1) & 255) / 32 + (pixels.get(k + 2) & 255) / 6.0;
                                    double previous = (pixels.get(p + c) & 255) * a * (int) (opacity * 255) / (255.0 * 255);
                                    double err = Math.abs(previous - Math.max(0, decoded) * .5 * alpha / 255);
                                    basisWorst = Math.max(err, basisWorst);
                                    basisSum += err;
                                    samples++;
                                }
                            }
                        }
                    }
                }
            } finally {
                GpuTextGlow.releaseGlFields();
            }
            System.out.printf(Locale.ROOT, "[Ribbon] vertex glow channel error, mean=%.4f max=%.4f n=%d%n",
                    sum / samples, worst, samples);
            assertTrue(samples > 10000);
            assertTrue(worst < 3 && sum / samples < .6);
            System.out.printf(Locale.ROOT, "[Ribbon] decoded glow channel error, mean=%.4f max=%.4f n=%d%n",
                    basisSum / samples, basisWorst, samples);
            assertTrue(basisWorst < 3 && basisSum / samples < .6);
            assertEquals(GL_NO_ERROR, glGetError());
        }
    }

    @Test void oneGlProgramCoversOrdinaryAndOverflowDrawsWithoutRelinking() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (var gpu = new SkijaTrailGpuTest.Gpu()) {
            int program = GlLyricBatch.linkInk();
            try {
                for (int i = 0; i <= LyricDrawList.UNITS; ++i) {
                    int location = org.lwjgl.opengl.GL20.glGetUniformLocation(program, "tex" + i);
                    assertEquals(i < LyricDrawList.UNITS, location >= 0, "sampler " + i);
                }
                for (String name : new String[]{"position", "uv", "tint", "material"})
                    assertTrue(org.lwjgl.opengl.GL20.glGetAttribLocation(program, name) >= 0, name);
                assertEquals(GL_NO_ERROR, glGetError());
            } finally {
                org.lwjgl.opengl.GL20.glDeleteProgram(program);
            }
        }
    }

    @Test void directPassKeepsOrderClipsHdrAndRestoresTheGameTarget() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (var gpu = new SkijaTrailGpuTest.Gpu();
             var file = getClass().getResourceAsStream("/muonium/fonts/sfbold.otf")) {
            assertNotNull(file);
            byte[] data = file.readAllBytes();
            var awt = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
            SkijaText.register(awt, data);
            var oldFont = FontManager.pf25bold;
            var oldHost = LyricGlyphAtlas.host();
            int white = glGenTextures();
            int[] pages = new int[LyricDrawList.UNITS - 1];
            int active = glGetInteger(GL_ACTIVE_TEXTURE);
            try (var font = new CFontRenderer(awt, 12.5f)) {
                for (int i = 0; i < pages.length; i++) {
                    pages[i] = glGenTextures();
                    glBindTexture(GL_TEXTURE_2D, pages[i]);
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                            new int[]{i == pages.length - 1 ? 0xff00ff00 : 0xff0000ff});
                }
                glActiveTexture(GL_TEXTURE0 + pages.length);
                glBindTexture(GL_TEXTURE_2D, white);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, new int[]{-1});
                FontManager.pf25bold = font;
                LyricGlyphAtlas.setHost(new LyricGlyphAtlas.Host() {
                    public Object createPage(int w, int h) { throw new AssertionError(); }
                    public void uploadCell(Object p, int x, int y, int w, int h, int[] argb) { fail(); }
                    public void deletePage(Object p) { fail(); }
                });
                var identity = new Matrix4f().get(new float[16]);
                var s = WorldLyricsSettings.defaults();
                s.huiguang = true;
                for (int step = 0; step < 10; step++) {
                    if (step == 4) GlLyricBatch.release();
                    int width = step == 2 ? 479 : 768, height = step == 2 ? 247 : 384;
                    gpu.read(1, 1);
                    glDisable(GL_SCISSOR_TEST);
                    glClearBufferfv(GL_COLOR, 0, new float[]{0, 0, 0, .25f});
                    glEnable(GL_SCISSOR_TEST);
                    glScissor(2, 3, 44, 55);
                    glViewport(7, 8, 9, 10);
                    s.glowMode = step == 0 || step == 5 ? 0 : 1;
                    s.blossom = step == 5;
                    s.huiguang = !s.blossom;
                    s.glowSpread = step == 1 ? 2.4f : .7f;
                    var scene = assertInstanceOf(LyricScene.class,
                            GlLyricBatch.collect(new LyricScene(), s, identity, page -> white));
                    assertTrue(GlLyricBatch.pending());
                    var list = scene.list();
                    assertEquals(s.blossom, list.local());
                    float dx = step <= 1 || step == 7 || step == 9 ? -.6f : .6f;
                    list.plane(identity, dx, 0, 0, 0, 0, 1);
                    // Change stride, fill the store exactly, wrap, exceed it, then return
                    // to a short draw. Off-screen vertices must never replace the visible pair.
                    if (step == 6 || step == 8) {
                        list.material(white, LyricDrawList.INK);
                        int padding = GlLyricBatch.UploadRange.QUADS - 2 + (step == 8 ? 1 : 0);
                        for (int i = 0; i < padding; i++) {
                            list.quad(4, 4, 4.1f, 4.1f, 0, 0, 1, 0, 1, 0xffff0000, 0, 0, 1, 1);
                        }
                    }
                    for (int color : new int[]{0xffff0000, 0xff0000ff}) {
                        list.material(white, LyricDrawList.INK);
                        list.quad(-.08f, -.1f, .08f, .1f, 0, 0, 1, 0, 1, color, 0, 0, 1, 1);
                    }
                    if (step == 0) {
                        // Asymmetric additive lights over black expose swapped R/B vertex channels.
                        list.plane(identity, 0, 0, 0, 0, 0, 1);
                        for (int side : new int[]{-1, 1}) {
                            list.material(white, LyricDrawList.glowBasis(side > 0 ? 0xff0000 : 0x0000ff));
                            list.quad(.15f * side - .04f, -.1f, .15f * side + .04f, .1f,
                                    0, 0, 1, 0, 1, -1, 0, 0, 1, 1);
                        }
                        for (int page : pages) {
                            list.material(page, LyricDrawList.INK);
                            list.quad(-.04f, .4f, .04f, .6f, 0, 0, 1, 0, 1, -1, 0, 0, 1, 1);
                        }
                        assertEquals(1, list.runs());
                        assertEquals(LyricDrawList.UNITS, list.peakUnits());
                    }
                    if (step == 3) GlLyricBatch.discard();
                    GlLyricBatch.releaseIfIdle(1L);
                    GlLyricBatch.releaseIfIdle(40_000_000_001L);
                    assertEquals(step != 3, GlLyricBatch.pending());
                    GlLyricBatch.draw(identity, null, gpu.texture, width, height);
                    assertFalse(GlLyricBatch.pending());
                    assertEquals(gpu.fbo, glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
                    assertEquals(gpu.fbo, glGetInteger(GL_READ_FRAMEBUFFER_BINDING));
                    assertEquals(GL_TEXTURE0 + pages.length, glGetInteger(GL_ACTIVE_TEXTURE));
                    assertEquals(white, glGetInteger(GL_TEXTURE_BINDING_2D));
                    int[] values = new int[4];
                    glGetIntegerv(GL_VIEWPORT, values);
                    assertArrayEquals(new int[]{7, 8, 9, 10}, values);
                    glGetIntegerv(GL_SCISSOR_BOX, values);
                    assertArrayEquals(new int[]{2, 3, 44, 55}, values);
                    assertTrue(glIsEnabled(GL_SCISSOR_TEST));
                    var pixels = gpu.read(width, height);
                    int row = width * (height / 2), x = Math.round((1 + dx) * .5f * width);
                    if (step == 0) {
                        int red = (row + Math.round(width * .425f)) * 4;
                        int blueAt = (row + Math.round(width * .575f)) * 4;
                        assertTrue((pixels.get(red) & 255) > 180 && (pixels.get(red + 2) & 255) < 25);
                        assertTrue((pixels.get(blueAt + 2) & 255) > 180 && (pixels.get(blueAt) & 255) < 25);
                        int last = (width * (height / 4) + width / 2) * 4;
                        assertEquals(255, pixels.get(last + 1) & 255);
                        assertEquals(0, pixels.get(last) & 255);
                    }
                    assertEquals(64, pixels.get((row + x) * 4 + 3) & 255, "目标 alpha 必须保留");
                    int blue = pixels.get((row + x) * 4 + 2) & 255;
                    if (step == 3) assertEquals(0, blue);
                    else assertTrue(blue > 230, "后画的蓝色必须覆盖红色");
                    int halo = pixels.get((row + x + Math.round(.04f * width) + 2) * 4 + 2) & 255;
                    if (step == 0 || step == 3 || step == 5) assertEquals(0, halo);
                    else assertTrue(halo > 0, "辉光应溢出实心图元边界");
                    assertEquals(0, pixels.get((row + width - x) * 4 + 2), "另一侧不能有上帧残影");
                    assertEquals(GL_NO_ERROR, glGetError());
                }
            } finally {
                GlLyricBatch.release();
                for (int page : pages) if (page != 0) glDeleteTextures(page);
                glDeleteTextures(white);
                glActiveTexture(active);
                LyricGlyphAtlas.setHost(oldHost);
                FontManager.pf25bold = oldFont;
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "muonium.test.ribbonBenchmark", matches = "true")
    void compareFromStrokesThroughBlending() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (var gpu = new SkijaTrailGpuTest.Gpu(); var pass = new Pass()) {
            assertTrue(GL.getCapabilities().GL_ARB_timer_query || GL.getCapabilities().OpenGL33,
                    "需要 GL_ARB_timer_query 或 OpenGL 3.3 时间戳查询");
            System.out.println("[Ribbon] " + glGetString(GL_RENDERER));
            int start = glGenQueries(), end = glGenQueries();
            try {
                for (int count : new int[]{8, 24, 32}) {
                    long[][] times = new long[4][240];
                    long[] vertices = new long[2];
                    for (int i = -48; i < times[0].length; i++) {
                        try (Picture picture = sample(i + 48, count)) {
                            var strokes = HuiguangTrailCanvas.strokes(picture, W, H);
                            assertNotNull(strokes);
                            for (int j = 0; j < 2; j++) {
                                int mode = j ^ (i & 1);
                                glQueryCounter(start, GL_TIMESTAMP);
                                long before = System.nanoTime();
                                int n = pass.draw(gpu, strokes, mode == 1);
                                long submit = System.nanoTime() - before;
                                glQueryCounter(end, GL_TIMESTAMP);
                                long elapsed = glGetQueryObjectui64(end, GL_QUERY_RESULT) - glGetQueryObjectui64(start, GL_QUERY_RESULT);
                                assertTrue(elapsed > 0, "GPU 未返回有效的时间戳间隔");
                                if (i >= 0) {
                                    vertices[mode] += n;
                                    times[mode][i] = submit;
                                    times[mode + 2][i] = elapsed;
                                }
                            }
                        }
                    }
                    for (int k = 0; k < 4; k++) {
                        long[] t = times[k];
                        Arrays.sort(t);
                        System.out.printf(Locale.ROOT, "[Ribbon] %d flights, %s, %.1f verts, %s median/P95/P99 us %.2f %.2f %.2f%n",
                                count, k % 2 == 0 ? "canvas" : "mesh", (double) vertices[k % 2] / t.length,
                                k < 2 ? "CPU submit" : "GL timestamps", t[119] / 1e3, t[227] / 1e3, t[237] / 1e3);
                    }
                }
                assertEquals(GL_NO_ERROR, glGetError());
            } finally {
                glDeleteQueries(start);
                glDeleteQueries(end);
            }
        }
    }

    private static final class Pass implements AutoCloseable, HuiguangRibbon.Vertex {
        private static final int QUADS = 32 * (20 + 6), STRIDE = 20;
        private final ByteBuffer vertices = ByteBuffer.allocateDirect(QUADS * 4 * STRIDE).order(ByteOrder.nativeOrder());
        private final int vao = glGenVertexArrays(), vbo = glGenBuffers(), index = glGenBuffers();
        private final int target = glGenTextures(), profile = glGenTextures(), fbo = glGenFramebuffers();
        private final int program = SkijaTrailRenderer.linkProgram("""
                #version 150
                in vec2 pos, tex;
                in vec4 ink;
                out vec2 uv;
                out vec4 color;
                void main() { gl_Position = vec4(pos,0,1); uv = tex; color = ink; }
                """, """
                #version 150
                uniform sampler2D source;
                in vec2 uv;
                in vec4 color;
                out vec4 result;
                void main() { result = texture(source,uv)*color; }
                """);

        Pass() {
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, target);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target, 0);
            assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
            glBindTexture(GL_TEXTURE_2D, profile);
            int size = HuiguangRibbon.SIZE;
            int[] pixels = new int[size * size];
            for (int i = 0; i < pixels.length; i++) pixels[i] = HuiguangRibbon.profile(i % size, i / size);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, size, size, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            attribute("pos", 2, GL_FLOAT, false, 0);
            attribute("tex", 2, GL_FLOAT, false, 8);
            attribute("ink", 4, GL_UNSIGNED_BYTE, true, 16);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, index);
            int[] indices = new int[QUADS * 6], pattern = {0, 1, 2, 2, 3, 0};
            for (int i = 0; i < indices.length; i++) indices[i] = i / 6 * 4 + pattern[i % 6];
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);
        }

        private void attribute(String name, int n, int type, boolean normalized, long offset) {
            int location = glGetAttribLocation(program, name);
            glEnableVertexAttribArray(location);
            glVertexAttribPointer(location, n, type, normalized, STRIDE, offset);
        }

        @Override public void put(float x, float y, float u, float v, int color) {
            vertices.putFloat(x * 4f / W - 1).putFloat(y * 4f / H - 1).putFloat(u).putFloat(v);
            vertices.put((byte) (color >>> 16)).put((byte) (color >>> 8)).put((byte) color).put((byte) (color >>> 24));
        }

        int draw(SkijaTrailGpuTest.Gpu gpu, HuiguangTrailCanvas.Strokes strokes, boolean mesh) {
            vertices.clear();
            if (mesh) {
                var batch = HuiguangRibbon.snapshot(strokes, W, H, 0, 0);
                assertNotNull(batch);
                batch.emit(this);
            } else {
                assertTrue(SkijaTrailRenderer.renderCanvas(strokes, W, H, gpu.texture,
                        gpu.capacityWidth, gpu.capacityHeight, 0, gpu));
                float u = (float) W / gpu.capacityWidth, v = (float) H / gpu.capacityHeight;
                put(0, 0, 0, 0, -1);
                put(0, H / 2f, 0, v, -1);
                put(W / 2f, H / 2f, u, v, -1);
                put(W / 2f, 0, u, 0, -1);
            }
            int n = vertices.position() / STRIDE;
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glViewport(0, 0, W, H);
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_CULL_FACE);
            glDisable(GL_DEPTH_TEST);
            glClearColor(0, 0, 0, 0);
            glClear(GL_COLOR_BUFFER_BIT);
            glEnable(GL_BLEND);
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            glUseProgram(program);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, mesh ? profile : gpu.texture);
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            glBufferData(GL_ARRAY_BUFFER, vertices.flip(), GL_STREAM_DRAW);
            glDrawElements(GL_TRIANGLES, n / 4 * 6, GL_UNSIGNED_INT, 0L);
            return n;
        }

        void read(int[] pixels) {
            glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        }

        @Override public void close() {
            glBindVertexArray(0);
            glUseProgram(0);
            glDeleteProgram(program);
            glDeleteVertexArrays(vao);
            glDeleteBuffers(vbo);
            glDeleteBuffers(index);
            glDeleteFramebuffers(fbo);
            glDeleteTextures(profile);
            glDeleteTextures(target);
        }
    }
}

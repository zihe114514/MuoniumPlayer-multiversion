package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.FramebufferFormat;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** Real local OpenGL probe; explicitly enabled, never silently substituted by raster rendering. */
@RequiresSkijaNative
@EnabledIfSystemProperty(named = "muonium.test.gpuTrails", matches = "true")
class SkijaTrailGpuTest {
    private static final float[] XS = {12f, 20f, 38f, 51f, 73f, 94f};
    private static final float[] YS = {11f, 18f, 9f, 32f, 38f, 24f};

    static final class Gpu implements AutoCloseable {
        long window, gl;
        DirectContext context;
        int texture, fbo, capacityWidth = 2048, capacityHeight = 1024;
        final Object previousContext;
        final Object previousRenderThread;
        final boolean previousDisabled;

        Gpu() throws Exception {
            previousContext = field("context").get(null);
            Field renderThread = renderThread();
            previousRenderThread = renderThread.get(null);
            renderThread.set(null, null);
            com.mojang.blaze3d.systems.RenderSystem.initRenderThread();
            previousDisabled = field("disabled").getBoolean(null);
            field("disabled").setBoolean(null, false);
            assertTrue(SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO), SDLError.SDL_GetError());
            assertTrue(SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MAJOR_VERSION, 3));
            assertTrue(SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MINOR_VERSION, 2));
            assertTrue(SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_PROFILE_MASK, SDLVideo.SDL_GL_CONTEXT_PROFILE_CORE));
            window = SDLVideo.SDL_CreateWindow("Muonium GPU trail test", 64, 64,
                    SDLVideo.SDL_WINDOW_OPENGL | SDLVideo.SDL_WINDOW_HIDDEN);
            assertNotEquals(0, window, SDLError.SDL_GetError());
            gl = SDLVideo.SDL_GL_CreateContext(window);
            assertNotEquals(0, gl, SDLError.SDL_GetError());
            assertTrue(SDLVideo.SDL_GL_MakeCurrent(window, gl));
            GL.createCapabilities();
            context = DirectContext.makeGL();
            assertNotNull(context);
            field("context").set(null, context);
            texture = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, capacityWidth, capacityHeight, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            fbo = GL30.glGenFramebuffers();
        }

        void render(Picture picture, int width, int height, int slot) {
            assertTrue(SkijaHost.renderOffscreen(() -> SkijaTrailRenderer.renderOn(context, picture,
                    width, height, texture, capacityWidth, capacityHeight, slot)));
        }

        void renderMeasured(Picture picture, int width, int height, int slot, long[] phaseNanos) {
            assertTrue(SkijaHost.renderOffscreen(() -> SkijaTrailRenderer.renderOn(context, picture,
                    width, height, texture, capacityWidth, capacityHeight, slot, phaseNanos)));
        }

        ByteBuffer read(int width, int height) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, texture, 0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            ByteBuffer pixels = ByteBuffer.allocateDirect(width * height * 4);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            return pixels;
        }

        @Override
        public void close() throws Exception {
            HuiguangTrailCanvas.close();
            if (context != null) {
                SkijaTrailRenderer.release();
                context.close();
            }
            if (fbo != 0) GL30.glDeleteFramebuffers(fbo);
            if (texture != 0) GL11.glDeleteTextures(texture);
            field("context").set(null, previousContext);
            field("disabled").setBoolean(null, previousDisabled);
            renderThread().set(null, previousRenderThread);
            GL.setCapabilities(null);
            if (gl != 0) SDLVideo.SDL_GL_DestroyContext(gl);
            if (window != 0) SDLVideo.SDL_DestroyWindow(window);
            SDLInit.SDL_Quit();
        }
    }

    private static Field renderThread() throws Exception {
        Field field = com.mojang.blaze3d.systems.RenderSystem.class.getDeclaredField("renderThread");
        field.setAccessible(true);
        return field;
    }

    private static Field field(String name) throws Exception {
        Field field = SkijaHost.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void draw(float[] xs, float[] ys, int color, float alpha, boolean overlap) {
        HuiguangTrailCanvas.strokeTrail(xs, ys, xs.length, color, alpha, 10f);
        if (overlap) HuiguangTrailCanvas.strokeTrail(new float[] {17f, 52f, 91f},
                new float[] {34f, 22f, 12f}, 3, 0x3040FF, .48f, 10f);
    }

    private static Picture recording(float width, float height, float[] xs, float[] ys,
                                     int color, float alpha, boolean overlap) {
        assertTrue(HuiguangTrailCanvas.beginRecording(width, height, 0f, 0f));
        draw(xs, ys, color, alpha, overlap);
        Picture picture = HuiguangTrailCanvas.finishRecording();
        assertNotNull(picture);
        return picture;
    }

    private static void compare(int[] expected, ByteBuffer actual, String label, int width, int height) {
        double alphaError = 0, premulError = 0;
        int maximumAlphaError = 0;
        for (int i = 0; i < expected.length; i++) {
            int a = actual.get(i * 4 + 3) & 255;
            int oldA = expected[i] >>> 24;
            int diff = Math.abs(a - oldA);
            alphaError += diff;
            maximumAlphaError = Math.max(maximumAlphaError, diff);
            for (int c = 0; c < 3; c++) {
                int value = actual.get(i * 4 + c) & 255;
                int old = expected[i] >>> (c * 8) & 255;
                // Compare actual SRC_ALPHA contributions, not arbitrary RGB at zero alpha.
                premulError += Math.abs(value * a - old * oldA) / 255.0;
            }
        }
        double mae = alphaError / expected.length;
        double colorMae = premulError / (expected.length * 3);
        System.out.printf(Locale.ROOT, "[GpuTrails] %s %dx%d alpha MAE=%.4f max=%d premul MAE=%.4f%n",
                label, width, height, mae, maximumAlphaError, colorMae);
        assertTrue(mae < 1.0, label + ": alpha drift or inverted image");
        assertTrue(colorMae < 1.0, label + ": visible color drift");
        assertTrue(maximumAlphaError <= 40, label + ": isolated edge error is excessive");
        // Compare LINEAR filtering's final contribution on dark and light backgrounds.
        double filteredError = 0;
        for (float scale : new float[] {.4f, 1f, 1.7f}) {
            for (int sample = 0; sample < 300; sample++) {
                float x = ((sample * 31) % width + .37f) / scale;
                float y = ((sample * 17) % height + .63f) / scale;
                x = Math.max(0, Math.min(width - 1, x));
                y = Math.max(0, Math.min(height - 1, y));
                int x0 = (int) x, y0 = (int) y;
                int x1 = Math.min(width - 1, x0 + 1), y1 = Math.min(height - 1, y0 + 1);
                float tx = x - x0, ty = y - y0;
                for (int channel = 0; channel < 3; channel++) {
                    double newA = bilinear(actual, null, width, x0, y0, x1, y1, tx, ty, 3);
                    double oldA = bilinear(null, expected, width, x0, y0, x1, y1, tx, ty, 3);
                    double newC = bilinear(actual, null, width, x0, y0, x1, y1, tx, ty, channel);
                    double oldC = bilinear(null, expected, width, x0, y0, x1, y1, tx, ty, channel);
                    for (int background : new int[] {12, 224}) {
                        filteredError += Math.abs(newC * newA / 255.0 + background * (1 - newA / 255.0)
                                - oldC * oldA / 255.0 - background * (1 - oldA / 255.0));
                    }
                }
            }
        }
        assertTrue(filteredError / (3 * 300 * 3 * 2) < 1.0, label + ": filtered edge/composite drift");
    }

    private static double bilinear(ByteBuffer bytes, int[] pixels, int width, int x0, int y0,
                                   int x1, int y1, float tx, float ty, int channel) {
        int[] indices = {y0 * width + x0, y0 * width + x1, y1 * width + x0, y1 * width + x1};
        double[] values = new double[4];
        for (int i = 0; i < 4; i++) values[i] = bytes != null
                ? bytes.get(indices[i] * 4 + channel) & 255 : pixels[indices[i]] >>> (channel * 8) & 255;
        return (values[0] * (1 - tx) + values[1] * tx) * (1 - ty)
                + (values[2] * (1 - tx) + values[3] * tx) * ty;
    }

    @Test
    @EnabledIfSystemProperty(named = "muonium.test.lyricBatchBenchmark", matches = "true")
    void compareFourTrailSubmissions() throws Exception {
        try (Gpu gpu = new Gpu();
             Picture trail = recording(216f, 144f, XS, YS, 0xF08030, .75f, false)) {
            int samples = 101;
            long[][] time = new long[4][samples];
            long[] phases = new long[3];
            System.out.println("[LyricBatch] GPU " + GL11.glGetString(GL11.GL_RENDERER));
            for (int i = -30; i < samples; i++) {
                for (int k = 0; k < 2; k++) {
                    int mode = (i + k) & 1;
                    GL11.glFinish();
                    long start = System.nanoTime();
                    SkijaHost.beginOffscreenBatch();
                    try {
                        for (int n = 0; n < 4; n++) {
                            // Timed individual draws retain the original immediate submission and shared snapshot.
                            if (mode == 0) gpu.renderMeasured(trail, 432, 288, n, phases);
                            else gpu.render(trail, 432, 288, n);
                        }
                    } finally {
                        SkijaHost.endOffscreenBatch();
                    }
                    long submitted = System.nanoTime();
                    GL11.glFinish();
                    if (i >= 0) {
                        time[mode][i] = submitted - start;
                        time[mode + 2][i] = System.nanoTime() - start;
                    }
                }
            }
            for (int i = 0; i < time.length; i++) {
                Arrays.sort(time[i]);
                System.out.println("[LyricBatch] ns metric=" + i + " median=" + time[i][50] + " p95=" + time[i][95]);
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void glyphUploadRebindsPageAfterRawOffscreenChanges() throws Exception {
        try (Gpu gpu = new Gpu()) {
            SkijaHost.beginOffscreenBatch();
            try {
                assertTrue(SkijaHost.renderOffscreen(() -> {
                    com.mojang.renderpearl.backend.opengl.GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                    GL13.glActiveTexture(GL13.GL_TEXTURE0);
                    com.mojang.renderpearl.backend.opengl.GlStateManager._bindTexture(gpu.texture);
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
                    GL13.glActiveTexture(GL13.GL_TEXTURE0 + 2);
                }));
                SkijaHost.prepareGlyphUpload();
                SkijaHost.markOffscreenStateDirty();
                com.mojang.renderpearl.backend.opengl.GlStateManager._bindTexture(gpu.texture);
                assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                assertEquals(gpu.texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                SkijaHost.endOffscreenBatch();
            }
        }
    }

    @Test
    void multipleGroupsPreserveOutputAcrossTextureAndStateChanges() throws Exception {
        try (Gpu gpu = new Gpu();
             Picture first = recording(113f, 57f, XS, YS, 0xF08030, .75f, false);
             Picture last = recording(113f, 57f, XS, YS, 0x20C0E0, .65f, false)) {
            gpu.render(last, 114, 58, 0);
            ByteBuffer expected = gpu.read(114, 58);
            long[] phases = new long[3];
            SkijaTrailRenderer.setBatchTimings(phases);
            try {
                for (int round = 0; round < 2; round++) {
                    GL11.glViewport(7, 9, 117, 58);
                    SkijaHost.beginOffscreenBatch();
                    try {
                        for (int i = 0; i < 6; i++) {
                            if (i == 2) {
                                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                                GL11.glViewport(0, 0, 1, 1);
                                SkijaHost.markOffscreenStateDirty();
                            }
                            assertTrue(SkijaTrailRenderer.render(i == 5 ? last : first, 114, 58,
                                    gpu.texture, gpu.capacityWidth, gpu.capacityHeight, i % 4, gpu));
                        }
                    } finally {
                        SkijaHost.endOffscreenBatch();
                    }
                    assertEquals(gpu.fbo, GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING));
                    int[] viewport = new int[4];
                    GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                    assertArrayEquals(new int[]{7, 9, 117, 58}, viewport);
                    assertEquals(expected, gpu.read(114, 58));
                }
                assertTrue(phases[0] + phases[1] + phases[2] > 0);
            } finally {
                SkijaTrailRenderer.setBatchTimings(null);
            }
        }
    }

    @Test
    void groupedEffectsMatchImmediatePixelsAndRestoreViewport() throws Exception {
        try (Gpu gpu = new Gpu();
             var file = getClass().getResourceAsStream("/muonium/fonts/sfbold.otf");
             Picture trail = recording(113f, 57f, XS, YS, 0xF08030, .75f, false)) {
            assertNotNull(file);
            byte[] data = file.readAllBytes();
            var awt = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
            SkijaText.register(awt, data);
            try (var font = new com.muoniumplayer.core.rendering.font.CFontRenderer(awt, 24f)) {
                var glow = new com.muoniumplayer.core.rendering.font.GpuTextGlow(font, "A",
                        96, 96, 24, 1, .8f, 0xff6020, false);
                gpu.render(trail, 114, 58, 0);
                assertTrue(SkijaTrailRenderer.renderGlow(glow, gpu.texture, 143, 13, gpu.capacityWidth, gpu.capacityHeight));
                ByteBuffer expected = gpu.read(256, 128);
                // Overwrite both regions so an empty batch cannot pass.
                gpu.render(trail, 256, 128, 0);
                GL11.glViewport(4, 5, 97, 88);
                SkijaHost.beginOffscreenBatch();
                try {
                    gpu.render(trail, 114, 58, 0);
                    assertFalse(SkijaTrailRenderer.canPairGlyph(), "拖尾不能当成可复用的字形");
                    assertTrue(SkijaTrailRenderer.renderGlow(glow, gpu.texture, 143, 13, gpu.capacityWidth, gpu.capacityHeight));
                } finally {
                    SkijaHost.endOffscreenBatch();
                }
                int[] viewport = new int[4];
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                assertArrayEquals(new int[]{4, 5, 97, 88}, viewport);
                ByteBuffer actual = gpu.read(256, 128);
                for (int y = 0; y < 128; y++) for (int x = 0; x < 256; x++) {
                    if (x < 114 && y < 58 || x >= 143 && x < 239 && y >= 13 && y < 109) {
                        int offset = (y * 256 + x) * 4;
                        assertEquals(expected.getInt(offset), actual.getInt(offset));
                    }
                }
            } finally {
                com.muoniumplayer.core.rendering.font.GpuTextGlow.release();
            }
        }
    }

    @Test
    void straightAlphaPassPreservesEveryChannelAndAlphaPair() throws Exception {
        try (Gpu gpu = new Gpu(); var pass = new SkijaTrailRenderer.WorkerPass()) {
            var src = pass.targets[0];
            SkijaTrailRenderer.ensureTarget(gpu.context, src, 256, 256);
            var bytes = ByteBuffer.allocateDirect(256 * 256 * 4);
            for (int a = 255; a >= 0; a--) {
                for (int c = 0; c < 256; c++) {
                    bytes.put((byte) c).put((byte) (255 - c)).put((byte) 0).put((byte) a);
                }
            }
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, src.texture);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 256, 256,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes.flip());
            int output = pass.resolve(0, 256, 256);
            try {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, output);
                GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes.clear());
                for (int a = 0; a < 256; a++) {
                    for (int c = 0; c < 256; c++) {
                        int offset = (a * 256 + c) * 4;
                        int expected = a == 0 ? c : Math.min(255, (c * 255 + a / 2) / a);
                        assertEquals(expected, bytes.get(offset) & 255);
                        assertEquals(a, bytes.get(offset + 3) & 255);
                    }
                }
            } finally {
                GL11.glDeleteTextures(output);
            }
        }
    }

    @Test
    void gpuGlowWritesColoredRowAndOffsetAtlasCell() throws Exception {
        try (Gpu gpu = new Gpu();
             var file = getClass().getResourceAsStream("/muonium/fonts/sfbold.otf")) {
            assertNotNull(file);
            byte[] data = file.readAllBytes();
            var awt = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
            SkijaText.register(awt, data);
            try (var font = new com.muoniumplayer.core.rendering.font.CFontRenderer(awt, 24f)) {
                for (int variant = 0; variant < 4; variant++) {
                    boolean row = variant == 3;
                    int w = row ? 128 : 96, h = row ? 48 : 96;
                    int x = row ? 0 : 143, y = row ? 0 : 13;
                    var glow = new com.muoniumplayer.core.rendering.font.GpuTextGlow(font, row ? "Glow" : "A",
                            w, h, 24, 1, .8f, 0xff6020, row, 0xff8040, Math.min(2, variant));
                    assertTrue(SkijaTrailRenderer.renderGlow(glow, gpu.texture, x, y, gpu.capacityWidth, gpu.capacityHeight));
                    ByteBuffer pixels = gpu.read(256, 128);
                    int coverage = 0, warm = 0;
                    for (int j = y; j < y + h; j++) for (int i = x; i < x + w; i++) {
                        int p = (j * 256 + i) * 4;
                        int a = Byte.toUnsignedInt(pixels.get(p + 3));
                        coverage += a;
                        if (a > 2 && Byte.toUnsignedInt(pixels.get(p)) > Byte.toUnsignedInt(pixels.get(p + 2))) warm++;
                    }
                    assertTrue(coverage > 500 && warm > 8, "empty or untinted GPU glow, row=" + row);
                    var recolored = new com.muoniumplayer.core.rendering.font.GpuTextGlow(font, glow.text(),
                            w, h, 24, 1, .43f, 0x2860ff, row, 0x80D0FF, glow.tier());
                    assertTrue(SkijaTrailRenderer.renderGlow(recolored, gpu.texture, x, y, gpu.capacityWidth, gpu.capacityHeight));
                    ByteBuffer hit = gpu.read(256, 128);
                    assertNotEquals(pixels, hit, "新的光色和强度必须进入合成");
                    com.muoniumplayer.core.rendering.font.GpuTextGlow.releaseGlFields();
                    assertTrue(SkijaTrailRenderer.renderGlow(recolored, gpu.texture, x, y, gpu.capacityWidth, gpu.capacityHeight));
                    assertEquals(hit, gpu.read(256, 128), "换色命中必须与完全重绘逐像素一致");
                    if (variant == 2) {
                        // 同一字的两档分别在不同位置绘制，验证分组和立即提交的完整 RGBA。
                        assertTrue(SkijaTrailRenderer.renderGlow(glow, gpu.texture, 0, y,
                                gpu.capacityWidth, gpu.capacityHeight));
                        ByteBuffer separate = gpu.read(256, 128);
                        assertTrue(SkijaTrailRenderer.renderGlow(recolored, gpu.texture, 0, y,
                                gpu.capacityWidth, gpu.capacityHeight));
                        assertTrue(SkijaTrailRenderer.renderGlow(glow, gpu.texture, x, y,
                                gpu.capacityWidth, gpu.capacityHeight));
                        com.muoniumplayer.core.rendering.font.GpuTextGlow.releaseGlFields();
                        SkijaHost.beginOffscreenBatch();
                        try {
                            assertFalse(SkijaTrailRenderer.canPairGlyph());
                            assertTrue(SkijaTrailRenderer.renderGlow(glow, gpu.texture, 0, y,
                                    gpu.capacityWidth, gpu.capacityHeight));
                            assertTrue(SkijaTrailRenderer.canPairGlyph());
                            assertTrue(SkijaTrailRenderer.renderGlow(recolored, gpu.texture, x, y,
                                    gpu.capacityWidth, gpu.capacityHeight));
                            assertFalse(SkijaTrailRenderer.canPairGlyph());
                        } finally {
                            SkijaHost.endOffscreenBatch();
                        }
                        assertEquals(separate, gpu.read(256, 128));
                        assertFalse(SkijaTrailRenderer.canPairGlyph());
                        hit = separate;
                        // 中途开唱、完成全部预热、预热途中重载。颜色和强度始终取正式帧。
                        for (int steps = 3; steps <= 6; steps++) {
                            SkijaTrailRenderer.release();
                            for (int i = 0; i < steps; i++) {
                                assertTrue(SkijaTrailRenderer.prepareFirstGlyph(glow), "第 " + i + " 步");
                            }
                            if (steps == 6) assertFalse(SkijaTrailRenderer.prepareFirstGlyph(glow));
                            assertEquals(hit, gpu.read(256, 128), "预热不能改写正式纹理");
                            if (steps == 5) com.muoniumplayer.core.rendering.font.GpuTextGlow.releaseGlFields();
                            assertTrue(SkijaTrailRenderer.renderGlow(recolored, gpu.texture, x, y,
                                    gpu.capacityWidth, gpu.capacityHeight));
                            assertEquals(hit, gpu.read(256, 128), "分步预热必须与同步烘焙逐像素一致");
                            assertFalse(SkijaTrailRenderer.needsGlyphWarmup());
                        }
                        // Drive the borrowed-context branch on this GL fixture. It exercises the
                        // interrupted pyramid, not the Vulkan layout transitions or image copies.
                        for (int steps = 1; steps <= 9; steps++) {
                            SkijaTrailRenderer.release();
                            int count = steps;
                            // gpu.read changes GL bindings. Unlike a real Vulkan context this
                            // test device needs the host's GL handoff before starting Skia.
                            assertTrue(SkijaHost.renderOffscreen(() -> {
                                boolean previous = SkijaImages.usesRasterTextures();
                                try {
                                    SkijaImages.useRasterTextures(true);
                                    for (int i = 0; i < count; i++) assertTrue(SkijaTrailRenderer.prepareFirstGlyph(glow));
                                    if (count == 9) assertFalse(SkijaTrailRenderer.prepareFirstGlyph(glow));
                                } finally {
                                    SkijaImages.useRasterTextures(previous);
                                }
                            }));
                            assertEquals(hit, gpu.read(256, 128), "预热不应接触图集");
                            assertTrue(SkijaTrailRenderer.renderGlow(recolored, gpu.texture, x, y,
                                    gpu.capacityWidth, gpu.capacityHeight));
                            assertEquals(hit, gpu.read(256, 128), "在第 " + steps + " 步转正式绘制仍应逐像素一致");
                        }
                    }
                    System.out.println("[GpuGlow] variant=" + variant + " row=" + row + " alpha=" + coverage + " warm=" + warm);
                }
            } finally {
                com.muoniumplayer.core.rendering.font.GpuTextGlow.release();
            }
        }
    }

    @Test
    void sparseTrailsMatchFullConversionAndErasePreviousStrokesInBatches() throws Exception {
        int w = 768, h = 384;
        try (Gpu gpu = new Gpu();
             Picture old = recording(w / 2f, h / 2f, new float[]{240, 370}, new float[]{120, 180},
                     0xff8040, 1, false);
             Picture current = recording(w / 2f, h / 2f, XS, YS, 0x4080ff, .8f, true)) {
            assertNull(HuiguangTrailCanvas.inkBounds(old, w, h));
            assertNotNull(HuiguangTrailCanvas.inkBounds(current, w, h));
            // The dedicated Sonnet slot always converts the entire rectangle.
            gpu.render(current, w, h, SkijaTrailRenderer.SONNET_SLOT);
            ByteBuffer expected = gpu.read(w, h);
            gpu.render(old, w, h, 0);
            assertNotEquals(expected, gpu.read(w, h));
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(3, 5, 27, 39);
            GL11.glClearColor(.25f, .5f, .75f, 1f);
            SkijaHost.beginOffscreenBatch();
            try {
                gpu.render(current, w, h, 0);
                gpu.render(old, w, h, 1);
                gpu.render(current, w, h, 2);
            } finally {
                SkijaHost.endOffscreenBatch();
            }
            int[] box = new int[4];
            float[] color = new float[4];
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, box);
            GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, color);
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertArrayEquals(new int[]{3, 5, 27, 39}, box);
            assertArrayEquals(new float[]{.25f, .5f, .75f, 1f}, color);
            assertEquals(expected, gpu.read(w, h));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void realGpuPreservesAlphaOrientationOverlapAndReusedTargetSizes() throws Exception {
        try (Gpu gpu = new Gpu()) {
            System.out.println("[GpuTrails] Renderer: " + GL11.glGetString(GL11.GL_RENDERER));
            for (int i = 0; i < 8; i++) {
                float width = i == 4 ? 511.5f : i == 5 ? 47.5f : 113f;
                float height = i == 4 ? 257.5f : i == 5 ? 29.5f : 57f;
                float[] xs = i == 6 ? new float[] {42f, 42f, 42f} : XS;
                float[] ys = i == 6 ? new float[] {21f, 21f, 21f} : YS;
                float alpha = i == 1 ? .08f : i == 2 ? 1f : .75f;
                int color = i == 3 ? 0 : i == 7 ? 0xFFFFFF : 0xF08030;
                boolean overlap = i == 2;
                assertTrue(HuiguangTrailCanvas.begin(width, height, 0f, 0f));
                draw(xs, ys, color, alpha, overlap);
                int[] expected = HuiguangTrailCanvas.readPixelsAbgr();
                int w = HuiguangTrailCanvas.canvasWidth(), h = HuiguangTrailCanvas.canvasHeight();
                try (Picture picture = recording(width, height, xs, ys, color, alpha, overlap)) {
                    gpu.render(picture, w, h, i % 4);
                }
                compare(expected, gpu.read(w, h), "case=" + i, w, h);
            }
            SkijaTrailRenderer.release();
            try (Picture picture = recording(113f, 57f, XS, YS, 0xF08030, .75f, false)) {
                gpu.render(picture, 226, 114, 0);
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void wideAndTallSlotsKeepOneSourceSurfaceAfterGrowingBothAxes() throws Exception {
        try (Gpu gpu = new Gpu(); Picture picture = recording(113f, 57f, XS, YS, 0xF08030, .75f, false)) {
            Field targetField = SkijaTrailRenderer.class.getDeclaredField("TARGET");
            targetField.setAccessible(true);
            Object target = targetField.get(null);
            Field surface = target.getClass().getDeclaredField("surface");
            surface.setAccessible(true);

            gpu.render(picture, 1024, 256, 0);
            gpu.render(picture, 512, 512, SkijaTrailRenderer.SONNET_SLOT);
            Object grown = surface.get(target);
            assertNotNull(grown);
            for (int i = 0; i < 3; i++) {
                gpu.render(picture, 1024, 256, 0);
                assertSame(grown, surface.get(target));
                gpu.render(picture, 512, 512, SkijaTrailRenderer.SONNET_SLOT);
                assertSame(grown, surface.get(target));
            }
            SkijaTrailRenderer.release();
            assertNull(surface.get(target));
            gpu.render(picture, 226, 114, 0);
            assertNotSame(grown, surface.get(target));
        }
    }

    @Test
    void ggtuBorrowsOnlyTheRealColorAndRestoresSeparateBindings() throws Exception {
        try (Gpu gpu = new Gpu()) {
            gpu.read(1, 1);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            int[] borrowed = {0};
            try {
                GgtuFrame.compositeGl(gpu.texture, fbo -> {
                    borrowed[0] = fbo;
                    assertNotEquals(0, fbo);
                    assertNotEquals(gpu.fbo, fbo);
                    assertEquals(fbo, GgtuFrame.destination());
                    GL11.glClearColor(1f, 0f, 1f, 1f);
                    GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                });
                assertTrue(GgtuFrame.handled(), "mid-frame swaps must leave the next HUD alone");
                assertEquals(0, GgtuFrame.destination());
                assertEquals(gpu.fbo, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                ByteBuffer pixel = gpu.read(1, 1);
                assertEquals(255, pixel.get(0) & 255);
                assertEquals(0, pixel.get(1));
                assertEquals(255, pixel.get(2) & 255);
                assertThrows(IllegalStateException.class, () -> GgtuFrame.compositeGl(gpu.texture, fbo -> {
                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                    throw new IllegalStateException("aborted draw");
                }));
                assertEquals(0, GgtuFrame.destination());
                assertEquals(gpu.fbo, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, borrowed[0]);
                assertEquals(GL11.GL_NONE, GL30.glGetFramebufferAttachmentParameteri(
                        GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                        GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
                GgtuFrame.compositeGl(0, fbo -> fail("missing texture must fall back"));
                assertFalse(GgtuFrame.handled());
            } finally {
                GgtuFrame.release();
            }
            assertFalse(GL30.glIsFramebuffer(borrowed[0]));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void cachedHudBlitSamplesUnitZeroAndRestoresActiveTextureAfterRebuild() throws Exception {
        try (Gpu gpu = new Gpu()) {
            int source = GL11.glGenTextures();
            try {
                ByteBuffer color = ByteBuffer.allocateDirect(4);
                color.put(new byte[]{(byte) 225, 37, 91, (byte) 255}).flip();
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, source);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
                gpu.read(1, 1); // Attach the destination, as the HUD host does.

                for (int active : new int[]{GL13.GL_TEXTURE0 + 3, GL13.GL_TEXTURE0, GL13.GL_TEXTURE0 + 3}) {
                    GL13.glActiveTexture(GL13.GL_TEXTURE0);
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, gpu.texture);
                    GL13.glActiveTexture(active);
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, gpu.texture);
                    if (active == GL13.GL_TEXTURE0) SkijaGlBlit.release();
                    assertTrue(SkijaGlBlit.blitPremul(source, gpu.fbo, 16, 8));
                    assertEquals(active, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                    assertEquals(gpu.texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                    GL13.glActiveTexture(GL13.GL_TEXTURE0);
                    assertEquals(gpu.texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                    ByteBuffer pixel = gpu.read(1, 1);
                    for (int i = 0; i < 4; i++) assertEquals(color.get(i), pixel.get(i));
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                }

                HudRegions regions = new HudRegions();
                regions.reset(16, 8);
                float[] identity = {1,0,0, 0,1,0, 0,0,1};
                regions.include(identity, 1, 0, 4, 2, 0);
                regions.include(identity, 9, 4, 3, 3, 0);
                for (boolean enabled : new boolean[]{true, false}) {
                    GL11.glDisable(GL11.GL_SCISSOR_TEST);
                    GL11.glClearColor(0, 0, 0, 0);
                    GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                    GL11.glScissor(4, 3, 2, 1);
                    if (enabled) GL11.glEnable(GL11.GL_SCISSOR_TEST);
                    assertTrue(SkijaGlBlit.blitPremul(source, gpu.fbo, 16, 8, regions));
                    int[] box = new int[4];
                    GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, box);
                    assertArrayEquals(new int[]{4,3,2,1}, box);
                    assertEquals(enabled, GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                    ByteBuffer pixels = gpu.read(16, 8);
                    for (int y = 0; y < 8; y++) {
                        for (int x = 0; x < 16; x++) {
                            boolean covered = (x >= 1 && x < 5 && y >= 6)
                                    || (x >= 9 && x < 12 && y >= 1 && y < 4);
                            for (int c = 0; c < 4; c++) {
                                assertEquals(covered ? color.get(c) & 255 : 0,
                                        pixels.get((16*y+x)*4+c) & 255, x + "/" + y + "/" + c);
                            }
                        }
                    }
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                }
            } finally {
                SkijaGlBlit.release();
                GL11.glDeleteTextures(source);
            }
        }
    }

    @Test
    void conversionMatchesRasterIntegerUnpremultiplyAndRestoresGlStateEvenOnFailure() throws Exception {
        try (Gpu gpu = new Gpu(); PictureRecorder recorder = new PictureRecorder(); Paint paint = new Paint()) {
            Canvas canvas = recorder.beginRecording(Rect.makeWH(64, 32));
            canvas.clear(0);
            int[] colors = {0x803418E7, 0xFF40A030, 0x0100FFFF, 0x400080FF};
            for (int i = 0; i < colors.length; i++) {
                paint.setColor(colors[i]);
                canvas.drawRect(Rect.makeXYWH(i * 16, 0, 16, 32), paint);
            }
            try (Picture picture = recorder.finishRecordingAsPicture()) {
                assertTrue(HuiguangTrailCanvas.beginRecording(32f, 16f, 0f, 0f));
                try (Picture empty = HuiguangTrailCanvas.finishRecording()) {
                    assertNotNull(empty);
                }
                assertTrue(HuiguangTrailCanvas.rasterize(picture));
                int[] expected = HuiguangTrailCanvas.readPixelsAbgr();
                gpu.render(picture, 64, 32, 0);
                ByteBuffer actual = gpu.read(64, 32);
                for (int i = 0; i < expected.length; i++) {
                    for (int c = 0; c < 4; c++) {
                        assertEquals(expected[i] >>> (c * 8) & 255, actual.get(i * 4 + c) & 255,
                                "solid color byte " + c + " at " + i);
                    }
                }
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, gpu.fbo);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                GL11.glViewport(2, 3, 41, 37);
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL11.glScissor(4, 5, 21, 19);
                GL11.glEnable(GL11.GL_BLEND);
                GL14.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_SRC_ALPHA, GL11.GL_ONE);
                GL11.glEnable(GL11.GL_DITHER);
                GL11.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
                GL11.glClearColor(.13f, .27f, .39f, .51f);
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + 3);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, gpu.texture);
                gpu.render(picture, 64, 32, 0);
                assertTrue(GL11.glIsEnabled(GL11.GL_DITHER));
                assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
                assertTrue(GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB));
                assertEquals(GL13.GL_TEXTURE0 + 3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                assertEquals(gpu.texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(gpu.fbo, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                int[] viewport = new int[4];
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                assertArrayEquals(new int[] {2, 3, 41, 37}, viewport);
                assertThrows(IllegalStateException.class, () -> SkijaHost.renderOffscreen(() -> {
                    GL11.glDisable(GL11.GL_DITHER);
                    GL11.glDisable(GL11.GL_BLEND);
                    GL11.glViewport(0, 0, 2, 2);
                    throw new IllegalStateException("GPU operation rejected");
                }));
                assertTrue(GL11.glIsEnabled(GL11.GL_DITHER));
                assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                assertArrayEquals(new int[] {2, 3, 41, 37}, viewport);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        }
    }

    @Test
    void skijaGpuWorkPreservesIndexedTargetsAndSplitFbos() throws Exception {
        try (Gpu gpu = new Gpu(); Paint paint = new Paint()) {
            int readFbo = GL30.glGenFramebuffers();
            try {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, gpu.fbo);
                GL30.glDisablei(GL11.GL_BLEND, 0);
                GL30.glEnablei(GL11.GL_BLEND, 1);
                GL30.glColorMaski(0, true, false, true, false);
                GL30.glColorMaski(1, false, true, false, true);
                assertTrue(SkijaHost.renderOffscreen(() -> {
                    try (Surface layer = Surface.makeRenderTarget(gpu.context, false, ImageInfo.makeN32Premul(64, 64));
                         BackendRenderTarget window = BackendRenderTarget.makeGL(64, 64, 0, 0, 0, FramebufferFormat.GR_GL_RGBA8);
                         Surface output = Surface.wrapBackendRenderTarget(gpu.context, window, SurfaceOrigin.BOTTOM_LEFT,
                                 ColorType.RGBA_8888, ColorSpace.getSRGB())) {
                        layer.getCanvas().clear(0);
                        layer.getCanvas().drawRect(Rect.makeXYWH(2, 2, 48, 48), paint.setColor(0xCC334455));
                        try (var image = layer.makeImageSnapshot()) {
                            output.getCanvas().drawImage(image, 0f, 0f);
                            gpu.context.flushAndSubmit(output);
                        }
                    }
                }));
                assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
                assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
                int[] mask = new int[4];
                GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 0, mask);
                assertArrayEquals(new int[]{1, 0, 1, 0}, mask);
                GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 1, mask);
                assertArrayEquals(new int[]{0, 1, 0, 1}, mask);
                assertEquals(readFbo, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(gpu.fbo, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GL30.glDeleteFramebuffers(readFbo);
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "muonium.debug.glass", matches = "true")
    void glassCapturePreservesSourceReadBufferAndCallerDrawTargets() throws Exception {
        try (Gpu gpu = new Gpu()) {
            int sourceFbo = GL30.glGenFramebuffers();
            try {
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, gpu.fbo);
                for (int index = 0; index < 2; index++) {
                    GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + index,
                            GL11.GL_TEXTURE_2D, gpu.texture, 0);
                }
                GL20.glDrawBuffers(new int[]{GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1});
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFbo);
                GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                        GL11.GL_TEXTURE_2D, gpu.texture, 0);
                GL11.glReadBuffer(GL11.GL_NONE);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL11.glClearColor(1, 0, 1, 0);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GL11.glScissor(1, 1, 2, 2);
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL30.glColorMaski(1, false, true, false, true);
                int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                long previousCaptures = GlassBackdrop.captures();

                GlassBackdrop.captureTopmostNow(sourceFbo, 64, 64);

                assertEquals(previousCaptures + 1, GlassBackdrop.captures());
                assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                assertEquals(binding, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(gpu.fbo, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(GL30.GL_COLOR_ATTACHMENT1, GL11.glGetInteger(GL20.GL_DRAW_BUFFER1));
                int[] mask = new int[4];
                GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 1, mask);
                assertArrayEquals(new int[]{0, 1, 0, 1}, mask);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFbo);
                assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_READ_BUFFER));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                boolean top = GlassBackdrop.pushTopmost();
                try {
                    assertTrue(SkijaHost.renderOffscreen(() -> {
                        var image = GlassBackdrop.image();
                        assertNotNull(image);
                        int w = image.getWidth(), h = image.getHeight();
                        try (var target = Surface.makeRenderTarget(gpu.context, false, ImageInfo.makeN32Premul(w, h));
                             var pixels = new io.github.humbleui.skija.Bitmap()) {
                            target.getCanvas().clear(0);
                            target.getCanvas().drawImage(image, 0, 0);
                            assertTrue(pixels.allocN32Pixels(w, h));
                            assertTrue(target.readPixels(pixels, 0, 0));
                            assertEquals(0xffff00ff, pixels.getColor(w - 2, h / 2),
                                    "stale scissor must not leave the edge uncaptured or transparent");
                        }
                    }));
                } finally {
                    GlassBackdrop.popTopmost(top);
                }
            } finally {
                GlassBackdrop.invalidate();
                GL30.glDeleteFramebuffers(sourceFbo);
            }
        }
    }

    @Test
    void restoringVaoDoesNotRebindItsDeletedIndexBufferByName() throws Exception {
        try (Gpu gpu = new Gpu()) {
            int vao = GL30.glGenVertexArrays();
            int ebo = GL15.glGenBuffers();
            try {
                GL30.glBindVertexArray(vao);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, 16, GL15.GL_STATIC_DRAW);
                GL30.glBindVertexArray(0);
                GL15.glDeleteBuffers(ebo);
                GL30.glBindVertexArray(vao);
                assertFalse(GL15.glIsBuffer(ebo));
                assertEquals(ebo, GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));

                assertTrue(SkijaHost.renderOffscreen(() -> GL30.glBindVertexArray(0)));

                assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
                assertEquals(ebo, GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GL30.glDeleteVertexArrays(vao);
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "muonium.test.gpuTrailBenchmark", matches = "true")
    void warmPathReportsCpuTimeAllocationAndCompletedGpuWork() throws Exception {
        try (Gpu gpu = new Gpu()) {
            float[][] xs = new float[12][21], ys = new float[12][21];
            for (int line = 0; line < xs.length; line++) {
                for (int p = 0; p < 21; p++) {
                    xs[line][p] = 15f + p * 23f;
                    ys[line][p] = 20f + line * 23f + (float) Math.sin(p * .4 + line) * 9f;
                }
            }
            int width = 1024, height = 640;
            ByteBuffer upload = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
            com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
            long thread = Thread.currentThread().threadId();
            int rounds = 24;
            double[] cpuMs = new double[rounds], gpuMs = new double[rounds];
            long[] allocations = new long[2];
            for (int mode = 0; mode < 2; mode++) {
                for (int frame = -8; frame < rounds; frame++) {
                    GL11.glFinish();
                    long beforeBytes = bean.getThreadAllocatedBytes(thread);
                    long start = System.nanoTime();
                    if (mode == 0) assertTrue(HuiguangTrailCanvas.begin(512, 320, 0, 0));
                    else assertTrue(HuiguangTrailCanvas.beginRecording(512, 320, 0, 0));
                    for (int line = 0; line < xs.length; line++) {
                        HuiguangTrailCanvas.strokeTrail(xs[line], ys[line], 21, 0x4080FF, .65f, 10f);
                    }
                    if (mode == 0) {
                        int[] pixels = HuiguangTrailCanvas.readPixelsAbgr();
                        upload.clear();
                        upload.asIntBuffer().put(pixels);
                        GL13.glActiveTexture(GL13.GL_TEXTURE0);
                        GL11.glBindTexture(GL11.GL_TEXTURE_2D, gpu.texture);
                        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
                        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
                        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, width, height,
                                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, upload);
                    } else {
                        try (Picture picture = HuiguangTrailCanvas.finishRecording()) {
                            gpu.render(picture, width, height, 0);
                        }
                    }
                    double submitMs = (System.nanoTime() - start) / 1_000_000.0;
                    long allocated = bean.getThreadAllocatedBytes(thread) - beforeBytes;
                    GL11.glFinish();
                    double completedMs = (System.nanoTime() - start) / 1_000_000.0;
                    if (frame >= 0) {
                        (mode == 0 ? cpuMs : gpuMs)[frame] = completedMs;
                        allocations[mode] += allocated;
                        if (frame == rounds - 1) System.out.printf(Locale.ROOT,
                                "[GpuTrails/bench] mode=%s last submit=%.3fms completed=%.3fms%n",
                                mode == 0 ? "CPU" : "GPU", submitMs, completedMs);
                    }
                }
            }
            Arrays.sort(cpuMs);
            Arrays.sort(gpuMs);
            System.out.printf(Locale.ROOT,
                    "[GpuTrails/bench] 1024x640 12 trails | completed median CPU=%.3fms GPU=%.3fms | Java allocation CPU=%d GPU=%d bytes/frame%n",
                    cpuMs[rounds / 2], gpuMs[rounds / 2], allocations[0] / rounds, allocations[1] / rounds);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "muonium.test.gpuGlyphWorker", matches = "true")
    void sharedGlyphsAreSingleUseAndMatchWindowPixelsAcrossRestarts() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (Gpu gpu = new Gpu(); var input = getClass().getResourceAsStream("/muonium/fonts/sfregular.otf")) {
            assertNotNull(input);
            byte[] bytes = input.readAllBytes();
            var awt = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(bytes));
            SkijaText.register(awt, bytes);
            try (var font = new com.muoniumplayer.core.rendering.font.CFontRenderer(awt, 40f)) {
                var variants = new GpuTextGlow.Tint[]{new GpuTextGlow.Tint(.021f, 0x805DDA),
                        new GpuTextGlow.Tint(.35f, 0x0A74E8), new GpuTextGlow.Tint(.4375f, 0xFFEA90)};
                int w = 161, h = 183, pad = 65;
                var requests = new GpuTextGlow[variants.length];
                for (int i = 0; i < variants.length; i++) {
                    var tint = variants[i];
                    requests[i] = new GpuTextGlow(font, "A", w, h, pad, 1.3f, tint.strength(), tint.rgb(), false);
                    assertTrue(SkijaTrailRenderer.renderGlow(requests[i], gpu.texture, i * w, 0,
                            gpu.capacityWidth, gpu.capacityHeight));
                }
                ByteBuffer reference = gpu.read(w * variants.length, h);
                var page = new GlGlyphWorker.Destination();
                for (int round = 0; round < 2; round++) {
                    awaitGpu(() -> {
                        GlGlyphWorker.tick();
                        return GlGlyphWorker.available();
                    });
                    var cancelled = GlGlyphWorker.submit(requests[0], variants);
                    assertNotNull(cancelled);
                    cancelled.close();
                    assertTrue(cancelled.cancelled());
                    assertFalse(GlGlyphWorker.copy(requests[0], gpu.texture, 0, 0, gpu.capacityWidth, gpu.capacityHeight));
                    GlGlyphWorker.Ticket[] next = new GlGlyphWorker.Ticket[1];
                    awaitGpu(() -> (next[0] = GlGlyphWorker.submit(requests[0], variants)) != null);
                    try (var ticket = next[0]) {
                        ticket.target(page);
                        awaitGpu(ticket::ready);
                        GL11.glClearColor(0f, 0f, 0f, 0f);
                        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                        GL11.glViewport(8, 9, 33, 71);
                        var other = new GpuTextGlow(font, "B", w, h, pad, 1.3f, variants[0].strength(),
                                variants[0].rgb(), false);
                        assertFalse(GlGlyphWorker.copy(other, gpu.texture, 0, 0, gpu.capacityWidth, gpu.capacityHeight));
                        for (int i = requests.length - 1; i >= 0; i--) {
                            assertTrue(GlGlyphWorker.copy(requests[i], gpu.texture, i * w, 0, gpu.capacityWidth, gpu.capacityHeight));
                            assertFalse(GlGlyphWorker.copy(requests[i], gpu.texture, i * w, 0, gpu.capacityWidth, gpu.capacityHeight));
                        }
                        assertEquals(3, ticket.copies());
                        int[] viewport = new int[4];
                        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                        assertArrayEquals(new int[]{8, 9, 33, 71}, viewport);
                        assertEquals(reference, gpu.read(w * variants.length, h));
                        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                    }
                    // 同一次交接中的三张单色晕格，尺寸和字形各异，逆序领取也不能串格。
                    var singles = new GpuTextGlow[3];
                    for (int i = 0; i < singles.length; i++) {
                        singles[i] = new GpuTextGlow(font, String.valueOf((char) ('B' + i)),
                                w - 3 * i, h - i, pad, 1.3f, variants[i].strength(), variants[i].rgb(), false);
                        assertTrue(SkijaTrailRenderer.renderGlow(singles[i], gpu.texture, i * w, 0,
                                gpu.capacityWidth, gpu.capacityHeight));
                    }
                    ByteBuffer grouped = gpu.read(w * singles.length, h);
                    awaitGpu(() -> (next[0] = GlGlyphWorker.submitSingles(singles)) != null);
                    try (var ticket = next[0]) {
                        ticket.target(page);
                        awaitGpu(ticket::ready);
                        assertEquals(3, ticket.glyphCount());
                        assertFalse(GlGlyphWorker.copy(requests[0], gpu.texture, 0, 0,
                                gpu.capacityWidth, gpu.capacityHeight));
                        for (int i = singles.length - 1; i >= 0; i--) {
                            // 先清掉将要覆盖的有效区域，保留不同尺寸间的空隙。
                            GL11.glEnable(GL11.GL_SCISSOR_TEST);
                            GL11.glScissor(i * w, 0, singles[i].width(), singles[i].height());
                            GL11.glClearColor(0f, 0f, 0f, 0f);
                            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                            GL11.glDisable(GL11.GL_SCISSOR_TEST);
                            assertTrue(GlGlyphWorker.copy(singles[i], gpu.texture, i * w, 0,
                                    gpu.capacityWidth, gpu.capacityHeight));
                            assertFalse(GlGlyphWorker.copy(singles[i], gpu.texture, i * w, 0,
                                    gpu.capacityWidth, gpu.capacityHeight));
                        }
                        assertEquals(3, ticket.copies());
                        assertEquals(grouped, gpu.read(w * singles.length, h));
                        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                    }
                    GlGlyphWorker.stop();
                    assertFalse(GlGlyphWorker.available());
                }
            } finally {
                GlGlyphWorker.stop();
                GpuTextGlow.release();
            }
        }
    }

    @Test
    void fourLayerStrokesTrackSkiaAcrossClippingOverlapAndStalePictures() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (Gpu gpu = new Gpu()) {
            int w = 256, h = 128;
            for (int frame = 0; frame < 5; frame++) {
                assertTrue(HuiguangTrailCanvas.beginRecording(w / 2f, h / 2f, 0, 0));
                for (int n = 0; n < 4; n++) {
                    float[] x = new float[21], y = new float[21];
                    for (int i = 0; i < x.length; i++) {
                        x[i] = -5f + i * 6.8f;
                        y[i] = 15f + 12 * n + (float) Math.sin(i * .51 + n + frame) * 12;
                    }
                    if (frame == 4) {
                        x[20] = x[0];
                        y[20] = y[0];
                    }
                    HuiguangTrailCanvas.strokeTrail(x, y, 21, 0x32a5ff + 0x271100 * n, .2f + .15f * n, 10f);
                }
                try (Picture recorded = HuiguangTrailCanvas.finishRecording()) {
                    if (frame == 4) assertNull(HuiguangTrailCanvas.strokes(recorded, w, h), "closed path uses the solid brush");
                    else assertNotNull(HuiguangTrailCanvas.strokes(recorded, w, h));
                    assertNull(HuiguangTrailCanvas.strokes(recorded, w - 1, h));
                    gpu.render(recorded, w, h, 0);
                    ByteBuffer direct = gpu.read(w, h);
                    // Starting a new recording retires the borrowed points, not the sealed Picture.
                    try (Picture other = recording(128f, 64f, XS, YS, 0x102030, .4f, false)) {
                        assertNull(HuiguangTrailCanvas.strokes(recorded, w, h));
                        gpu.render(recorded, w, h, 0);
                        int[] reference = new int[w * h];
                        gpu.read(w, h).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(reference);
                        compare(reference, direct, "direct=" + frame, w, h);
                    }
                }
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            HuiguangTrailCanvas.close();
        }
    }

    @Test
    void tiledTrailsMatchInstancedBlendingAndKeepIndependentGlState() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        try (Gpu gpu = new Gpu()) {
            int w = 256, h = 128;
            for (int count : new int[]{32, 2, 17, 1}) {
                assertTrue(HuiguangTrailCanvas.beginRecording(w / 2f, h / 2f, 0, 0));
                for (int n = 0; n < count; n++) {
                    float[] xs = new float[21], ys = new float[21];
                    for (int i = 0; i <= 20; i++) {
                        xs[i] = -4.25f + i * 6.95f;
                        ys[i] = 2.375f + n * 1.875f + (float) Math.sin(i * .31 + n) * 9f;
                    }
                    HuiguangTrailCanvas.strokeTrail(xs, ys, 21, (0xd46619 * (n + 1)) & 0xffffff,
                            .28f + n * .018f, 10f);
                }
                try (Picture picture = HuiguangTrailCanvas.finishRecording()) {
                    var strokes = HuiguangTrailCanvas.strokes(picture, w, h);
                    assertNotNull(strokes);
                    assertEquals(count, strokes.count());
                    gpu.render(picture, w, h, 0);
                    var expected = gpu.read(w, h);
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
                    GL30.glEnablei(GL11.GL_BLEND, 0);
                    GL30.glDisablei(GL11.GL_BLEND, 1);
                    GL30.glColorMaski(0, false, true, false, true);
                    GL30.glColorMaski(1, true, false, true, false);
                    GL11.glViewport(3, 4, 53, 49);
                    GL11.glEnable(GL11.GL_SCISSOR_TEST);
                    GL11.glScissor(12, 14, 20, 23);
                    GL11.glEnable(GL11.GL_CULL_FACE);
                    GL11.glEnable(GL11.GL_COLOR_LOGIC_OP);
                    int program = GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
                    int vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
                    SkijaHost.beginOffscreenBatch();
                    try {
                        assertTrue(SkijaTrailRenderer.renderCanvas(strokes, w, h, gpu.texture,
                                gpu.capacityWidth, gpu.capacityHeight, 0, gpu));
                    } finally {
                        SkijaHost.endOffscreenBatch();
                    }
                    assertEquals(program, GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM));
                    assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
                    assertEquals(gpu.fbo, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                    assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                    assertTrue(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
                    assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
                    assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                    assertTrue(GL11.glIsEnabled(GL11.GL_CULL_FACE));
                    assertTrue(GL11.glIsEnabled(GL11.GL_COLOR_LOGIC_OP));
                    int[] values = new int[4];
                    GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 0, values);
                    assertArrayEquals(new int[]{0, 1, 0, 1}, values);
                    GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 1, values);
                    assertArrayEquals(new int[]{1, 0, 1, 0}, values);
                    GL11.glGetIntegerv(GL11.GL_VIEWPORT, values);
                    assertArrayEquals(new int[]{3, 4, 53, 49}, values);
                    GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, values);
                    assertArrayEquals(new int[]{12, 14, 20, 23}, values);
                    assertEquals(expected, gpu.read(w, h), "笔画顺序或反预乘发生变化，笔数 " + count);
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                }
            }
        }
    }

    private static void awaitGpu(java.util.function.BooleanSupplier complete) throws InterruptedException {
        long start = System.nanoTime();
        while (!complete.getAsBoolean()) {
            assertTrue(System.nanoTime() - start < 10_000_000_000L, "GPU worker did not complete");
            Thread.sleep(1);
        }
    }
}

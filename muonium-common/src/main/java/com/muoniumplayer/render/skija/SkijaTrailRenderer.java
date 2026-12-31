package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.BlossomDraw;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.CanvasDraw;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.FramebufferFormat;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import io.github.humbleui.types.Rect;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.function.Consumer;

/**
 * GPU 拖尾：Skia 重放同一 Picture，然后在 GPU 内转成原管线的直通 RGBA8。
 * 不读回像素、不上传 CPU 位图。目标纹理归宿主；源表面只作串行转换暂存，
 * GL 命令顺序保证重用发生在上一次转换之后。同帧每行使用不同的目标槽位。
 */
public final class SkijaTrailRenderer {
    private static final boolean ENABLED = !"false".equalsIgnoreCase(
            System.getProperty("muonium.lyrics3d.gpuTrails", "true"));
    private static final Target TARGET = new Target();
    private static DirectContext owner;
    private static boolean glyphPipelineStarted;
    private static boolean trailStarted, primingFailed, conversionPending;
    private static GpuTextGlow.Primer primer;
    private static long primerRevision;
    private static int program, vao, outputFbo, sourceUniform, heightUniform, offsetUniform;
    private static long[] batchTimings;
    private static boolean unavailable;
    private static boolean logged;
    public static final int SONNET_SLOT = 4;
    private static Picture sonnetPicture;
    private static Object sonnetTexture;
    private static int sonnetGlId, sonnetWidth, sonnetHeight;

    private static final String VERTEX = """
            #version 150
            void main() {
                vec2 p = gl_VertexID == 0 ? vec2(-1.0, -1.0)
                       : gl_VertexID == 1 ? vec2(3.0, -1.0) : vec2(-1.0, 3.0);
                gl_Position = vec4(p, 0.0, 1.0);
            }
            """;
    private static final String FRAGMENT = """
            #version 150
            uniform sampler2D uSource;
            uniform int uHeight;
            uniform ivec2 uOffset;
            out vec4 fragColor;
            void main() {
                // Skia FBO: bottom-left. NativeImage/world UV: first row is the top.
                ivec2 p = ivec2(gl_FragCoord.xy) - uOffset;
                p.y = uHeight - 1 - p.y;
                vec4 sampleColor = texelFetch(uSource, p, 0);
                if (sampleColor.a == 0.0 || sampleColor.a == 1.0) {
                    fragColor = sampleColor;
                    return;
                }
                // Partial coverage uses exactly the same byte rounding as the CPU and Vulkan paths.
                ivec4 q = ivec4(floor(sampleColor * 255.0 + 0.5));
                ivec3 rgb = q.rgb;
                rgb = min(ivec3(255), (rgb * 255 + q.a / 2) / q.a);
                fragColor = vec4(vec3(rgb), float(q.a)) / 255.0;
            }
            """;

    static final class Target {
        int texture, fbo, width, height;
        int output, x, y, w, h;
        boolean glyph, direct;
        HuiguangTrailCanvas.InkBounds ink;
        Object pendingOwner;
        java.lang.ref.WeakReference<Object> checkedOwner;
        int checkedTexture;
        BackendRenderTarget backend;
        Surface surface;
        Surface blossomScratch;

        void close() {
            if (blossomScratch != null) blossomScratch.close();
            blossomScratch = null;
            if (surface != null) surface.close();
            if (backend != null) backend.close();
            if (fbo != 0) GL30.glDeleteFramebuffers(fbo);
            if (texture != 0) GL11.glDeleteTextures(texture);
            surface = null;
            backend = null;
            texture = fbo = width = height = 0;
            checkedOwner = null;
            pendingOwner = null;
        }
    }

    private SkijaTrailRenderer() {
    }

    public static boolean available() {
        // 实验放行移动端：真机验证 Skia GL 互操作（MobileGL/MobileGlues 翻译层之上）。
        // 失败路径不变：renderOn 抛错（含 GL 3.2 缺失）→ unavailable 熔断 → 同帧 CPU 回放；
        // 逃生开关 -Dmuonium.lyrics3d.gpuTrails=false 恒可强制 CPU。
        return !unavailable && !SkijaImages.usesRasterTextures() && canReplayPicture();
    }

    /** Both backends honor the user switch. Only the GL path touches the GL circuit breaker. */
    public static boolean canReplayPicture() {
        return ENABLED && SkijaHost.context() != null && !SkijaHost.isDisabled() && !SkijaHost.inFrame();
    }

    /** A Vulkan window lends its context to SkijaHost. Private D3D and worker contexts never qualify. */
    public static boolean isVulkanWindow(DirectContext context) {
        return context != null && SkijaImages.usesRasterTextures() && context == SkijaHost.context();
    }

    /** Replay synchronously. The caller owns the Picture and may close it immediately. */
    public static void replay(Surface surface, Picture picture, int width, int height) {
        var canvas = surface.getCanvas();
        int save = canvas.save();
        try {
            canvas.clipRect(Rect.makeWH(width, height));
            canvas.clear(0);
            canvas.drawPicture(picture);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    /** Both devices keep the original pixel grid. Never let a glyph transform escape the row. */
    public static HuiguangTrailCanvas.InkBounds drawCanvas(Surface surface, CanvasDraw draw, int width, int height) {
        Canvas canvas = surface.getCanvas();
        int save = canvas.save();
        try {
            canvas.clipRect(Rect.makeWH(width, height));
            canvas.clear(0);
            return draw.draw(canvas);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    public static boolean renderCanvas(CanvasDraw draw, int width, int height, int texture,
                                       int textureWidth, int textureHeight, int slot, Object textureOwner) {
        if (!available() || DxSession.active()) return false;
        // 分块合成没有纹理输入，也不调用 Ganesh。只有本批尚无 Skia 工作时才能独立交接状态。
        // 已经排队的混合批次仍由 renderRegion 统一处理，不能跨过同槽的待提交写入。
        if (!batching && primer == null && draw instanceof HuiguangTrailCanvas.Strokes strokes
                && slot >= 0 && slot < SONNET_SLOT && texture > 0
                && width > 0 && height > 0 && width <= textureWidth && height <= textureHeight
                && width == HuiguangTrailCanvas.canvasWidth() && height == HuiguangTrailCanvas.canvasHeight()
                && GL.getCapabilities().OpenGL32 && (owner == null || owner == SkijaHost.context())) {
            bindContext(SkijaHost.context());
            int tiles = GlTrailStrokes.tileProgram(strokes.count());
            if (tiles > 0) {
                ensureProgram();
                conversionPending = false;
                GlTrailStrokes.drawTiles(strokes, width, height, outputFbo, vao, texture, textureOwner);
                trailStarted = true;
                return true;
            }
        }
        return SkijaHost.renderOffscreen(() -> renderRegion(SkijaHost.context(), null, null, draw,
                width, height, texture, textureWidth, textureHeight, slot, 0, 0, null, textureOwner));
    }

    /** False means the caller must replay the Picture through the CPU fallback this frame. */
    public static boolean render(Picture picture, int width, int height,
                                 int texture, int textureWidth, int textureHeight, int slot) {
        return render(picture, width, height, texture, textureWidth, textureHeight, slot, null);
    }

    /** Supply the actual immutable-storage texture for validation across batches. */
    public static boolean render(Picture picture, int width, int height,
                                 int texture, int textureWidth, int textureHeight, int slot, Object textureOwner) {
        if (!available()) return false;
        if (DxSession.page(picture, null, texture, 0, 0, width, height)) return true;
        DirectContext context = SkijaHost.context();
        try {
            return SkijaHost.renderOffscreen(() -> renderRegion(context, picture, null, null,
                    width, height, texture, textureWidth, textureHeight, slot, 0, 0, null, textureOwner));
        } catch (Throwable failure) {
            unavailable = true;
            if (!logged) {
                logged = true;
                System.err.println("[MuoniumPlayer/GpuTrails] GPU 拖尾不可用，本帧及后续回放 CPU: " + failure);
            }
            return false;
        }
    }

    /** A different backend is about to write the dedicated texture. */
    public static void invalidateSonnet() {
        sonnetPicture = null;
        sonnetTexture = null;
    }

    /** Reuse a frozen scene without replaying it. */
    public static boolean renderSonnet(Picture picture, int width, int height, Object textureOwner,
                                       int texture, int textureWidth, int textureHeight) {
        if (!available()) return false;
        if (owner == SkijaHost.context() && sonnetPicture == picture && sonnetTexture == textureOwner
                && sonnetGlId == texture && sonnetWidth == width && sonnetHeight == height) return true;
        sonnetPicture = null;
        sonnetTexture = null;
        if (!render(picture, width, height, texture, textureWidth, textureHeight, SONNET_SLOT, textureOwner)) return false;
        sonnetPicture = picture;
        sonnetTexture = textureOwner;
        sonnetGlId = texture;
        sonnetWidth = width;
        sonnetHeight = height;
        return true;
    }

    /** Current GL context and state isolation are owned by the caller; also used by GPU tests. */
    static void renderOn(DirectContext context, Picture picture, int width, int height,
                         int texture, int textureWidth, int textureHeight, int slot) {
        renderOn(context, picture, width, height, texture, textureWidth, textureHeight, slot, null);
    }

    /** Optional phase timings are supplied only by the native GPU test probe. */
    static void renderOn(DirectContext context, Picture picture, int width, int height,
                         int texture, int textureWidth, int textureHeight, int slot, long[] phaseNanos) {
        renderRegion(context, picture, null, null, width, height, texture, textureWidth, textureHeight, slot, 0, 0, phaseNanos, null);
    }

    /** Render to an existing MC dynamic texture, including a subrectangle of a glyph page. */
    public static boolean renderGlow(GpuTextGlow glow, int texture, int x, int y, int capacityW, int capacityH) {
        if (!available() || !GpuTextGlow.enabled()) return false;
        if (DxSession.page(null, glow, texture, x, y, glow.width(), glow.height())) return true;
        if (GlGlyphWorker.copy(glow, texture, x, y, capacityW, capacityH)) return true;
        return SkijaHost.renderOffscreen(() -> renderRegion(SkijaHost.context(), null, glow, null,
                glow.width(), glow.height(), texture, capacityW, capacityH, 0, x, y, null, null));
    }

    private static void bindContext(DirectContext context) {
        if (owner == context) return;
        if (owner == null) {
            owner = context;
            return;
        }
        boolean active = batching;
        long[] timings = batchTimings;
        release();
        batching = active;
        batchTimings = timings;
        owner = context;
    }

    public static boolean needsGlyphWarmup() {
        if (glyphPipelineStarted || !GpuTextGlow.enabled()) return false;
        if (SkijaImages.usesRasterTextures()) return canReplayPicture();
        return available() && !DxSession.ready();
    }

    public static boolean needsWindowPreparation(boolean trails) {
        return !primingFailed && (!glyphPipelineStarted || conversionPending || trails && !trailStarted);
    }

    static void cancelWindowPreparation() {
        conversionPending = false;
        GpuTextGlow.Primer retired = primer;
        primer = null;
        if (retired != null) retired.close();
    }

    public static void prepareWindow(GpuTextGlow glow, boolean trails) {
        if (batching || !needsWindowPreparation(trails)) return;
        try {
            if (!canPrepare(glow.width(), glow.height()) || prepareTarget(glow.width(), glow.height())) return;
            SkijaHost.renderOffscreen(() -> {
                if (!glyphPipelineStarted) {
                    long revision = com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas.fontGeneration();
                    if (primerRevision != revision) cancelWindowPreparation();
                    if (primer == null) {
                        primer = glow.new Primer(owner);
                        primerRevision = revision;
                    }
                    if (primer.step(TARGET.surface)) {
                        cancelWindowPreparation();
                        glyphPipelineStarted = true;
                        conversionPending = true;
                    }
                } else if (conversionPending) {
                    Target scratch = group[1];
                    ensureTarget(owner, scratch, glow.width(), glow.height());
                    prepareConversion();
                    try {
                        attachOutput(scratch, scratch.texture, null);
                        TARGET.ink = null;
                        convert(TARGET, 0, 0, glow.width(), glow.height());
                    } finally {
                        detachOutput();
                        conversionPending = false;
                    }
                } else if (trails && !trailStarted) {
                    try (Picture picture = HuiguangTrailCanvas.prepareStroke()) {
                        replay(TARGET.surface, picture, 64, 64);
                        owner.flushAndSubmit(TARGET.surface);
                        trailStarted = true;
                    }
                }
            });
        } catch (RuntimeException | LinkageError failure) {
            cancelWindowPreparation();
            primingFailed = true;
            System.err.println("[MuoniumPlayer] 窗口预热失败，继续按需绘制 " + failure);
        }
    }


    /** Vulkan alternates two glyph targets. GL needs a small glyph as the first job of the batch. */
    public static boolean canPairGlyph() {
        if (SkijaImages.usesRasterTextures()) return canReplayPicture();
        return batching && queued == 1 && group[0].glyph && group[0].w <= 1024 && group[0].h <= 512;
    }

    public static boolean prepareFirstGlyph(GpuTextGlow glow) {
        try {
            // The first mask and blur stages only use Skia-owned surfaces. On Vulkan the
            // borrowed window context submits them without entering any OpenGL state guard.
            if (SkijaImages.usesRasterTextures()) {
                if (!needsGlyphWarmup()) return false;
                boolean step = glow.prepareFirstGlyph(SkijaHost.context());
                if (!step) glyphPipelineStarted = true;
                return step;
            }
            cancelWindowPreparation();
            if (!needsGlyphWarmup() || !canPrepare(glow.width(), glow.height())) return false;
            if (prepareTarget(glow.width(), glow.height())) return true;
            boolean[] prepared = {false};
            SkijaHost.renderOffscreen(() -> prepared[0] = glow.prepareFirstGlyph(owner));
            return prepared[0];
        } catch (RuntimeException | LinkageError failure) {
            glyphPipelineStarted = true;
            System.err.println("[MuoniumPlayer] GPU 字形预热失败，改用按需烘焙 " + failure);
            return false;
        }
    }

    private static boolean canPrepare(int width, int height) {
        return queued == 0 && width > 0 && width <= 1600 && height > 0 && height <= 1600
                && available() && !DxSession.ready() && GL.getCapabilities().OpenGL32;
    }

    /** One offscreen step per call. Never attach a world texture or consume a queued draw. */
    private static boolean prepareTarget(int width, int height) {
        DirectContext context = SkijaHost.context();
        if (context == owner && program != 0 && TARGET.surface != null
                && TARGET.width >= width && TARGET.height >= height) return false;
        return SkijaHost.renderOffscreen(() -> {
            if (owner != context) bindContext(context);
            else if (program == 0) ensureProgram();
            else ensureTarget(context, TARGET, width, height);
        });
    }

    public static void prepareSonnet(int width, int height, Consumer<Canvas> pass) {
        if (!canPrepare(width, height) || prepareTarget(width, height) || pass == null) return;
        SkijaHost.renderOffscreen(() -> {
            var canvas = TARGET.surface.getCanvas();
            int save = canvas.save();
            try {
                canvas.clipRect(Rect.makeWH(Math.min(width, 256), Math.min(height, 256)));
                canvas.clear(0);
                canvas.translate(128f, 128f);
                pass.accept(canvas);
            } finally {
                canvas.restoreToCount(save);
            }
            owner.flushAndSubmit(TARGET.surface);
        });
    }

    private static void renderRegion(DirectContext context, Picture picture, GpuTextGlow glow, CanvasDraw draw,
                                     int width, int height,
                                     int texture, int textureWidth, int textureHeight, int slot,
                                     int x, int y, long[] phaseNanos, Object textureOwner) {
        if (context == null || (picture == null && glow == null && draw == null)
                || texture <= 0 || slot < 0 || slot > SONNET_SLOT
                || width <= 0 || height <= 0 || width > 2048 || height > 1600
                || x < 0 || y < 0 || textureWidth < width + x || textureHeight < height + y
                || phaseNanos != null && phaseNanos.length < 3) {
            throw new IllegalArgumentException("Invalid GPU trail target");
        }
        if (!GL.getCapabilities().OpenGL32) throw new IllegalStateException("GPU trails require OpenGL 3.2");
        bindContext(context);
        cancelWindowPreparation();
        ensureProgram();
        // 快歌换句可同时有两行淡出和一行入场。只对花信的第三行按需扩容，避免行间提交并重置上下文。
        boolean largeRow = (queued == 1 || (queued == 2 && draw instanceof BlossomDraw && !group[1].glyph))
                && glow == null && slot < SONNET_SLOT && !group[0].glyph && height <= 1024;
        if (queued > 0 && (queued == group.length || (!largeRow && (width > 1024 || height > 512)) || phaseNanos != null)) {
            submitGroup();
            context.resetAll();
        }
        Target target = group[queued];
        ensureTarget(context, target, width, height);
        target.ink = picture != null && slot < SONNET_SLOT
                ? HuiguangTrailCanvas.inkBounds(picture, width, height) : null;
        long phaseStart = phaseNanos == null ? 0 : System.nanoTime();
        target.direct = false;
        if (draw != null) {
            if (draw instanceof HuiguangTrailCanvas.Strokes strokes && GlTrailStrokes.draw(target, strokes)) {
                target.direct = true;
                target.ink = strokes.inkBounds();
                context.resetAll();
            } else {
                if (draw instanceof BlossomDraw)
                    target.blossomScratch = BlossomDraw.primeMasks(target.surface, target.blossomScratch);
                target.ink = drawCanvas(target.surface, draw, width, height);
            }
            if (draw instanceof HuiguangTrailCanvas.Strokes) trailStarted = true;
        } else if (glow != null) {
            glow.drawGl(context, target.surface);
            if (!glow.row()) glyphPipelineStarted = true;
        }
        // Keep the original Skia clip. Changing it can change path AA even inside the bounds.
        else {
            if (slot < SONNET_SLOT && GlTrailStrokes.draw(target, picture, width, height)) {
                // The next Skia draw must not inherit bindings from the direct pass.
                target.direct = true;
                context.resetAll();
            } else {
                replay(target.surface, picture, width, height);
            }
            if (slot < SONNET_SLOT) trailStarted = true;
        }
        if (batching && phaseNanos == null) {
            target.glyph = glow != null && !glow.row();
            target.pendingOwner = textureOwner;
            target.output = texture;
            target.x = x;
            target.y = y;
            target.w = width;
            target.h = height;
            queued++;
            return;
        }
        if (phaseNanos != null) phaseNanos[0] = System.nanoTime() - phaseStart;
        phaseStart = phaseNanos == null ? 0 : System.nanoTime();
        if (!target.direct) context.flushAndSubmit(target.surface);
        if (phaseNanos != null) {
            phaseNanos[1] = System.nanoTime() - phaseStart;
            phaseStart = System.nanoTime();
        }

        prepareConversion();
        try {
            attachOutput(target, texture, textureOwner);
            convert(target, x, y, width, height);
        } finally {
            detachOutput();
            // A measured immediate draw inside a group bypasses the deferred return above.
            // Conversion just bound raw GL objects, so the next replay cannot trust Ganesh state.
            if (batching) context.resetAll();
        }
        if (phaseNanos != null) phaseNanos[2] = System.nanoTime() - phaseStart;
    }

    private static void prepareConversion() {
        prepareConversion(outputFbo, program, vao, sourceUniform);
    }

    private static void prepareConversion(int outputFbo, int program, int vao, int sourceUniform) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, outputFbo);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_STENCIL_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_DITHER);
        GL11.glDisable(GL11.GL_COLOR_LOGIC_OP);
        GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
        GL11.glColorMask(true, true, true, true);
        GL20.glUseProgram(program);
        GL30.glBindVertexArray(vao);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        if (GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects) {
            org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        }
        if (sourceUniform >= 0) GL20.glUniform1i(sourceUniform, 0);
    }

    static void attachTrailOutput(int texture, Object textureOwner) {
        attachOutput(TARGET, texture, textureOwner);
    }

    private static void attachOutput(Target target, int texture, Object textureOwner) {
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, texture, 0);
        // GL names may be recycled on resize. Only a matching MC storage object can hit.
        if (textureOwner != null && target.checkedTexture == texture && target.checkedOwner != null
                && target.checkedOwner.get() == textureOwner) return;
        if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("GPU trail destination FBO is incomplete");
        }
        if (textureOwner != null) {
            target.checkedTexture = texture;
            target.checkedOwner = new java.lang.ref.WeakReference<>(textureOwner);
        }
    }

    static void detachOutput() {
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, 0, 0);
    }

    private static void convert(Target target, int x, int y, int width, int height) {
        convert(target, x, y, width, height, heightUniform, offsetUniform);
    }

    private static void convert(Target target, int x, int y, int width, int height,
                                int heightUniform, int offsetUniform) {
        var ink = target.ink;
        if (ink != null) {
            // Clear last frame's strokes, without touching pixels outside the requested rectangle.
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(x, y, width, height);
            GL11.glClearColor(0f, 0f, 0f, 0f);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            // Keep the original fragment coordinates and UVs, including the Y flip.
            GL11.glViewport(x + ink.x(), y + ink.y(), ink.width(), ink.height());
        } else {
            GL11.glViewport(x, y, width, height);
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.texture);
        GL20.glUniform1i(heightUniform, target.height);
        GL20.glUniform2i(offsetUniform, x, y);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    // Deferred batches share one submission. Beyond the primary surface the grow-only
    // RGBA8 targets are bounded by two 2048x1024 and one 1024x512 surfaces.
    private static final Target[] group = {TARGET, new Target(), new Target(), new Target()};
    private static boolean batching;
    private static int queued;

    /** Optional render-thread probe. Accumulates flush, submit and conversion nanoseconds. */
    public static void setBatchTimings(long[] nanos) {
        if (nanos != null && nanos.length < 3) throw new IllegalArgumentException("Three counters required");
        batchTimings = nanos;
    }

    static void beginBatch() {
        batchFailure = null;
        batching = true;
    }

    static void endBatch() {
        batching = false;
        if (batchFailure != null) {
            queued = 0;
            throw new IllegalStateException("Earlier GL conversion failed", batchFailure);
        }
        if (queued > 0) {
            owner.resetAll();
            submitGroup();
        }
    }

    public static void disableBatch(Throwable error) {
        unavailable = true;
        sonnetPicture = null;
        sonnetTexture = null;
        if (!logged) {
            logged = true;
            System.err.println("[MuoniumPlayer/GpuTrails] GL batch failed, using CPU fallback: " + error);
        }
    }

    private static void submitGroup() {
        int count = queued;
        queued = 0;
        try {
            convertGroup(count);
        } catch (RuntimeException | LinkageError failure) {
            batchFailure = failure;
            throw failure;
        } finally {
            for (int i = 0; i < count; i++) group[i].pendingOwner = null;
        }
    }

    private static Throwable batchFailure;

    private static void convertGroup(int count) {
        long[] times = batchTimings;
        long start = times == null ? 0 : System.nanoTime();
        // 纯 GL 描边已按队列顺序写到私有 FBO。混有 Skia 回放或光晕时仍要整批提交。
        boolean skia = false;
        for (int i = 0; i < count; i++) skia |= !group[i].direct;
        if (skia) owner.flush();
        long flushed = times == null ? 0 : System.nanoTime();
        if (skia && !owner.submit(false)) throw new IllegalStateException("GL lyric submit failed");
        long submitted = times == null ? 0 : System.nanoTime();
        prepareConversion();
        int attached = 0;
        try {
            for (int i = 0; i < count; i++) {
                Target target = group[i];
                if (attached != target.output) {
                    attachOutput(target, target.output, target.pendingOwner);
                    attached = target.output;
                }
                convert(target, target.x, target.y, target.w, target.h);
            }
        } finally {
            // Replacing the attachment detaches its predecessor. Leave no MC image attached.
            detachOutput();
        }
        if (times != null) {
            times[0] += flushed - start;
            times[1] += submitted - flushed;
            times[2] += System.nanoTime() - submitted;
        }
    }

    static void ensureTarget(DirectContext context, Target target, int width, int height) {
        if (target.surface != null && target.width >= width && target.height >= height) return;
        // 拖尾与商籁共用这张源表面。只增长不足的轴，否则宽行/高行交替会反复重建 FBO。
        int capacityWidth = Math.max(target.width, nextPow2(width));
        int capacityHeight = Math.max(target.height, nextPow2(height));
        target.close();
        target.texture = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        com.muoniumplayer.compat.gl.GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, capacityWidth, capacityHeight,
                0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        target.fbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, target.texture, 0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("GPU trail source FBO is incomplete");
        }
        target.backend = BackendRenderTarget.makeGL(capacityWidth, capacityHeight,
                0, 0, target.fbo, FramebufferFormat.GR_GL_RGBA8);
        // No color-space conversion: preserve the raster Bitmap's existing byte-space gradients.
        target.surface = Surface.wrapBackendRenderTarget(context, target.backend,
                SurfaceOrigin.BOTTOM_LEFT, ColorType.RGBA_8888, null);
        if (target.surface == null) throw new IllegalStateException("GPU trail surface could not be wrapped");
        target.width = capacityWidth;
        target.height = capacityHeight;
        context.resetAll();
    }

    private static int nextPow2(int value) {
        return value <= 1 ? 1 : Integer.highestOneBit(value - 1) << 1;
    }

    private static void ensureProgram() {
        if (program != 0) return;
        program = GlGlyphWorker.takeProgram();
        if (program == 0) program = linkConversion();
        try {
            sourceUniform = GL20.glGetUniformLocation(program, "uSource");
            heightUniform = GL20.glGetUniformLocation(program, "uHeight");
            offsetUniform = GL20.glGetUniformLocation(program, "uOffset");
            vao = GL30.glGenVertexArrays();
            outputFbo = GL30.glGenFramebuffers();
        } catch (RuntimeException | Error failure) {
            releaseProgram();
            throw failure;
        }
    }

    /** Resolve driver first-use work on the worker's 1x1 pbuffer. VAOs and FBOs are context local. */
    static int primeConversion(Target source) {
        int linked = linkConversion();
        int vertexArray = GL30.glGenVertexArrays();
        try {
            prepareConversion(0, linked, vertexArray, GL20.glGetUniformLocation(linked, "uSource"));
            GL11.glViewport(0, 0, 1, 1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, source.texture);
            GL20.glUniform1i(GL20.glGetUniformLocation(linked, "uHeight"), source.height);
            GL20.glUniform2i(GL20.glGetUniformLocation(linked, "uOffset"), 0, 0);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            return linked;
        } catch (RuntimeException | Error failure) {
            GL20.glDeleteProgram(linked);
            throw failure;
        } finally {
            GL20.glUseProgram(0);
            GL30.glDeleteVertexArrays(vertexArray);
        }
    }

    /** The private context reuses scratch surfaces and its own program. The returned texture
     * changes owners once, after the fence. Nothing in this pass binds a game texture. */
    static final class WorkerPass implements AutoCloseable {
        final Target[] targets = {new Target(), new Target(), new Target()};
        private final int program = linkConversion();
        private final int vao = GL30.glGenVertexArrays();
        private final int fbo = GL30.glGenFramebuffers();
        private final int source = GL20.glGetUniformLocation(program, "uSource");
        private final int height = GL20.glGetUniformLocation(program, "uHeight");
        private final int offset = GL20.glGetUniformLocation(program, "uOffset");

        int resolve(int i, int w, int h) {
            int texture = GL11.glGenTextures();
            try {
                prepareConversion(fbo, program, vao, source);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                com.muoniumplayer.compat.gl.GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
                attachOutput(targets[i], texture, null);
                convert(targets[i], 0, 0, w, h, height, offset);
                return texture;
            } catch (RuntimeException | Error failure) {
                GL11.glDeleteTextures(texture);
                throw failure;
            } finally {
                detachOutput();
            }
        }

        @Override public void close() {
            for (Target target : targets) target.close();
            GL30.glDeleteFramebuffers(fbo);
            GL30.glDeleteVertexArrays(vao);
            GL20.glDeleteProgram(program);
        }
    }

    static void bindStrokeTarget(Target target, int strokeProgram) {
        prepareConversion(target.fbo, strokeProgram, vao, -1);
    }

    private static int linkConversion() {
        return linkProgram(FRAGMENT);
    }

    static int linkProgram(String source) {
        return linkProgram(VERTEX, source);
    }

    static int linkProgram(String vertexSource, String source) {
        int vertex = shader(GL20.GL_VERTEX_SHADER, vertexSource);
        int fragment = 0, program = 0;
        try {
            fragment = shader(GL20.GL_FRAGMENT_SHADER, source);
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vertex);
            GL20.glAttachShader(program, fragment);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException(GL20.glGetProgramInfoLog(program));
            }
            return program;
        } catch (RuntimeException | Error failure) {
            if (program != 0) GL20.glDeleteProgram(program);
            throw failure;
        } finally {
            GL20.glDeleteShader(vertex);
            if (fragment != 0) GL20.glDeleteShader(fragment);
        }
    }

    private static int shader(int kind, String source) {
        int shader = GL20.glCreateShader(kind);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException(log);
        }
        return shader;
    }

    private static void releaseProgram() {
        if (outputFbo != 0) GL30.glDeleteFramebuffers(outputFbo);
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        if (program != 0) GL20.glDeleteProgram(program);
        program = vao = outputFbo = 0;
    }

    /** Called while GL is current, before the shared DirectContext is destroyed. */
    public static void release() {
        GlGlyphWorker.release();
        cancelWindowPreparation();
        trailStarted = primingFailed = false;
        queued = 0;
        batching = false;
        GpuTextGlow.releaseGlFields();
        for (Target target : group) target.close();
        GlTrailStrokes.release();
        releaseProgram();
        owner = null;
        glyphPipelineStarted = false;
        sonnetPicture = null;
        sonnetTexture = null;
        batchTimings = null;
        unavailable = logged = false;
    }
}

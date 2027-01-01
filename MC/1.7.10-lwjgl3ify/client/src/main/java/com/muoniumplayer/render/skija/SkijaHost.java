package com.muoniumplayer.render.skija;

import com.muoniumplayer.compat.gl.AngelicaBridge;
import com.muoniumplayer.compat.gl.RawGl;
import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.compat.mc.ScaledResolution;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.FramebufferFormat;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import net.minecraft.client.Minecraft;

/**
 * 1.7.10（lwjgl3ify + LWJGL 3 OpenGL）的 Skia 渲染宿主层。
 *
 * <p>原理与 1.20.1 保持一致：在 Skija 自管离屏目标（带 stencil）上绘制完整 UI，
 * 帧末通过 Skia 或原生 GL（{@link SkijaGlBlit}）合成到当前绑定的 FBO，并在前后完整拍摄/还原
 * OpenGL 全局状态快照，同时兼容 Angelica 等现代渲染器的 GL 状态缓存。</p>
 */
public final class SkijaHost {

    private static final String TAG = "[MuoniumPlayer/SkijaHost-1.7.10] ";

    private static final boolean DEBUG_DRAW_DIRECT =
            Boolean.getBoolean("muonium.skija.drawDirect");
    private static final boolean LEGACY_OFFSCREEN =
            Boolean.getBoolean("muonium.skija.legacyOffscreen");

    private static DirectContext context;
    private static boolean disabled;
    private static final long RESUME_INTERVAL_NANOS = 20L * 1_000_000_000L;
    private static long resumeAtNanos;
    private static int resumeAttempts;
    private static String suspendReason;

    private static Surface offscreen;
    private static int offscreenWidth;
    private static int offscreenHeight;

    private static Surface hudOffscreen;
    private static int hudOffscreenWidth;
    private static int hudOffscreenHeight;
    private static int hudOwnedFbo;
    private static int hudOwnedTexture;
    private static int hudOwnedDepthStencil;
    private static boolean hudOffscreenOwned;

    private static BackendRenderTarget compositeTarget;
    private static Surface compositeSurface;
    private static int compositeTargetFbo = -1;
    private static int compositeTargetWidth;
    private static int compositeTargetHeight;

    private static boolean inOffscreenBatch;
    private static boolean offscreenBatchCaptured;
    private static int batchRenderbuffer;
    private static final float[] batchClearColor = new float[4];
    private static boolean batchDither;

    private static int ownedFbo;
    private static int ownedTexture;
    private static int ownedDepthStencil;
    private static boolean offscreenOwned;
    private static boolean ownedOffscreenDecided;
    private static boolean ownedOffscreenDecision;

    private static BackendRenderTarget directTarget;
    private static Surface directSurface;

    private static boolean inFrame;
    private static Canvas canvas;
    private static int savedFbo;
    private static final int[] SAVED_VIEWPORT = new int[4];
    private static int frameGuiWidth;
    private static int frameGuiHeight;
    private static double frameGuiScale = 1.0;

    private static long lastBackdropCaptureNanos;
    private static final long BACKDROP_GATE_NANOS = 12_000_000L;

    private SkijaHost() {
    }

    private static boolean useOwnedOffscreen() {
        if (LEGACY_OFFSCREEN) {
            return false;
        }
        if (!ownedOffscreenDecided) {
            ownedOffscreenDecision = !SkijaNatives.mappedPlatform().startsWith("windows");
            ownedOffscreenDecided = true;
        }
        return ownedOffscreenDecision;
    }

    public static boolean isAvailable() {
        return !disabled;
    }

    public static Canvas beginFrame() {
        com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.releaseIdleResources();
        if (inFrame) {
            return null;
        }
        if (disabled) {
            maybeResume();
            if (disabled) {
                return null;
            }
        }
        try {
            Minecraft client = Minecraft.getMinecraft();
            if (client == null) {
                return null;
            }
            int pixelWidth = Display.getWidth();
            int pixelHeight = Display.getHeight();
            ScaledResolution sr = new ScaledResolution(client);
            int guiWidth = sr.getScaledWidth();
            int guiHeight = sr.getScaledHeight();
            if (guiWidth <= 0 || guiHeight <= 0 || pixelWidth <= 0 || pixelHeight <= 0) {
                return null;
            }

            if (!SkijaNatives.ensureLoaded()) {
                fail("Skija 原生库不可用: " + SkijaNatives.failure(), null);
                return null;
            }

            savedFbo = RawGl.glGetInteger(
                    org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            RawGl.glGetIntegerv(
                    org.lwjgl.opengl.GL11.GL_VIEWPORT, SAVED_VIEWPORT);
            SNAPSHOT.capture();

            if (context == null) {
                try {
                    context = DirectContext.makeGL();
                } catch (Throwable makeGlThrew) {
                    restoreMinecraftState();
                    fail("DirectContext.makeGL() 抛异常（请确认 Angelica renderBackend=OPENGL）: "
                            + makeGlThrew, makeGlThrew);
                    return null;
                }
                if (context == null) {
                    restoreMinecraftState();
                    fail("DirectContext.makeGL() 返回 null", null);
                    return null;
                }
                log("DirectContext 创建成功");
                com.muoniumplayer.render.d3d12.RenderMode.window("OpenGL", RawGl.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
                try {
                    log("GL 身份: " + RawGl.glGetString(org.lwjgl.opengl.GL11.GL_VERSION)
                            + " | " + RawGl.glGetString(org.lwjgl.opengl.GL11.GL_VENDOR)
                            + " | " + RawGl.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
                } catch (Throwable ignored) {
                }
            }

            long now = System.nanoTime();
            if (now - lastBackdropCaptureNanos >= BACKDROP_GATE_NANOS) {
                try {
                    DxSession.backdrop(savedFbo, pixelWidth, pixelHeight, false);
                } catch (Throwable backdropErr) {
                    log("GlassBackdrop 采集失败（已降级，不影响播放器界面）: " + backdropErr);
                }
                lastBackdropCaptureNanos = now;
            }
            context.resetAll();
            resetPixelUnpackLayout();

            frameGuiWidth = guiWidth;
            frameGuiHeight = guiHeight;
            frameGuiScale = (double) pixelWidth / (double) guiWidth;

            if (DEBUG_DRAW_DIRECT) {
                canvas = beginDirect(pixelWidth, pixelHeight);
            } else {
                canvas = beginOffscreen(pixelWidth, pixelHeight);
            }
            if (canvas == null) {
                restoreMinecraftState();
                return null;
            }

            canvas.save();
            float scaleX = (float) pixelWidth / (float) guiWidth;
            float scaleY = (float) pixelHeight / (float) guiHeight;
            canvas.scale(scaleX, scaleY);

            inFrame = true;
            SkijaGfx.beginFrame();
            SkijaClip.resetFrame();
            return canvas;
        } catch (Throwable t) {
            inFrame = false;
            canvas = null;
            try {
                closeDirect();
            } finally {
                restoreMinecraftState();
            }
            fail("beginFrame 失败", t);
            return null;
        }
    }

    private static void resetPixelUnpackLayout() {
        RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0);
        RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH, 0);
        RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS, 0);
        RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS, 0);
        RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT, 4);
    }

    private static Canvas beginOffscreen(int pixelWidth, int pixelHeight) {
        boolean wantOwned = useOwnedOffscreen();
        if (offscreen == null || offscreenWidth != pixelWidth || offscreenHeight != pixelHeight
                || wantOwned != offscreenOwned) {
            closeOffscreen();
            if (wantOwned) {
                offscreen = wrapOwnedOffscreen(pixelWidth, pixelHeight);
            }
            if (offscreen == null) {
                offscreen = Surface.makeRenderTarget(context, false,
                        ImageInfo.makeN32Premul(pixelWidth, pixelHeight));
                if (offscreen == null) {
                    fail("Surface.makeRenderTarget 返回 null（" + pixelWidth + "x" + pixelHeight + "）", null);
                    return null;
                }
                offscreenOwned = false;
                log("离屏目标（Skia 自管）已建立 " + pixelWidth + "x" + pixelHeight);
            }
            offscreenWidth = pixelWidth;
            offscreenHeight = pixelHeight;
        }
        Canvas c = offscreen.getCanvas();
        Canvas selected = DxSession.begin(c, pixelWidth, pixelHeight, false, true);
        if (selected != c) return selected;
        if (offscreenOwned) {
            clearOwnedOffscreenRaw();
        }
        c.clear(0x00000000);
        return c;
    }

    private static Surface wrapOwnedOffscreen(int pixelWidth, int pixelHeight) {
        try {
            ownedTexture = RawGl.glGenTextures();
            // Only borrow a texture unit covered by the host snapshot.
            RawGl.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            RawGl.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, ownedTexture);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            RawGl.glTexImage2D(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA8, pixelWidth, pixelHeight, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE,
                    (java.nio.ByteBuffer) null);

            ownedDepthStencil = RawGl.glGenRenderbuffers();
            RawGl.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, ownedDepthStencil);
            RawGl.glRenderbufferStorage(org.lwjgl.opengl.GL30.GL_RENDERBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH24_STENCIL8, pixelWidth, pixelHeight);

            ownedFbo = RawGl.glGenFramebuffers();
            RawGl.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, ownedFbo);
            RawGl.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    ownedTexture, 0);
            RawGl.glFramebufferRenderbuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH_STENCIL_ATTACHMENT,
                    org.lwjgl.opengl.GL30.GL_RENDERBUFFER, ownedDepthStencil);
            int fboStatus = RawGl.glCheckFramebufferStatus(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER);
            RawGl.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, 0);
            if (fboStatus != org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE) {
                destroyOwnedOffscreenGl();
                return null;
            }
            BackendRenderTarget target = BackendRenderTarget.makeGL(pixelWidth, pixelHeight,
                    0, 8, ownedFbo, FramebufferFormat.GR_GL_RGBA8);
            Surface s = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT,
                    ColorType.RGBA_8888, ColorSpace.getSRGB());
            if (s == null) {
                target.close();
                destroyOwnedOffscreenGl();
                return null;
            }
            offscreenOwned = true;
            return s;
        } catch (Throwable t) {
            destroyOwnedOffscreenGl();
            return null;
        }
    }

    private static void clearOwnedOffscreenRaw() {
        float[] previousClearColor = new float[4];
        RawGl.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, previousClearColor);
        RawGl.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, ownedFbo);
        RawGl.glDisable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
        RawGl.glColorMask(true, true, true, true);
        RawGl.glClearColor(0f, 0f, 0f, 0f);
        RawGl.glClear(org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT);
        RawGl.glClearColor(previousClearColor[0], previousClearColor[1],
                previousClearColor[2], previousClearColor[3]);
    }

    private static void destroyOwnedOffscreenGl() {
        if (ownedFbo != 0) {
            RawGl.glDeleteFramebuffers(ownedFbo);
            ownedFbo = 0;
        }
        if (ownedDepthStencil != 0) {
            RawGl.glDeleteRenderbuffers(ownedDepthStencil);
            ownedDepthStencil = 0;
        }
        if (ownedTexture != 0) {
            RawGl.glDeleteTextures(ownedTexture);
            ownedTexture = 0;
        }
        offscreenOwned = false;
    }

    private static Canvas beginDirect(int pixelWidth, int pixelHeight) {
        BackendRenderTarget target = BackendRenderTarget.makeGL(
                pixelWidth, pixelHeight, 0, 0, savedFbo, FramebufferFormat.GR_GL_RGBA8);
        Surface s = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT,
                ColorType.RGBA_8888, ColorSpace.getSRGB());
        if (s == null) {
            target.close();
            fail("直连模式 wrapBackendRenderTarget 返回 null", null);
            return null;
        }
        directTarget = target;
        directSurface = s;
        return s.getCanvas();
    }

    public static void endFrame() {
        if (!inFrame) {
            return;
        }
        inFrame = false;
        try {
            GlassEdgeBatch.abandonIfOpen();
            SkijaGfx.restoreDepthTo(0);
            SkijaGfx.endFrame();
            SkijaClip.resetFrame();
            canvas.restore();
            if (!DEBUG_DRAW_DIRECT && DxSession.finish() && DxSession.immediate(false, savedFbo, offscreen)) return;
            if (DEBUG_DRAW_DIRECT) {
                context.flushAndSubmit(directSurface);
            } else {
                composite();
            }
        } catch (Throwable t) {
            fail("endFrame 失败", t);
        } finally {
            canvas = null;
            try {
                closeDirect();
            } finally {
                restoreMinecraftState();
            }
        }
    }

    private static void composite() {
        context.flush(offscreen);
        compositeSurface(offscreen, offscreenWidth, offscreenHeight, savedFbo);
    }

    private static void compositeSurface(Surface source, int width, int height, int targetFbo) {
        Surface targetSurface = ensureCompositeSurface(targetFbo, width, height);
        if (source == null || targetSurface == null) {
            return;
        }
        try (Image snapshot = source.makeImageSnapshot()) {
            if (snapshot == null) {
                return;
            }
            targetSurface.getCanvas().drawImage(snapshot, 0f, 0f);
            context.flushAndSubmit(targetSurface);
        }
    }

    private static Surface ensureCompositeSurface(int targetFbo, int width, int height) {
        if (compositeSurface != null
                && compositeTargetFbo == targetFbo
                && compositeTargetWidth == width
                && compositeTargetHeight == height) {
            return compositeSurface;
        }
        closeCompositeSurface();
        compositeTarget = BackendRenderTarget.makeGL(
                width, height, 0, 0, targetFbo, FramebufferFormat.GR_GL_RGBA8);
        if (compositeTarget == null) {
            return null;
        }
        compositeSurface = Surface.wrapBackendRenderTarget(
                context, compositeTarget, SurfaceOrigin.BOTTOM_LEFT,
                ColorType.RGBA_8888, ColorSpace.getSRGB());
        if (compositeSurface == null) {
            compositeTarget.close();
            compositeTarget = null;
            return null;
        }
        compositeTargetFbo = targetFbo;
        compositeTargetWidth = width;
        compositeTargetHeight = height;
        return compositeSurface;
    }

    public static boolean renderCachedHud(boolean bypassThrottle, Runnable draw,
                                          double fallbackDelta,
                                          java.util.function.DoubleConsumer applyDelta) {
        return renderCachedHud(bypassThrottle, false, draw, fallbackDelta, applyDelta);
    }

    public static boolean renderCachedHud(boolean bypassThrottle, boolean idle, Runnable draw,
                                          double fallbackDelta,
                                          java.util.function.DoubleConsumer applyDelta) {
        if (inFrame) {
            return false;
        }
        if (disabled) {
            maybeResume();
            if (disabled) {
                return false;
            }
        }
        Minecraft client = Minecraft.getMinecraft();
        if (client == null) {
            return false;
        }
        int pixelWidth = Display.getWidth();
        int pixelHeight = Display.getHeight();
        ScaledResolution sr = new ScaledResolution(client);
        int guiWidth = sr.getScaledWidth();
        int guiHeight = sr.getScaledHeight();
        if (guiWidth <= 0 || guiHeight <= 0 || pixelWidth <= 0 || pixelHeight <= 0) {
            return false;
        }
        if (!SkijaNatives.ensureLoaded()) {
            return false;
        }
        if (context == null) {
            if (beginFrame() == null) {
                return false;
            }
            endFrame();
        }
        if (DEBUG_DRAW_DIRECT || !SkijaHudCache.isEnabled()) {
            if (beginFrame() == null) {
                return false;
            }
            try {
                draw.run();
            } finally {
                endFrame();
            }
            return true;
        }
        if (!SkijaHudCache.shouldRedraw(bypassThrottle, idle, pixelWidth, pixelHeight, hudOffscreen != null)) {
            int targetFbo = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            if (hudOffscreen != null && DxSession.immediate(true, targetFbo, hudOffscreen)) return true;
            if (hudOffscreenOwned && hudOwnedTexture != 0
                    && SkijaGlBlit.blitPremul(hudOwnedTexture, targetFbo,
                            hudOffscreenWidth, hudOffscreenHeight)) {
                AngelicaBridge.invalidateFfpProgram();
                return true;
            }
            try {
                savedFbo = targetFbo;
                RawGl.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, SAVED_VIEWPORT);
                SNAPSHOT.capture();
                context.resetAll();
                resetPixelUnpackLayout();
                compositeSurface(hudOffscreen, hudOffscreenWidth, hudOffscreenHeight, savedFbo);
                return true;
            } catch (Throwable t) {
                SkijaHudCache.invalidate();
                fail("renderCachedHud 合成失败", t);
                return false;
            } finally {
                restoreMinecraftState();
            }
        }

        boolean deltaOverridden = false;
        Throwable hudFailure = null;
        boolean drewOk = false;
        try {
            savedFbo = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            RawGl.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, SAVED_VIEWPORT);
            SNAPSHOT.capture();
            long now = System.nanoTime();
            if (now - lastBackdropCaptureNanos >= BACKDROP_GATE_NANOS) {
                try {
                    DxSession.backdrop(savedFbo, pixelWidth, pixelHeight, false);
                } catch (Throwable ignored) {
                }
                lastBackdropCaptureNanos = now;
            }
            context.resetAll();
            resetPixelUnpackLayout();

            frameGuiWidth = guiWidth;
            frameGuiHeight = guiHeight;
            frameGuiScale = (double) pixelWidth / (double) guiWidth;

            if (hudOffscreen == null || hudOffscreenWidth != pixelWidth || hudOffscreenHeight != pixelHeight) {
                closeHudOffscreen();
                hudOffscreen = wrapHudOwnedOffscreen(pixelWidth, pixelHeight);
                if (hudOffscreen == null) {
                    hudOffscreen = Surface.makeRenderTarget(context, false,
                            ImageInfo.makeN32Premul(pixelWidth, pixelHeight));
                    hudOffscreenOwned = false;
                }
                if (hudOffscreen == null) {
                    restoreMinecraftState();
                    return false;
                }
                hudOffscreenWidth = pixelWidth;
                hudOffscreenHeight = pixelHeight;
            }
            Canvas c = hudOffscreen.getCanvas();
            canvas = DxSession.begin(c, pixelWidth, pixelHeight, true, true);
            if (canvas == c) {
                if (hudOffscreenOwned) clearHudOwnedRaw();
                else c.clear(0);
            }
            canvas.save();
            float scaleX = (float) pixelWidth / (float) guiWidth;
            float scaleY = (float) pixelHeight / (float) guiHeight;
            canvas.scale(scaleX, scaleY);

            inFrame = true;
            SkijaGfx.beginFrame();
            SkijaClip.resetFrame();

            double hudDelta = SkijaHudCache.beginDraw(pixelWidth, pixelHeight, fallbackDelta);
            if (applyDelta != null) {
                applyDelta.accept(hudDelta);
                deltaOverridden = true;
            }
            draw.run();
            SkijaHudCache.markValid();
            drewOk = true;
            return true;
        } catch (Throwable t) {
            SkijaHudCache.invalidate();
            hudFailure = t;
            return false;
        } finally {
            if (deltaOverridden) {
                applyDelta.accept(fallbackDelta);
            }
            if (inFrame) {
                inFrame = false;
                boolean blittedBySkia = false;
                try {
                    GlassEdgeBatch.abandonIfOpen();
                    SkijaGfx.restoreDepthTo(0);
                    SkijaGfx.endFrame();
                    SkijaClip.resetFrame();
                    if (canvas != null) {
                        canvas.restore();
                    }
                    if (DxSession.finish() && drewOk && DxSession.immediate(true, savedFbo, hudOffscreen)) {
                        blittedBySkia = true;
                    } else if (hudOffscreen != null) {
                        context.flushAndSubmit(hudOffscreen);
                        if (!hudOffscreenOwned || hudOwnedTexture == 0 || !SkijaGlBlit.isAvailable()) {
                            compositeSurface(hudOffscreen, hudOffscreenWidth, hudOffscreenHeight, savedFbo);
                            blittedBySkia = true;
                        }
                    }
                } catch (Throwable t) {
                    fail("renderCachedHud 收尾失败", t);
                } finally {
                    canvas = null;
                    restoreMinecraftState();
                }
                if (drewOk && !blittedBySkia && hudOffscreenOwned && hudOwnedTexture != 0) {
                    if (SkijaGlBlit.blitPremul(hudOwnedTexture, savedFbo,
                            hudOffscreenWidth, hudOffscreenHeight)) {
                        AngelicaBridge.invalidateFfpProgram();
                    } else {
                        try {
                            SNAPSHOT.capture();
                            context.resetAll();
                            resetPixelUnpackLayout();
                            compositeSurface(hudOffscreen, hudOffscreenWidth, hudOffscreenHeight, savedFbo);
                        } catch (Throwable t) {
                            fail("renderCachedHud 回退合成失败", t);
                        } finally {
                            restoreMinecraftState();
                        }
                    }
                }
            }
            if (hudFailure != null) fail("renderCachedHud 失败", hudFailure);
        }
    }

    private static Surface wrapHudOwnedOffscreen(int pixelWidth, int pixelHeight) {
        try {
            hudOwnedTexture = RawGl.glGenTextures();
            // Only borrow a texture unit covered by the host snapshot.
            RawGl.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            RawGl.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, hudOwnedTexture);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            RawGl.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            RawGl.glTexImage2D(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA8, pixelWidth, pixelHeight, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE,
                    (java.nio.ByteBuffer) null);

            hudOwnedDepthStencil = RawGl.glGenRenderbuffers();
            RawGl.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, hudOwnedDepthStencil);
            RawGl.glRenderbufferStorage(org.lwjgl.opengl.GL30.GL_RENDERBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH24_STENCIL8, pixelWidth, pixelHeight);

            hudOwnedFbo = RawGl.glGenFramebuffers();
            RawGl.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, hudOwnedFbo);
            RawGl.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    hudOwnedTexture, 0);
            RawGl.glFramebufferRenderbuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH_STENCIL_ATTACHMENT,
                    org.lwjgl.opengl.GL30.GL_RENDERBUFFER, hudOwnedDepthStencil);
            int status = RawGl.glCheckFramebufferStatus(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER);
            RawGl.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, 0);
            if (status != org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE) {
                destroyHudOwnedGl();
                return null;
            }
            BackendRenderTarget target = BackendRenderTarget.makeGL(pixelWidth, pixelHeight,
                    0, 8, hudOwnedFbo, FramebufferFormat.GR_GL_RGBA8);
            Surface s = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT,
                    ColorType.RGBA_8888, ColorSpace.getSRGB());
            if (s == null) {
                target.close();
                destroyHudOwnedGl();
                return null;
            }
            hudOffscreenOwned = true;
            return s;
        } catch (Throwable t) {
            destroyHudOwnedGl();
            return null;
        }
    }

    private static void clearHudOwnedRaw() {
        float[] previousClearColor = new float[4];
        RawGl.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, previousClearColor);
        RawGl.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, hudOwnedFbo);
        RawGl.glDisable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
        RawGl.glColorMask(true, true, true, true);
        RawGl.glClearColor(0f, 0f, 0f, 0f);
        RawGl.glClear(org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT);
        RawGl.glClearColor(previousClearColor[0], previousClearColor[1],
                previousClearColor[2], previousClearColor[3]);
    }

    private static void destroyHudOwnedGl() {
        hudOffscreenOwned = false;
        if (hudOwnedFbo != 0) {
            RawGl.glDeleteFramebuffers(hudOwnedFbo);
            hudOwnedFbo = 0;
        }
        if (hudOwnedDepthStencil != 0) {
            RawGl.glDeleteRenderbuffers(hudOwnedDepthStencil);
            hudOwnedDepthStencil = 0;
        }
        if (hudOwnedTexture != 0) {
            RawGl.glDeleteTextures(hudOwnedTexture);
            hudOwnedTexture = 0;
        }
    }

    private static final class GlSnapshot {
        private static final int MAX_TEX_UNITS = 16;
        private static final int MAX_UBO_SLOTS = 16;
        private static final int MAX_SSBO_SLOTS = 8;
        private static final int MAX_DRAW_BUFFERS = 8;

        private boolean limitsProbed;
        private int texUnitCount = 12;
        private int uboSlotCount;
        private int ssboSlotCount;
        private int drawBufferLimit = 1;
        private boolean samplersUnavailable;
        private boolean valid;

        private int program;
        private int vertexArray;
        private int arrayBuffer;
        private int elementArrayBuffer;
        private int pixelUnpackBuffer;
        private int pixelPackBuffer;
        private int copyReadBuffer;
        private int copyWriteBuffer;
        private int uniformBuffer;
        private int shaderStorageBuffer;
        private int readFramebuffer;
        private int renderbuffer;

        private int readBuffer;
        private int drawBuffer0;
        private int savedDrawBufferCount;
        private final int[] drawBuffers = new int[MAX_DRAW_BUFFERS];

        private final int[] uboIds = new int[MAX_UBO_SLOTS];
        private final long[] uboStarts = new long[MAX_UBO_SLOTS];
        private final long[] uboSizes = new long[MAX_UBO_SLOTS];

        private final int[] ssboIds = new int[MAX_SSBO_SLOTS];
        private final long[] ssboStarts = new long[MAX_SSBO_SLOTS];
        private final long[] ssboSizes = new long[MAX_SSBO_SLOTS];

        private int activeTexture;
        private final int[] boundTextures = new int[MAX_TEX_UNITS];
        private final int[] boundSamplers = new int[MAX_TEX_UNITS];

        private boolean blend;
        private int blendSrcRgb;
        private int blendDstRgb;
        private int blendSrcAlpha;
        private int blendDstAlpha;
        private int blendEquationRgb;
        private int blendEquationAlpha;
        private final float[] blendColor = new float[4];

        private boolean depthTest;
        private boolean depthMask;
        private int depthFunc;
        private final float[] depthRange = new float[2];

        private boolean cull;
        private int cullFaceMode;
        private int frontFace;

        private boolean scissor;
        private final int[] scissorBox = new int[4];

        private boolean stencilTest;
        private int stencilWriteMask;
        private int stencilFunc;
        private int stencilRef;
        private int stencilValueMask;
        private int stencilFail;
        private int stencilPassDepthFail;
        private int stencilPassDepthPass;
        private int stencilBackWriteMask;
        private int stencilBackFunc;
        private int stencilBackRef;
        private int stencilBackValueMask;
        private int stencilBackFail;
        private int stencilBackPassDepthFail;
        private int stencilBackPassDepthPass;

        private final int[] colorMask = new int[4];
        private final float[] clearColor = new float[4];

        private boolean polygonOffsetFill;
        private final float[] polygonOffset = new float[2];
        private final int[] polygonMode = new int[2];

        private boolean colorLogicOp;
        private int logicOpMode;

        private boolean framebufferSrgb;
        private boolean primitiveRestart;
        private boolean dither;
        private boolean multisample;
        private boolean sampleAlphaToCoverage;
        private boolean sampleAlphaToOne;
        private boolean sampleCoverage;
        private boolean rasterizerDiscard;

        private int unpackRowLength;
        private int unpackSkipPixels;
        private int unpackSkipRows;
        private int unpackAlignment;
        private int packRowLength;
        private int packSkipPixels;
        private int packSkipRows;
        private int packAlignment;

        private void probeLimits() {
            if (limitsProbed) {
                return;
            }
            limitsProbed = true;
            try {
                int maxUnits = RawGl.glGetInteger(
                        org.lwjgl.opengl.GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
                if (maxUnits > 0) {
                    texUnitCount = Math.min(MAX_TEX_UNITS, maxUnits);
                }
            } catch (Throwable ignored) {
                texUnitCount = 12;
            }
            try {
                org.lwjgl.opengl.GLCapabilities caps = org.lwjgl.opengl.GL.getCapabilities();
                if (caps != null && caps.OpenGL31) {
                    int maxUbo = RawGl.glGetInteger(
                            org.lwjgl.opengl.GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS);
                    if (maxUbo > 0) {
                        uboSlotCount = Math.min(MAX_UBO_SLOTS, maxUbo);
                    }
                }
                if (caps != null && caps.OpenGL43) {
                    int maxSsbo = RawGl.glGetInteger(
                            org.lwjgl.opengl.GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
                    if (maxSsbo > 0) {
                        ssboSlotCount = Math.min(MAX_SSBO_SLOTS, maxSsbo);
                    }
                }
            } catch (Throwable ignored) {
                uboSlotCount = 0;
                ssboSlotCount = 0;
            }
            try {
                int maxDb = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_MAX_DRAW_BUFFERS);
                if (maxDb > 0) {
                    drawBufferLimit = Math.min(MAX_DRAW_BUFFERS, maxDb);
                }
            } catch (Throwable ignored) {
                drawBufferLimit = 1;
            }
        }

        void capture() {
            valid = false;
            probeLimits();

            readFramebuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER_BINDING);
            renderbuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_RENDERBUFFER_BINDING);
            readBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_READ_BUFFER);
            if (savedFbo == 0) {
                drawBuffer0 = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_DRAW_BUFFER);
                savedDrawBufferCount = 0;
            } else {
                savedDrawBufferCount = drawBufferLimit;
                for (int i = 0; i < savedDrawBufferCount; i++) {
                    drawBuffers[i] = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_DRAW_BUFFER0 + i);
                }
            }

            program = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
            vertexArray = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_VERTEX_ARRAY_BINDING);
            arrayBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING);
            elementArrayBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
            pixelUnpackBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            pixelPackBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER_BINDING);
            copyReadBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL31.GL_COPY_READ_BUFFER);
            copyWriteBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL31.GL_COPY_WRITE_BUFFER);

            if (uboSlotCount > 0) {
                uniformBuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL31.GL_UNIFORM_BUFFER_BINDING);
                for (int i = 0; i < uboSlotCount; i++) {
                    uboIds[i] = RawGl.glGetIntegeri(org.lwjgl.opengl.GL31.GL_UNIFORM_BUFFER_BINDING, i);
                    if (uboIds[i] != 0) {
                        uboStarts[i] = RawGl.glGetInteger64i(org.lwjgl.opengl.GL31.GL_UNIFORM_BUFFER_START, i);
                        uboSizes[i] = RawGl.glGetInteger64i(org.lwjgl.opengl.GL31.GL_UNIFORM_BUFFER_SIZE, i);
                    } else {
                        uboStarts[i] = 0L;
                        uboSizes[i] = 0L;
                    }
                }
            }
            if (ssboSlotCount > 0) {
                shaderStorageBuffer = RawGl.glGetInteger(
                        org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
                for (int i = 0; i < ssboSlotCount; i++) {
                    ssboIds[i] = RawGl.glGetIntegeri(
                            org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER_BINDING, i);
                    if (ssboIds[i] != 0) {
                        ssboStarts[i] = RawGl.glGetInteger64i(
                                org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER_START, i);
                        ssboSizes[i] = RawGl.glGetInteger64i(
                                org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER_SIZE, i);
                    } else {
                        ssboStarts[i] = 0L;
                        ssboSizes[i] = 0L;
                    }
                }
            }

            activeTexture = RawGl.glGetInteger(org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE);
            for (int unit = 0; unit < texUnitCount; unit++) {
                RawGl.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0 + unit);
                boundTextures[unit] = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
                boundSamplers[unit] = readSampler();
            }
            RawGl.glActiveTexture(activeTexture);

            blend = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_BLEND);
            blendSrcRgb = RawGl.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_RGB);
            blendDstRgb = RawGl.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_RGB);
            blendSrcAlpha = RawGl.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_ALPHA);
            blendDstAlpha = RawGl.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_ALPHA);
            blendEquationRgb = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_BLEND_EQUATION_RGB);
            blendEquationAlpha = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_BLEND_EQUATION_ALPHA);
            RawGl.glGetFloatv(org.lwjgl.opengl.GL14.GL_BLEND_COLOR, blendColor);

            depthTest = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            depthMask = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_DEPTH_WRITEMASK) != 0;
            depthFunc = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_DEPTH_FUNC);
            RawGl.glGetFloatv(org.lwjgl.opengl.GL11.GL_DEPTH_RANGE, depthRange);

            cull = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_CULL_FACE);
            cullFaceMode = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_CULL_FACE_MODE);
            frontFace = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_FRONT_FACE);

            scissor = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
            RawGl.glGetIntegerv(org.lwjgl.opengl.GL11.GL_SCISSOR_BOX, scissorBox);

            stencilTest = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
            stencilWriteMask = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_WRITEMASK);
            stencilFunc = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_FUNC);
            stencilRef = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_REF);
            stencilValueMask = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_VALUE_MASK);
            stencilFail = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_FAIL);
            stencilPassDepthFail = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_PASS_DEPTH_FAIL);
            stencilPassDepthPass = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_STENCIL_PASS_DEPTH_PASS);
            stencilBackWriteMask = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_STENCIL_BACK_WRITEMASK);
            stencilBackFunc = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_STENCIL_BACK_FUNC);
            stencilBackRef = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_STENCIL_BACK_REF);
            stencilBackValueMask = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_STENCIL_BACK_VALUE_MASK);
            stencilBackFail = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_STENCIL_BACK_FAIL);
            stencilBackPassDepthFail = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL);
            stencilBackPassDepthPass = RawGl.glGetInteger(org.lwjgl.opengl.GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS);

            RawGl.glGetIntegerv(org.lwjgl.opengl.GL11.GL_COLOR_WRITEMASK, colorMask);
            RawGl.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, clearColor);

            polygonOffsetFill = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_FILL);
            polygonOffset[0] = RawGl.glGetFloat(org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_FACTOR);
            polygonOffset[1] = RawGl.glGetFloat(org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_UNITS);
            polygonMode[0] = org.lwjgl.opengl.GL11.GL_FILL;
            polygonMode[1] = org.lwjgl.opengl.GL11.GL_FILL;
            RawGl.glGetIntegerv(org.lwjgl.opengl.GL11.GL_POLYGON_MODE, polygonMode);

            colorLogicOp = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_COLOR_LOGIC_OP);
            logicOpMode = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_LOGIC_OP_MODE);

            framebufferSrgb = RawGl.glIsEnabled(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_SRGB);
            primitiveRestart = RawGl.glIsEnabled(org.lwjgl.opengl.GL31.GL_PRIMITIVE_RESTART);
            dither = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_DITHER);
            multisample = RawGl.glIsEnabled(org.lwjgl.opengl.GL13.GL_MULTISAMPLE);
            sampleAlphaToCoverage = RawGl.glIsEnabled(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
            sampleAlphaToOne = RawGl.glIsEnabled(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_ONE);
            sampleCoverage = RawGl.glIsEnabled(org.lwjgl.opengl.GL13.GL_SAMPLE_COVERAGE);
            rasterizerDiscard = RawGl.glIsEnabled(org.lwjgl.opengl.GL30.GL_RASTERIZER_DISCARD);

            unpackRowLength = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH);
            unpackSkipPixels = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS);
            unpackSkipRows = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS);
            unpackAlignment = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT);
            packRowLength = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_ROW_LENGTH);
            packSkipPixels = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_SKIP_PIXELS);
            packSkipRows = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_SKIP_ROWS);
            packAlignment = RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT);

            valid = true;
        }

        void restore() {
            if (!valid) {
                return;
            }
            RawGl.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, renderbuffer);
            RawGl.glReadBuffer(readBuffer);
            if (savedFbo == 0) {
                RawGl.glDrawBuffer(drawBuffer0);
            } else if (savedDrawBufferCount > 0) {
                int[] dbs = new int[savedDrawBufferCount];
                System.arraycopy(drawBuffers, 0, dbs, 0, savedDrawBufferCount);
                RawGl.glDrawBuffers(dbs);
            }

            RawGl.glUseProgram(program);
            RawGl.glBindVertexArray(vertexArray);
            RawGl.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, arrayBuffer);
            RawGl.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, elementArrayBuffer);
            RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, pixelUnpackBuffer);
            RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, pixelPackBuffer);
            RawGl.glBindBuffer(org.lwjgl.opengl.GL31.GL_COPY_READ_BUFFER, copyReadBuffer);
            RawGl.glBindBuffer(org.lwjgl.opengl.GL31.GL_COPY_WRITE_BUFFER, copyWriteBuffer);

            if (uboSlotCount > 0) {
                for (int i = 0; i < uboSlotCount; i++) {
                    if (uboIds[i] != 0 && uboSizes[i] > 0L) {
                        RawGl.glBindBufferRange(org.lwjgl.opengl.GL31.GL_UNIFORM_BUFFER, i,
                                uboIds[i], uboStarts[i], uboSizes[i]);
                    } else {
                        RawGl.glBindBufferBase(org.lwjgl.opengl.GL31.GL_UNIFORM_BUFFER, i, uboIds[i]);
                    }
                }
                RawGl.glBindBuffer(org.lwjgl.opengl.GL31.GL_UNIFORM_BUFFER, uniformBuffer);
            }
            if (ssboSlotCount > 0) {
                for (int i = 0; i < ssboSlotCount; i++) {
                    if (ssboIds[i] != 0 && ssboSizes[i] > 0L) {
                        RawGl.glBindBufferRange(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, i,
                                ssboIds[i], ssboStarts[i], ssboSizes[i]);
                    } else {
                        RawGl.glBindBufferBase(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, i,
                                ssboIds[i]);
                    }
                }
                RawGl.glBindBuffer(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, shaderStorageBuffer);
            }

            for (int unit = 0; unit < texUnitCount; unit++) {
                RawGl.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0 + unit);
                writeSampler(unit, boundSamplers[unit]);
                RawGl.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, boundTextures[unit]);
            }
            RawGl.glActiveTexture(activeTexture);

            setEnabled(org.lwjgl.opengl.GL11.GL_BLEND, blend);
            RawGl.glBlendFuncSeparate(blendSrcRgb, blendDstRgb, blendSrcAlpha, blendDstAlpha);
            RawGl.glBlendEquationSeparate(blendEquationRgb, blendEquationAlpha);
            RawGl.glBlendColor(blendColor[0], blendColor[1], blendColor[2], blendColor[3]);

            setEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST, depthTest);
            RawGl.glDepthMask(depthMask);
            RawGl.glDepthFunc(depthFunc);
            RawGl.glDepthRange(depthRange[0], depthRange[1]);

            setEnabled(org.lwjgl.opengl.GL11.GL_CULL_FACE, cull);
            RawGl.glCullFace(cullFaceMode);
            RawGl.glFrontFace(frontFace);

            setEnabled(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST, scissor);
            RawGl.glScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);

            setEnabled(org.lwjgl.opengl.GL11.GL_STENCIL_TEST, stencilTest);
            RawGl.glStencilMaskSeparate(org.lwjgl.opengl.GL11.GL_FRONT, stencilWriteMask);
            RawGl.glStencilMaskSeparate(org.lwjgl.opengl.GL11.GL_BACK, stencilBackWriteMask);
            RawGl.glStencilFuncSeparate(org.lwjgl.opengl.GL11.GL_FRONT,
                    stencilFunc, stencilRef, stencilValueMask);
            RawGl.glStencilFuncSeparate(org.lwjgl.opengl.GL11.GL_BACK,
                    stencilBackFunc, stencilBackRef, stencilBackValueMask);
            RawGl.glStencilOpSeparate(org.lwjgl.opengl.GL11.GL_FRONT,
                    stencilFail, stencilPassDepthFail, stencilPassDepthPass);
            RawGl.glStencilOpSeparate(org.lwjgl.opengl.GL11.GL_BACK,
                    stencilBackFail, stencilBackPassDepthFail, stencilBackPassDepthPass);

            RawGl.glColorMask(colorMask[0] != 0, colorMask[1] != 0,
                    colorMask[2] != 0, colorMask[3] != 0);
            RawGl.glClearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);

            setEnabled(org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_FILL, polygonOffsetFill);
            RawGl.glPolygonOffset(polygonOffset[0], polygonOffset[1]);
            int pm = polygonMode[0] != 0 ? polygonMode[0] : org.lwjgl.opengl.GL11.GL_FILL;
            RawGl.glPolygonMode(org.lwjgl.opengl.GL11.GL_FRONT_AND_BACK, pm);

            setEnabled(org.lwjgl.opengl.GL11.GL_COLOR_LOGIC_OP, colorLogicOp);
            RawGl.glLogicOp(logicOpMode);

            setEnabled(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_SRGB, framebufferSrgb);
            setEnabled(org.lwjgl.opengl.GL31.GL_PRIMITIVE_RESTART, primitiveRestart);
            setEnabled(org.lwjgl.opengl.GL11.GL_DITHER, dither);
            setEnabled(org.lwjgl.opengl.GL13.GL_MULTISAMPLE, multisample);
            setEnabled(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE, sampleAlphaToCoverage);
            setEnabled(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_ONE, sampleAlphaToOne);
            setEnabled(org.lwjgl.opengl.GL13.GL_SAMPLE_COVERAGE, sampleCoverage);
            setEnabled(org.lwjgl.opengl.GL30.GL_RASTERIZER_DISCARD, rasterizerDiscard);

            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH, unpackRowLength);
            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS, unpackSkipPixels);
            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS, unpackSkipRows);
            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT, unpackAlignment);
            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ROW_LENGTH, packRowLength);
            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_SKIP_PIXELS, packSkipPixels);
            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_SKIP_ROWS, packSkipRows);
            RawGl.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT, packAlignment);
        }

        private static void setEnabled(int cap, boolean enabled) {
            if (enabled) {
                RawGl.glEnable(cap);
            } else {
                RawGl.glDisable(cap);
            }
        }

        private int readSampler() {
            if (samplersUnavailable) {
                return 0;
            }
            try {
                return RawGl.glGetInteger(org.lwjgl.opengl.GL33.GL_SAMPLER_BINDING);
            } catch (Throwable t) {
                samplersUnavailable = true;
                return 0;
            }
        }

        private void writeSampler(int unit, int sampler) {
            if (samplersUnavailable) {
                return;
            }
            try {
                RawGl.glBindSampler(unit, sampler);
            } catch (Throwable t) {
                samplersUnavailable = true;
            }
        }
    }

    private static final GlSnapshot SNAPSHOT = new GlSnapshot();

    private static void restoreMinecraftState() {
        if (!SNAPSHOT.valid) return;
        try {
            RawGl.glBindFramebuffer(
                    org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, SNAPSHOT.readFramebuffer);
            RawGl.glBindFramebuffer(
                    org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER, savedFbo);
            RawGl.glViewport(SAVED_VIEWPORT[0], SAVED_VIEWPORT[1],
                    SAVED_VIEWPORT[2], SAVED_VIEWPORT[3]);
            SNAPSHOT.restore();
            SNAPSHOT.valid = false;
            AngelicaBridge.invalidateFfpProgram();
        } catch (Throwable t) {
            fail("restoreMinecraftState 失败", t);
        }
    }

    public static int guiWidth() {
        return frameGuiWidth;
    }

    public static int guiHeight() {
        return frameGuiHeight;
    }

    public static double guiScale() {
        return frameGuiScale <= 0 ? 1.0 : frameGuiScale;
    }

    static boolean renderOffscreen(Runnable draw) {
        if (draw == null || inFrame || disabled || context == null) return false;
        if (inOffscreenBatch) {
            if (!offscreenBatchCaptured) {
                savedFbo = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                RawGl.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, SAVED_VIEWPORT);
                batchRenderbuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_RENDERBUFFER_BINDING);
                RawGl.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, batchClearColor);
                batchDither = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_DITHER);
                SNAPSHOT.capture();
                offscreenBatchCaptured = true;
            }
            context.resetAll();
            resetPixelUnpackLayout();
            draw.run();
            return true;
        }
        savedFbo = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        RawGl.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, SAVED_VIEWPORT);
        SNAPSHOT.capture();
        int renderbuffer = RawGl.glGetInteger(org.lwjgl.opengl.GL30.GL_RENDERBUFFER_BINDING);
        float[] clearColor = new float[4];
        RawGl.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, clearColor);
        boolean dither = RawGl.glIsEnabled(org.lwjgl.opengl.GL11.GL_DITHER);
        try {
            context.resetAll();
            resetPixelUnpackLayout();
            draw.run();
            return true;
        } finally {
            if (dither) RawGl.glEnable(org.lwjgl.opengl.GL11.GL_DITHER);
            else RawGl.glDisable(org.lwjgl.opengl.GL11.GL_DITHER);
            RawGl.glClearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
            restoreMinecraftState();
            RawGl.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, renderbuffer);
        }
    }

    static DirectContext context() {
        return DxSession.context(context);
    }

    public static void beginOffscreenBatch() {
        inOffscreenBatch = true;
        offscreenBatchCaptured = false;
    }

    public static void endOffscreenBatch() {
        inOffscreenBatch = false;
        if (!offscreenBatchCaptured) {
            return;
        }
        offscreenBatchCaptured = false;
        if (batchDither) RawGl.glEnable(org.lwjgl.opengl.GL11.GL_DITHER);
        else RawGl.glDisable(org.lwjgl.opengl.GL11.GL_DITHER);
        RawGl.glClearColor(batchClearColor[0], batchClearColor[1],
                batchClearColor[2], batchClearColor[3]);
        restoreMinecraftState();
        RawGl.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, batchRenderbuffer);
    }

    static boolean isDisabled() {
        return disabled;
    }

    public static void captureTopmostBackdrop() {
        if (!inFrame || disabled || savedFbo < 0) return;
        try {
            Minecraft client = Minecraft.getMinecraft();
            if (client == null) return;
            if (client.currentScreen == null
                    && !com.muoniumplayer.core.rendering.DownloadDynamicIsland.needsLivePostCompositeBackdrop()) {
                return;
            }
            if (DxSession.liveUi()) {
                DxSession.backdrop(savedFbo, Display.getWidth(), Display.getHeight(), client.currentScreen != null);
                return;
            }
            GlassBackdrop.captureTopmostNow(savedFbo, Display.getWidth(), Display.getHeight());
            if (context != null) context.resetAll();
        } catch (Throwable ignored) {
        }
    }

    public static boolean deferPostCompositeOverlay(Runnable overlay) {
        return false;
    }

    public static boolean deferPostCompositeCineOverlay(Runnable overlay) {
        return false;
    }

    public static void drawPostCompositeCineOverlay() {
    }

    /** Borrowed only between beginFrame and endFrame. The host retains ownership. */
    public static Surface currentSurface() {
        if (!inFrame) throw new IllegalStateException("Outside a player Skija frame");
        return DEBUG_DRAW_DIRECT ? directSurface : DxSession.borrowedSurface(canvas, offscreen);
    }

    public static Canvas canvas() {
        return canvas;
    }

    public static Image snapshotContent(io.github.humbleui.types.IRect bounds) {
        if (!inFrame || DEBUG_DRAW_DIRECT || disabled || context == null
                || offscreen == null || canvas == null || bounds == null) {
            return null;
        }
        if (bounds.getLeft() < 0 || bounds.getTop() < 0
                || bounds.getRight() > offscreenWidth || bounds.getBottom() > offscreenHeight
                || bounds.getRight() <= bounds.getLeft() || bounds.getBottom() <= bounds.getTop()) {
            return null;
        }
        return offscreen.makeImageSnapshot(bounds);
    }

    public static boolean inFrame() {
        return inFrame;
    }

    public static void shutdown() {
        DxSession.close();
        if (context == null) return;
        com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.releaseResources();
        com.muoniumplayer.core.screens.ncm.PlayerTransitionContentCache.clearAll();
        GlLyricBatch.release();
        SkijaTrailRenderer.release();
        SkijaGlBlit.release();
        GlassLiquidSurface.release();
        GlassRefraction.release();
        GlassBackdrop.invalidate();
        SkijaGfx.dispose();
        SkijaText.dispose();
        SkijaImages.clear();
        closeDirect();
        closeOffscreen();
        if (context != null) {
            context.close();
            context = null;
        }
    }

    private static void closeOffscreen() {
        if (offscreen != null) {
            offscreen.close();
            offscreen = null;
        }
        offscreenWidth = 0;
        offscreenHeight = 0;
        destroyOwnedOffscreenGl();
        closeHudOffscreen();
        closeCompositeSurface();
    }

    private static void closeHudOffscreen() {
        DxSession.clearHud();
        SkijaHudCache.invalidate();
        if (hudOffscreen != null) {
            hudOffscreen.close();
            hudOffscreen = null;
        }
        hudOffscreenWidth = 0;
        hudOffscreenHeight = 0;
        destroyHudOwnedGl();
    }

    private static void closeCompositeSurface() {
        if (compositeSurface != null) {
            compositeSurface.close();
            compositeSurface = null;
        }
        if (compositeTarget != null) {
            compositeTarget.close();
            compositeTarget = null;
        }
        compositeTargetFbo = -1;
        compositeTargetWidth = 0;
        compositeTargetHeight = 0;
    }

    private static void closeDirect() {
        if (directSurface != null) {
            directSurface.close();
            directSurface = null;
        }
        if (directTarget != null) {
            directTarget.close();
            directTarget = null;
        }
    }

    private static void maybeResume() {
        long now = System.nanoTime();
        if (now < resumeAtNanos) {
            return;
        }
        if (SkijaCompanionDownload.isRestartRequired()) {
            return;
        }
        resumeAttempts++;
        resumeAtNanos = now + RESUME_INTERVAL_NANOS;
        SkijaNatives.reset();
        disabled = false;
        if (resumeAttempts <= 3 || resumeAttempts % 10 == 0) {
            log("第 " + resumeAttempts + " 次重新评估渲染层（上次原因：" + suspendReason + "）");
        }
    }

    public static boolean isSuspended() {
        return disabled;
    }

    public static String suspendReason() {
        return suspendReason;
    }

    public static int resumeAttempts() {
        return resumeAttempts;
    }

    public static SkijaNatives.Status nativeStatus() {
        return SkijaNatives.status();
    }

    private static void fail(String message, Throwable t) {
        DxSession.fail(t);
        disabled = true;
        SkijaHudCache.invalidate();
        resumeAtNanos = System.nanoTime() + RESUME_INTERVAL_NANOS;
        suspendReason = message;
        log("已停用 Skia 渲染层: " + message);
        if (t != null) {
            t.printStackTrace();
        }
    }

    private static void log(String message) {
        System.out.println(TAG + message);
    }
}

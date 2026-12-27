package com.muoniumplayer.render.skija;

import com.muoniumplayer.compat.d3d12.DxCapture;
import com.muoniumplayer.compat.d3d12.DxGpu;
import com.muoniumplayer.compat.d3d12.DxOverlay;
import com.muoniumplayer.render.d3d12.DxLibrary;
import com.muoniumplayer.render.d3d12.RenderMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.IRect;
import java.util.function.Consumer;

/** One GL window, owned by its render thread. Only sealed Pictures go to the worker. */
public final class DxSession {
    private DxSession() {}
    private static DxOverlay dx;
    private static DxPresentation output;

    /** Only hosts with a verified HWND supplier opt into the independent presentation path. */
    public static void registerWindow(java.util.function.LongSupplier handle) {
        if (RenderMode.windowsX64() && !DxOverlay.PROBE
                && Boolean.parseBoolean(System.getProperty("muonium.dx12.composition", "true"))) {
            output = new DxPresentation(handle);
            SkijaImages.switchCache(true);
        }
    }

    static boolean deferCine(boolean hasIsland) { return output != null && output.deferCine(hasIsland); }

    static boolean canAppendOverlay(int width, int height, int targetFbo) {
        return output != null && live == null && RenderMode.eligible() && output.recording(width, height)
                && (targetFbo == 0 || targetFbo == GgtuFrame.destination()) && !GlassBackdrop.wanted();
    }
    private static DxCapture capture;
    private static DxGpu live;
    private static boolean drawing, presenting, requestLive, world, used, loggedGlass;
    private static long lastLiveUse;
    private static int width, height, displayed, immediateLayers;

    /** World lyrics never enter the independent UI plane, even with glass enabled. */
    public static boolean ready() { return output == null && live != null; }
    static boolean liveUi() { return live != null; }

    /** Only the live main canvas can replay device-local player pixels. Never the portable recorder. */
    public static DirectContext playerContext() {
        if (!drawing || live == null || live.main() == null
                || live.main().getCanvas() != SkijaGfx.canvas()) return null;
        return live.context();
    }

    public static Image snapshotPlayer(IRect bounds) {
        if (playerContext() == null || bounds.getLeft() < 0 || bounds.getTop() < 0
                || bounds.getRight() > live.width || bounds.getBottom() > live.height
                || bounds.getRight() <= bounds.getLeft() || bounds.getBottom() <= bounds.getTop()) return null;
        return live.main().makeImageSnapshot(bounds);
    }
    /**
     * Whether DX12 takes part in GL resource hand-off. World rendering and the IRC
     * pre-composite use this guard. An independent visual owns no game textures.
     */
    public static boolean active() {
        return output == null && (dx != null || RenderMode.eligible() || DxOverlay.PROBE);
    }

    /** Includes a disabled session until the last recorded layer has been handed back. */
    static boolean needsFrame() {
        return output == null ? active() : output.active() || RenderMode.eligible();
    }
    public static void requestWorld() { if (output == null && RenderMode.eligible()) world = true; }

    public static boolean page(io.github.humbleui.skija.Picture picture,
                               com.muoniumplayer.core.rendering.font.GpuTextGlow glow,
                               int texture, int x, int y, int w, int h) {
        if (output != null || SkijaHost.inFrame() || !RenderMode.eligible()) return false;
        requestWorld();
        return live != null && live.renderPage(picture, glow, texture, x, y, w, h);
    }

    public static void opened() {
        RenderMode.window("OpenGL", org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
    }

    /** The caller pairs this with end() even when no layers were drawn. */
    public static void before(int w, int h, boolean top) {
        before(w, h, top, GgtuFrame.destination());
    }

    public static void before(int w, int h, boolean top, int target) {
        presenting = true;
        width = w;
        height = h;
        if (output != null) {
            if (live != null && (live.width != w || live.height != h)) closeLive();
            output.begin(w, h, top, target);
            requestLive = top;
            return;
        }
        if (dx == null && !DxOverlay.PROBE && !world && !used && !top) return;
        if (dx == null) {
            dx = new DxOverlay();
            DxOverlay.prepareImages();
        }
        if (live != null && (live.width != w || live.height != h)) closeLive();
        if (live == null) dx.update(w, h);
        requestLive = top || world || (capture != null && capture.needsInput())
                || (live != null && live.hasSamples()) || immediateLayers == (DxCapture.MAIN | DxCapture.HUD);
    }

    public static void end(int destination) {
        presenting = false;
        if (output != null) {
            boolean sampled = (capture != null && capture.needsInput()) || (live != null && live.hasSamples());
            requestLive = sampled || (used || requestLive) && GlassBackdrop.wanted();
        }
        used = world = false;
        immediateLayers = 0;
        if (capture != null) capture.endPresent();
        if (output != null) {
            output.end();
            if (!RenderMode.eligible()) close(true);
            else {
                try { maintainInput(); }
                catch (RuntimeException | LinkageError failure) {
                    closeLive();
                    output.disableInput(failure);
                }
            }
            return;
        }
        if (dx == null) return;
        if (DxOverlay.PROBE) {
            dx.probeBeforeSwap(destination);
            return;
        }
        // Never invalidate a context while the settings click or its last draw is still using it.
        if (!RenderMode.eligible()) {
            close();
            return;
        }
        if (live != null) live.endFrame();
        if (requestLive || GlassBackdrop.wanted()) {
            lastLiveUse = System.nanoTime();
            if (live == null && dx.ready(width, height)) openLive();
        } else if (live != null && System.nanoTime() - lastLiveUse > 1_000_000_000L) {
            closeLive();
            RenderMode.stopped();
        }
    }

    private static void maintainInput() {
        if (live != null) live.endFrame();
        if (!output.recording(width, height)) {
            closeLive();
            return;
        }
        if (requestLive) {
            lastLiveUse = System.nanoTime();
            if (live == null && output.inputAdapter() != 0) openLive();
        } else if (live != null && System.nanoTime() - lastLiveUse > 1_000_000_000L) {
            closeLive();
        }
    }

    public static void afterSwap() {
        if (output != null) output.afterSwap();
        if (dx != null && DxOverlay.PROBE) dx.afterSwap();
    }

    private static void reset() {
        com.muoniumplayer.core.screens.ncm.PlayerTransitionContentCache.clearAll();
        GlassEdgeBatch.clear();
        GlassRefraction.release();
        GlassBackdrop.invalidate();
        SkijaHudCache.invalidate();
        displayed = 0;
        loggedGlass = false;
    }

    private static void openLive() {
        try {
            if (capture != null) capture.close();
            capture = null;
            if (dx != null) dx.pauseWorker();
            reset();
            live = new DxGpu(DxLibrary.ready(), width, height, output == null ? 0 : output.inputAdapter());
            SkijaImages.setExternalSource(live::texture);
            if (output == null) RenderMode.running(width, height, true);
            System.out.println("[Muonium/DX12] Live " + width + "x" + height);
        } catch (RuntimeException | LinkageError failure) {
            if (output != null) output.disableInput(failure);
            else fail(failure);
        }
    }

    private static void closeLive() {
        if (live == null) return;
        DxGpu old = live;
        live = null;
        drawing = false;
        SkijaImages.recordPortable(false);
        SkijaImages.setExternalSource(null);
        try {
            reset();
        } finally {
            try { old.close(); }
            catch (RuntimeException | LinkageError failure) {
                if (output != null) output.disableInput(failure);
                else dx.failGpu(failure);
            }
        }
    }

    public static void close() {
        close(false);
    }

    private static void close(boolean switching) {
        if (output != null) {
            if (switching) {
                output.suspend();
                SkijaImages.suspendMirrors();
            } else {
                output.close();
                SkijaImages.mirrorUploads(false);
            }
        }
        closeLive();
        if (capture != null) capture.close();
        capture = null;
        if (dx != null) dx.close();
        dx = null;
        presenting = drawing = requestLive = used = world = false;
        immediateLayers = displayed = 0;
        SkijaHudCache.invalidate();
        RenderMode.stopped();
    }

    static void fail(Throwable failure) {
        if (output != null && output.active()) {
            closeLive();
            output.fail(failure == null ? new IllegalStateException("Skija draw failed") : failure);
            if (capture != null) capture.close();
            capture = null;
            return;
        }
        if (dx == null) return;
        closeLive();
        if (capture != null) capture.close();
        capture = null;
        dx.failGpu(failure == null ? new IllegalStateException("Skija draw failed") : failure);
    }

    static DirectContext context(DirectContext fallback) {
        if (live != null && drawing) return live.context();
        if (capture != null) capture.pinToGl();
        return fallback;
    }

    static void clearHud() { if (capture != null) capture.clearHud(); }

    static Canvas begin(Canvas target, int w, int h, boolean hud, boolean clear) {
        if (presenting || DxOverlay.PROBE || !needsFrame()) return target;
        used = true;
        if (live != null && (live.width != w || live.height != h)) closeLive();
        if (output != null && live == null) {
            if (!output.recording(w, h) || !RenderMode.eligible()) {
                if (hud) clearHud();
                return target;
            }
            if (capture == null) capture = new DxCapture(true);
            return capture.begin(target, w, h, hud, !GlassBackdrop.wanted());
        }
        if (live != null) {
            Canvas gpu = live.begin(hud, clear);
            drawing = true;
            SkijaImages.recordPortable(true);
            return gpu;
        }
        if (dx == null || !dx.ready(w, h)) {
            if (hud) clearHud();
            return target;
        }
        boolean eligible = !GlassBackdrop.wanted();
        if (capture == null) {
            if (!eligible) return target;
            capture = new DxCapture();
        }
        return capture.begin(target, w, h, hud, eligible);
    }

    static boolean finish() {
        if (!drawing) return capture != null && capture.finish();
        drawing = false;
        SkijaImages.recordPortable(false);
        return true;
    }

    static boolean composite(int w, int h, boolean hud, boolean main, Surface hudTarget, Surface mainTarget,
                             DirectContext gl) {
        if (capture == null) return false;
        int layers = (hud ? DxCapture.HUD : 0) | (main ? DxCapture.MAIN : 0);
        if (output != null) {
            if (output.submit(capture, layers)) return true;
        } else if (dx != null && dx.ready(w, h) && dx.composite(capture, layers, GgtuFrame.destination())) return true;
        if (capture.needsReplay(layers)) {
            SkijaHost.renderOffscreen(() -> {
                capture.replay(layers, hudTarget, mainTarget);
                if (hud) gl.flush(hudTarget);
                if (main) gl.flush(mainTarget);
                if (!gl.submit(false)) throw new IllegalStateException("GL fallback submit failed");
            });
        }
        return false;
    }

    // Immediate hosts must composite into the framebuffer active at the original call site.
    static boolean immediate(boolean hud, int fbo, Surface target) {
        int layer = hud ? DxCapture.HUD : DxCapture.MAIN;
        immediateLayers |= layer;
        if (live != null) {
            live.destination(fbo);
            Surface source = hud ? live.hud() : live.main();
            if (source == null) return false;
            if (live.draw(out -> snapshot(out, source))) {
                displayed = layer;
                return true;
            }
            return displayed == layer && live.repeat();
        }
        if (capture == null || dx == null) return false;
        try {
            if (dx.ready(target.getWidth(), target.getHeight()) && dx.composite(capture, layer, fbo)) return true;
            if (capture.needsReplay(layer)) capture.replay(layer, hud ? target : null, hud ? null : target);
            return false;
        } finally {
            if (capture.needsInput()) world = true;
            if (!hud) capture.endPresent();
        }
    }

    static void backdrop(int fbo, int w, int h, boolean screen) {
        if (live == null || live.width != w || live.height != h) {
            if (live != null) closeLive();
            GlassBackdrop.captureNow(fbo, w, h, screen);
            return;
        }
        live.destination(fbo);
        int scale = GlassBackdrop.externalCaptureScale(w, h, screen);
        if (scale <= 0) return;
        int sw = Math.max(1, w / scale), sh = Math.max(1, h / scale);
        Image image = live.sample(0, sw, sh);
        if (image != null) {
            GlassBackdrop.publishExternalCapture(image, sw, sh, screen);
            if (!loggedGlass) {
                System.out.println("[Muonium/DX12] Backdrop " + sw + "x" + sh);
                loggedGlass = true;
            }
        }
    }

    static boolean prepareUiInput(int targetFbo, boolean screen, boolean needed) {
        try {
            if (needed) backdrop(targetFbo, live.width, live.height, screen);
            else live.destination(targetFbo);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            closeLive();
            output.disableInput(failure);
            return false;
        }
    }

    private static void snapshot(Canvas out, Surface source) {
        try (Image image = source.makeImageSnapshot()) { out.drawImage(image, 0, 0); }
    }

    static void present(boolean screen, boolean hud, boolean main, boolean redraw, Runnable top,
                        Consumer<DxGpu> lyricsPass) {
        try {
            if (output == null) backdrop(GgtuFrame.destination(), live.width, live.height, screen);
            if (lyricsPass != null) lyricsPass.accept(live);
            Surface lyrics = live.world(), a = hud ? live.hud() : null, b = main ? live.main() : null;
            int layers = (a != null ? 1 : 0) | (b != null ? 2 : 0) | (top != null ? 4 : 0) | (lyrics != null ? 8 : 0);
            if (layers == 0) {
                live.hide();
                displayed = 0;
                return;
            }
            boolean direct = output != null && output.inputAdapter() != 0;
            if (layers == 1 && displayed == 1 && !redraw
                    && (direct ? output.repeatLayer() : live.repeat())) return;
            if (top != null) {
                drawing = true;
                SkijaImages.recordPortable(true);
                try {
                    GlassBackdrop.prepareExternalTopmost(a, b);
                    Canvas canvas = live.top().getCanvas();
                    canvas.clear(0);
                    boolean previous = GlassBackdrop.pushTopmost();
                    int save = canvas.save();
                    try {
                        float scale = (float) SkijaHost.guiScale();
                        canvas.scale(scale, scale);
                        if (!SkijaGfx.renderTo(canvas, () -> drawOverlay(top)))
                            throw new IllegalStateException("Nested DX12 overlay");
                    } finally {
                        canvas.restoreToCount(save);
                        GlassBackdrop.popTopmost(previous);
                    }
                } finally {
                    GlassBackdrop.endExternalTopmost();
                    finish();
                }
            }
            if (direct && b != null && live.directPanel()) {
                output.sendLayer(live.publishPanel(a, top == null ? null : live.top()));
                displayed = layers;
                return;
            }
            Consumer<Canvas> pass = canvas -> {
                if (lyrics != null) snapshot(canvas, lyrics);
                if (a != null) snapshot(canvas, a);
                if (b != null) snapshot(canvas, b);
                if (top != null) snapshot(canvas, live.top());
            };
            if (direct) {
                var layer = live.drawLayer(pass);
                output.sendLayer(layer);
                if (layer != null) displayed = layers;
            } else if (live.draw(pass)) {
                if (displayed != layers) System.out.println("[Muonium/DX12] Live layers=" + layers);
                displayed = layers;
            } else if (lyrics == null && displayed == layers) live.repeat();
        } catch (RuntimeException | LinkageError failure) {
            if (output == null) fail(failure);
            else {
                closeLive();
                output.disableInput(failure);
            }
        }
    }

    private static void drawOverlay(Runnable top) {
        SkijaGfx.beginFrame();
        SkijaClip.resetFrame();
        try { top.run(); }
        finally {
            GlassEdgeBatch.abandonIfOpen();
            SkijaGfx.restoreDepthTo(0);
            SkijaGfx.endFrame();
            SkijaClip.resetFrame();
        }
    }
}

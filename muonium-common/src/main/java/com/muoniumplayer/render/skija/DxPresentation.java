package com.muoniumplayer.render.skija;

import com.muoniumplayer.compat.d3d12.CompositionWorker;
import com.muoniumplayer.compat.d3d12.DxCapture;
import com.muoniumplayer.compat.d3d12.DxOverlay;
import com.muoniumplayer.core.cine.CineDirector;
import com.muoniumplayer.render.d3d12.RenderMode;

import java.util.function.LongSupplier;

/**
 * Host side of the optional Windows output. All methods run on the window thread.
 * An explicit, foreign FBO must receive its own pixels. GGTU's real frame can hand
 * off the overlay once, without baking it into generated copies of the scene.
 */
final class DxPresentation implements AutoCloseable {
    private final LongSupplier window;
    private CompositionWorker worker;
    private long handle;
    private boolean failed, announced, hostOnly, submitted;
    private CineDirector.OverlaySnapshot cine;

    DxPresentation(LongSupplier window) { this.window = window; }

    boolean active() { return worker != null || failed; }

    boolean recording(int width, int height) {
        return announced && worker != null && worker.ready() && worker.matches(handle, width, height);
    }

    boolean deferCine() {
        if (!announced || worker == null || !worker.ready() || !RenderMode.eligible()) return false;
        cine = CineDirector.overlaySnapshot();
        return cine != null;
    }

    void begin(int width, int height, boolean hasTop, int target) {
        submitted = false;
        hostOnly = hasTop || (target != 0 && target != GgtuFrame.destination());
        if (failed || !RenderMode.eligible()) return;
        try {
            // GlSurface.close retires the handle. Check it again when the pixel size changes.
            if (worker == null || !worker.matches(handle, width, height)) handle = window.getAsLong();
            if (worker != null) {
                if (worker.failure() != null) {
                    fail(worker.failure());
                    return;
                }
                if (!worker.matches(handle, width, height)) {
                    announced = false;
                    worker.stop();
                    if (worker.alive()) return;
                    worker = null;
                }
            }
            if (width <= 0 || height <= 0) return;
            if (handle == 0) throw new IllegalStateException("No Win32 window for DirectComposition");
            if (worker == null) {
                RenderMode.startingComposition();
                DxOverlay.prepareImages();
                worker = new CompositionWorker(handle, width, height);
            }
            if (!announced && worker.ready()) {
                announced = true;
                RenderMode.composition(width, height, false);
                SkijaHudCache.invalidate();
            }
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    boolean submit(DxCapture capture, int layers) {
        if (worker == null || !announced || !RenderMode.eligible()) return false;
        submitted = true;
        try {
            return worker.submit(capture, layers, hostOnly, cine);
        } catch (RuntimeException | LinkageError error) {
            fail(error);
            return false;
        }
    }

    void end() {
        if (!submitted) submit(null, 0);
        cine = null;
    }

    void afterSwap() {
        if (worker != null) worker.afterSwap();
    }

    void fail(Throwable error) {
        failed = true;
        announced = false;
        if (worker != null) worker.stop();
        System.err.println("[Muonium/DComp] Falling back to the game renderer: " + error);
        RenderMode.fallback(error);
        SkijaImages.mirrorUploads(false);
        SkijaHudCache.invalidate();
    }

    @Override public void close() {
        if (worker != null) worker.close();
        worker = null;
        handle = 0;
        cine = null;
        submitted = announced = failed = false;
        SkijaImages.mirrorUploads(false);
    }
}

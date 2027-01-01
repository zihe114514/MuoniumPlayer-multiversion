package com.muoniumplayer.render.skija;

import com.muoniumplayer.compat.d3d12.CompositionWorker;
import com.muoniumplayer.compat.d3d12.DxCapture;
import com.muoniumplayer.compat.d3d12.DxOverlay;
import com.muoniumplayer.core.cine.CineDirector;
import com.muoniumplayer.render.d3d12.D3DDevice;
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
    private RenderMode.Backend backend = RenderMode.Backend.HOST;
    private boolean glHost;
    private boolean failed, announced, hostOnly, submitted, foreign, inputFailed, suspended;
    private CineDirector.OverlaySnapshot cine;

    DxPresentation(LongSupplier window) { this.window = window; }

    boolean active() { return !suspended && (worker != null || failed); }

    boolean recording(int width, int height) {
        return announced && backend == RenderMode.selected() && glHost != RenderMode.gameVulkan()
                && worker != null && worker.ready() && worker.matches(handle, width, height);
    }

    boolean deferCine(boolean hasIsland) {
        if (foreign || !announced || worker == null || !worker.ready() || !RenderMode.eligible()) return false;
        cine = CineDirector.overlaySnapshot();
        if (cine != null) hostOnly = hasIsland;
        return cine != null;
    }

    void begin(int width, int height, boolean hasTop, int target) {
        submitted = false;
        foreign = target != 0 && target != GgtuFrame.destination();
        hostOnly = hasTop || foreign;
        if (backend != RenderMode.selected() || glHost == RenderMode.gameVulkan()) {
            // A second target cannot bind the same HWND until the previous owner detaches.
            // Keep recording on the game backend during the handoff, never join here.
            suspend();
            backend = RenderMode.selected();
            glHost = !RenderMode.gameVulkan();
            SkijaHudCache.invalidate();
        }
        if (failed || !RenderMode.eligible()) return;
        try {
            if (suspended) {
                if (worker != null && worker.alive()) return;
                worker = null;
                suspended = false;
            }
            // GlSurface.close retires the handle. Check it again when the pixel size changes.
            if (worker == null || !worker.matches(handle, width, height)) handle = window.getAsLong();
            if (worker != null) {
                if (worker.failure() != null) {
                    fail(worker.failure());
                    return;
                }
                if (!worker.matches(handle, width, height)) {
                    announced = inputFailed = false;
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
                worker = CompositionWorker.forWindow(handle, width, height, glHost, backend == RenderMode.Backend.VULKAN);
            }
            if (!announced && worker.ready()) {
                announced = true;
                RenderMode.composition(width, height, false, worker.gpu());
                SkijaHudCache.invalidate();
            }
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    long inputAdapter() {
        if (!glHost || backend != RenderMode.Backend.DX12 || foreign || inputFailed || !announced || worker == null) return 0;
        return worker.adapter();
    }

    void disableInput(Throwable error) {
        inputFailed = true;
        System.err.println("[Muonium/DComp] Game texture input unavailable, keeping portable UI: " + error);
        SkijaHudCache.invalidate();
    }

    boolean repeatLayer() {
        if (foreign || worker == null || !worker.ready() || !worker.repeatingLive(cine)) return false;
        submitted = true;
        return true;
    }

    void sendLayer(D3DDevice.Layer layer) {
        // All slots may be in use. Keep the current layer and retry at the next game frame.
        submitted = true;
        if (layer != null) worker.submitLayer(layer, cine);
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

    void suspend() {
        if (worker != null) worker.stop();
        suspended = true;
        cine = null;
        submitted = announced = failed = inputFailed = false;
    }

    @Override public void close() {
        if (worker != null) worker.close();
        worker = null;
        handle = 0;
        cine = null;
        submitted = announced = failed = inputFailed = suspended = false;
    }
}

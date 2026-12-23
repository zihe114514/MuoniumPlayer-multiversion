package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.skija.SkijaHudCache;
import com.muoniumplayer.render.skija.SkijaImages;
import com.muoniumplayer.render.skija.SkijaNatives;
import io.github.humbleui.skija.Picture;
import com.muoniumplayer.render.d3d12.RenderMode;

/** One RenderPearl OpenGL window. The old generation is retired before publishing the next. */
public final class DxOverlay {
    public static final boolean PROBE = Boolean.getBoolean("muonium.dx12.enabled") && Boolean.getBoolean("muonium.dx12.probe");
    private final DxProbe probe = PROBE ? new DxProbe() : null;
    private DxWorker worker;
    private GlExchange exchange;
    private boolean retired, failed;
    private long revision, firstAllowed = 1;
    private long startedAt, lastDraw;
    private int lastLayers;
    private int loggedLayers;
    private static boolean mirrorDisabled;

    public static void prepareImages() {
        if (RenderMode.eligible() && !PROBE && !mirrorDisabled) SkijaImages.mirrorUploads(true);
    }

    public boolean ready(int width, int height) {
        return exchange != null && width == worker.width && height == worker.height && !failed;
    }

    public void pauseWorker() { retire(); }

    public void failGpu(Throwable failure) { disable(failure); }

    public void update(int width, int height) {
        if (failed) return;
        try {
            if (worker != null && (retired || width != worker.width || height != worker.height)) {
                retire();
                if (worker.alive()) return;
                worker = null;
            }
            if (width <= 0 || height <= 0) return;
            if (worker == null) {
                RenderMode.starting();
                long luid = GlExchange.adapter();
                if (!SkijaNatives.ensureLoaded()) throw new IllegalStateException(SkijaNatives.failure());
                startedAt = System.nanoTime();
                worker = new DxWorker(luid, width, height);
                retired = false;
                System.out.println("[Muonium/DX12] Opening " + width + "x" + height + " LUID=" + Long.toHexString(luid));
            }
            if (worker.failure() != null) throw new IllegalStateException("DX12 worker", worker.failure());
            if (exchange == null) {
                var exports = worker.exports();
                if (exports == null) {
                    if (System.nanoTime() - startedAt > 15_000_000_000L)
                        throw new IllegalStateException("GPU initialization timed out");
                    return;
                }
                exchange = new GlExchange(worker, exports);
                RenderMode.running(width, height, false);
                if (!PROBE) SkijaHudCache.invalidate();
                System.out.println("[Muonium/DX12] Imported 3 RGBA8 textures and 2 fences");
            }
        } catch (RuntimeException | LinkageError error) {
            disable(error);
        }
    }

    /** The caller keeps its recording for same-frame GL fallback until we have a matching frame. */
    public boolean composite(DxCapture scene, int layers, int destination) {
        if (exchange == null || PROBE) return false;
        try {
            if (layers == 0 || !scene.canSubmit(layers)) {
                hide();
                return false;
            }
            long now = System.nanoTime();
            if (lastLayers != layers) {
                firstAllowed = revision + 1;
                lastDraw = 0;
            }
            if (lastDraw == 0 || (scene.changed(layers) && now - lastDraw >= 1_000_000_000L / RenderMode.fps())) {
                Picture picture = scene.copy(layers, worker.width, worker.height);
                worker.send(picture, ++revision);
                scene.submitted();
                lastDraw = now;
            }
            lastLayers = layers;
            long shown = exchange.present(firstAllowed, destination);
            if (shown != 0 && (loggedLayers & (1 << layers)) == 0) {
                System.out.println("[Muonium/DX12] UI composed layers=" + layers + " revision=" + shown);
                loggedLayers |= 1 << layers;
            }
            return shown != 0;
        } catch (RuntimeException | LinkageError error) {
            disable(error);
            return false;
        }
    }

    public void hide() {
        if (lastLayers == 0) return;
        lastLayers = 0;
        firstAllowed = revision + 1;
        try {
            if (exchange != null) exchange.release();
        } catch (RuntimeException | LinkageError error) {
            disable(error);
        }
    }

    public void probeBeforeSwap(int destination) {
        if (probe == null || exchange == null) return;
        try {
            probe.draw(worker, exchange, destination);
        } catch (RuntimeException | LinkageError error) {
            disable(error);
        }
    }

    public void afterSwap() {
        if (probe != null) probe.presented(failed);
    }

    private void disable(Throwable error) {
        failed = true;
        RenderMode.fallback(error);
        mirrorDisabled = true;
        System.err.println("[Muonium/DX12] Disabled for this window. Continuing native GL");
        error.printStackTrace(System.err);
        retire();
        SkijaImages.mirrorUploads(false);
        SkijaHudCache.invalidate();
    }

    private void retire() {
        if (worker == null || retired) return;
        retired = true;
        lastLayers = 0;
        loggedLayers = 0;
        try {
            if (exchange != null) exchange.close();
        } catch (RuntimeException | LinkageError error) {
            System.err.println("[Muonium/DX12] Releasing GL imports: " + error);
        } finally {
            worker.stop(exchange == null ? 0 : exchange.lastReturn());
            exchange = null;
        }
    }

    public void close() {
        retire();
        mirrorDisabled = false;
        if (worker != null) worker.awaitShutdown();
        SkijaImages.mirrorUploads(false);
    }
}

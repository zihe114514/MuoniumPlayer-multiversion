package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.d3d12.D3DDevice;
import com.muoniumplayer.render.d3d12.FrameRing;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;

import com.muoniumplayer.render.d3d12.DxLibrary;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** Owns a single size generation. No window, client or GL API is accessible from the worker. */
final class DxWorker {
    private record Job(Picture picture, long revision) {}
    final int width, height;
    final FrameRing frames = new FrameRing();
    private final AtomicReference<Job> next = new AtomicReference<>();
    private final Thread thread;
    private final long luid;
    private volatile D3DDevice.Exports exports;
    private volatile Throwable failure;
    private volatile boolean stopping;
    private long lastReturn;

    DxWorker(long luid, int width, int height) {
        this.luid = luid;
        this.width = width;
        this.height = height;
        thread = new Thread(this::run, "Muonium-D3D12");
        thread.setPriority(Thread.NORM_PRIORITY);
        thread.setDaemon(true);
        thread.start();
    }

    D3DDevice.Exports exports() { return exports; }
    Throwable failure() { return failure; }
    boolean alive() { return thread.isAlive(); }

    // Takes ownership even when the worker is lagging. Never accumulate a FIFO of old UI.
    void send(Picture picture, long revision) {
        Job previous = next.getAndSet(new Job(picture, revision));
        if (previous != null) previous.picture.close();
        LockSupport.unpark(thread);
    }

    void stop(long returned) {
        lastReturn = returned;
        stopping = true;
        Job previous = next.getAndSet(null);
        if (previous != null) previous.picture.close();
        LockSupport.unpark(thread);
    }

    void awaitShutdown() {
        try {
            thread.join(11000);
            if (thread.isAlive()) System.err.println("[Muonium/DX12] Worker still draining on shutdown");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void run() {
        try (D3DDevice device = new D3DDevice(DxLibrary.resolve(), luid, width, height);
             DirectContext context = DirectContext.makeDirect3D(device.adapter(), device.device(), device.queue());
             Targets targets = new Targets()) {
            targets.create(device, context, width, height);
            exports = device.exports();
            try {
                render(device, context, targets);
            } catch (RuntimeException | Error error) {
                // The host may still be importing handles or sampling the previous image.
                failure = error;
                while (!stopping) LockSupport.park();
            } finally {
                device.retire(lastReturn);
            }
        } catch (java.io.IOException | RuntimeException | Error error) {
            failure = error;
            if (stopping) System.err.println("[Muonium/DX12] Shutdown failed: " + error);
        }
    }

    private void render(D3DDevice device, DirectContext context, Targets targets) {
        long blockedSince = 0;
        while (!stopping) {
            if (frames.hasPending()) frames.publish(device.written());
            if (next.get() == null && !frames.hasPending()) {
                blockedSince = 0;
                LockSupport.park();
                continue;
            }
            FrameRing.Slot slot = next.get() == null ? null : frames.acquire(device.returned());
            if (slot == null) {
                long now = System.nanoTime();
                if (blockedSince == 0) blockedSince = now;
                if (now - blockedSince > 5_000_000_000L)
                    throw new IllegalStateException("No DX12/GL fence progress in 5 seconds");
                LockSupport.parkNanos(500_000);
                continue;
            }
            blockedSince = 0;
            Job job = next.getAndSet(null);
            if (job == null) return; // cancelled by stop
            try (Picture picture = job.picture) {
                device.acquire(slot);
                Surface surface = targets.surfaces[slot.index()];
                Canvas canvas = surface.getCanvas();
                canvas.clear(0);
                canvas.save();
                try {
                    // Row 0 of the D3D resource becomes the bottom row of the GL sampler.
                    canvas.translate(0, height);
                    canvas.scale(1, -1);
                    canvas.drawPicture(picture);
                } finally {
                    canvas.restore();
                }
                context.flush(surface);
                if (!context.submit(false)) throw new IllegalStateException("Skija D3D12 submit failed");
                frames.submit(slot, device.signal(slot), job.revision);
            }
        }
    }

    static final class Targets implements AutoCloseable {
        private final BackendRenderTarget[] targets = new BackendRenderTarget[FrameRing.SIZE];
        private final Surface[] surfaces = new Surface[FrameRing.SIZE];
        Surface surface(int index) { return surfaces[index]; }

        void create(D3DDevice device, DirectContext context, int w, int h) {
            create(device, context, w, h, null);
        }

        void create(D3DDevice device, DirectContext context, int w, int h, VulkanOutput vulkan) {
            for (int i = 0; i < surfaces.length; i++) {
                targets[i] = vulkan == null
                        ? BackendRenderTarget.makeDirect3D(w, h, device.resource(i), device.format(), 1, 1)
                        : vulkan.target(i, w, h);
                surfaces[i] = Surface.wrapBackendRenderTarget(context, targets[i], SurfaceOrigin.TOP_LEFT,
                        ColorType.RGBA_8888, ColorSpace.getSRGB());
                if (surfaces[i] == null) throw new IllegalStateException("Wrapping UI slot " + i);
            }
        }

        @Override public void close() {
            for (Surface surface : surfaces) if (surface != null) surface.close();
            for (BackendRenderTarget target : targets) if (target != null) target.close();
        }
    }
}

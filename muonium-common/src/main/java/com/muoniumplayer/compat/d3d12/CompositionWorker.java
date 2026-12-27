package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.d3d12.D3DDevice;
import com.muoniumplayer.render.d3d12.DxLibrary;
import com.muoniumplayer.render.d3d12.RenderMode;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.core.cine.CineDirector.OverlaySnapshot;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Surface;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** One HWND generation. Only the owner touches DXGI, Ganesh and the displayed scene. */
public final class CompositionWorker implements AutoCloseable {
    public static final boolean PROBE = Boolean.getBoolean("muonium.dx12.composition.probe");
    private static final boolean STATS = PROBE || Boolean.getBoolean("muonium.dx12.composition.stats");
    private record Scene(CompositionCanvas.Frame hud, CompositionCanvas.Frame main,
                         OverlaySnapshot cine) implements AutoCloseable {
        public void close() {
            if (hud != null) hud.close();
            if (main != null) main.close();
        }
    }

    private final AtomicReference<Scene> pending = new AtomicReference<>();
    private final Thread thread;
    private final long hwnd;
    private final int width, height;
    private volatile boolean stopping, ready;
    private volatile Throwable failure;
    private volatile long presents;
    private volatile long animationPresents;
    private long sampledAnimation;
    // Host counters only. No scheduling dependency on Minecraft swaps.
    private long lastSample, sampledPresents, previous;
    private int swaps, maxBetween;
    private int visibleLayers;
    private OverlaySnapshot lastCine;
    private boolean fallback;

    public CompositionWorker(long hwnd, int width, int height) {
        this.hwnd = hwnd;
        this.width = width;
        this.height = height;
        thread = new Thread(this::run, "Muonium-DXGI-Present");
        thread.setDaemon(true);
        thread.start();
    }

    public boolean matches(long handle, int w, int h) {
        return !stopping && hwnd == handle && width == w && height == h;
    }
    public boolean ready() { return ready && !stopping && failure == null; }
    public boolean alive() { return thread.isAlive(); }
    public Throwable failure() { return failure; }
    long presentCount() { return presents; }

    /** Never expose borrowed GL textures or execute a game callback on the presentation thread. */
    public boolean submit(DxCapture capture, int layers, boolean blocked, OverlaySnapshot cine) {
        if (!ready()) return false;
        boolean compatible = !blocked && layers != 0 && capture != null && capture.canSubmit(layers);
        boolean useHost = layers != 0 && !compatible;
        if (fallback != useHost) {
            fallback = useHost;
            RenderMode.composition(width, height, fallback);
        }
        // Empty captures occur on menu and HUD callbacks even with no content. Publish
        // the disappearance once, then let the waitable chain sleep until the next draw.
        int next = compatible ? capture.visible(layers) : 0;
        if (next != visibleLayers || !java.util.Objects.equals(lastCine, cine)
                || (compatible && capture.changed(next))) {
            Scene scene = new Scene(compatible ? capture.acquire(next, DxCapture.HUD) : null,
                    compatible ? capture.acquire(next, DxCapture.MAIN) : null, cine);
            Scene dropped = pending.getAndSet(scene);
            if (dropped != null) dropped.close();
            if (compatible) capture.submitted();
            visibleLayers = next;
            lastCine = cine;
            if (dropped == null) LockSupport.unpark(thread);
            if (!ready()) {
                discardPending();
                return false;
            }
        }
        return compatible;
    }

    public void afterSwap() {
        if (!STATS || !ready()) return;
        long now = System.nanoTime(), count = presents;
        if (lastSample == 0) {
            sampledPresents = previous = count;
            sampledAnimation = animationPresents;
            lastSample = now;
            return;
        }
        maxBetween = Math.max(maxBetween, (int)(count - previous));
        previous = count;
        swaps++;
        if (now - lastSample >= 2_000_000_000L) {
            System.out.println("[Muonium/DComp] elapsedMs=" + (now - lastSample) / 1_000_000
                    + " gameSwaps=" + swaps + " dxgiPresents=" + (count - sampledPresents)
                    + " maxBetween=" + maxBetween + " limit=" + RenderMode.fps()
                    + " uiBetweenUpdates=" + (animationPresents - sampledAnimation));
            sampledAnimation = animationPresents;
            lastSample = now;
            sampledPresents = count;
            swaps = maxBetween = 0;
        }
    }

    private void run() {
        try {
            if (!SkijaNatives.ensureLoaded()) throw new IllegalStateException(SkijaNatives.failure());
            try (D3DDevice device = D3DDevice.composition(DxLibrary.resolve(), hwnd, width, height);
                 DirectContext context = DirectContext.makeDirect3D(device.adapter(), device.device(), device.queue());
                 DxWorker.Targets targets = new DxWorker.Targets()) {
                targets.create(device, context, width, height);
                try {
                    render(device, context, targets);
                } finally {
                    device.retire(0);
                }
            }
        } catch (java.io.IOException | RuntimeException | Error problem) {
            failure = problem;
            System.err.println("[Muonium/DComp] " + problem);
            problem.printStackTrace();
        } finally {
            ready = false;
            discardPending();
            System.out.println("[Muonium/DComp] retired " + width + "x" + height + " presents=" + presents);
        }
    }

    private void render(D3DDevice device, DirectContext context, DxWorker.Targets targets) {
        Scene current = null;
        long deadline = System.nanoTime(), epoch = deadline;
        boolean loggedScene = false;
        boolean animate = false;
        try (Paint brush = new Paint()) {
            while (!stopping) {
                if (ready && !PROBE && !animate && pending.get() == null) {
                    LockSupport.park();
                    continue;
                }
                long wait = deadline - System.nanoTime();
                if (wait > 0) {
                    LockSupport.parkNanos(wait);
                    continue;
                }
                int index = device.nextBuffer();
                if (stopping) break;
                if (index < 0) {
                    if (index == -2) LockSupport.parkNanos(100_000_000L);
                    continue;
                }
                Scene update = pending.getAndSet(null);
                if (update != null) {
                    if (current != null) current.close();
                    current = update;
                }
                long now = System.nanoTime();
                Surface surface = targets.surface(index);
                Canvas canvas = surface.getCanvas();
                if (!ready) {
                    // First-use pipeline compilation can exceed the entire first transition.
                    // Flush these commands before clearing so Skia cannot elide the warmup.
                    // The visual is still detached and only the cleared frame will be presented.
                    canvas.clear(0);
                    CompositionCine.warmUp(canvas, brush);
                    CompositionLyrics.warmUp(canvas, brush);
                    context.flush(surface);
                    if (!context.submit(false)) throw new IllegalStateException("Composition warmup failed");
                    if (stopping) break;
                }
                canvas.clear(0);
                animate = false;
                if (current != null && current.hud != null) animate |= current.hud.draw(canvas, brush, now);
                if (current != null && current.main != null) animate |= current.main.draw(canvas, brush, now);
                boolean interpolated = update == null && animate;
                animate |= current != null && current.cine != null && current.cine.advancing(now);
                if (current != null && current.cine != null)
                    CompositionCine.draw(canvas, brush, width, height, current.cine, now);
                if (PROBE) {
                    brush.reset().setAntiAlias(true);
                    // A continuous motion and a discrete color code, generated solely from this clock.
                    float x = 32 + (width - 64) * (float)(0.5 + 0.46 * Math.sin((now - epoch) * 3e-9));
                    canvas.drawCircle(x, 52, 18, brush.setColor(0xc040caff));
                    canvas.drawCircle(18, 18, 9, brush.setColor((presents & 1) == 0 ? 0xff00ff00 : 0xffff00ff));
                }
                context.flush(surface);
                if (!context.submit(false)) throw new IllegalStateException("Composition submit failed");
                device.present(index);
                if (STATS && interpolated) animationPresents++;
                presents++;
                if (!ready) {
                    System.out.println("[Muonium/DComp] attached " + width + "x" + height + " probe=" + PROBE);
                    ready = true;
                }
                if (!loggedScene && current != null && (current.hud != null || current.main != null)) {
                    System.out.println("[Muonium/DComp] UI picture presented");
                    loggedScene = true;
                }
                long step = 1_000_000_000L / RenderMode.fps();
                // Keep phase across scheduler jitter, without banking credits while idle.
                deadline = now - deadline >= step ? now + step : deadline + step;
            }
        } finally {
            if (current != null) current.close();
        }
    }

    private void discardPending() {
        Scene dropped = pending.getAndSet(null);
        if (dropped != null) dropped.close();
    }

    public void stop() {
        stopping = true;
        discardPending();
        LockSupport.unpark(thread);
    }

    @Override public void close() {
        stop();
        try {
            thread.join(1500);
            if (alive()) System.err.println("[Muonium/DComp] Window closed while GPU is draining");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}

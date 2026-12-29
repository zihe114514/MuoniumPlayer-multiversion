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
    private static final int LIVE = 4;
    private record Scene(CompositionCanvas.Frame hud, CompositionCanvas.Frame main,
                         D3DDevice.Layer layer, OverlaySnapshot cine) implements AutoCloseable {
        public void close() {
            if (hud != null) hud.close();
            if (main != null) main.close();
            if (layer != null) layer.close();
        }
    }

    private final AtomicReference<Scene> pending = new AtomicReference<>();
    private final Thread thread;
    private final long hwnd, preferred;
    private final boolean vulkan;
    private final int width, height;
    private volatile boolean stopping, ready, waitingForScene;
    private volatile Throwable failure;
    private volatile long presents;
    private long adapter;
    private String gpu;
    private volatile long animationPresents;
    private long sampledAnimation;
    // Host counters only. No scheduling dependency on Minecraft swaps.
    private long lastSample, sampledPresents, previous;
    private int swaps, maxBetween, sampledLimit;
    private int visibleLayers;
    private OverlaySnapshot lastCine;
    private boolean fallback;

    public CompositionWorker(long hwnd, int width, int height) {
        this(hwnd, width, height, 0, false);
    }

    /** Only the GL window thread may look up the optional LUID. */
    public static CompositionWorker forWindow(long hwnd, int width, int height, boolean glHost, boolean vulkan) {
        long adapter = 0;
        if (glHost) try {
            adapter = GlExchange.adapter();
        } catch (RuntimeException | LinkageError unavailable) {
            if (STATS) System.out.println("[Muonium/DComp] No GL device hint: " + unavailable);
        }
        return new CompositionWorker(hwnd, width, height, adapter, vulkan);
    }

    CompositionWorker(long hwnd, int width, int height, long preferred, boolean vulkan) {
        this.hwnd = hwnd;
        this.vulkan = vulkan;
        this.preferred = preferred;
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
    public boolean vulkan() { return vulkan; }
    public boolean alive() { return thread.isAlive(); }
    public Throwable failure() { return failure; }
    public long adapter() { return ready() ? adapter : 0; }
    public String gpu() { return ready() ? gpu : null; }
    long presentCount() { return presents; }

    /** Never expose borrowed GL textures or execute a game callback on the presentation thread. */
    public boolean submit(DxCapture capture, int layers, boolean blocked, OverlaySnapshot cine) {
        if (!ready()) return false;
        boolean compatible = !blocked && layers != 0 && capture != null && capture.canSubmit(layers);
        boolean useHost = (layers != 0 && !compatible) || (capture != null && capture.drewOnHost());
        if (fallback != useHost || visibleLayers == LIVE) {
            fallback = useHost;
            RenderMode.composition(width, height, fallback, gpu);
        }
        // Empty captures occur on menu and HUD callbacks even with no content. Publish
        // the disappearance once, then let the waitable chain sleep until the next draw.
        int next = compatible ? capture.visible(layers) : 0;
        if (next != visibleLayers || !java.util.Objects.equals(lastCine, cine)
                || (compatible && capture.changed(next))) {
            Scene scene = new Scene(compatible ? capture.acquire(next, DxCapture.HUD) : null,
                    compatible ? capture.acquire(next, DxCapture.MAIN) : null, null, cine);
            if (!offer(scene)) return false;
            if (compatible) capture.submitted();
            visibleLayers = next;
            lastCine = cine;
        }
        return compatible;
    }

    public boolean repeatingLive(OverlaySnapshot cine) {
        return visibleLayers == LIVE && java.util.Objects.equals(lastCine, cine);
    }

    /** Takes ownership in every outcome, including a stop racing with publication. */
    public void submitLayer(D3DDevice.Layer layer, OverlaySnapshot cine) {
        if (!offer(new Scene(null, null, layer, cine))) return;
        if (visibleLayers != LIVE) {
            RenderMode.liveComposition(width, height);
            System.out.println("[Muonium/DComp] GPU layer handoff " + width + "x" + height);
        }
        visibleLayers = LIVE;
        lastCine = cine;
        fallback = false;
    }

    private boolean offer(Scene scene) {
        Scene dropped = pending.getAndSet(scene);
        if (dropped != null) dropped.close();
        else if (waitingForScene) LockSupport.unpark(thread);
        if (ready()) return true;
        discardPending();
        return false;
    }

    public void afterSwap() {
        if (!STATS || !ready()) return;
        long now = System.nanoTime(), count = presents;
        int limit = RenderMode.fps();
        if (lastSample == 0 || sampledLimit != limit) {
            // A partial sample from the previous limit would misreport a live switch.
            sampledLimit = limit;
            swaps = maxBetween = 0;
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
                    + " maxBetween=" + maxBetween + " limit=" + limit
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
            var dll = DxLibrary.resolve();
            try (VulkanOutput vk = vulkan ? new VulkanOutput(dll, width, height, preferred) : null;
                 D3DDevice device = D3DDevice.composition(dll, hwnd, width, height, vk == null ? preferred : vk.adapter());
                 DirectContext context = vulkan ? vk.context(device)
                         : DirectContext.makeDirect3D(device.adapter(), device.device(), device.queue());
                 DxWorker.Targets targets = new DxWorker.Targets()) {
                targets.create(device, context, width, height, vk);
                adapter = device.compositionAdapter();
                gpu = device.compositionGpu();
                try {
                    render(device, context, targets, vk);
                } finally {
                    try { device.retire(0); }
                    finally { if (vk != null) vk.retire(); }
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

    private void render(D3DDevice device, DirectContext context, DxWorker.Targets targets, VulkanOutput vk) {
        Scene current = null;
        long deadline = System.nanoTime(), epoch = deadline;
        long interval = RenderMode.frameIntervalNanos();
        boolean loggedScene = false;
        boolean animate = false;
        int initialized = 0;
        try (Paint brush = new Paint();
             var backing = vk == null ? new CompositionCanvas.Backing(context, targets.surface(0)) : null) {
            while (!stopping) {
                if (ready && !PROBE && !animate && pending.get() == null) {
                    // Publish intent before rechecking the mailbox so a racing
                    // submit cannot strand the worker. Timed waits need no wakeup.
                    waitingForScene = true;
                    if (!stopping && pending.get() == null) LockSupport.park();
                    waitingForScene = false;
                    continue;
                }
                long step = RenderMode.frameIntervalNanos();
                if (step != interval) {
                    interval = step;
                    deadline = System.nanoTime();
                }
                if (step != 0) {
                    long wait = deadline - System.nanoTime();
                    if (wait > 0) {
                        LockSupport.parkNanos(wait);
                        continue;
                    }
                }
                int index = device.nextBuffer();
                if (stopping) break;
                if (index < 0) {
                    if (index == -2) LockSupport.parkNanos(100_000_000L);
                    continue;
                }
                Scene update = pending.get() == null ? null : pending.getAndSet(null);
                if (update != null) {
                    if (backing != null && (current == null || current.hud != update.hud))
                        backing.reset(update.hud == null);
                    if (current != null) current.close();
                    current = update;
                }
                long now = System.nanoTime();
                if (vk != null) vk.acquire(index);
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
                boolean live = current != null && current.layer != null;
                if (live) {
                    if (vk != null) throw new IllegalStateException("Foreign DX12 layer on Vulkan output");
                    // Ganesh starts with a COMMON state on the first use of each wrapped
                    // buffer. Subsequent nextBuffer calls restore RENDER_TARGET directly.
                    if ((initialized & (1 << index)) == 0) {
                        canvas.clear(0);
                        context.flush(surface);
                        if (!context.submit(false)) throw new IllegalStateException("Composition buffer setup failed");
                    }
                    device.copy(index, current.layer);
                } else canvas.clear(0);
                initialized |= 1 << index;
                animate = false;
                if (current != null && current.hud != null) {
                    // Vulkan already copies its imported image to DXGI. Avoid a second full-frame copy.
                    animate |= backing != null ? current.hud.drawHud(canvas, brush, now, backing)
                            : current.hud.draw(canvas, brush, now);
                }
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
                if (!live || current.cine != null || PROBE) {
                    context.flush(surface);
                    if (!context.submit(false)) throw new IllegalStateException("Composition submit failed");
                }
                if (vk != null) vk.copy(device, index);
                device.present(index, step == 0);
                if (STATS && interpolated) animationPresents++;
                presents++;
                if (!ready) {
                    System.out.println("[Muonium/DComp] attached " + width + "x" + height + " probe=" + PROBE
                            + " renderer=" + (vulkan ? "Vulkan" : "DX12") + (gpu == null ? "" : " gpu=" + gpu));
                    ready = true;
                }
                if (!loggedScene && current != null && (current.hud != null || current.main != null)) {
                    System.out.println("[Muonium/DComp] UI picture presented");
                    loggedScene = true;
                }
                // Keep phase across scheduler jitter, without banking credits while idle.
                if (step != 0) deadline = now - deadline >= step ? now + step : deadline + step;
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

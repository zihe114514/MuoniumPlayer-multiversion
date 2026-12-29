package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.render.d3d12.D3DDevice;
import com.muoniumplayer.render.d3d12.FrameRing;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.render.skija.SkijaTrailRenderer;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.HashMap;
import java.util.Map;

/**
 * Window-owned D3D context for passes sampling the live framebuffer or MC texture pages.
 * A GPU-backed Image must never cross into the asynchronous Picture consumer.
 */
public final class DxGpu implements AutoCloseable {
    private final FrameRing frames = new FrameRing();
    private final DxWorker.Targets targets = new DxWorker.Targets();
    private final Input[] inputs = new Input[16];
    private final D3DDevice device;
    private final boolean independent;
    private DirectContext context;
    private GlExchange gl;
    public final int width, height;
    private long bytes, revision, serial;
    private static final long INPUT_LIMIT = 128L << 20;
    private Surface scratch;
    private RuntimeEffect straight;
    private boolean pagesDisabled;
    private boolean closed;
    private final Map<Integer, Image> sampled = new HashMap<>();
    private Surface main, hud, top;
    private FrameRing.Slot panelSlot, windowSlot;
    private Paint behind;
    private Surface lyrics;
    private DxLyrics renderer;
    private boolean hasLyrics;

    public DxGpu(Path dll, int width, int height) {
        this(dll, width, height, 0);
    }

    public DxGpu(Path dll, int width, int height, long displayAdapter) {
        this.width = width;
        this.height = height;
        long adapter = GlExchange.adapter();
        independent = displayAdapter != 0;
        if (independent && adapter != displayAdapter)
            throw new IllegalStateException("GL and composition LUID differ");
        device = new D3DDevice(dll, adapter, width, height);
        try {
            if (independent) device.completedLayers();
            context = DirectContext.makeDirect3D(device.adapter(), device.device(), device.queue());
            targets.create(device, context, width, height);
            gl = new GlExchange(frames, width, height, device.exports(), independent);
        } catch (RuntimeException | Error error) {
            close();
            throw error;
        }
    }

    public DirectContext context() { return context; }

    private Surface layer() {
        return Surface.makeRenderTarget(context, false, ImageInfo.makeN32Premul(width, height));
    }

    public Surface hud() { return hud; }
    public Surface main() { return panelSlot == null ? main : targets.surface(panelSlot.index()); }
    public Surface world() { return hasLyrics ? lyrics : null; }

    public Canvas beginLyrics(boolean additive) {
        if (lyrics == null) lyrics = layer();
        if (renderer == null) renderer = new DxLyrics();
        Canvas canvas = lyrics.getCanvas();
        if (additive) {
            // PLUS must preserve destination RGB. An isolated transparent layer would dim the scene.
            try (Image scene = sample(0, width, height)) {
                if (scene == null) return null;
                canvas.drawImage(scene, 0, 0);
            }
        } else canvas.clear(0);
        return canvas;
    }

    /** Resolve only the pages used by this frame. A failed pass leaves the batch for the GL clipper. */
    public boolean drawLyrics(float[] vertices, float[] matrix, int count, int[] starts, int[] sizes,
                              boolean[] additive, java.util.function.IntFunction<Image> resolve) {
        boolean glow = false;
        for (int i = 0; i < count; i++) glow |= additive[i];
        Canvas canvas = beginLyrics(glow);
        if (canvas == null || !segments(canvas, vertices, matrix, count, starts, sizes, additive, resolve)) return false;
        commitLyrics();
        return true;
    }

    /**
     * Synchronous GL bridge only. Reserve the actual output while the game still owns its
     * clean framebuffer. PLUS then blends against the exact base, including saturation and
     * subsequent dark ink. No intermediate backdrop snapshot or full-screen lyric layer.
     */
    public boolean drawWindowLyrics(float[] vertices, float[] matrix, int count, int[] starts, int[] sizes,
                                    boolean[] additive, java.util.function.IntFunction<Image> resolve) {
        if (independent) return drawLyrics(vertices, matrix, count, starts, sizes, additive, resolve);
        if (windowSlot != null) throw new IllegalStateException("Unconsumed window lyrics");
        if (renderer == null) renderer = new DxLyrics();
        boolean glow = false;
        for (int i = 0; i < count; ++i) glow |= additive[i];
        FrameRing.Slot slot = frames.acquire(device.returned(), device.written());
        if (slot == null) return drawLyrics(vertices, matrix, count, starts, sizes, additive, resolve);
        if (glow) device.acquireWindow(slot, gl.copyWindow(slot));
        else device.acquire(slot);
        windowSlot = slot;
        Canvas canvas = targets.surface(slot.index()).getCanvas();
        boolean complete = false;
        int save = canvas.save();
        try {
            if (!glow) canvas.clear(0);
            canvas.translate(0, height);
            canvas.scale(1, -1);
            complete = glow && count > 1
                    ? renderer.opaque(canvas, vertices, matrix, width, height, count, starts, sizes, additive, resolve)
                    : segments(canvas, vertices, matrix, count, starts, sizes, additive, resolve);
            return complete;
        } finally {
            canvas.restoreToCount(save);
            if (!complete) discardWindow();
        }
    }

    private boolean segments(Canvas canvas, float[] vertices, float[] matrix, int count, int[] starts,
                             int[] sizes, boolean[] additive, java.util.function.IntFunction<Image> resolve) {
        for (int i = 0; i < count; i++) {
            Image page = resolve.apply(i);
            if (page == null || !renderer.segment(canvas, page, matrix, width, height,
                    vertices, starts[i], sizes[i], additive[i])) return false;
        }
        return true;
    }

    public boolean hasWindowLyrics() { return windowSlot != null; }

    private void discardWindow() {
        FrameRing.Slot slot = windowSlot;
        windowSlot = null;
        Surface output = targets.surface(slot.index());
        output.getCanvas().clear(0);
        submit(output);
        frames.discard(slot, device.signal(slot));
    }

    /** Complete the same slot after drawing the HUD and any top layer. */
    public boolean presentWindow(Consumer<Canvas> overlays) {
        if (windowSlot == null) return draw(overlays);
        FrameRing.Slot slot = windowSlot;
        Surface output = targets.surface(slot.index());
        Canvas canvas = output.getCanvas();
        int save = canvas.save();
        try {
            canvas.translate(0, height);
            canvas.scale(1, -1);
            overlays.accept(canvas);
        } finally {
            canvas.restoreToCount(save);
        }
        windowSlot = null;
        publish(slot, output);
        return gl.present(revision, gl.sceneFbo) == revision;
    }

    public DxLyrics lyrics() { return renderer; }
    public void commitLyrics() { hasLyrics = true; }

    public Canvas begin(boolean isHud, boolean clear) {
        if (isHud && hud == null) hud = layer();
        // In the independent path the panel can be drawn straight into one free
        // output slot. The HUD must stay separate because it can be cached for many swaps.
        if (independent && !isHud && clear && panelSlot == null) panelSlot = acquire();
        if (!isHud && main() == null) main = layer();
        Canvas canvas = (isHud ? hud : main()).getCanvas();
        if (clear) canvas.clear(0);
        return canvas;
    }

    public Surface top() {
        if (top == null) top = layer();
        return top;
    }

    /** Render-thread identity detached from the MC texture. Never attach the page or GL name to a worker. */
    public static final class PageVersion {
        private long generation;

        public void changed() { ++generation; }
    }

    private static final class CachedPage {
        final Image copy;
        final PageVersion owner;
        final long generation;
        final int id;
        boolean used = true;

        CachedPage(Image copy, PageVersion owner, int id) {
            this.copy = copy;
            this.owner = owner;
            this.generation = owner.generation;
            this.id = id;
        }
    }

    // One private DX copy per resident 1024² atlas page, including the two handoff pages.
    private final CachedPage[] pages = new CachedPage[LyricGlyphAtlas.MAX_PAGES + 2];
    private int pageCount;
    private boolean sampledPage;

    public boolean hasSamples() { return sampledPage || !sampled.isEmpty(); }

    /** A fixed-size atlas page has an explicit mutation counter. Every other texture is frame-local. */
    public Image glyphPage(int id, int w, int h, PageVersion version) {
        if (version == null || w != LyricGlyphAtlas.PAGE_SIZE || h != LyricGlyphAtlas.PAGE_SIZE)
            return texture(id, w, h);
        for (int i = 0; i < pageCount; ++i) {
            CachedPage page = pages[i];
            if (page.owner != version && page.id != id) continue;
            if (page.id == id && page.owner == version && page.generation == version.generation) {
                sampledPage = page.used = true;
                return page.copy;
            }
            dropPage(i);
            break;
        }
        if (pageCount == pages.length) return texture(id, w, h);
        Image copy = sample(id, w, h);
        if (copy != null) {
            pages[pageCount++] = new CachedPage(copy, version, id);
            sampledPage = true;
        }
        return copy;
    }

    private void dropPage(int i) {
        CachedPage page = pages[i];
        pages[i] = pages[--pageCount];
        pages[pageCount] = null;
        if (renderer != null) renderer.forget(page.copy);
        page.copy.close();
    }

    public Image texture(int id, int w, int h) {
        Image image = sampled.get(id);
        if (image == null) {
            image = sample(id, w, h);
            if (image != null) sampled.put(id, image);
        }
        return image;
    }

    public void endFrame() {
        if (windowSlot != null && !closed) discardWindow();
        if (panelSlot != null && !closed) {
            // An explicit host FBO or a cancelled frame can consume the panel without
            // publishing the reserved output. It must still retire behind the producer fence.
            Surface target = main();
            target.getCanvas().clear(0);
            submit(target);
            frames.discard(panelSlot, device.signal(panelSlot));
            panelSlot = null;
        }
        hasLyrics = false;
        sampledPage = false;
        for (int i = pageCount - 1; i >= 0; --i) {
            CachedPage page = pages[i];
            if (closed || !page.used || page.generation != page.owner.generation) dropPage(i);
            else page.used = false;
        }
        for (Image image : sampled.values()) {
            if (renderer != null) renderer.forget(image);
            image.close();
        }
        sampled.clear();
    }

    private final class Input implements AutoCloseable {
        final D3DDevice.Input input;
        final int w, h;
        BackendRenderTarget target;
        Surface surface;
        long busyUntil, glUntil, age;

        Input(int index, int w, int h) {
            this.w = w;
            this.h = h;
            input = device.createInput(index, w, h);
            try {
                gl.importTexture(input.slot(), input.shared(), w, h);
                target = BackendRenderTarget.makeDirect3D(w, h, input.resource(), device.format(), 1, 1);
                surface = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.TOP_LEFT,
                        ColorType.RGBA_8888, ColorSpace.getSRGB());
                if (surface == null) throw new IllegalStateException("Cannot wrap D3D input");
            } catch (RuntimeException | Error error) {
                if (target != null) target.close();
                gl.forget(input.slot());
                throw error;
            }
        }

        Image sample(int texture) {
            device.acquire(input, gl.copy(input.slot(), busyUntil, texture, w, h));
            Image image = surface.makeImageSnapshot();
            if (image == null) throw new IllegalStateException("Cannot snapshot D3D input");
            try {
                // Force a private copy before GL reuses the source and leave Ganesh in RENDER_TARGET.
                surface.getCanvas().clear(0);
                submit(surface);
                busyUntil = device.signal(input);
                return image;
            } catch (RuntimeException | Error error) {
                image.close();
                throw error;
            }
        }

        @Override public void close() {
            surface.close();
            target.close();
        }
    }

    private Input borrow(int w, int h) {
        if (w <= 0 || h <= 0 || w > 16384 || h > 16384) throw new IllegalArgumentException("Input size");
        long done = device.written(), returned = device.returned();
        long cost = 4L * w * h;
        if (cost > INPUT_LIMIT) return null;
        int free = -1;
        for (int i = 0; i < inputs.length; i++) {
            Input in = inputs[i];
            if (in == null) free = i;
            else if (in.w == w && in.h == h && in.busyUntil <= done && in.glUntil <= returned) {
                in.age = ++serial;
                return in;
            }
        }
        while (free < 0 || bytes + cost > INPUT_LIMIT) {
            int oldest = -1;
            for (int i = 0; i < inputs.length; i++) {
                Input in = inputs[i];
                if (in != null && in.busyUntil <= done && in.glUntil <= returned
                        && (oldest < 0 || in.age < inputs[oldest].age)) oldest = i;
            }
            if (oldest < 0) return null;
            Input old = inputs[oldest];
            inputs[oldest] = null;
            bytes -= 4L * old.w * old.h;
            old.close();
            gl.forget(old.input.slot());
            device.releaseInput(old.input);
            free = oldest;
        }
        Input in = new Input(free, w, h);
        inputs[free] = in;
        bytes += cost;
        in.age = ++serial;
        return in;
    }

    /** Caller owns the immutable copy. Never recycle an in-flight transition command list. */
    public Image sample(int texture, int w, int h) {
        Input in = borrow(w, h);
        return in == null ? null : in.sample(texture);
    }

    /** Publish straight RGBA to the MC-owned atlas, also usable by world geometry and the GL clipper. */
    public boolean renderPage(Picture picture, GpuTextGlow glow, int texture, int x, int y, int w, int h) {
        if (pagesDisabled || texture <= 0 || w <= 0 || h <= 0 || (picture == null) == (glow == null)) return false;
        try {
            int bw = (w + 63) & ~63, bh = (h + 63) & ~63;
            Input out = borrow(bw, bh);
            if (out == null) return false;
            if (scratch == null || scratch.getWidth() < bw || scratch.getHeight() < bh) {
                if (scratch != null) scratch.close();
                scratch = null;
                scratch = Surface.makeRenderTarget(context, false, ImageInfo.makeN32Premul(bw, bh));
            }
            if (picture != null) SkijaTrailRenderer.replay(scratch, picture, w, h);
            else glow.draw(context, scratch);
            if (straight == null) straight = RuntimeEffect.makeForShader("""
                    uniform shader src;
                    half4 main(float2 p) {
                        float4 q = floor(src.eval(p) * 255.0 + 0.5);
                        if (q.a == 0.0) return half4(0);
                        float3 c = floor((q.rgb * 255.0 + floor(q.a * 0.5)) / q.a);
                        return half4(min(c, float3(255.0)), q.a) / 255.0;
                    }
                    """);
            try (Image image = scratch.makeImageSnapshot();
                 Shader src = image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT, null);
                 Data empty = Data.makeEmpty();
                 Shader shader = straight.makeShader(empty, new Shader[]{src});
                 Paint paint = new Paint().setShader(shader).setBlendMode(BlendMode.SRC)) {
                device.acquire(out.input, out.glUntil);
                // A failed submission leaves ownership uncertain. Quarantine this slot until close.
                out.busyUntil = Long.MAX_VALUE;
                out.surface.getCanvas().drawRect(Rect.makeWH(w, h), paint);
                submit(out.surface);
                out.busyUntil = device.signal(out.input);
                out.glUntil = Long.MAX_VALUE;
                out.glUntil = gl.store(out.input.slot(), out.busyUntil, texture, x, y, w, h);
            }
            Image stale = sampled.remove(texture);
            if (stale != null) stale.close();
            return true;
        } catch (RuntimeException | LinkageError error) {
            pagesDisabled = true;
            System.err.println("[Muonium/DX12] Lyric page fallback: " + error);
            return false;
        }
    }

    private void submit(Surface target) {
        context.flush(target);
        if (!context.submit(false)) throw new IllegalStateException("D3D12 scene submit failed");
    }

    /** Queue a GPU-side dependency. The CPU does not wait for either API in present. */
    public boolean draw(Consumer<Canvas> pass) {
        return drawToSlot(pass, false) && gl.present(revision, gl.sceneFbo) == revision;
    }

    /** Unflipped, premultiplied pixels for the other D3D12 queue. No GL output blit. */
    public D3DDevice.Layer drawLayer(Consumer<Canvas> pass) {
        if (!independent) throw new IllegalStateException("Missing presentation consumer");
        gl.release();
        return drawToSlot(pass, true) ? device.publishLayer(frames) : null;
    }

    /** Prepend the cached HUD behind the already drawn panel, then paint the top layer. */
    public D3DDevice.Layer publishPanel(Surface base, Surface overlay) {
        if (panelSlot == null) throw new IllegalStateException("Missing panel slot");
        gl.release();
        Surface panel = main();
        Canvas canvas = panel.getCanvas();
        if (base != null) {
            if (behind == null) behind = new Paint().setBlendMode(BlendMode.DST_OVER);
            try (Image image = base.makeImageSnapshot()) { canvas.drawImage(image, 0, 0, behind); }
        }
        if (overlay != null) {
            try (Image image = overlay.makeImageSnapshot()) { canvas.drawImage(image, 0, 0); }
        }
        publish(panelSlot, panel);
        panelSlot = null;
        return device.publishLayer(frames);
    }

    public boolean directPanel() { return panelSlot != null; }

    private FrameRing.Slot acquire() {
        FrameRing.Slot slot = frames.acquire(device.returned(), device.written(),
                independent ? device.completedLayers() : 0);
        if (slot != null) device.acquire(slot);
        return slot;
    }

    private boolean drawToSlot(Consumer<Canvas> pass, boolean forWindow) {
        FrameRing.Slot slot = acquire();
        if (slot == null) return false;
        Surface output = targets.surface(slot.index());
        Canvas canvas = output.getCanvas();
        canvas.clear(0);
        int save = canvas.save();
        try {
            if (!forWindow) {
                canvas.translate(0, height);
                canvas.scale(1, -1);
            }
            pass.accept(canvas);
        } finally {
            canvas.restoreToCount(save);
        }
        publish(slot, output);
        return true;
    }

    private void publish(FrameRing.Slot slot, Surface output) {
        submit(output);
        long written = device.signal(slot);
        frames.submit(slot, written, ++revision);
        frames.publish(written);
    }

    public void destination(int fbo) { gl.sceneFbo = fbo; }
    public boolean repeat() { return gl.present(revision, gl.sceneFbo) != 0; }
    public void hide() { gl.release(); }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try {
            if (gl != null) gl.close();
        } finally {
            try {
                device.retire(gl == null ? 0 : gl.lastReturn());
            } finally {
                endFrame();
                if (renderer != null) renderer.close();
                if (behind != null) behind.close();
                if (straight != null) straight.close();
                if (scratch != null) scratch.close();
                if (lyrics != null) lyrics.close();
                if (top != null) top.close();
                if (main != null) main.close();
                if (hud != null) hud.close();
                for (Input in : inputs) if (in != null) in.close();
                targets.close();
                if (context != null) context.close();
                device.close();
            }
        }
    }
}

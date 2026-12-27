package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Surface;
import org.lwjgl.opengl.ARBCopyImage;
import org.lwjgl.opengl.ARBDirectStateAccess;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReference;

/**
 * At most three Ultra results, either variants of one glyph or single-tint glyphs.
 * No MC texture, mutable font,
 * or game DirectContext crosses the thread boundary. Only completed, single-use
 * straight-alpha RGBA8 sources transfer to the window thread for a subimage copy.
 */
public final class GlGlyphWorker implements Runnable {
    private static final boolean ENABLED = System.getProperty("os.name", "").startsWith("Windows")
            && !"false".equalsIgnoreCase(System.getProperty("muonium.lyrics3d.asyncGlow"));
    private static GlGlyphWorker worker;
    private static DirectContext owner;
    private static Thread retiring;
    private static final AtomicReference<Ticket> ACTIVE = new AtomicReference<>();
    private static boolean failed;

    private final LyricWglContext device = new LyricWglContext();
    private final ArrayBlockingQueue<Job> queue = new ArrayBlockingQueue<>(1);
    private final AtomicInteger conversion = new AtomicInteger();
    private final AtomicInteger strokeProgram = new AtomicInteger();
    private final AtomicInteger tileProgram = new AtomicInteger();
    private final boolean prepareTrails = com.muoniumplayer.core.settings.HudConfig.worldLyricsHuiguang
            && com.muoniumplayer.core.settings.HudConfig.worldLyricsHuiguangTrails;
    private final Object generation = new Object();
    private final Thread thread = new Thread(this, "Muonium-LyricGL");
    private volatile boolean ready, stopped;
    private volatile Throwable problem;

    private GlGlyphWorker() {
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
    }

    /** Called from a rendering heartbeat only. Never wait here, including during bootstrap. */
    public static void tick() {
        if (!ENABLED || failed) return;
        try {
            if (worker != null && (owner != SkijaHost.context() || DxSession.active())) stop();
            if (worker != null && worker.problem != null) {
                fail(worker.problem);
                return;
            }
            if (worker != null && worker.ready) return;
            if (retiring != null) {
                if (retiring.isAlive()) return;
                retiring = null;
            }
            if (!SkijaTrailRenderer.available() || DxSession.active() || !GL.getCapabilities().OpenGL32) return;
            var caps = GL.getCapabilities();
            if (!(caps.OpenGL43 || caps.GL_ARB_copy_image)
                    || !(caps.OpenGL45 || caps.GL_ARB_direct_state_access)) return;
            if (worker == null) {
                owner = SkijaHost.context();
                worker = new GlGlyphWorker();
                worker.thread.start();
            } else worker.device.advance();
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    public static boolean available() {
        return worker != null && worker.ready && !worker.stopped && worker.problem == null && owner == SkijaHost.context()
                && SkijaTrailRenderer.available() && !DxSession.active();
    }

    private static void fail(Throwable cause) {
        stop();
        failed = true;
        System.err.println("[MuoniumPlayer] 独立字形上下文不可用，继续在窗口线程分帧预热 " + cause);
    }

    public static void stop() {
        GlGlyphWorker old = worker;
        if (old == null) return;
        SkijaTrailRenderer.cancelWindowPreparation();
        Ticket active = ACTIVE.getAndSet(null);
        if (active != null) active.close();
        worker = null;
        owner = null;
        retiring = old.thread;
        old.stopped = true;
        old.device.cancel();
        old.thread.interrupt();
    }

    static void release() {
        stop();
        failed = false;
    }

    private static final class Job implements AutoCloseable {
        final GpuTextGlow.Recording[] masks;
        final GpuTextGlow.Tint[] tints;
        final CountDownLatch consumed = new CountDownLatch(1);
        final AtomicIntegerArray textures;
        volatile boolean ready;

        Job(int count, GpuTextGlow.Tint[] tints) {
            this.masks = new GpuTextGlow.Recording[count];
            this.tints = tints;
            this.textures = new AtomicIntegerArray(tints.length);
        }

        boolean cancelled() { return consumed.getCount() == 0; }

        @Override public void close() {
            for (var mask : masks) if (mask != null) mask.close();
        }
    }

    /** Owned by exactly one atlas page. A recycled GL name never reuses another page's validation. */
    public static final class Destination {
        private Object generation;
        private int texture, width, height;

        private boolean accepts(int id, int w, int h) {
            if (generation == worker.generation && texture == id && width == w && height == h) return true;
            if (!completePage(id, w, h)) return false;
            generation = worker.generation;
            texture = id;
            width = w;
            height = h;
            return true;
        }
    }

    /** Only this window-side handle sees the font. Cancellation can also come from a font notification. */
    public static final class Ticket implements AutoCloseable {
        private final GpuTextGlow[] glyphs;
        private final long[] revisions;
        private final Job job;
        private Destination destination;
        private int copies;

        private Ticket(GpuTextGlow[] glyphs, Job job) {
            this.glyphs = glyphs;
            this.revisions = new long[glyphs.length];
            for (int i = 0; i < glyphs.length; i++) revisions[i] = glyphs[i].font().metricsRevision();
            this.job = job;
        }

        public boolean ready() { return job.ready && !job.cancelled(); }
        public boolean cancelled() { return job.cancelled(); }
        public int copies() { return copies; }
        public int glyphCount() { return glyphs.length; }
        public void target(Destination page) { destination = page; }

        @Override public void close() {
            ACTIVE.compareAndSet(this, null);
            job.consumed.countDown();
        }

        private int take(GpuTextGlow request) {
            if (!ready() || request.row()) return 0;
            for (int i = 0; i < job.tints.length; i++) {
                int index = glyphs.length == 1 ? 0 : i;
                GpuTextGlow glyph = glyphs[index];
                GpuTextGlow.Tint tint = job.tints[i];
                if (tint.strength() == request.strength() && tint.rgb() == request.rgb()
                        && request.tier() == glyph.tier() && glyph.font() == request.font()
                        && glyph.font().metricsRevision() == revisions[index]
                        && glyph.width() == request.width() && glyph.height() == request.height()
                        && glyph.inset() == request.inset() && glyph.spread() == request.spread()
                        && glyph.text().equals(request.text())) {
                    return job.textures.getAndSet(i, 0);
                }
            }
            return 0;
        }
    }

    /** The input is a completed, unbound, single-use 2D RGBA8 image from our share group. */
    static boolean copy(GpuTextGlow request, int texture, int x, int y, int width, int height) {
        Ticket active = ACTIVE.get();
        if (active == null || !available()) return false;
        int source = active.take(request);
        if (source == 0) return false;
        try {
            if (texture <= 0 || x < 0 || y < 0 || x > width - request.width() || y > height - request.height()) return false;
            Destination page = active.destination;
            if (page == null ? !completePage(texture, width, height) : !page.accepts(texture, width, height)) return false;
            ARBCopyImage.glCopyImageSubData(source, GL11.GL_TEXTURE_2D, 0, 0, 0, 0,
                    texture, GL11.GL_TEXTURE_2D, 0, x, y, 0, request.width(), request.height(), 1);
            active.copies++;
            return true;
        } finally {
            GL11.glDeleteTextures(source);
        }
    }

    private static boolean completePage(int texture, int width, int height) {
        if (ARBDirectStateAccess.glGetTextureParameteri(texture, ARBDirectStateAccess.GL_TEXTURE_TARGET)
                != GL11.GL_TEXTURE_2D
                || ARBDirectStateAccess.glGetTextureLevelParameteri(texture, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT)
                != GL11.GL_RGBA8
                || ARBDirectStateAccess.glGetTextureLevelParameteri(texture, 0, GL11.GL_TEXTURE_WIDTH) != width
                || ARBDirectStateAccess.glGetTextureLevelParameteri(texture, 0, GL11.GL_TEXTURE_HEIGHT) != height
                || ARBDirectStateAccess.glGetTextureParameteri(texture, GL12.GL_TEXTURE_BASE_LEVEL) != 0) return false;
        if (ARBDirectStateAccess.glGetTextureParameteri(texture, GL42.GL_TEXTURE_IMMUTABLE_FORMAT) != 0) return true;
        int min = ARBDirectStateAccess.glGetTextureParameteri(texture, GL11.GL_TEXTURE_MIN_FILTER);
        return min == GL11.GL_LINEAR || min == GL11.GL_NEAREST
                || ARBDirectStateAccess.glGetTextureParameteri(texture, GL12.GL_TEXTURE_MAX_LEVEL) == 0;
    }

    static int takeStrokeProgram() {
        return available() ? worker.strokeProgram.getAndSet(0) : 0;
    }

    static int takeTileProgram() {
        return available() ? worker.tileProgram.getAndSet(0) : 0;
    }

    static int takeProgram() {
        return available() ? worker.conversion.getAndSet(0) : 0;
    }

    public static Ticket submit(GpuTextGlow glyph, GpuTextGlow.Tint[] tints) {
        return submit(new GpuTextGlow[]{glyph}, tints);
    }

    /** 单色副行的相邻字用原有三个显存槽，一起提交、等同一道 GPU 栅栏。 */
    public static Ticket submitSingles(GpuTextGlow[] glyphs) {
        if (glyphs.length == 0 || glyphs.length > 3) return null;
        var tints = new GpuTextGlow.Tint[glyphs.length];
        for (int i = 0; i < glyphs.length; i++)
            tints[i] = new GpuTextGlow.Tint(glyphs[i].strength(), glyphs[i].rgb());
        return submit(glyphs.clone(), tints);
    }

    private static Ticket submit(GpuTextGlow[] glyphs, GpuTextGlow.Tint[] tints) {
        if (!available() || tints.length == 0 || tints.length > 3) return null;
        for (var glyph : glyphs) {
            if (glyph.row() || glyph.tier() != com.muoniumplayer.core.rendering.font.TextGlow.GLOW_TIER_ULTRA
                    || glyph.width() < 8 || glyph.height() < 8 || glyph.width() > 384 || glyph.height() > 384) return null;
        }
        Ticket active = ACTIVE.get();
        if (active != null && !active.cancelled()) return null;
        Job job = new Job(glyphs.length, tints.clone());
        boolean accepted = false;
        try {
            for (int i = 0; i < glyphs.length; i++) job.masks[i] = glyphs[i].recordMask();
            Ticket ticket = new Ticket(glyphs, job);
            if (worker.queue.offer(job) && (worker.ready || !worker.queue.remove(job))) {
                accepted = true;
                ACTIVE.set(ticket);
                return ticket;
            }
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        } finally {
            if (!accepted) job.close();
        }
        return null;
    }

    @Override public void run() {
        try (LyricWglContext context = device) {
            if (!context.open()) {
                if (!stopped) throw new IllegalStateException("WGL sharing refused");
                return;
            }
            LyricGlyphAtlas.preloadAnimationClasses();
            try (DirectContext skia = DirectContext.makeGL();
                 GpuTextGlow.Baker baker = new GpuTextGlow.Baker();
                 var pass = new SkijaTrailRenderer.WorkerPass()) {
                try {
                    if (stopped || !prime(skia, baker, pass)) return;
                    ready = true;
                    while (!stopped) {
                        Job job = queue.take();
                        try (job) {
                            if (!job.cancelled()) bake(skia, baker, pass, job);
                        } finally {
                            job.consumed.countDown();
                        }
                    }
                } finally {
                    ready = false;
                    int unused = conversion.getAndSet(0);
                    if (unused != 0) GL20.glDeleteProgram(unused);
                    unused = strokeProgram.getAndSet(0);
                    if (unused > 0) GL20.glDeleteProgram(unused);
                    unused = tileProgram.getAndSet(0);
                    if (unused > 0) GL20.glDeleteProgram(unused);
                }
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | LinkageError error) {
            if (!stopped) problem = error;
        } finally {
            ready = false;
            Job pending = queue.poll();
            if (pending != null) {
                pending.consumed.countDown();
                pending.close();
            }
        }
    }

    /** Bootstrap without a game font, a page allocation, or any commands on the window GPU context. */
    private boolean prime(DirectContext skia, GpuTextGlow.Baker baker, SkijaTrailRenderer.WorkerPass pass) {
        var target = pass.targets[0];
        try (var mask = new GpuTextGlow.Recording(HuiguangTrailCanvas.prepareStroke(), 64, 64, 1.04f)) {
            SkijaTrailRenderer.ensureTarget(skia, target, 64, 64);
            baker.draw(skia, mask, new GpuTextGlow.Tint[]{new GpuTextGlow.Tint(.35f, 0xffffff)},
                    new Surface[]{target.surface});
            skia.flushAndSubmit(target.surface);
            conversion.set(SkijaTrailRenderer.primeConversion(target));
            if (prepareTrails && GlTrailStrokes.ENABLED) {
                tileProgram.set(GlTrailStrokes.compileTiles());
                strokeProgram.set(GlTrailStrokes.compile());
            }
            int sample = pass.resolve(0, 64, 64);
            try {
                if (!completePage(sample, 64, 64)) throw new IllegalStateException("Incomplete transfer texture");
                ARBCopyImage.glCopyImageSubData(sample, GL11.GL_TEXTURE_2D, 0, 0, 0, 0,
                        target.texture, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 64, 64, 1);
                if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new IllegalStateException("Unsupported texture copy");
            } finally {
                GL11.glDeleteTextures(sample);
            }
            skia.resetAll();
            return completed(null);
        }
    }

    private void bake(DirectContext skia, GpuTextGlow.Baker baker,
                      SkijaTrailRenderer.WorkerPass pass, Job job) throws InterruptedException {
        Surface[] surfaces = new Surface[job.tints.length];
        try {
            for (int i = 0; i < surfaces.length; i++) {
                var mask = job.masks[job.masks.length == 1 ? 0 : i];
                SkijaTrailRenderer.ensureTarget(skia, pass.targets[i], mask.width(), mask.height());
                surfaces[i] = pass.targets[i].surface;
            }
            if (job.masks.length == 1) {
                baker.draw(skia, job.masks[0], job.tints, surfaces);
            } else {
                for (int i = 0; i < surfaces.length; i++) {
                    baker.draw(skia, job.masks[i], new GpuTextGlow.Tint[]{job.tints[i]}, new Surface[]{surfaces[i]});
                }
            }
            skia.flush();
            if (!skia.submit(false)) throw new IllegalStateException("Cannot submit background glow");
            for (int i = 0; i < surfaces.length; i++) {
                var mask = job.masks[job.masks.length == 1 ? 0 : i];
                job.textures.set(i, pass.resolve(i, mask.width(), mask.height()));
            }
            skia.resetAll();
            if (!completed(job)) return;
            if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new IllegalStateException("Invalid background GL output");
            job.ready = true;
            job.consumed.await();
        } finally {
            for (int i = 0; i < surfaces.length; i++) {
                int texture = job.textures.getAndSet(i, 0);
                if (texture != 0) GL11.glDeleteTextures(texture);
            }
        }
    }

    private boolean completed(Job job) {
        long fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        if (fence == 0) throw new IllegalStateException("Missing background GL fence");
        try {
            GL11.glFlush();
            while (!stopped && (job == null || !job.cancelled())) {
                int result = GL32.glClientWaitSync(fence, 0, 1_000_000L);
                if (result == GL32.GL_ALREADY_SIGNALED || result == GL32.GL_CONDITION_SATISFIED) return true;
                if (result != GL32.GL_TIMEOUT_EXPIRED) throw new IllegalStateException("Background GL fence failed");
            }
            return false;
        } finally {
            GL32.glDeleteSync(fence);
        }
    }
}

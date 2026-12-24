package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;

import java.util.concurrent.CompletableFuture;

/** Render-thread only. Each slot owns one transparent snapshot, never the host or a borrowed texture. */
public final class MusicCardLayers {
    static final Slot SHADOW = new Slot();
    static final Slot BEAM = new Slot();
    static final Slot MATERIAL = new Slot();
    static final Slot HEADER = new Slot();
    static final Slot TRANSPORT = new Slot();
    static final Slot COVER = new Slot();
    private static DirectContext owner;
    private static boolean enabled, captured;
    private static final boolean PROFILE = Boolean.getBoolean("muonium.card.profile");
    private static CompletableFuture<Void> pendingReport;
    private static long frames, surfaceTime, contentTime, filteredTime, hits, misses, filters;

    private MusicCardLayers() {}

    static boolean enabled() { return enabled; }

    static long clock() {
        return PROFILE ? System.nanoTime() : 0L;
    }

    static void begin(boolean settled) {
        captured = false;
        DirectContext current = SkijaGfx.context();
        if (current != owner) {
            clear();
            owner = current;
        }
        enabled = settled && current != null && !GlassMobileTier.active();
    }

    static void end(long start, long contentStart, boolean filtered) {
        enabled = false;
        if (!PROFILE) return;
        long now = System.nanoTime();
        surfaceTime += (contentStart == 0 ? now : contentStart) - start;
        if (contentStart != 0) {
            if (filtered) {
                filteredTime += now - contentStart;
                filters++;
            } else contentTime += now - contentStart;
        }
        if (++frames == 240) {
            // Console writes can block for a frame. Never queue multiple reports or hand native state to a worker.
            if (pendingReport == null || pendingReport.isDone()) {
                String report = "[MusicCard] 240 frames CPU us/frame surface=" + surfaceTime / 240_000
                        + " content=" + contentTime / 240_000 + " filteredContent=" + filteredTime / 240_000
                        + " filteredFrames=" + filters + " cacheHits=" + hits + " misses=" + misses;
                pendingReport = BackgroundWork.submit(() -> System.out.println(report));
            }
            frames = surfaceTime = contentTime = filteredTime = filters = hits = misses = 0;
        }
    }

    public static void clear() {
        enabled = false;
        owner = null;
        SHADOW.reset();
        BEAM.reset();
        MATERIAL.reset();
        HEADER.reset();
        TRANSPORT.reset();
        COVER.reset();
    }

    static final class Slot {
        private Image image;
        private Object key;
        private float sx, sy, tx, ty;
        private int left, top;
        private boolean unavailable;

        void reset() {
            if (image != null) image.close();
            image = null;
            key = null;
            unavailable = false;
        }

        // Keys include local geometry. Device translations matter for text hinting and subpixel edges.
        boolean draw(Object state, double x, double y, double width, double height, Runnable paint) {
            return draw(state, x, y, width, height, 0, paint);
        }

        boolean draw(Object state, double x, double y, double width, double height, double offset, Runnable paint) {
            if (!enabled) return false;
            Canvas host = SkijaGfx.canvas();
            float[] m = host.getLocalToDeviceAsMatrix33().getMat();
            if (!(m[0] > 0 && m[4] > 0) || m[1] != 0 || m[3] != 0 || m[6] != 0 || m[7] != 0 || m[8] != 1)
                return false;
            if (!state.equals(key) || sx != m[0] || sy != m[4] || tx != m[2] || ty != m[5]) {
                reset();
                sx = m[0];
                sy = m[4];
                tx = m[2];
                ty = m[5];
                key = state;
                // A moving window or changing palette must not allocate a fresh surface every frame.
                if (PROFILE) misses++;
                return false;
            }
            if (image == null) {
                if (PROFILE) misses++;
                if (captured || unavailable) return false;
                left = (int) Math.floor(x * sx + tx);
                top = (int) Math.floor(y * sy + ty);
                int w = (int) Math.ceil((x + width) * sx + tx) - left;
                int h = (int) Math.ceil((y + height) * sy + ty) - top;
                if (w <= 0 || h <= 0 || (long) w * h > 1_048_576) {
                    unavailable = true;
                    return false;
                }
                captured = true;
                Surface targetLayer;
                try {
                    targetLayer = Surface.makeRenderTarget(owner, true, ImageInfo.makeN32Premul(w, h));
                } catch (RuntimeException failure) {
                    unavailable = true;
                    System.err.println("[MusicCard] Cannot allocate layer, drawing directly: " + failure);
                    return false;
                }
                try (Surface layer = targetLayer) {
                    if (layer == null) {
                        unavailable = true;
                        return false;
                    }
                    Canvas target = layer.getCanvas();
                    target.clear(0).translate(tx - left, ty - top).scale(sx, sy);
                    if (!SkijaGfx.renderLayer(target, paint)) return false;
                    image = layer.makeImageSnapshot();
                    if (image == null) return false;
                }
            } else if (PROFILE) hits++;
            int save = host.save();
            try {
                host.resetMatrix();
                if (offset == 0) host.drawImage(image, left, top);
                else {
                    int w = image.getWidth(), h = image.getHeight();
                    host.drawImageRect(image, Rect.makeXYWH(0, 0, w, h),
                            Rect.makeXYWH((float) (left + sx * offset), top, w, h),
                            SamplingMode.LINEAR, SkijaGfx.fill(0xFFFFFFFF), true);
                }
            } finally {
                host.restoreToCount(save);
            }
            return true;
        }
    }
}

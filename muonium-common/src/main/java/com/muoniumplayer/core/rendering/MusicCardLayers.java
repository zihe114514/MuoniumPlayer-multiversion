package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Render-thread only. Each slot owns one transparent snapshot, never the host or a borrowed texture. */
public final class MusicCardLayers {
    static final Slot SHADOW = new Slot();
    static final Slot BEAM = new Slot();
    static final Slot MATERIAL = new Slot();
    static final Slot HEADER = new Slot();
    static final Slot TRANSPORT = new Slot();
    static final Slot COVER = new Slot();
    private static DirectContext owner;
    private static MusicCardMotion.Frame outlineFrame;
    private static Path outline;
    private static boolean drawing, enabled, captured;
    // 各层只用两套坐标，外轮廓使用原矩阵，内容使用平移缩放后的设计坐标。
    private static float[] transform;

    static void sampleTransform() {
        transform = enabled ? SkijaGfx.canvas().getLocalToDeviceAsMatrix33().getMat() : null;
    }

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
        drawing = current != null && !GlassMobileTier.active();
        enabled = settled && drawing;
        sampleTransform();
    }

    static void end(long start, long contentStart, boolean filtered) {
        drawing = enabled = false;
        transform = null;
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

    // 稳定后仍需裁剪实时背景和内容。复用相同轮廓，保留 Skia 的路径标识。
    static Path outline(MusicCardMotion.Frame frame) {
        if (enabled && outline != null && frame.x() == outlineFrame.x() && frame.y() == outlineFrame.y()
                && frame.width() == outlineFrame.width() && frame.height() == outlineFrame.height()
                && frame.radius() == outlineFrame.radius()) return new Path(outline);
        Path current = MusicCardShape.outline(frame.x(), frame.y(), frame.width(), frame.height(), frame.radius());
        if (enabled) {
            if (outline != null) outline.close();
            outline = new Path(current);
            outlineFrame = frame;
        }
        return current;
    }

    public static void clear() {
        if (outline != null) outline.close();
        outline = null;
        outlineFrame = null;
        drawing = enabled = false;
        transform = null;
        owner = null;
        SHADOW.reset();
        BEAM.reset();
        MATERIAL.reset();
        HEADER.reset();
        TRANSPORT.reset();
        COVER.reset();
        for (Outline fixed : Outline.values()) fixed.reset();
    }

    // 固定设计坐标的形状由 SkPath 共享只读几何。每次绘制仍持有独立可关闭的引用。
    enum Outline {
        COVER, PREVIOUS, NEXT, PLAY, PAUSE;
        private Path path;

        static Outline transport(MusicCardEffects.Icon icon, double pause) {
            if (icon == MusicCardEffects.Icon.PREVIOUS) return PREVIOUS;
            if (icon == MusicCardEffects.Icon.NEXT) return NEXT;
            return pause == 0 ? PLAY : pause == 1 ? PAUSE : null;
        }

        Path copy(Supplier<Path> create) {
            if (!drawing) return create.get();
            if (path == null) path = create.get();
            return new Path(path);
        }

        void reset() {
            if (path != null) path.close();
            path = null;
        }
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
            float[] m = transform;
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

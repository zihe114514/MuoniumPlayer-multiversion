package com.muoniumplayer.compat.d3d12;

import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.ClipMode;
import io.github.humbleui.skija.Matrix44;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.skija.Region;
import io.github.humbleui.skija.SaveLayerRec;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.impl.Native;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Game-thread recording only. Split at a time-dependent draw so subsequent UI still covers it.
 * A borrowed Canvas has no native finalizer. Its recorder owns the current target, just as in
 * PictureRecorder.beginRecording. Never pass this object or a Java Drawable to another thread.
 */
final class CompositionCanvas extends Canvas {
    interface Motion extends AutoCloseable {
        boolean draw(Canvas out, Paint paint, long now);
        @Override default void close() {}
    }

    private record Clip(int depth, Matrix44 matrix, Rect bounds, ClipMode mode, boolean aa) {
        void apply(Canvas out) {
            out.setMatrix(matrix);
            if (bounds instanceof RRect rounded) out.clipRRect(rounded, mode, aa);
            else out.clipRect(bounds, mode, aa);
        }
    }

    private record Step(Picture before, Clip[] clips, Matrix44 matrix, Motion motion) {
        boolean draw(Canvas out, Paint brush, long now) {
            out.drawPicture(before);
            return moving(out, brush, now);
        }

        boolean moving(Canvas out, Paint brush, long now) {
            int save = out.save();
            try {
                for (Clip clip : clips) clip.apply(out);
                out.setMatrix(matrix);
                return motion.draw(out, brush, now);
            } finally {
                out.restoreToCount(save);
            }
        }

        void close() {
            before.close();
            motion.close();
        }
    }

    /** One game capture reference plus one per pending/displayed scene. */
    static final class Frame implements AutoCloseable {
        private final AtomicInteger owners = new AtomicInteger(1);
        private final Frame previous;
        private final Step[] steps;
        private final Picture tail;
        private final boolean empty;

        Frame(Frame previous, Step[] steps, Picture tail, boolean empty) {
            this.previous = previous;
            this.steps = steps;
            this.tail = tail;
            this.empty = empty;
        }

        boolean empty() { return empty; }

        Frame retain() {
            owners.incrementAndGet();
            return this;
        }

        boolean draw(Canvas canvas, Paint brush, long now) {
            boolean animate = previous != null && previous.draw(canvas, brush, now);
            for (Step step : steps) animate |= step.draw(canvas, brush, now);
            canvas.drawPicture(tail);
            return animate;
        }

        // The HUD is the first layer over transparent black. It has no previous main frame.
        boolean drawHud(Canvas out, Paint brush, long now, Backing backing) {
            if (previous != null || steps.length == 0 || !backing.blit(steps[0].before, out, brush)) {
                return draw(out, brush, now);
            }
            boolean animate = steps[0].moving(out, brush, now);
            for (int i = 1; i < steps.length; i++) animate |= steps[i].draw(out, brush, now);
            out.drawPicture(tail);
            return animate;
        }

        void replay(Canvas out) {
            try (Paint paint = new Paint()) {
                draw(out, paint, System.nanoTime());
            }
        }

        @Override public void close() {
            if (owners.decrementAndGet() != 0) return;
            if (previous != null) previous.close();
            for (Step step : steps) step.close();
            tail.close();
        }
    }

    /**
     * Owned by one composition thread and one device. Only flatten the commands preceding
     * the very first moving draw. Later pictures may overlap it and must stay in painter order.
     * The first presentation is always direct. At ordinary HUD cadence there is no extra pass.
     */
    static final class Backing implements AutoCloseable {
        private final DirectContext context;
        private final Surface reference;
        private Surface layer;
        private Picture last;
        private boolean ready, unavailable;

        Backing(DirectContext context, Surface reference) {
            this.context = context;
            this.reference = reference;
        }

        void reset(boolean release) {
            last = null;
            ready = false;
            if (release && layer != null) {
                layer.close();
                layer = null;
            }
        }

        private boolean blit(Picture base, Canvas out, Paint brush) {
            if (unavailable) return false;
            if (base != last) {
                ready = false;
                last = base;
                return false;
            }
            if (!ready) {
                if (base.getApproximateOpCount() < 8) return false;
                if (layer == null) {
                    try {
                        layer = Surface.makeRenderTarget(context, false, reference.getImageInfo());
                        if (layer == null) throw new IllegalStateException("Empty HUD target");
                    } catch (RuntimeException | LinkageError failure) {
                        unavailable = true;
                        System.err.println("[Muonium/DComp] Keeping direct HUD replay: " + failure);
                        return false;
                    }
                }
                Canvas dst = layer.getCanvas();
                dst.clear(0);
                dst.drawPicture(base);
                ready = true;
            }
            layer.draw(out, 0, 0, brush.reset().setBlendMode(BlendMode.SRC));
            brush.reset();
            return true;
        }

        boolean active() { return ready; }
        @Override public void close() { reset(true); }
    }

    private final PictureRecorder recorder;
    private final Rect bounds;
    private final ArrayList<Clip> clips = new ArrayList<>();
    private final ArrayList<Step> steps = new ArrayList<>();
    private int blockedAt = Integer.MAX_VALUE;
    private int depth = 1;
    private float rootScale;
    private CompositionPlayback.Clock lyricClock;

    private final com.muoniumplayer.render.skija.SkijaGfx.InkRecorder ink;
    private final boolean replayMotion;
    final WordInk wordInk;

    boolean allowsMotion() { return replayMotion; }

    Picture recordInk(Rect area, Runnable draw) {
        // The independent Vulkan path uses one recorder per sealed picture. Never
        // retain a recording canvas or the producer on the presentation thread.
        return ink == null ? com.muoniumplayer.render.skija.SkijaGfx.recordLocal(area, draw)
                : ink.record(area, draw);
    }

    CompositionCanvas(PictureRecorder recorder, Canvas first, Rect bounds,
                      com.muoniumplayer.render.skija.SkijaGfx.InkRecorder ink) {
        this(recorder, first, bounds, ink, null);
    }

    CompositionCanvas(PictureRecorder recorder, Canvas first, Rect bounds,
                      com.muoniumplayer.render.skija.SkijaGfx.InkRecorder ink, WordInk wordInk) {
        super(Native.getPtr(first), false, recorder);
        this.recorder = recorder;
        this.wordInk = wordInk;
        replayMotion = ink != null;
        this.ink = com.muoniumplayer.render.d3d12.RenderMode.vulkan() ? null : ink;
        this.bounds = bounds;
    }

    // Never divide a saveLayer, or retain a mutable Path / Region. Keep the original draw there.
    boolean supported() { return blockedAt == Integer.MAX_VALUE && steps.size() < 48; }

    @Override public Canvas scale(float sx, float sy) {
        if (rootScale == 0 && sx == sy && sx > 0 && depth == 2) rootScale = sx;
        return super.scale(sx, sy);
    }

    /** Skia keeps save/scale/restore even for an empty HUD. Compare only tiny candidates
     * with the exact local recording, never infer emptiness from an op count alone. */
    static final class EmptyHud {
        private float scale;
        private Rect bounds;
        private long size;
        private byte[] commands;

        boolean matches(Picture picture, Rect area, float factor) {
            int ops = picture.getApproximateOpCount();
            if (ops == 0) return true;
            if (ops != 3 || factor <= 0) return false;
            if (scale != factor || !area.equals(bounds)) {
                try (PictureRecorder recorder = new PictureRecorder()) {
                    Canvas canvas = recorder.beginRecording(area);
                    canvas.save();
                    canvas.scale(factor, factor);
                    canvas.restore();
                    try (Picture empty = recorder.finishRecordingAsPicture();
                         var data = empty.serializeToData()) {
                        commands = data.getBytes();
                        size = empty.getApproximateBytesUsed();
                        scale = factor;
                        bounds = area;
                    }
                }
            }
            if (size != picture.getApproximateBytesUsed()) return false;
            try (var data = picture.serializeToData()) {
                return java.util.Arrays.equals(commands, data.getBytes());
            }
        }
    }

    CompositionPlayback.Clock lyricClock(double position) {
        if (lyricClock == null || lyricClock.position() != position) {
            lyricClock = CompositionPlayback.clock(com.muoniumplayer.core.ncm.music.CloudMusic.getSnapshot(), position);
        }
        return lyricClock;
    }

    // Canvas.save and saveLayer return the previous depth, so restore and clip do
    // not need to query native state a second time for every widget.
    @Override public int save() {
        int count = super.save();
        depth = count + 1;
        return count;
    }

    private int layer(int count) {
        depth = count + 1;
        blockedAt = Math.min(blockedAt, depth);
        return count;
    }
    @Override public int saveLayer(float l, float t, float r, float b, Paint paint) {
        return layer(super.saveLayer(l, t, r, b, paint));
    }
    @Override public int saveLayer(Rect rect, Paint paint) { return layer(super.saveLayer(rect, paint)); }
    @Override public int saveLayerAlpha(Rect rect, int alpha) { return layer(super.saveLayerAlpha(rect, alpha)); }
    @Override public int saveLayer(SaveLayerRec rec) { return layer(super.saveLayer(rec)); }

    @Override public Canvas clipPath(Path path, ClipMode mode, boolean aa) {
        blockedAt = Math.min(blockedAt, depth);
        return super.clipPath(path, mode, aa);
    }
    @Override public Canvas clipRegion(Region region, ClipMode mode) {
        blockedAt = Math.min(blockedAt, depth);
        return super.clipRegion(region, mode);
    }
    @Override public Canvas clipRect(Rect rect, ClipMode mode, boolean aa) {
        if (supported()) clips.add(new Clip(depth, getLocalToDevice(), rect, mode, aa));
        return super.clipRect(rect, mode, aa);
    }
    @Override public Canvas clipRRect(RRect rect, ClipMode mode, boolean aa) {
        if (supported()) clips.add(new Clip(depth, getLocalToDevice(), rect, mode, aa));
        return super.clipRRect(rect, mode, aa);
    }

    private void pop(int target) {
        depth = Math.max(1, Math.min(depth, target));
        if (depth < blockedAt) blockedAt = Integer.MAX_VALUE;
        while (!clips.isEmpty() && clips.get(clips.size() - 1).depth > depth) clips.remove(clips.size() - 1);
    }
    @Override public Canvas restore() {
        super.restore();
        pop(depth - 1);
        return this;
    }
    @Override public Canvas restoreToCount(int count) {
        super.restoreToCount(count);
        pop(count);
        return this;
    }

    void insert(Motion motion) {
        int count = steps.size();
        try {
            split(motion);
        } catch (RuntimeException | Error failure) {
            if (steps.size() == count) motion.close();
            throw failure;
        }
    }

    private void split(Motion motion) {
        assert depth == getSaveCount();
        Matrix44[] matrices = new Matrix44[depth];
        for (int i = depth - 1; i >= 0; --i) {
            matrices[i] = getLocalToDevice();
            if (i > 0) super.restore();
        }
        // Invalidate the borrowed view before finishing the old recording. Rebind only
        // to the freshly returned, live Canvas, never to a saved pointer from an earlier pass.
        invalidate();
        Picture before = recorder.finishRecordingAsPicture();
        try {
            steps.add(new Step(before, clips.toArray(Clip[]::new), matrices[depth - 1], motion));
        } catch (RuntimeException | Error failure) {
            before.close();
            throw failure;
        }
        _ptr = Native.getPtr(recorder.beginRecording(bounds));
        Canvas target = recorder.getRecordingCanvas();
        int next = 0;
        for (int i = 0; i < depth; ++i) {
            if (i > 0) target.save();
            while (next < clips.size() && clips.get(next).depth == i + 1) clips.get(next++).apply(target);
            target.setMatrix(matrices[i]);
        }
    }

    Frame finish(Frame previous, EmptyHud emptyHud) {
        invalidate();
        Picture tail = recorder.finishRecordingAsPicture();
        try {
            boolean empty = (previous == null || previous.empty) && steps.isEmpty()
                    && emptyHud.matches(tail, bounds, rootScale);
            return new Frame(previous, steps.toArray(Step[]::new), tail, empty);
        } catch (RuntimeException | Error failure) {
            tail.close();
            throw failure;
        }
    }

    void abort() {
        invalidate();
        for (Step step : steps) step.close();
    }
}

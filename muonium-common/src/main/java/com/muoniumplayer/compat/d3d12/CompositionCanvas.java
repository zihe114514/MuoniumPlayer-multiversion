package com.muoniumplayer.compat.d3d12;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ClipMode;
import io.github.humbleui.skija.Matrix44;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.skija.Region;
import io.github.humbleui.skija.SaveLayerRec;
import io.github.humbleui.skija.impl.Native;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;

import java.util.ArrayList;
import java.util.List;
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

    private record Step(Picture before, List<Clip> clips, Matrix44 matrix, Motion motion) {
        boolean draw(Canvas out, Paint brush, long now) {
            out.drawPicture(before);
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
        private final List<Step> steps;
        private final Picture tail;
        private final boolean empty;

        Frame(Frame previous, List<Step> steps, Picture tail, boolean empty) {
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

    private final PictureRecorder recorder;
    private final Rect bounds;
    private final ArrayList<Clip> clips = new ArrayList<>();
    private final ArrayList<Step> steps = new ArrayList<>();
    private int blockedAt = Integer.MAX_VALUE;
    private int depth = 1;
    private float rootScale;
    private CompositionPlayback.Clock lyricClock;

    CompositionCanvas(PictureRecorder recorder, Canvas first, Rect bounds) {
        super(Native.getPtr(first), false, recorder);
        this.recorder = recorder;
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
            steps.add(new Step(before, List.copyOf(clips), matrices[depth - 1], motion));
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
            return new Frame(previous, List.copyOf(steps), tail, empty);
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

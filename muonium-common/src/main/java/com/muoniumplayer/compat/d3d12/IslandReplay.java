package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.render.skija.HudRegions;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaImages;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.types.Rect;

/**
 * Window-thread recording of a stable island, with a live hole at each lens.
 * No camera image, game callback or borrowed texture enters the reusable recording.
 * Its lifetime ends on the next HUD update, resize, style change or shutdown.
 */
public final class IslandReplay implements AutoCloseable {
    private static IslandReplay recording;
    private final PictureRecorder recorder = new PictureRecorder();
    private final CompositionCanvas.EmptyHud empty = new CompositionCanvas.EmptyHud();
    private final Paint brush = new Paint();
    private final HudRegions footprint = new HudRegions();
    private CompositionCanvas capture;
    private CompositionCanvas.Frame frame;
    private boolean pinned, hasLens;
    private int width, height, style;
    private double scale;

    /** Raster artwork can be retained. A borrowed GPU image may be replayed only on the current frame. */
    public static void borrowedTexture() {
        if (recording != null) recording.pinned = true;
    }

    /** Mirrors the direct draw's explicit bounds. Unbounded artwork forces full compositing. */
    public static void bounds(double x, double y, double w, double h, int pad) {
        IslandReplay layer = recording;
        if (layer == null) {
            HudRegions.item(x, y, w, h, pad);
        } else {
            layer.footprint.include(layer.capture.getLocalToDeviceAsMatrix33().getMat(), x, y, w, h, pad);
        }
    }

    public static boolean deferLens(double x, double y, double width, double height, double radius, float alpha) {
        return recording != null && defer(new Lens(x, y, width, height, radius, alpha));
    }

    static boolean defer(CompositionCanvas.Motion motion) {
        IslandReplay layer = recording;
        if (layer == null) return false;
        if (layer.capture != SkijaGfx.canvas() || !layer.capture.supported()) {
            layer.pinned = true;
            return false;
        }
        layer.capture.insert(motion);
        layer.hasLens = true;
        return true;
    }

    private record Lens(double x, double y, double width, double height, double radius, float opacity)
            implements CompositionCanvas.Motion {
        @Override public boolean draw(Canvas canvas, Paint paint, long now) {
            return GlassLook.paintFrost(GlassLook.Surface.ISLAND, x, y, width, height, radius, opacity);
        }
    }

    public boolean matches(int width, int height, double scale, int style) {
        return frame != null && this.width == width && this.height == height
                && this.scale == scale && this.style == style;
    }

    public void update(Canvas out, int width, int height, double scale, int style, Runnable draw) {
        clear();
        this.width = width;
        this.height = height;
        this.scale = scale;
        this.style = style;
        pinned = hasLens = false;
        footprint.reset(width, height);
        Rect area = Rect.makeWH(width, height);
        capture = new CompositionCanvas(recorder, recorder.beginRecording(area), area, null);
        boolean portable = SkijaImages.recordingPortable();
        try {
            capture.setMatrix(out.getLocalToDevice());
            recording = this;
            SkijaImages.recordPortable(true);
            SkijaGfx.recordIsland(capture, draw);
            frame = capture.finish(null, empty);
        } catch (RuntimeException | Error failure) {
            capture.abort();
            throw failure;
        } finally {
            recording = null;
            SkijaImages.recordPortable(portable);
            capture = null;
        }
        try {
            replay(out);
        } finally {
            if (pinned || !hasLens) clear();
        }
    }

    public void replay(Canvas out) {
        int save = out.save();
        try {
            // The recording includes the device transform, including GUI scale and island placement.
            out.resetMatrix();
            HudRegions.recordedItem(footprint);
            if (!frame.draw(out, brush, 0L)) clear();
        } finally {
            HudRegions.endItem();
            out.restoreToCount(save);
        }
    }

    public void clear() {
        if (frame == null) return;
        frame.close();
        frame = null;
    }

    @Override public void close() {
        clear();
        brush.close();
        recorder.close();
    }
}

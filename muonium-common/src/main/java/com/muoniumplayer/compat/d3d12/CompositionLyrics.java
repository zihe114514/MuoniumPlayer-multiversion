package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.Rect;

import java.util.List;

/** Text layout, shaping and glow recording stay on the host. Only the mask and pulse move here. */
public final class CompositionLyrics {
    private CompositionLyrics() {}

    static void warmUp(Canvas canvas, Paint paint) {
        Rect area = Rect.makeWH(16, 12);
        try (var recorder = new io.github.humbleui.skija.PictureRecorder()) {
            Canvas ink = recorder.beginRecording(area);
            ink.drawRect(area, paint.reset().setColor(0x80ffffff));
            try (Picture picture = recorder.finishRecordingAsPicture()) {
                masked(canvas, paint, area, picture, 2, 12, -1, 0x40ffffff, BlendMode.DST_IN);
                masked(canvas, paint, area, picture, 4, 14, -1, 0x40808080, BlendMode.SRC_IN);
            }
        }
        new CompositionPlayback.Bar(new CompositionPlayback.Clock(0, 200, 500, 1),
                0, 8, 16, 4, 1, -1, 0x40000000, 2, 3, 1, true).draw(canvas, paint, 0);
        paint.reset();
    }

    public record Span(double start, double end, double left, double right) {
        double at(double ms) {
            if (ms < start) return left;
            if (ms >= end) return right;
            return left + (right - left) * (ms - start) / (end - start);
        }
    }

    public static boolean near(double position, double start, double end) {
        return position < end && position + 1500 >= start && CompositionPlayback.available();
    }

    /** Execute both ink producers now. A scene never owns a Runnable or a mutable lyric line. */
    public static boolean word(double position, Span span, Rect bounds, double left, double width,
                               double centerY, double feather, double pulse, Runnable base, Runnable active) {
        CompositionCanvas target = CompositionPlayback.target();
        if (target == null) return false;
        var clock = target.lyricClock(position);
        if (!clock.advancing(clock.sampled()) || span.at(clock.at(clock.sampled()
                + CompositionPlayback.HOLD_NANOS)) <= left || span.at(position) >= left + width) return false;
        Picture dark = SkijaGfx.recordLocal(bounds, base);
        Picture lit;
        try {
            lit = SkijaGfx.recordLocal(bounds, active);
        } catch (RuntimeException | Error failure) {
            dark.close();
            throw failure;
        }
        target.insert(new Word(clock, span, bounds, left, width, centerY, feather, pulse, dark, lit));
        return true;
    }

    /** Blossom uses SRC_IN over white ink. QPlayer uses DST_IN over its original shaded glyphs. */
    public static boolean row(double position, List<Span> spans, Rect bounds, double before, double after,
                              double feather, double shift, int lit, int dark, boolean tint, Runnable ink) {
        CompositionCanvas target = CompositionPlayback.target();
        if (target == null || spans.isEmpty()) return false;
        var clock = target.lyricClock(position);
        if (!clock.advancing(clock.sampled()) || clock.at(clock.sampled()
                + CompositionPlayback.HOLD_NANOS) < spans.get(0).start) return false;
        target.insert(new Row(clock, List.copyOf(spans), bounds, before, after, feather, shift,
                lit, dark, tint, SkijaGfx.recordLocal(bounds, ink)));
        return true;
    }

    record Row(CompositionPlayback.Clock clock, List<Span> spans, Rect bounds, double before,
               double after, double feather, double shift, int lit, int dark, boolean tint, Picture ink)
            implements CompositionCanvas.Motion {
        double front(double ms) {
            if (ms < spans.get(0).start) return before;
            if (ms >= spans.get(spans.size() - 1).end) return after;
            for (Span span : spans) if (ms < span.end) return span.at(ms);
            return after;
        }

        @Override public boolean draw(Canvas out, Paint paint, long now) {
            double ms = clock.at(now);
            double right = front(ms) + shift;
            masked(out, paint, bounds, ink, right - feather, right, lit, dark,
                    tint ? BlendMode.SRC_IN : BlendMode.DST_IN);
            return clock.advancing(now) && ms < spans.get(spans.size() - 1).end;
        }
        @Override public void close() { ink.close(); }
    }

    private record Word(CompositionPlayback.Clock clock, Span span, Rect bounds, double left, double width,
                        double centerY, double feather, double pulse, Picture base, Picture active)
            implements CompositionCanvas.Motion {
        @Override public boolean draw(Canvas out, Paint paint, long now) {
            double ms = clock.at(now);
            double front = Math.max(0, Math.min(width, span.at(ms) - left));
            double k = front / width;
            if (pulse > 0 && k > 0 && k < 1) {
                float scale = (float)(1 + pulse * Math.sin(Math.PI * k * k * (3 - 2 * k)));
                float cx = (float)(left + width * .5), cy = (float)centerY;
                out.translate(cx, cy).scale(scale, scale).translate(-cx, -cy);
            }
            if (front >= width - .02) out.drawPicture(active);
            else {
                out.drawPicture(base);
                if (front > .02) masked(out, paint, bounds, active, left + Math.max(0, front - feather),
                        left + front, 0xffffffff, 0x00ffffff, BlendMode.DST_IN);
            }
            return clock.advancing(now) && ms < span.end && front < width;
        }
        @Override public void close() {
            base.close();
            active.close();
        }
    }

    private static void masked(Canvas canvas, Paint brush, Rect bounds, Picture ink, double start,
                               double end, int lit, int dark, BlendMode blend) {
        int depth = canvas.saveLayer(bounds, null);
        try (Shader mask = Shader.makeLinearGradient((float)start, 0f, (float)Math.max(start + .001, end), 0f,
                new int[]{lit, dark})) {
            canvas.drawPicture(ink);
            canvas.drawRect(bounds, brush.reset().setColor(0xffffffff).setBlendMode(blend).setShader(mask));
        } finally {
            brush.reset();
            canvas.restoreToCount(depth);
        }
    }
}

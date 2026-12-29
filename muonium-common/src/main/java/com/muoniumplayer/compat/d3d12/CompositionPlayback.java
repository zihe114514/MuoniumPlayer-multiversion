package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;

/** Capture only values. Never retain a player, input supplier, settings object or widget. */
public final class CompositionPlayback {
    private CompositionPlayback() {}

    // Match the local PlaybackClock correction window. Don't run a stale track indefinitely.
    static final long HOLD_NANOS = 500_000_000L;

    record Clock(long sampled, double position, long duration, double rate) {
        double at(long now) {
            long elapsed = Math.max(0L, Math.min(now - sampled, HOLD_NANOS));
            double value = position + elapsed * rate / 1_000_000d;
            return duration > 0 ? Math.min(value, duration) : value;
        }
        boolean advancing(long now) {
            return rate > 0 && now - sampled < HOLD_NANOS && (duration <= 0 || at(now) < duration);
        }
        double fraction(long now) {
            return duration > 0 ? Math.max(0, Math.min(1, at(now) / duration)) : 0;
        }
    }

    static Clock clock(CloudMusic.PlaybackSnapshot snapshot, double position) {
        double rate = snapshot.player == null ? 1 : snapshot.player.getPlaybackRate();
        if (!snapshot.playing || snapshot.preparing || !Double.isFinite(rate) || rate <= 0) rate = 0;
        return new Clock(com.muoniumplayer.render.skija.HudFrameClock.nanoTime(), position,
                snapshot.durationMs, rate);
    }

    static CompositionCanvas target() {
        if (!(SkijaGfx.canvas() instanceof CompositionCanvas out) || !out.allowsMotion() || !out.supported()
                || SkijaClip.recording()) return null;
        return out;
    }

    public static boolean available() { return target() != null; }

    public static boolean progress(CloudMusic.PlaybackSnapshot snapshot, double x, double center,
                                   double width, double height, double radius, int color) {
        return snapshot != null && progressAt(snapshot, snapshot.positionMs, x, center, width, height, radius, color);
    }

    public static boolean progressAt(CloudMusic.PlaybackSnapshot snapshot, double position, double x, double center,
                                     double width, double height, double radius, int color) {
        CompositionCanvas out = target();
        if (out == null || snapshot == null || snapshot.durationMs <= 0 || !snapshot.playing) return false;
        out.insert(new Bar(clock(snapshot, position), x, center, width, height,
                radius, color, 0, 0, 0, 0, false));
        return true;
    }

    /** Hover targets come from hit testing on the game thread. A pressed thumb stays under host control. */
    public static boolean controls(CloudMusic.PlaybackSnapshot snapshot, double x, double center,
                                   double width, double baseHeight, double extra, double thumbRadius,
                                   int color, float hover, boolean hovering) {
        CompositionCanvas out = target();
        if (out == null || snapshot == null || snapshot.durationMs <= 0
                || (!snapshot.playing && hover == (hovering ? 1f : 0f))) return false;
        out.insert(new Bar(clock(snapshot, snapshot.positionMs), x, center, width, baseHeight,
                0, color, 0, extra, thumbRadius, hover, hovering));
        return true;
    }

    public static boolean loading(double x, double center, double width, double height, double radius,
                                  double span, int color, double phase, double periodSeconds) {
        CompositionCanvas out = target();
        if (out == null) return false;
        out.insert(new Loading(System.nanoTime(), x, center, width, height, radius, span,
                color, phase, periodSeconds));
        return true;
    }

    private static void rect(Canvas canvas, Paint paint, double x, double y, double width,
                             double height, double radius, int argb) {
        if (width <= 0 || height <= 0 || (argb >>> 24) == 0) return;
        paint.reset().setAntiAlias(true).setColor(argb);
        if (radius <= 0) canvas.drawRect(Rect.makeXYWH((float)x, (float)y, (float)width, (float)height), paint);
        else canvas.drawRRect(RRect.makeXYWH((float)x, (float)y, (float)width, (float)height,
                (float)Math.min(radius, Math.min(width, height) * .5)), paint);
    }

    record Loading(long start, double x, double center, double width, double height, double radius,
                   double span, int color, double phase, double periodSeconds) implements CompositionCanvas.Motion {
        @Override public boolean draw(Canvas out, Paint brush, long now) {
            double t = phase + (now - start) / (1e9 * periodSeconds);
            double travel = .5 - .5 * Math.cos(t * Math.PI * 2);
            rect(out, brush, x + (width - span) * travel, center - height * .5, span, height, radius, color);
            return true;
        }
    }

    record Bar(Clock clock, double x, double center, double width, double height, double radius,
               int color, int background, double extra, double thumb, float hover, boolean hovering)
            implements CompositionCanvas.Motion {
        double hoverAt(long now) {
            double target = hovering ? 1 : 0;
            double t = Math.max(0, now - clock.sampled) / 140_000_000d;
            double delta = (hover - target) * Math.exp(-5.53 * t);
            return Math.abs(delta) < .004 ? target : target + delta;
        }
        @Override public boolean draw(Canvas out, Paint brush, long now) {
            double feedback = hoverAt(now);
            double h = height + extra * feedback;
            double filled = width * clock.fraction(now);
            rect(out, brush, x, center - h * .5, width, h, 0, background);
            rect(out, brush, x, center - h * .5, filled, h, radius, color);
            if (thumb > 0 && feedback > 0) {
                int argb = (color & 0xffffff) | ((int)Math.round((color >>> 24) * feedback) << 24);
                out.drawCircle((float)(x + filled), (float)center, (float)(thumb * (.6 + .4 * feedback)),
                        brush.reset().setAntiAlias(true).setColor(argb));
            }
            return clock.advancing(now) || feedback != (hovering ? 1 : 0);
        }
    }
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** The sleeve, vinyl and radio scale use the player palette. Coordinates are absolute. */
final class FmConsole {
    private float[] ticks = new float[0];
    private long second = -1;
    private long total = -1;
    private String time;
    private String length;

    void paint(double x, double y, double width, FmLayout layout, float alpha, double reveal,
               boolean playing, boolean selected, long ms, long duration, boolean placeholder) {
        if (alpha <= 0) return;
        artwork(x, y, layout, alpha, reveal, ms, placeholder);
        double left = x + layout.offset();
        double span = width - layout.offset();
        if (span < 1) return;
        double position = duration > 0 ? Math.max(0, Math.min(1, ms / (double) duration)) : 0;
        dial(left, y + layout.dialY(), span, position, alpha, reveal);
        if (second != ms / 1000 || total != duration) {
            second = ms / 1000;
            total = duration;
            length = TrackRowText.formatDuration(duration);
            time = TrackRowText.formatDuration(ms) + "   /   " + length;
        }
        if (span > 248) {
            text(textSm(true), time, left, y + layout.controlsY(), span - 176,
                    a(onSurfaceVariant(), 1, alpha));
        } else {
            text(textXs(true), length, left + span - 32,
                    y + layout.dialY(), 32, a(onSurfaceVariant(), 1, alpha));
        }
        if (layout.height() >= 148) {
            int ink = a(primary(), 1, alpha);
            SPlayerIcons.drawWithFallback(SPlayerIcons.RADIO, left + 6, y + 20, 12, ink, false);
            text(textXs(true), playing ? "正在播放" : selected ? "已暂停" : "为你推荐",
                    left + 16, y + 20, span - 16, ink);
        }
    }

    static void artwork(double x, double y, FmLayout layout, float alpha, double reveal, long ms,
                        boolean placeholder) {
        double size = layout.cover();
        double top = y + (layout.height() - size) * .5;
        if (size > 1) {
            if (layout.recordEdge() > 1) {
                vinyl(x + size, top, size, layout.recordEdge() * reveal, ms, alpha);
            }
            if (placeholder) sleeve(x, top, size, alpha);
        }
    }

    private void dial(double left, double cy, double span, double position, float alpha, double reveal) {
        double width = span > 248 ? span : span - 38;
        if (width < 8) return;
        int intervals = Math.max(10, Math.min(130, (int) (width / 40) * 10));
        int count = (intervals + 1) * 4;
        if (ticks.length != count) ticks = new float[count];
        for (int i = 0; i <= intervals; i++) {
            double u = (double) i / intervals;
            double extent = i % 10 == 0 ? 6 : i % 5 == 0 ? 4 : 2;
            double wave = Math.max(0, 1 - Math.abs(u - reveal) * 6);
            double h = extent * (.45 + .55 * reveal) + wave * 5 * (1 - reveal);
            ticks[i * 4] = ticks[i * 4 + 2] = (float) (left + width * u);
            ticks[i * 4 + 1] = (float) (cy - h);
            ticks[i * 4 + 3] = (float) (cy + h);
        }
        drawSegments(ticks, .85, a(onSurface(), .32, alpha));
        double x = left + width * position;
        line(left, cy, x, cy, 1, a(primary(), .8, alpha));
        fill(x - 2.8, cy - 10, 5.6, 20, 2.8, a(primary(), .14, alpha));
        fill(x - 1, cy - 9, 2, 18, 1, a(primary(), 1, alpha));
    }

    private static void vinyl(double right, double top, double size, double edge, long ms, float alpha) {
        double r = size * .47;
        double cx = right + edge - r, cy = top + size * .5;
        int black = SPlayerStyle.mix(0x090a0d, primary(), .06);
        circle(cx, cy, r, a(black, 1, alpha));
        for (int i = 0; i < 14; i++) {
            double radius = r * (.97 - .043 * i);
            stroke(cx - radius, cy - radius, 2 * radius, 2 * radius, radius, .55,
                    a(0xffffff, i % 4 == 0 ? .20 : .08, alpha));
        }
        // Crossed reflections follow the playhead and stop naturally on pause.
        double angle = (ms % 12000) * Math.PI / 6000;
        for (int i = -5; i <= 5; i++) {
            double t = angle + i * .042;
            double dx = Math.cos(t) * r, dy = Math.sin(t) * r;
            line(cx - dx, cy - dy, cx + dx, cy + dy, r * .042,
                    a(0xffffff, .13 - .021 * Math.abs(i), alpha));
        }
        circle(cx, cy, r * .38, a(primary(), 1, alpha));
        circle(cx, cy, r * .31, a(black, .25, alpha));
        circle(cx, cy, r * .08, a(black, 1, alpha));
    }

    /** A printed sun and its reflection stand in for a missing album image. */
    private static void sleeve(double x, double y, double size, float alpha) {
        int sky = mix(0x12152a, primary(), .25);
        int sun = mix(0xffb074, primary(), .24);
        double cx = x + size * .5, horizon = y + size * .54;
        fill(x, y, size, size, 7, a(sky, 1, alpha));
        circle(cx, horizon - size * .06, size * .27, a(sun, 1, alpha));
        fill(x + size * .1, horizon, size * .8, size * .23, 0, a(sky, 1, alpha));
        for (int i = 0; i < 10; i++) {
            double w = size * (.78 - i * .065);
            double row = horizon + size * i * .033;
            line(cx - w * .5, row, cx + w * .5, row, size * .014,
                    a(mix(sun, primary(), i / 9.0), 1 - i * .07, alpha));
        }
    }
}

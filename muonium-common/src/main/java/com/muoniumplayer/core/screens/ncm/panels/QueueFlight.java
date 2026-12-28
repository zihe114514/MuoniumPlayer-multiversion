package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.PlayerQueueIcons;
import com.muoniumplayer.core.rendering.ui.widgets.IconWidget;
import com.muoniumplayer.render.skija.SkijaGfx;

import java.util.ArrayDeque;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 一次入队只保存点击位置和时钟，不持有可被列表回收的行、歌曲或封面。 */
final class QueueFlight {
    static final int LIMIT = 8;
    private IconWidget glyph;
    private final ArrayDeque<Flight> flights = new ArrayDeque<>(LIMIT);

    static final class Flight {
        final double x, y;
        final long start;
        final double duration;
        boolean landed;

        Flight(double x, double y, long start, double speed) {
            this.x = x;
            this.y = y;
            this.start = start;
            duration = 510 / Math.max(.55, Math.min(1.35, Math.sqrt(speed / 3)));
        }

        double time(long now) { return Math.max(0, (now - start) / 1e6 / duration); }

        // 从原图标向列表内侧挑起，短距离也留出清楚可见的弧度。落点取本帧按钮中心。
        double left(double t, double endX, double endY) {
            double bend = Math.min(px(94), px(36) + Math.abs(endY - y) * .15);
            return x + (endX - x) * t - 4 * t * (1 - t) * bend;
        }

        double top(double t, double endY) {
            return y + (endY - y) * t * t - px(72) * t * (1 - t);
        }
    }

    void launch(double x, double y, long now, double speed) {
        if (flights.size() == LIMIT) flights.removeFirst();
        flights.addLast(new Flight(x, y, now, speed));
    }

    boolean active() { return !flights.isEmpty(); }
    void clear() { flights.clear(); glyph = null; }

    /** 到达只触发一次角标反馈，掉帧跨过整个动效时不补播。 */
    boolean draw(long now, double cx, double cy, float alpha) {
        boolean arrived = false;
        for (var it = flights.iterator(); it.hasNext();) {
            Flight f = it.next();
            double t = f.time(now);
            if (t >= 1.55) {
                it.remove();
                continue;
            }
            if (t >= 1 && !f.landed) {
                arrived = true;
                f.landed = true;
            }
            if (alpha <= .001f) continue;
            if (t < 1) paint(f, t, cx, cy, alpha);
            if (t > .92) {
                double p = PlaybackBarMotion.smooth(t, .92, 1.55);
                double impact = PlaybackBarMotion.smooth(t, .92, 1.04) * (1 - p);
                double r = px(13 + p * 15);
                stroke(cx - r, cy - r, 2 * r, 2 * r, r, px(2 - p), a(primary(), .68 * impact, alpha));
            }
        }
        if (flights.isEmpty()) glyph = null;
        return arrived;
    }

    private void paint(Flight f, double t, double cx, double cy, float alpha) {
        // 与歌曲行共用同一字形、字号和墨迹中心。独立绘制，不复制行的悬停底或点击状态。
        if (glyph == null) {
            glyph = PlayerQueueIcons.newPlayNextButton(20);
            glyph.setPosition(-10, -10);
            glyph.setClickable(false);
        }
        if (glyph.fr == null) return;
        double u = PlaybackBarMotion.smooth(t, 0, 1);
        double end = PlaybackBarMotion.smooth(t, .82, 1);
        double scale = 1 + .33 * Math.sin(Math.PI * u) - .34 * end;
        glyph.setColor(primary()).setAlpha((float) (alpha * (1 - end)));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(f.left(u, cx, cy), f.top(u, cy));
            SkijaGfx.scale(scale, scale);
            glyph.onRender(-100, -100);
        } finally {
            SkijaGfx.popMatrix();
        }
    }
}

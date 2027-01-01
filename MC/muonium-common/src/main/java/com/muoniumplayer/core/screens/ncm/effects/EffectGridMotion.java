package com.muoniumplayer.core.screens.ncm.effects;

import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Scheme.DEFAULT_EFFECTS;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.Scheme.DEFAULT_SPATIAL;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsMotion.smooth;

/** 以分组编号保持可见格子的身份。捕获的是正在显示的位置和透明度，连续筛选也不会回到上一轮起点。 */
final class EffectGridMotion {
    record Tile(EffectBrowser.Entry row, Box box, double alpha, boolean leaving) {
        Tile(EffectBrowser.Entry row, Box box) { this(row, box, 1, false); }
        boolean interactive() { return !leaving && alpha > .65; }
    }

    private List<Tile> shown = List.of(), from = List.of();
    private List<EffectBrowser.Entry> order = List.of();
    private final EffectsMotion.Spring x = new EffectsMotion.Spring(0, DEFAULT_EFFECTS);
    private final EffectsMotion.Spring y = new EffectsMotion.Spring(0, DEFAULT_EFFECTS);
    private final EffectsMotion.Spring width = new EffectsMotion.Spring(0, DEFAULT_EFFECTS);
    private final EffectsMotion.Spring lift = new EffectsMotion.Spring(0, DEFAULT_SPATIAL);
    private long requested, started, markerAt;
    private boolean ready, marked, pending, transitioning;
    private double lastScroll, startScroll;

    void changed(long now) { requested = now; pending = true; }

    /** 卷动永远跟手，只有换分类、搜索或启用项增减才重排。 */
    double begin(List<EffectBrowser.Entry> rows, double scroll, double targetLift, long now, double scale) {
        boolean changed = !sameOrder(rows);
        long start = pending ? requested : now;
        pending = false;
        markerAt = start;
        if (!ready) {
            lift.snap(targetLift);
            ready = true;
        } else if (changed) {
            from = shown;
            transitioning = true;
            started = start;
            startScroll = scroll;
            if (marked) y.shift(scroll - lastScroll);
        }
        if (changed) order = rows;
        lastScroll = scroll;
        lift.retarget(targetLift, start, scale);
        return Math.max(0, Math.min(EffectsLayout.Browser.PITCH, lift.value(now)));
    }

    private boolean sameOrder(List<EffectBrowser.Entry> rows) {
        if (order.size() != rows.size()) return false;
        for (int i = 0; i < rows.size(); i++) {
            if (order.get(i).group() != rows.get(i).group()) return false;
        }
        return true;
    }

    List<Tile> compose(List<Tile> target, long now, double scale) {
        if (!transitioning) return shown = target;
        double t = (now - started) / (1_000_000.0 * (scale == 0 ? 96 : 310 * scale));
        if (t >= 1) {
            from = List.of();
            transitioning = false;
            return shown = target;
        }
        List<Tile> frame = new ArrayList<>(from.size() + target.size());
        double out = smooth(t / .43);
        for (Tile old : from) {
            if (out >= 1 || find(target, old.row.group()) != null) continue;
            double alpha = old.alpha * (1 - out);
            if (alpha > .002) frame.add(new Tile(old.row, old.box.offset(0, scale == 0 ? 0 : -6 * out), alpha, true));
        }
        for (int i = 0; i < target.size(); i++) {
            Tile next = target.get(i);
            Tile old = find(from, next.row.group());
            double delay = scale == 0 ? 0 : Math.min(.19, .026 * i);
            double u = smooth((t - delay) / (1 - delay));
            Box b = next.box;
            double alpha;
            if (old == null) {
                if (scale != 0) b = b.offset(0, 10 * (1 - u));
                alpha = smooth((t - .21 - delay) / .59);
            } else {
                if (scale != 0) b = between(old.box.offset(0, startScroll - lastScroll), b, u);
                alpha = old.alpha + (1 - old.alpha) * u;
            }
            if (alpha > .002) frame.add(new Tile(next.row, b, alpha, false));
        }
        return shown = frame;
    }

    /** 选框沿阵列坐标移动。滚轮只改变原点，不触发选中动画。 */
    Box marker(Box target, long now, double scale) {
        if (target == null) { marked = false; return null; }
        double top = target.y() + lastScroll;
        if (!marked) {
            x.snap(target.x());
            y.snap(top);
            width.snap(target.width());
            marked = true;
        } else {
            double pace = scale * 1.47;
            x.retarget(target.x(), markerAt, pace);
            y.retarget(top, markerAt, pace);
            width.retarget(target.width(), markerAt, pace);
        }
        return new Box(x.value(now), y.value(now) - lastScroll, width.value(now), target.height());
    }

    double travel(long now, double scale, Box box) {
        double speed = Math.hypot(x.velocity(now) / Math.max(1, box.width()), y.velocity(now) / Math.max(1, box.height()));
        return Math.min(1, speed * scale * .092);
    }

    private static Tile find(List<Tile> tiles, int group) {
        for (Tile tile : tiles) if (tile.row.group() == group) return tile;
        return null;
    }

    private static Box between(Box a, Box b, double t) {
        return new Box(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t,
                a.width() + (b.width() - a.width()) * t, a.height() + (b.height() - a.height()) * t);
    }

    void clear() {
        shown = from = List.of();
        order = List.of();
        ready = marked = pending = transitioning = false;
        started = requested = 0;
        lastScroll = startScroll = 0;
    }
}

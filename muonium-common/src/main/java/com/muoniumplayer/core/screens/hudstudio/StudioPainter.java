package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.hudstudio.StudioGeometry.Zone;
import com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Caption;
import com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Press;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;

import static com.muoniumplayer.core.screens.hudstudio.StudioSkin.*;

/** 舞台只画编辑辅助层。指针、实际 HUD 和选框用同一份实时坐标，补间只用于视觉反馈。 */
final class StudioPainter {
    private static final HudItem[] ITEMS = HudItem.values();
    private static final Zone[] HANDLES = {Zone.NW, Zone.NE, Zone.SW, Zone.SE, Zone.N, Zone.S, Zone.W, Zone.E};
    private final Tween[] selection = new Tween[ITEMS.length];
    private final Tween[] grips = new Tween[HANDLES.length];
    private final Tween picking = tween(110), reading = tween(150), hints = tween(155);
    private final Press land = new Press(), zoom = new Press(), picked = new Press();
    private final Caption caption = new Caption();
    private final Guide xGuide = new Guide(), yGuide = new Guide();
    private final EffectsMotion.Spring tagWidth = spring(), hintWidth = spring();
    private HudItem previous;
    private boolean dragging;
    private Rect start;
    private String lastValue = "";
    private long valueUntil, alignmentUntil;
    private int alignment;
    private HudItem alignedItem;

    void aligned(HudItem selected, int index, long now) {
        alignment = index;
        alignedItem = selected;
        alignmentUntil = now + 560_000_000L;
        land.trigger(now);
    }
    private double pivotX, pivotY;

    StudioPainter() {
        java.util.Arrays.setAll(selection, i -> tween(175));
        java.util.Arrays.setAll(grips, i -> tween(120));
    }

    private static Tween tween(double ms) { return new Tween(0, ms, SettingsMotion.EASE_OUT); }
    private static EffectsMotion.Spring spring() {
        return new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL);
    }

    void backdrop(double width, double height, double alpha) {
        SPlayerStyle.fill(0, 0, width, height, 0, a(0, alpha, 1));
    }

    void stage(StudioDrag drag, StudioDrag.Bounds bounds, double width, double height,
               double shown, StudioTweens tweens, long now, double mx, double my, boolean pointer,
               String feedback, long feedbackUntil, StudioChrome.Frame frame) {
        HudItem selected = drag.selected();
        HudItem over = pointer && !drag.isDragging() ? drag.hit(mx, my, bounds) : null;
        if (previous != selected) {
            for (Tween handle : grips) handle.jump(0);
            previous = selected;
            picked.trigger(now);
            tagWidth.snap(0);
            valueUntil = now;
        }
        if (dragging && !drag.isDragging()) land.trigger(now);
        dragging = drag.isDragging();
        double lift = picking.update(dragging ? 1 : 0, now);
        if (dragging) start = drag.origin();
        if (drag.bubble() != null) {
            lastValue = drag.bubble();
            valueUntil = now + 850_000_000L;
            if (!dragging) {
                zoom.trigger(now);
                pivotX = mx;
                pivotY = my;
            }
        }
        double value = reading.update(now < valueUntil ? 1 : 0, now);
        float alpha = (float) shown;
        Rect active = selected == null ? null : bounds.of(selected);
        if (active != null && start != null && lift > .01) {
            StudioDraw.stroke(start, 8, 1.25, a(0xFFFFFF, .30 * lift, alpha));
        }
        double gx = Double.NaN, gy = Double.NaN;
        for (double[] guide : drag.guides()) {
            if (guide[2] < guide[3]) gx = guide[0];
            else gy = guide[1];
        }
        if (selected != alignedItem || dragging || drag.bubble() != null) alignmentUntil = now;
        boolean aligned = now < alignmentUntil && active != null;
        if (aligned) {
            if (alignment < 3) gx = width * alignment * .5;
            else gy = height * (alignment - 3) * .5;
        }
        xGuide.paint(gx, drag.lockedX() || aligned, true, width, height, active, alpha, now);
        yGuide.paint(gy, drag.lockedY() || aligned, false, width, height, active, alpha, now);
        double pulse = Math.max(land.value(now), picked.value(now));
        double wheel = zoom.value(now);
        for (HudItem item : ITEMS) {
            if (!item.onScreen()) continue;
            double selectedAmount = selection[item.ordinal()].update(item == selected ? 1 : 0, now);
            double hot = tweens.stageHover(item, over == item, now);
            Rect r = bounds.of(item);
            if (r == null) continue;
            boolean focus = item == selected;
            double emphasis = focus ? Math.max(.14, selectedAmount) : selectedAmount;
            int color = mix(0xFFFFFF, colors().primary(), Math.min(1, .75 * hot + emphasis));
            double energy = focus ? Math.max(pulse, wheel) : 0;
            double pad = u(2.5 + 2 * emphasis + lift * emphasis);
            double radius = u(8);
            if (emphasis + hot > .005) {
                SPlayerStyle.fill(r.x - pad, r.y - pad, r.width + 2 * pad, r.height + 2 * pad,
                        radius, a(colors().primary(), .045 * hot + .06 * emphasis, alpha));
            }
            double thick = Math.max(.75, u(1 + .9 * emphasis + .55 * energy));
            SPlayerStyle.stroke(r.x - pad, r.y - pad, r.width + 2 * pad, r.height + 2 * pad,
                    radius, thick + u(1.6), a(0, .20 + .28 * emphasis, alpha));
            SPlayerStyle.stroke(r.x - pad, r.y - pad, r.width + 2 * pad, r.height + 2 * pad,
                    radius, thick, a(color, .29 + .38 * hot + .66 * emphasis, alpha));
            if (energy > .008) {
                double extra = pad + u(8 * energy);
                SPlayerStyle.stroke(r.x - extra, r.y - extra, r.width + 2 * extra, r.height + 2 * extra,
                        radius + extra, u(1.4), a(color, energy * .53, alpha));
            }
            if (focus && item.scalable()) {
                Zone zone = dragging ? drag.dragZone() : pointer ? drag.hoverZone(mx, my, bounds) : Zone.MOVE;
                drawHandles(item, r, zone, emphasis, pulse, alpha, now);
            }
        }
        if (active != null) {
            if (wheel > .01 && !dragging) {
                double size = u(10 + 23 * wheel);
                SPlayerStyle.stroke(pivotX - size / 2, pivotY - size / 2, size, size, size / 2, u(1.5),
                        a(colors().primary(), .82 * wheel, alpha));
                StudioDraw.circle(pivotX, pivotY, u(2.5), a(0xFFFFFF, wheel, alpha));
            }
            String label = selected.title;
            if (dragging && drag.dragZone() == Zone.MOVE) {
                label += selected == HudItem.ISLAND ? "    Y " + Math.round(active.y)
                        : "    X " + Math.round(active.x) + "    Y " + Math.round(active.y);
            } else if (value > .04 || drag.bubble() != null) label += "    " + lastValue;
            drawTag(selected, label, active, width, height, pulse, Math.max(value, lift), alpha, now, frame);
        }
        String hint = hint(selected, over, drag, feedback, feedbackUntil, now);
        drawHint(hint, width, height, alpha, now, active);
    }

    private void drawHandles(HudItem item, Rect r, Zone zone, double opacity, double pulse, float alpha, long now) {
        double side = StudioGeometry.handleSize(unit());
        var handles = StudioGeometry.handleRects(r, side, item);
        for (int i = 0; i < handles.size(); i++) {
            double[] box = handles.get(i);
            double hot = grips[i].update(zone == HANDLES[i] ? 1 : 0, now);
            double x = box[0] + side / 2, y = box[1] + side / 2;
            double radius = side * (.39 + .14 * hot + .06 * pulse) * (.65 + .35 * opacity);
            if (hot > .01) StudioDraw.circle(x, y, radius * 2.1, a(colors().primary(), .28 * hot, alpha));
            double w = radius * (i == 4 || i == 5 ? 3.1 : i >= 6 ? 1.45 : 2);
            double h = radius * (i >= 6 ? 3.1 : i >= 4 ? 1.45 : 2);
            double edge = Math.max(1, u(1.8));
            SPlayerStyle.fill(x - w / 2 - edge, y - h / 2 - edge, w + edge * 2, h + edge * 2, radius + edge,
                    a(colors().primary(), opacity, alpha));
            SPlayerStyle.fill(x - w / 2, y - h / 2, w, h, radius, a(0xFFFFFF, opacity, alpha));
            if (hot > .01) StudioDraw.circle(x, y, radius * .58, a(colors().primary(), hot, alpha));
        }
    }

    private static String hint(HudItem selected, HudItem over, StudioDrag drag, String feedback, long until, long now) {
        if (drag.isDragging()) {
            if (drag.dragZone() != Zone.MOVE)
                return selected.resizable() ? "调整尺寸  ·  Esc 取消" : "等比缩放  ·  Esc 取消";
            if (drag.lockedX() && drag.lockedY()) return "双轴对齐  ·  按住 Shift 自由移动";
            if (drag.lockedX() || drag.lockedY()) return "已吸附  ·  按住 Shift 自由移动";
            return "拖动定位  ·  Shift 暂停吸附  ·  Esc 取消";
        }
        if (feedback != null && now < until) return feedback;
        HudItem item = over == null ? selected : over;
        if (item == null) return "拖动组件调整位置  ·  滚轮缩放  ·  点击眼睛切换显示";
        return switch (item) {
            case INFO -> "拖动定位  ·  拖角缩放  ·  方向键微调";
            case LYRICS -> "拖动边框调整宽高  ·  滚轮缩放  ·  方向键微调";
            case ISLAND -> "上下拖动  ·  滚轮缩放  ·  水平始终居中";
            case SPECTRUM -> "频谱固定在底部  ·  滚轮调整高度";
            case WORLD_LYRICS -> "3D 歌词显示在游戏世界中";
        };
    }

    private void drawTag(HudItem item, String label, Rect r, double w, double h, double pulse,
                         double detail, float alpha, long now, StudioChrome.Frame frame) {
        var font = font(13, true);
        double goal = Math.min(w - u(12), width(font, label) + u(44));
        if (tagWidth.value(now) <= 0) tagWidth.snap(goal);
        tagWidth.retarget(goal, now, .81);
        double size = Math.min(w, Math.max(goal, tagWidth.value(now)));
        double x = StudioGeometry.clamp(r.x + (r.width - size) * .5, u(4), Math.max(0, w - size - u(4)));
        double y = r.y - u(40 + pulse * 3);
        if (y < u(3)) y = Math.min(h - u(30), r.bottom() + u(12));
        double hTag = u(27);
        if (intersects(x, y, size, hTag, frame.bar) || intersects(x, y, size, hTag, frame.panel)) {
            double by = StudioGeometry.clamp(r.y + (r.height - hTag) * .5, u(3), h - hTag - u(3));
            for (int side = 0; side < 2; side++) {
                double bx = side == 0 ? r.right() + u(14) : r.x - size - u(14);
                if (bx < 0 || bx + size > w || intersects(bx, by, size, hTag, frame.bar)
                        || intersects(bx, by, size, hTag, frame.panel)) continue;
                x = bx;
                y = by;
                break;
            }
        }
        Rect tag = new Rect(x, Math.max(0, y), size, hTag);
        StudioDraw.shadow(tag, 9, alpha);
        StudioDraw.fill(tag, 9, a(colors().surface(), .97, alpha));
        StudioDraw.stroke(tag, 9, 1.3, a(colors().primary(), .67 + .3 * detail, alpha));
        double mid = tag.y + tag.height / 2;
        SPlayerIcons.draw(item.icon, x + u(15), mid, u(14), a(colors().primary(), 1, alpha));
        StudioDraw.text(font, label, x + u(29), mid, size - u(33), a(colors().onSurface(), 1, alpha));
    }

    private static boolean intersects(double x, double y, double w, double h, Rect r) {
        return r != null && x < r.right() && y < r.bottom() && x + w > r.x && y + h > r.y;
    }

    private void drawHint(String hint, double w, double h, float alpha, long now, Rect selection) {
        caption.update(hint, now);
        var font = font(13, false);
        double goal = Math.min(w - u(16), width(font, hint) + u(34));
        if (hintWidth.value(now) <= 0) hintWidth.snap(goal);
        hintWidth.retarget(goal, now, .84);
        double boxW = Math.min(w, Math.max(u(72), hintWidth.value(now)));
        boolean crowded = selection != null && selection.bottom() > h - u(50)
                && selection.x < (w + boxW) / 2 && selection.right() > (w - boxW) / 2;
        double rise = hints.update(crowded ? 1 : 0, now);
        double cy = h - u(26) - Math.min(h * .29, u(100)) * rise;
        SPlayerStyle.fill((w - boxW) * .5, cy - u(15), boxW, u(30), u(15), a(colors().surface(), .93, alpha));
        SPlayerStyle.stroke((w - boxW) * .5, cy - u(15), boxW, u(30), u(15), u(1),
                a(colors().outline(), .54, alpha));
        StudioDraw.centered(font, caption.text(), (w - boxW) / 2 + u(8), cy + u(caption.offset()),
                boxW - u(16), a(colors().onSurface(), caption.opacity(), alpha));
    }

    /** 每条轴单独入退场。线的位置直接跟目标，亮度和端点在脱离后缓慢收回。 */
    private static final class Guide {
        private final Tween opacity = tween(145), strength = tween(100);
        private final Press contact = new Press();
        private double position, node, gapStart, gapEnd;
        private boolean held;

        void paint(double target, boolean lock, boolean vertical, double w, double h, Rect r, float alpha, long now) {
            boolean visible = !Double.isNaN(target) && r != null;
            if (visible) {
                if (lock && (!held || target != position)) contact.trigger(now);
                position = target;
                gapStart = (vertical ? r.y : r.x) - u(8);
                gapEnd = (vertical ? r.bottom() : r.right()) + u(8);
                node = gapStart > u(18) ? gapStart : gapEnd;
            }
            held = visible && lock;
            double show = opacity.update(visible ? 1 : 0, now);
            double snap = strength.update(held ? 1 : 0, now);
            if (show <= .002) return;
            double extent = vertical ? h : w;
            double start = gapStart * (1 - show), end = gapEnd + (extent - gapEnd) * show;
            int color = mix(0xFFFFFF, colors().primary(), .4 + .6 * snap);
            double weight = Math.max(.8, u(1.1 + snap * .8));
            for (int side = 0; side < 2; side++) {
                double from = side == 0 ? start : gapEnd, to = side == 0 ? gapStart : end;
                if (to <= from) continue;
                double x1 = vertical ? position : from, y1 = vertical ? from : position;
                double x2 = vertical ? position : to, y2 = vertical ? to : position;
                SPlayerStyle.line(x1, y1, x2, y2, weight + u(2.3), a(0, .32 * show, alpha));
                SPlayerStyle.line(x1, y1, x2, y2, weight, a(color, (.68 + .32 * snap) * show, alpha));
            }
            double x = vertical ? position : node, y = vertical ? node : position;
            double radius = u(3 + 7 * contact.value(now));
            SPlayerStyle.stroke(x - radius, y - radius, radius * 2, radius * 2, radius, u(1.5),
                    a(color, show, alpha));
            StudioDraw.circle(x, y, u(2.2), a(0xFFFFFF, show, alpha));
        }
    }
}

package com.muoniumplayer.core.screens.ncm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** 删除时只留下旧几何。离开的标签不持有文字或回调，仍在的标签用本帧位置响应输入。 */
final class SearchHistoryMotion {
    private record Slot(double x, double y, double width) {}
    private final Map<String, Slot> remaining = new HashMap<>();
    private final ArrayList<Slot> leaving = new ArrayList<>();
    private final long start;
    private final double width, height;
    private double progress;

    SearchHistoryMotion(long start, double width, double height) {
        this.start = start;
        this.width = width;
        this.height = height;
    }

    void remember(String term, double x, double y, double span, boolean removed) {
        Slot slot = new Slot(x, y, span);
        if (removed) leaving.add(slot);
        else remaining.put(term, slot);
    }

    boolean advance(long now, double currentWidth) {
        if (Math.abs(width - currentWidth) > .01) return false;
        double age = Math.max(0, (now - start) / 225_000_000.0);
        progress = TransitionCurveCache.MOTION_LAGGING.at(Math.min(1, age));
        return age < 1;
    }

    double x(String term, double target, double row) {
        Slot from = remaining.get(term);
        // 换行时在新行就地显现，避免横穿整排标签。
        return from == null || Math.abs(from.y - row) > .01 ? target : from.x + (target - from.x) * progress;
    }

    float opacity(String term, double row) {
        Slot from = remaining.get(term);
        return from != null && Math.abs(from.y - row) > .01 ? (float) progress : 1f;
    }

    double height(double target) {
        return height + (target - height) * progress;
    }

    void drawLeaving(double x, double y, double tagHeight, float alpha) {
        double visible = Math.max(0, 1 - progress * 2.8);
        if (visible == 0) return;
        for (Slot slot : leaving) {
            double w = slot.width * (.65 + .35 * visible);
            double h = tagHeight * (.7 + .3 * visible);
            SPlayerStyle.fill(x + slot.x + (slot.width - w) * .5, y + slot.y + (tagHeight - h) * .5,
                    w, h, h * .5, SPlayerStyle.a(SPlayerStyle.primary(), .17 * visible, alpha));
        }
    }
}

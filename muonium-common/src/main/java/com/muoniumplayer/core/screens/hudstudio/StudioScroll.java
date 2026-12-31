package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import static com.muoniumplayer.core.screens.hudstudio.StudioSkin.*;

/** 检查栏右侧的拖动槽。与正文使用相同的布局单位，滚轮和拖动只写 StudioPanel 的同一份偏移。 */
final class StudioScroll {
    private final Tween emphasis = new Tween(0, 135, SettingsMotion.EASE_OUT);
    private double grab;

    private static double length(StudioPanel.Layout page) {
        double h = page.body.height;
        return Math.min(h, Math.max(u(24), h * h / Math.max(1, page.contentHeight)));
    }

    private static double center(StudioPanel.Layout page) { return page.body.right() + u(6.5); }

    boolean hit(StudioPanel.Layout page, double x, double y) {
        return page != null && page.contentHeight > page.body.height && length(page) < page.body.height
                && Math.abs(x - center(page)) <= u(6) && y >= page.body.y && y < page.body.bottom();
    }

    private static double top(StudioPanel.Layout page, double length) {
        return page.body.y + page.scroll * (page.body.height - length) / (page.contentHeight - page.body.height);
    }

    void start(StudioPanel panel, StudioPanel.Layout page, double y) {
        double length = length(page);
        grab = y - top(page, length);
        if (grab < 0 || grab > length) grab = length / 2;
        move(panel, page, y);
    }

    void move(StudioPanel panel, StudioPanel.Layout page, double y) {
        double track = page.body.height - length(page);
        if (track > 0) panel.scrollTo((y - page.body.y - grab) / track
                * (page.contentHeight - page.body.height), page);
    }

    void paint(StudioPanel.Layout page, double x, double y, boolean dragging, float alpha, long now) {
        if (page.contentHeight <= page.body.height || length(page) >= page.body.height) return;
        double hot = emphasis.update(dragging ? 1 : hit(page, x, y) ? .72 : 0, now);
        double w = u(3 + 3 * hot), h = length(page), cx = center(page), t = top(page, h);
        SPlayerStyle.fill(cx - w / 2, t, w, h, w / 2,
                a(mix(colors().onSurfaceVariant(), colors().primary(), hot), .32 + hot * .68, alpha));
        if (hot < .01) return;
        double left = cx - u(67 + 3 * hot);
        double mid = StudioGeometry.clamp(t + h / 2, page.body.y + u(14), page.body.bottom() - u(14));
        SPlayerStyle.fill(left, mid - u(13), u(54), u(26), u(9), a(colors().field(), hot, alpha));
        SPlayerStyle.stroke(left, mid - u(13), u(54), u(26), u(9), u(1), a(colors().primary(), hot * .45, alpha));
        StudioDraw.centered(font(12.5, true), Math.round(100 * page.scroll / (page.contentHeight - page.body.height)) + "%",
                left, mid, u(54), a(colors().primary(), hot, alpha));
    }
}

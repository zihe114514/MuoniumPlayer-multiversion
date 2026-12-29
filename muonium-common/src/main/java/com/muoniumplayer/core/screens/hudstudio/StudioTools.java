package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.render.skija.SkijaGfx;

import static com.muoniumplayer.core.screens.hudstudio.StudioSkin.*;

/** 固定在检查栏内的屏幕对齐和历史操作。各按钮的绘制与命中共用同一个矩形。 */
final class StudioTools {
    private static final String[] TITLES = {"左对齐", "水平居中", "右对齐", "顶部对齐", "垂直居中", "底部对齐",
            "撤销布局调整  Ctrl+Z", "重做布局调整  Ctrl+Y"};
    private final Tween[] hover = new Tween[8], active = new Tween[8], press = new Tween[8];
    private final Rect[] buttons = new Rect[8];
    private Rect area;
    private HudItem item;
    private int pressed = -1;

    StudioTools() {
        for (int i = 0; i < buttons.length; i++) {
            hover[i] = new Tween(0, 125, SettingsMotion.EASE_OUT);
            active[i] = new Tween(0, 155, SettingsMotion.CSS_EASE);
            press[i] = new Tween(0, 95, SettingsMotion.EASE_OUT);
        }
    }

    Rect layout(Rect body, HudItem selected) {
        item = selected;
        area = null;
        if (body == null) return null;
        if (body.height < u(46)) return new Rect(body.x, body.y, body.width, 0);
        area = new Rect(body.x, body.y, body.width, u(36));
        for (int i = 0; i < buttons.length; i++) {
            double x = i < 6 ? area.x + u(3 + 36 * i + (i / 3) * 10)
                    : area.right() - u(3 + (8 - i) * 36);
            buttons[i] = new Rect(x, area.y + u(3), u(36), u(30));
        }
        return new Rect(body.x, body.y + u(46), body.width, body.height - u(46));
    }

    static String title(int index) { return TITLES[index]; }

    private boolean canPosition() {
        return item != null && item.visible() && (item == HudItem.INFO || item == HudItem.LYRICS);
    }

    int hit(double x, double y) {
        if (area == null || !area.contains(x, y)) return -1;
        for (int i = canPosition() ? 0 : 6; i < buttons.length; i++)
            if (buttons[i].contains(x, y)) return i;
        return -1;
    }

    void pressed(int index) { pressed = index; }

    void paint(StudioLayoutHistory history, double mx, double my, float alpha, long now) {
        if (area == null) return;
        int pointed = hit(mx, my);
        boolean position = canPosition();
        double cy = area.y + area.height * .5;
        if (position) {
            StudioDraw.fill(new Rect(area.x, area.y, u(232), area.height), 11, a(colors().panel(), 1, alpha));
            SPlayerStyle.fill(area.x + u(115.5), area.y + u(9), u(1), u(18), u(.5), a(colors().onSurface(), .14, alpha));
        } else {
            String text = item == null ? "选择组件以对齐" : !item.visible() ? "已隐藏 · 点击眼睛显示"
                    : item == HudItem.ISLAND ? "水平居中 · 上下拖动"
                    : item == HudItem.SPECTRUM ? "固定底部 · 滚轮调高度" : "跟随游戏世界";
            StudioDraw.text(font(13, false), text, area.x + u(3), cy, area.width - u(85),
                    a(colors().onSurfaceVariant(), 1, alpha));
        }
        StudioDraw.fill(new Rect(area.right() - u(78), area.y, u(78), area.height),
                11, a(colors().panel(), 1, alpha));
        for (int i = 0; i < buttons.length; i++) {
            if (i < 6 && !position) continue;
            Rect r = buttons[i];
            boolean enabled = i < 6 || history.available(i == 7);
            double h = hover[i].update(pointed == i ? 1 : 0, now);
            double down = press[i].update(pressed == i ? 1 : 0, now);
            double lit = active[i].update(i < 6 && Math.abs((i < 3 ? item.posX() : item.posY())
                    - i % 3 * .5) < .0001 ? 1 : 0, now);
            double cx = r.x + r.width * .5;
            int ink = mix(colors().onSurfaceVariant(), colors().primary(), Math.max(lit, h));
            double inset = u(2 * down);
            SPlayerStyle.fill(r.x + inset, r.y + inset, r.width - 2 * inset, r.height - 2 * inset, u(8),
                    a(colors().primary(), .16 * lit + .09 * h + .08 * down, alpha));
            int color = a(ink, enabled ? 1 : .33, alpha);
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(cx, cy + u(down - h * .8));
                double size = u(1 + .08 * h - .1 * down);
                SkijaGfx.scale(size, size);
                if (i >= 6) {
                    if (i == 6) SkijaGfx.scale(-1, 1);
                    SkijaGfx.rotateZ((float) (-32 * h + 20 * down));
                    SPlayerIcons.draw(SPlayerIcons.ROTATE_CW, 0, 0, 16, color);
                } else {
                    if (i >= 3) SkijaGfx.rotateZ(90f);
                    int side = i % 3 - 1;
                    SPlayerStyle.fill(7 * side - .75, -8, 1.5, 16, .7, color);
                    for (int j = 0; j < 2; j++) {
                        double w = j == 0 ? 10 : 6 + 2 * h;
                        SPlayerStyle.fill(side * (5 - w * .5) - w * .5, j * 6 - 4.5, w, 3, 1, color);
                    }
                }
            } finally {
                SkijaGfx.popMatrix();
            }
        }
    }
}

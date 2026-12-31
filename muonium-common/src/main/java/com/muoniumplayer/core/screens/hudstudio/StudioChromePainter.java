package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.ncm.SPlayerSettingsGlyph;
import com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Press;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;

import java.util.EnumMap;
import java.util.Map;

import static com.muoniumplayer.core.screens.hudstudio.StudioSkin.*;

/** 顶栏和可拖动的检查栏。滑动选区只负责显示，点击永远读 StudioChrome 的当前矩形。 */
final class StudioChromePainter {
    private static final class ButtonMotion {
        final Tween hover = new Tween(0, 135, SettingsMotion.EASE_OUT);
        final Tween active = new Tween(0, 175, SettingsMotion.CSS_EASE);
        final Tween eye = new Tween(0, 130, SettingsMotion.EASE_OUT);
        final Tween visible = new Tween(0, 195, SettingsMotion.CSS_EASE);
        final SPlayerSettingsGlyph glyph = new SPlayerSettingsGlyph();
        final Press press = new Press();
        boolean initialized;
    }

    private final Map<HudItem, ButtonMotion> slots = new EnumMap<>(HudItem.class);
    private final ButtonMotion reset = new ButtonMotion(), done = new ButtonMotion(), fold = new ButtonMotion();
    private final EffectsMotion.Spring start = spring(), end = spring();
    private final Tween chosen = new Tween(0, 160, SettingsMotion.EASE_OUT);
    private final Tween grip = new Tween(0, 155, SettingsMotion.EASE_OUT);
    private final Tween pass = new Tween(0, 160, SettingsMotion.EASE_OUT);
    private final Tween passBar = new Tween(0, 160, SettingsMotion.EASE_OUT);
    private final SPlayerSettingsGlyph title = new SPlayerSettingsGlyph();
    private boolean positioned;
    private HudItem previous;
    private long entered;

    private static EffectsMotion.Spring spring() {
        return new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    }

    static double designWidth(String text) {
        return StudioPanel.width(text, StudioSkin.BAR_FONT, false);
    }

    void press(String target, long now) {
        if (target == null) return;
        ButtonMotion motion = switch (target) {
            case "reset" -> reset;
            case "done" -> done;
            case "toggle" -> fold;
            default -> target.startsWith("slot:") || target.startsWith("eye:")
                    ? slots.get(HudItem.valueOf(target.substring(target.indexOf(':') + 1))) : null;
        };
        if (motion != null) {
            motion.press.trigger(now);
            motion.glyph.trigger();
        }
    }

    float paint(StudioChrome.Frame frame, HudItem selected, double mx, double my,
                StudioChrome chrome, StudioTweens tweens, boolean blocked, boolean dragging, long now) {
        double fadeBar = passBar.update(dragging && frame.bar.contains(mx, my) ? 1 : 0, now);
        float alpha = (float) (frame.barAlpha * (1 - .80 * fadeBar));
        boolean interactive = !blocked && !dragging && !chrome.isGripping();
        if (alpha > .003f) bar(frame, selected, mx, my, interactive, alpha, now);
        if (frame.panel == null || frame.panelAlpha <= .003) return 0;
        double fade = pass.update(dragging && frame.panel.contains(mx, my) ? 1 : 0, now);
        float opacity = (float) (frame.panelAlpha * (1 - .82 * fade));
        panel(frame, selected, mx, my, chrome, tweens, interactive, opacity, now);
        return opacity;
    }

    private void plate(Rect box, double radius, float alpha) {
        StudioDraw.shadow(box, radius, alpha);
        StudioDraw.fill(box, radius, a(colors().surface(), .985, alpha));
        StudioDraw.stroke(box, radius, 1, a(colors().onSurface(), .13, alpha));
    }

    private void bar(StudioChrome.Frame frame, HudItem selected, double mx, double my,
                     boolean interactive, float alpha, long now) {
        Rect bar = frame.bar;
        plate(bar, BAR_RADIUS, alpha);
        if (selected != null) {
            for (StudioChrome.Slot slot : frame.slots) if (slot.item == selected) {
                double left = (slot.box.x - bar.x) / unit(), right = (slot.box.right() - bar.x) / unit();
                if (!positioned) {
                    start.snap(left);
                    end.snap(right);
                    positioned = true;
                }
                start.retarget(left, now, .82);
                end.retarget(right, now, .88);
            }
        }
        double amount = chosen.update(selected == null ? 0 : 1, now);
        if (positioned && amount > .003) {
            double x = bar.x + u(start.value(now)), w = u(end.value(now) - start.value(now));
            x = StudioGeometry.clamp(x, bar.x + u(3), bar.right() - u(6));
            w = Math.min(w, bar.right() - x - u(3));
            if (w > 0) SPlayerStyle.fill(x, bar.y + (bar.height - u(SLOT_H)) / 2, w, u(SLOT_H),
                    u(9), a(colors().primary(), .18 * amount, alpha));
        }
        for (StudioChrome.Slot slot : frame.slots) {
            ButtonMotion m = slots.computeIfAbsent(slot.item, ignored -> new ButtonMotion());
            boolean selectedSlot = selected == slot.item;
            boolean eyeHot = interactive && slot.eye.contains(mx, my);
            boolean hot = interactive && slot.box.contains(mx, my);
            boolean on = slot.item.visible();
            if (!m.initialized) {
                m.visible.jump(on ? 1 : 0);
                m.initialized = true;
            }
            double hover = m.hover.update(hot ? 1 : 0, now);
            double lit = m.active.update(selectedSlot ? 1 : 0, now);
            double visible = m.visible.update(on ? 1 : 0, now);
            double tap = m.press.value(now);
            m.glyph.update(hot && !eyeHot, selectedSlot, now);
            Rect box = slot.box;
            double cy = box.y + box.height * .5 + u(tap - .75 * hover);
            StudioDraw.fill(box, 9, a(colors().onSurface(), .065 * hover + .05 * tap, alpha));
            int ink = mix(mix(colors().onSurfaceVariant(), colors().onSurface(), visible), colors().primary(), lit);
            if (slot.icon.width > 0) m.glyph.draw(slot.item.icon, slot.icon.x + slot.icon.width / 2,
                    cy, slot.icon.width * (1 + .09 * hover - .11 * tap), a(ink, .60 + .40 * visible, alpha));
            StudioDraw.text(font(BAR_FONT, false), slot.item.title, slot.label.x, cy, slot.label.width,
                    a(ink, .66 + .34 * visible, alpha));
            eye(slot.eye, visible, m.eye.update(eyeHot ? 1 : 0, now), lit, alpha);
        }
        StudioDraw.fill(frame.barDivider, 1, a(colors().onSurface(), .13, alpha));
        for (StudioChrome.Button button : frame.buttons) {
            boolean ok = "done".equals(button.id);
            var m = ok ? done : reset;
            Rect box = button.box;
            boolean hot = interactive && box.contains(mx, my);
            double h = m.hover.update(hot ? 1 : 0, now), down = m.press.value(now);
            m.glyph.update(hot, false, now);
            int ink = ok ? onPrimary() : colors().primary();
            double pad = u(down * 1.4);
            SPlayerStyle.fill(box.x + pad, box.y + pad, box.width - 2 * pad, box.height - 2 * pad, u(9 + h * 3),
                    a(colors().primary(), ok ? .9 + .1 * h : .1 + .1 * h, alpha));
            double cy = box.y + box.height * .5 + u(down - h);
            if (button.icon.width > 0) m.glyph.draw(ok ? SPlayerIcons.CHECK : SPlayerIcons.REFRESH,
                    button.icon.x + button.icon.width / 2, cy, button.icon.width, a(ink, 1, alpha));
            StudioDraw.text(font(BAR_FONT, false), button.text, button.label.x, cy, button.label.width, a(ink, 1, alpha));
        }
    }

    private static void eye(Rect r, double open, double hot, double lit, float alpha) {
        double x = r.x + r.width * .5, y = r.y + r.height * .5;
        int ink = mix(colors().onSurfaceVariant(), colors().primary(), Math.max(hot, lit));
        int color = a(ink, .72 + hot * .28, alpha);
        StudioDraw.circle(x, y, u(10), a(colors().primary(), .17 * hot, alpha));
        // 两段眼睑沿同一条弧线开合，不切换互相叠加的图标。
        for (int i = 0; i < 10; i++) {
            double a = i * .1, b = (i + 1) * .1;
            double x0 = x + u((a - .5) * 14), x1 = x + u((b - .5) * 14);
            double a0 = u(Math.sin(a * Math.PI)), a1 = u(Math.sin(b * Math.PI));
            double lower = 2.8 + open * 1.5;
            SPlayerStyle.line(x0, y + a0 * lower, x1, y + a1 * lower, u(1.5), color);
            if (open > .01) SPlayerStyle.line(x0, y + a0 * (2.8 - 7.1 * open), x1,
                    y + a1 * (2.8 - 7.1 * open), u(1.5), color);
        }
        if (open > .01) StudioDraw.circle(x, y, u(2.1 + hot * .35) * open, color);
        if (open < .99) for (int i = -1; i <= 1; i++)
            SPlayerStyle.line(x + u(4 * i), y + u(2), x + u(5 * i), y + u(4.6 - Math.abs(i)),
                    u(1.5), a(ink, .86 * (1 - open), alpha));
    }

    private void panel(StudioChrome.Frame frame, HudItem selected, double mx, double my, StudioChrome chrome,
                       StudioTweens tweens, boolean interactive, float alpha, long now) {
        Rect panel = frame.panel, head = frame.panelGrip, toggle = frame.panelToggle;
        plate(panel, PANEL_RADIUS, alpha);
        boolean hovering = interactive && head.contains(mx, my) && !toggle.contains(mx, my);
        double lift = grip.update(chrome.isGripping() ? 1 : hovering ? .55 : 0, now);
        double pad = u(PANEL_PAD), x = head.x + pad, y = head.y + head.height / 2;
        SkijaShapes.roundedRectGradient(panel.x + u(1), panel.y + u(1), panel.width - u(2),
                head.height - u(2), u(PANEL_RADIUS), a(colors().primary(), .065 + .08 * lift, alpha),
                a(colors().surface(), 0, alpha), true);
        var workbench = tweens.workbench();
        if (selected != previous || entered == 0) {
            entered = now;
            previous = selected;
            title.trigger();
            workbench.changeHeading(now);
        }
        double side = u(36 + lift);
        SPlayerStyle.fill(x, y - side / 2, side, side, u(11), a(colors().primary(), .14, alpha));
        title.update(hovering, false, now);
        title.draw(selected == null ? SPlayerIcons.LAYOUT_GRID : selected.icon,
                x + side / 2, y, u(19), a(colors().primary(), 1, alpha));
        String subtitle = selected == null ? "选择组件，拖动调整布局" : switch (selected) {
            case INFO -> "拖动定位，四角等比缩放";
            case LYRICS -> "拖动边框调整歌词区域";
            case ISLAND -> "上下拖动，滚轮缩放";
            case WORLD_LYRICS -> "文字、位置与动效";
            case SPECTRUM -> "滚轮调整频谱高度";
        };
        workbench.heading(x + u(47), y, toggle.x - x - u(59), unit(), alpha,
                selected == null ? "HUD 工作室" : selected.title, subtitle, now);
        for (int i = 0; i < 3; i++)
            StudioDraw.circle(toggle.x - u(14), y + u((i - 1) * (5 + lift)), u(1.35 + .24 * lift),
                    a(colors().onSurfaceVariant(), .50 + .44 * lift, alpha));
        if (frame.panelDivider != null)
            StudioDraw.fill(frame.panelDivider, 0, a(colors().onSurface(), .085 * chrome.expansion(), alpha));
        double h = fold.hover.update(interactive && toggle.contains(mx, my) ? 1 : 0, now);
        StudioDraw.fill(toggle, 8, a(colors().onSurface(), .05 + .07 * h, alpha));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(toggle.x + toggle.width / 2, y);
            SkijaGfx.rotateZ((float) (180 * (1 - chrome.expansion())));
            SPlayerIcons.draw(SPlayerIcons.CHEVRON_UP, 0, 0, u(16 + h - fold.press.value(now) * 2),
                    a(colors().onSurfaceVariant(), 1, alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
    }
}

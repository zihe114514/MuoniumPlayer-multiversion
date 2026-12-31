package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.control.ChoiceMenuLayout;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.render.skija.SkijaShapes;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import java.awt.Color;
import java.util.Locale;

/**
 * 设置栏<b>浮层</b>的画法：下拉菜单与取色器。画在正文之后，压过所有行。
 *
 * <p>规格是 SPlayer 的 {@code SSelect} 菜单与 {@code SColor} 弹层：浮层底 {@code bg-surface-bright}
 * 带 {@code shadow-lg}，比它压着的面板亮一档，靠阴影区分。矩形来自 {@link StudioPopup}，与命中同一份。</p>
 */
final class StudioPopupPainter {

    private StudioPopupPainter() {
    }

    /** 画当前开着的浮层；没开就不画。 */
    static void paint(StudioEdit edit, StudioPanel.Layout layout, StudioTweens tweens,
                      double mouseX, double mouseY, float alpha, long now) {
        double appear = tweens.popup(edit.openChoice() != null ? edit.openChoice() : edit.openColor(), now);
        if (edit.openChoice() != null && layout.of(edit.openChoice()) != null) {
            menu(edit, layout, mouseX, mouseY, alpha * (float) appear, tweens, now);
        }
        if (edit.openColor() != null && layout.of(edit.openColor()) != null) {
            picker(edit, layout, tweens, mouseX, mouseY, alpha * (float) appear, now);
        }
    }

    /** 浮层底：一圈柔和阴影 + 实底 + 细描边。 */
    private static void surface(Rect box, double radiusCss, float alpha) {
        StudioDraw.shadow(box, radiusCss, alpha);
        StudioDraw.fill(box, radiusCss, StudioSkin.a(StudioSkin.colors().bright(), 1, alpha));
        StudioDraw.stroke(box, radiusCss, 1, StudioSkin.a(StudioSkin.colors().onSurface(), .08, alpha));
    }

    // ──────────────── 下拉菜单 ────────────────

    private static void menu(StudioEdit edit, StudioPanel.Layout layout, double mouseX, double mouseY,
                             float alpha, StudioTweens tweens, long now) {
        var entry = edit.openChoice();
        String[] choices = entry.getChoices();
        ChoiceMenuLayout menu = StudioPopup.menu(choices.length, layout.of(entry).control, layout.body);
        surface(new Rect(menu.x(), menu.y(), menu.width(), menu.height()), SettingsMetrics.RADIUS_XL, alpha);
        int hover = menu.itemAt(mouseX, mouseY);
        String current = entry.getValueText();
        CFontRenderer font = StudioSkin.font(SettingsMetrics.SMALL, false);
        for (int i = 0; i < choices.length; i++) {
            double rowY = menu.itemY(i), centerY = rowY + menu.rowHeight() * .5;
            boolean selected = choices[i].equals(current);
            double hot = tweens.option(i, i == hover, now);
            StudioDraw.fill(new Rect(menu.itemX(), rowY, menu.itemWidth(), menu.rowHeight()),
                    SettingsMetrics.RADIUS_MD, StudioSkin.a(StudioSkin.colors().primary(),
                            .10 * hot + (selected ? .085 : 0), alpha));
            StudioDraw.text(font, choices[i], menu.itemX() + StudioSkin.u(12 + 3 * hot),
                    centerY, menu.itemWidth() - StudioSkin.u(40),
                    StudioSkin.a(selected ? StudioSkin.colors().primary() : StudioSkin.colors().onSurface(), 1, alpha));
            if (selected && SPlayerIcons.has(SPlayerIcons.CHECK)) {
                SPlayerIcons.draw(SPlayerIcons.CHECK, menu.itemX() + menu.itemWidth() - StudioSkin.u(14),
                        centerY, StudioSkin.u(14),
                        StudioSkin.a(StudioSkin.colors().primary(), 1, alpha));
            }
        }
    }

    // ──────────────── 取色器 ────────────────

    private static void picker(StudioEdit edit, StudioPanel.Layout layout, StudioTweens tweens,
                               double mouseX, double mouseY, float alpha, long now) {
        var entry = edit.openColor();
        Rect anchor = layout.of(entry) == null ? null : layout.of(entry).control;
        StudioPopup.ColorPicker picker = StudioPopup.picker(entry,
                anchor != null ? anchor : fallbackAnchor(layout), layout.body);
        surface(picker.box, SettingsMetrics.RADIUS_LG, alpha);

        StudioColor color = edit.color();
        // ── SV 面板：底色是当前色相的纯色；横向叠白→当前色相，纵向叠透明→黑 ──
        double side = picker.sv.width;
        int hueRgb = color.pureHue();
        int opaque = (int) Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f);
        SkijaShapes.roundedRectGradient(picker.sv.x, picker.sv.y, side, side,
                StudioSkin.u(SettingsMetrics.RADIUS_MD),
                (opaque << 24) | 0xFFFFFF, (opaque << 24) | hueRgb, true);
        SkijaShapes.roundedRectGradient(picker.sv.x, picker.sv.y, side, side,
                StudioSkin.u(SettingsMetrics.RADIUS_MD),
                0x00000000, opaque << 24, false);

        // 指示圈：白边、带阴影的小圆，钉在 (饱和度, 1 − 明度)。
        double cx = picker.sv.x + side * color.saturation();
        double cy = picker.sv.y + side * (1 - color.brightness());
        double ring = StudioSkin.u(7);
        StudioDraw.circle(cx + StudioSkin.u(1), cy + StudioSkin.u(1), ring, StudioSkin.a(0x000000, .35, alpha));
        StudioDraw.circle(cx, cy, ring, StudioSkin.a(0xFFFFFF, 1, alpha));
        StudioDraw.circle(cx, cy, ring - StudioSkin.u(2), StudioSkin.a(color.rgb(), 1, alpha));

        // ── 色相条：24 段彩虹 + 白边圆钮 ──
        int segments = 24;
        double segW = picker.hue.width / segments;
        for (int i = 0; i < segments; i++) {
            int from = Color.HSBtoRGB(i / (float) segments, 1f, 1f);
            int to = Color.HSBtoRGB((i + 1) / (float) segments, 1f, 1f);
            SkijaShapes.roundedRectGradient(picker.hue.x + i * segW, picker.hue.y, segW + .5, picker.hue.height,
                    picker.hue.height * .5,
                    StudioSkin.a(from, 1, alpha), StudioSkin.a(to, 1, alpha), true);
        }
        double hx = picker.hue.x + picker.hue.width * color.hue();
        double hy = picker.hue.y + picker.hue.height * .5;
        StudioDraw.circle(hx, hy, StudioSkin.u(8), StudioSkin.a(0xFFFFFF, 1, alpha));
        StudioDraw.circle(hx, hy, StudioSkin.u(6), StudioSkin.a(hueRgb, 1, alpha));

        hexField(edit, picker, tweens, alpha, now);
    }

    /** 锚它的行被滚出视野时，取色器贴在正文右上角。 */
    private static Rect fallbackAnchor(StudioPanel.Layout layout) {
        Rect body = layout.body;
        double w = StudioSkin.u(StudioSkin.CONTROL_WIDTH), h = StudioSkin.u(SettingsMetrics.CONTROL_H);
        return new Rect(body.right() - StudioSkin.u(SettingsMetrics.ROW_PAD_X) - w, body.y, w, h);
    }

    // ──────────────── HEX 框 ────────────────

    /** {@code SInput}：34px 高、圆角、灰描边；聚焦时主色描边 + 光环。 */
    private static void hexField(StudioEdit edit, StudioPopup.ColorPicker picker, StudioTweens tweens,
                                 float alpha, long now) {
        StudioField field = edit.field();
        boolean editing = field != null && field.kind() == StudioField.Kind.HEX;
        double focus = tweens.focus().update(editing ? 1 : 0, now);
        Rect box = picker.hex;
        int border = StudioSkin.mix(StudioSkin.colors().onSurface(), StudioSkin.colors().primary(), focus);
        StudioDraw.fill(box, SettingsMetrics.RADIUS_LG,
                StudioSkin.a(StudioSkin.colors().onSurface(), .03 + .05 * focus, alpha));
        StudioDraw.stroke(box, SettingsMetrics.RADIUS_LG, 1, StudioSkin.a(border, .15 + .85 * focus, alpha));
        if (focus > .001) {
            StudioDraw.stroke(box, SettingsMetrics.RADIUS_LG + 2, 2,
                    StudioSkin.a(StudioSkin.colors().primary(), .20 * focus, alpha));
        }
        CFontRenderer font = StudioSkin.font(SettingsMetrics.SMALL, false);
        double centerY = box.y + box.height * .5;
        double textX = box.x + StudioSkin.u(10);
        double maxWidth = box.width - StudioSkin.u(20);
        if (!editing) {
            String hex = String.format(Locale.ROOT, "#%06X", edit.color().rgb());
            StudioDraw.text(font, hex, textX, centerY, maxWidth, StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
            return;
        }
        String before = field.beforeCursor();
        double beforeWidth = StudioSkin.width(font, before);
        StudioDraw.text(font, before, textX, centerY, maxWidth, StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
        StudioDraw.text(font, field.afterCursor(), textX + beforeWidth, centerY,
                Math.max(1, maxWidth - beforeWidth), StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
        if ((now / 530_000_000L) % 2 == 0) {
            double inkHeight = StudioSkin.u(SettingsMetrics.SMALL);
            SPlayerStyle.line(textX + beforeWidth, centerY - inkHeight * .55, textX + beforeWidth,
                    centerY + inkHeight * .55, Math.max(1, StudioSkin.u(1)),
                    StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
        }
    }
}

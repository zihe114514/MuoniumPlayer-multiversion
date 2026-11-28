package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * 设置栏正文的画法：一行一个设置项，标签 + 说明在左，控件在右。
 *
 * <p>排版是设置页那张卡的压缩版（同一个语汇：圆角、1px 内描边、主色控件）。取的矩形全部来自
 * {@link StudioPanel.Layout}，这里不自己算位置。</p>
 */
final class StudioRowPainter {

    private StudioRowPainter() {
    }

    static void paint(StudioPanel.Layout layout, double unit, double mouseX, double mouseY, float alpha) {
        for (StudioPanel.Row row : layout.rows) {
            boolean hover = row.interactive && row.box.contains(mouseX, mouseY);
            if (hover) {
                SPlayerStyle.fill(row.box.x, row.box.y, row.box.width, row.box.height, 8 * unit,
                        SPlayerStyle.a(SPlayerStyle.primary(), .06, alpha));
            }
            double rowAlpha = row.interactive ? alpha : alpha * .45f;
            HudItem.Rect label = row.label;
            double y = label.y + 9 * unit;
            SPlayerStyle.text(FontManager.pf14, row.entry.getLabel(), label.x, y + 8 * unit,
                    label.width, SPlayerStyle.a(SPlayerStyle.onSurface(), 1, (float) rowAlpha));
            if (row.descriptionLines > 0) {
                String desc = row.entry.description == null ? "" : row.entry.description;
                SPlayerStyle.text(FontManager.pf11, desc, label.x, y + 24 * unit, label.width,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .72, (float) rowAlpha));
            }
            control(row, unit, rowAlpha);
        }
    }

    private static void control(StudioPanel.Row row, double unit, double rowAlpha) {
        HudItem.Rect c = row.control;
        HudSettingsModel.Entry entry = row.entry;
        switch (entry.kind) {
            case TOGGLE -> {
                boolean on = entry.isOn();
                SPlayerStyle.fill(c.x, c.y, c.width, c.height, c.height * .5,
                        SPlayerStyle.a(on ? SPlayerStyle.primary() : SPlayerStyle.onSurface(),
                                on ? .95 : .14, (float) rowAlpha));
                double knob = c.height * .5 - 3 * unit;
                double knobX = on ? c.right() - 3 * unit - knob * 2 : 3 * unit;
                SPlayerStyle.fill(knobX, c.y + 3 * unit, knob * 2, knob * 2, knob,
                        SPlayerStyle.a(on ? SPlayerStyle.onPrimary() : SPlayerStyle.onSurface(),
                                on ? 1 : .55, (float) rowAlpha));
            }
            case SLIDER -> slider(row, unit, rowAlpha);
            default -> {
                // 下拉与动作：一枚胶囊，里面写当前值（动作没有值时写「执行」）。
                String text = entry.getValueText();
                if (text == null || text.isEmpty()) text = entry.kind == HudSettingsModel.Kind.ACTION ? "执行" : "—";
                SPlayerStyle.fill(c.x, c.y, c.width, c.height, c.height * .5,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .07, (float) rowAlpha));
                SPlayerStyle.textCentered(FontManager.pf12, text, c.x, c.y + c.height * .5, c.width,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .92, (float) rowAlpha));
            }
        }
    }

    /** 滑条：一条细轨 + 已填充段 + 圆钮。取值区间与钳制都在 {@code HudSetting} 那边，画法只按比例。 */
    private static void slider(StudioPanel.Row row, double unit, double rowAlpha) {
        if (row.entry.setting == null) return;
        HudItem.Rect c = row.control;
        double min = row.entry.setting.getMin(), max = row.entry.setting.getMax();
        double value = row.entry.setting.getValue();
        double t = max > min ? StudioGeometry.clamp((value - min) / (max - min), 0, 1) : 0;
        double trackH = 4 * unit;
        double trackY = c.y + c.height * .5 - trackH * .5;
        SPlayerStyle.fill(c.x, trackY, c.width, trackH, trackH * .5,
                SPlayerStyle.a(SPlayerStyle.onSurface(), .10, (float) rowAlpha));
        if (t > 0) {
            SPlayerStyle.fill(c.x, trackY, c.width * t, trackH, trackH * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), .85, (float) rowAlpha));
        }
        double knob = 5 * unit;
        SPlayerStyle.circle(c.x + c.width * t, c.y + c.height * .5, knob,
                SPlayerStyle.a(SPlayerStyle.primary(), 1, (float) rowAlpha));
    }

    /** 给排版与绘制共用的字体：标签与说明。 */
    static CFontRenderer labelFont() {
        return FontManager.pf14;
    }

    static CFontRenderer descriptionFont() {
        return FontManager.pf11;
    }
}

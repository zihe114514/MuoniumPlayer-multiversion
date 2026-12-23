package com.muoniumplayer.core.rendering.ui.control;

import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;

import static com.muoniumplayer.core.rendering.ui.control.UiShapes.*;
import static com.muoniumplayer.core.rendering.ui.theme.UiColors.*;

/**
 * 设置控件的无状态绘制。位置和尺寸已换算，unit 只缩放内部设计像素。
 * 宿主提供本帧色板、交互进度和最终透明度，保留各自的字体、光标和图标。
 */
public final class SettingsControlPaint {
    private SettingsControlPaint() {
    }

    public static void toggle(SettingsPalette p, double unit, float opacity,
                              double x, double y, double w, double h,
                              ToggleMotion motion, double highlight, double press) {
        double tint = motion.tint();
        fill(x, y, w, h, h * .5, alpha(mixOpaque(p.onSurface(), p.primary(), tint),
                .20 + .60 * tint + .06 * highlight, opacity));
        double diameter = SettingsMetrics.SWITCH_KNOB * unit;
        double inset = (h - diameter) * .5;
        double size = diameter + 4 * unit * press;
        double travel = w - size - 2 * inset;
        fill(x + inset + travel * motion.position(), y + inset, size, diameter, diameter * .5,
                alpha(0xFFFFFF, 1, opacity));
    }

    public static void track(SettingsPalette p, double unit, float opacity,
                             double x, double centerY, double width, double ratio, double hover) {
        double radius = 2 * unit, thumb = 7 * unit;
        double filled = width * ratio;
        fill(x, centerY - radius, width, 2 * radius, radius, alpha(p.onSurface(), .12, opacity));
        fill(x, centerY - radius, filled, 2 * radius, radius, alpha(p.primary(), 1, opacity));
        if (hover > .003) {
            circle(x + filled, centerY, thumb + 6 * unit * hover, alpha(p.primary(), .16 * hover, opacity));
        }
        circle(x + filled, centerY, thumb, alpha(p.primary(), 1, opacity));
    }

    public static void bubble(SettingsPalette p, double unit, float opacity,
                              double x, double y, double w, double h, double hover) {
        double r = SettingsMetrics.RADIUS_LG * unit;
        fill(x, y + 2 * unit, w, h, r, alpha(0, .12 * hover, opacity));
        fill(x, y, w, h, r, alpha(p.bright(), hover, opacity));
        stroke(x, y, w, h, r, unit, alpha(p.outlineVariant(), .30 * hover, opacity));
    }

    public static void numberField(SettingsPalette p, double unit, float opacity,
                                   double x, double y, double w, double h, double focus) {
        double r = SettingsMetrics.RADIUS_LG * unit;
        int border = mixOpaque(p.onSurface(), p.primary(), focus);
        fill(x, y, w, h, r, alpha(p.onSurface(), .03 + .05 * focus, opacity));
        stroke(x, y, w, h, r, unit, alpha(border, .15 + .85 * focus, opacity));
        ring(p, unit, opacity, x, y, w, h, focus, .20);
    }

    public static void dropdown(SettingsPalette p, double unit, float opacity,
                                double x, double y, double w, double h, double hover, double open) {
        double r = SettingsMetrics.RADIUS_LG * unit;
        int bg = mixOpaque(p.field(), p.onSurface(), .10 * hover + .08 * open);
        int border = mixOpaque(p.onSurface(), p.primary(), open);
        fill(x, y, w, h, r, alpha(bg, 1, opacity));
        stroke(x, y, w, h, r, unit, alpha(border, .20 + .30 * hover + .50 * open, opacity));
        ring(p, unit, opacity, x, y, w, h, open, .25);
    }

    private static void ring(SettingsPalette p, double unit, float opacity,
                             double x, double y, double w, double h, double progress, double strength) {
        if (progress > .001) {
            stroke(x, y, w, h, (SettingsMetrics.RADIUS_LG + 2) * unit, 2 * unit,
                    alpha(p.primary(), strength * progress, opacity));
        }
    }

    public static void swatch(SettingsPalette p, double unit, float opacity,
                              double x, double y, double w, double h, int rgb, boolean editing) {
        double r = SettingsMetrics.RADIUS_LG * unit;
        fill(x, y, w, h, r, alpha(p.field(), 1, opacity));
        stroke(x, y, w, h, r, unit, editing ? alpha(p.primary(), 1, opacity) : alpha(p.onSurface(), .20, opacity));
        double side = 20 * unit, left = x + 8 * unit, top = y + (h - side) * .5;
        fill(left, top, side, side, 4 * unit, alpha(rgb, 1, opacity));
        stroke(left, top, side, side, 4 * unit, unit, alpha(p.outlineVariant(), 1, opacity));
    }

    public static void button(SettingsPalette p, double unit, float opacity,
                              double x, double y, double w, double h, double hover) {
        fill(x, y, w, h, SettingsMetrics.RADIUS_LG * unit, alpha(p.primary(), .16 + .06 * hover, opacity));
    }
}

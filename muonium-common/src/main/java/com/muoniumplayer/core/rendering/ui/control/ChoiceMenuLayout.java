package com.muoniumplayer.core.rendering.ui.control;

import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;

/** 下拉菜单的绘制和点击共用同一组半开区间。左右对齐由页面负责。 */
public record ChoiceMenuLayout(double x, double y, double width, double height,
                               double pad, double rowHeight, int count) {
    public enum Overflow { ALIGN_TOP, KEEP_VISIBLE }

    public static ChoiceMenuLayout place(double unit, int count, double x, double width,
                                         double anchorTop, double anchorBottom, double top, double bottom,
                                         Overflow overflow) {
        double pad = SettingsMetrics.MENU_PAD * unit, row = SettingsMetrics.MENU_ROW * unit;
        double height = 2 * pad + count * row;
        double below = anchorBottom + 4 * unit;
        double above = anchorTop - 4 * unit - height;
        double y = below + height <= bottom ? below : above >= top ? above
                : overflow == Overflow.ALIGN_TOP ? top : Math.max(top, Math.min(below, bottom - height));
        return new ChoiceMenuLayout(x, Math.max(top, y), width, height, pad, row, count);
    }

    public double itemX() {
        return x + pad;
    }

    public double itemWidth() {
        return width - 2 * pad;
    }

    public double itemY(int index) {
        return y + pad + index * rowHeight;
    }

    public int itemAt(double px, double py) {
        if (px < itemX() || px >= itemX() + itemWidth()) return -1;
        for (int i = 0; i < count; i++) {
            if (py >= itemY(i) && py < itemY(i + 1)) return i;
        }
        return -1;
    }
}

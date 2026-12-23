package com.muoniumplayer.core.rendering.ui.control;

import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;

/** 取色器优先放在锚点上方。面板、色相条和 HEX 框的坐标同时供绘制与命中使用。 */
public final class ColorPickerLayout {
    public final double x, y, w, h;
    public final double svX, svY, svSize;
    public final double hueX, hueY, hueW, hueH;
    public final double hexX, hexY, hexW, hexH;
    private final double hueSlop;

    public record Anchor(double right, double top, double bottom) {}

    /** 锚点已滚出视野时从容器中线开始排布。 */
    public ColorPickerLayout(double unit, Anchor anchor, double left, double top, double right, double bottom) {
        double pad = 10 * unit, gap = 10 * unit, offset = 8 * unit;
        w = 176 * unit;
        svSize = w - 2 * pad;
        hueH = 12 * unit;
        hexH = SettingsMetrics.CONTROL_H * unit;
        h = pad + svSize + gap + hueH + gap + hexH + pad;
        double desiredX = anchor == null ? (left + right) * .5 : anchor.right() - w;
        x = Math.max(left, Math.min(desiredX, right - w));
        double preferred = (top + bottom) * .5;
        if (anchor != null) {
            double above = anchor.top() - h - offset, below = anchor.bottom() + offset;
            preferred = above >= top ? above : below + h <= bottom ? below : top;
        }
        y = Math.max(top, Math.min(preferred, bottom - h));
        svX = hueX = hexX = x + pad;
        svY = y + pad;
        hueY = svY + svSize + gap;
        hueW = hexW = svSize;
        hexY = hueY + hueH + gap;
        hueSlop = 6 * unit;
    }

    public boolean inSv(double px, double py) {
        return inside(px, py, svX, svY, svSize, svSize);
    }

    public boolean inHue(double px, double py) {
        return inside(px, py, hueX - hueSlop, hueY - hueSlop, hueW + 2 * hueSlop, hueH + 2 * hueSlop);
    }

    public boolean inHex(double px, double py) {
        return inside(px, py, hexX, hexY, hexW, hexH);
    }

    public boolean anywhere(double px, double py) {
        return inside(px, py, x, y, w, h);
    }

    private static boolean inside(double px, double py, double x, double y, double width, double height) {
        return px >= x && px < x + width && py >= y && py < y + height;
    }
}

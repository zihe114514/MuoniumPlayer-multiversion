package com.muoniumplayer.core.rendering.ui.control;

/** 每个按钮持有自己的图文布局。坐标相对按钮左上角，宽度变化时重新计算裁剪。 */
public final class ButtonContent {
    private double iconCenter, textLeft, textLimit;

    public void layout(double width, double iconWidth, double gap, double textWidth, double minimumLeft) {
        double prefix = iconWidth + gap;
        double left = Math.max(minimumLeft, (width - prefix - textWidth) * .5);
        iconCenter = left + iconWidth * .5;
        textLeft = left + prefix;
        textLimit = textWidth > width - textLeft ? Math.max(0, width - textLeft) : -1;
    }

    public double iconCenter() {
        return iconCenter;
    }

    public double textLeft() {
        return textLeft;
    }

    /** -1 表示无需裁剪，0 表示图标已经占满按钮。 */
    public double textLimit() {
        return textLimit;
    }
}

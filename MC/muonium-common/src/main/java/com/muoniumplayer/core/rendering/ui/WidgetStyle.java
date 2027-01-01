package com.muoniumplayer.core.rendering.ui;

import com.muoniumplayer.core.rendering.font.CFontRenderer;

/** Values are sampled when painting. Implementations must not retain the current screen or a font. */
public interface WidgetStyle {
    record Bounds(double left, double top, double right, double bottom) {}

    long frameNanos();
    Bounds tooltipBounds();
    int border();
    int background();
    int primaryText();
    int secondaryText();
    String fitTitle(CFontRenderer font, String text, double width);
    void textCentered(CFontRenderer font, String text, double x, double centerY, double width, int color);
}

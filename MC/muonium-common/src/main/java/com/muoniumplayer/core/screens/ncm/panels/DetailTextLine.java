package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.render.skija.SkijaClip;

/** 详情页一行文字。静止时省略，悬停读全文时只移动文字，旁边的图标不跟着动。 */
final class DetailTextLine {
    private static final java.util.regex.Pattern SPACE = java.util.regex.Pattern.compile("[\\s\\p{Zl}\\p{Zp}\\u0085]+");
    private String source, line = "", preview;
    private CFontRenderer measuredFont;
    private long revision, hoveredAt;
    private double budget, length, measuredScale;

    static String singleLine(String value) {
        return value == null ? "" : SPACE.matcher(value).replaceAll(" ").strip();
    }

    static double offset(double overflow, double elapsedMs) {
        if (overflow <= 0 || elapsedMs <= 550) return 0;
        double seconds = (elapsedMs - 550) / 1000;
        return Math.min(overflow, 30 * (seconds - .18 * (1 - Math.exp(-seconds / .18))));
    }

    double draw(CFontRenderer font, String raw, double x, double centerY, double width, double height,
                double scale, int color, double mouseX, double mouseY) {
        if (width <= 0 || height <= 0 || scale <= 0 || (color >>> 24) == 0) return 0;
        double available = width / scale;
        if (font != measuredFont || revision != font.metricsRevision() || budget != available || measuredScale != scale
                || !java.util.Objects.equals(source, raw)) {
            if (!java.util.Objects.equals(source, raw)) line = singleLine(raw);
            source = raw;
            measuredFont = font;
            revision = font.metricsRevision();
            budget = available;
            measuredScale = scale;
            preview = SPlayerStyle.fitTitle(font, line, budget);
            length = font.getStringWidthD(line) * scale;
            hoveredAt = 0;
        }
        double top = centerY - height * .5;
        boolean hover = length > width && mouseX >= x && mouseX < x + width
                && mouseY >= top && mouseY < top + height;
        long now = SPlayerStyle.frameNanos();
        if (!hover) hoveredAt = 0;
        else if (hoveredAt == 0) hoveredAt = now;
        double shift = hover ? offset(length - width, (now - hoveredAt) / 1e6) : 0;
        if (shift == 0) {
            return SPlayerStyle.textScaled(font, preview, x, centerY, width, color, scale);
        }
        SkijaClip.scissorBegin(x, top, width, height);
        try {
            SPlayerStyle.textScaled(font, line, x - shift, centerY, 0, color, scale);
        } finally {
            SkijaClip.scissorEnd();
        }
        return font.getStringWidthD(preview) * scale;
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;

/** 歌单表单自适应布局。错误换行缓存跟随表单，文字、宽度或字体度量变化时失效。 */
final class PlaylistFormLayout {
    static final double INSET = 24.0;
    private static final double FOOTER_H = 94.0;
    private static final double BUTTON_GAP = 12.0;
    private String[] errorLines = new String[0];
    private String wrappedError = "";
    private double wrappedErrorWidth = -1;
    private CFontRenderer wrappedErrorFont;
    private long wrappedErrorMetrics = -1;
    private long errorLayoutRevision;
    long revision() { return errorLayoutRevision; }
    String[] lines() { return errorLines; }

    double errorDetailsHeight(String reason, double formWidth) {
        double width = Math.max(1, formWidth - INSET * 2);
        CFontRenderer caption = NcmExpressive.captionFont();
        long metrics = caption == null ? -1 : caption.metricsRevision();
        if (!reason.equals(wrappedError) || Math.abs(width - wrappedErrorWidth) >= .5
                || caption != wrappedErrorFont || metrics != wrappedErrorMetrics) {
            wrappedError = reason;
            wrappedErrorWidth = width;
            wrappedErrorFont = caption;
            wrappedErrorMetrics = metrics;
            java.util.List<String> lines = new java.util.ArrayList<>();
            if (!reason.isEmpty() && caption != null
                    && (reason.indexOf('\n') >= 0 || reason.indexOf('\r') >= 0
                    || caption.getStringWidthD(reason) > width - 44)) {
                for (String paragraph : reason.split("\\R", -1)) {
                    java.util.Collections.addAll(lines, NcmExpressive.wrap(caption, paragraph, width));
                }
            }
            errorLines = lines.toArray(new String[0]);
            errorLayoutRevision++;
        }
        return errorLines.length == 0 ? 0 : errorLines.length * errorLineHeight() + 8;
    }

    static double errorLineHeight() {
        CFontRenderer caption = NcmExpressive.captionFont();
        return (caption == null ? 12.5 : caption.getFontHeight()) + 8;
    }

    static double footerHeight(Panel dialog) {
        return dialog.getWidth() < 360 ? FOOTER_H + 62 : FOOTER_H;
    }

    static double cancelWidth(Panel footer) {
        if (footer.getWidth() < 360) return Math.max(1, footer.getWidth() - INSET * 2);
        return Math.min(154, Math.max(1, (footer.getWidth() - INSET * 2 - BUTTON_GAP) * .38));
    }

    static double confirmWidth(Panel footer) {
        if (footer.getWidth() < 360) return Math.max(1, footer.getWidth() - INSET * 2);
        return Math.min(214, Math.max(1, (footer.getWidth() - INSET * 2 - BUTTON_GAP) * .50));
    }
}

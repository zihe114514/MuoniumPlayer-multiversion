package com.muoniumplayer.core.screens.ncm;

/** 说明区吸收高度变化，按钮不跟随反馈或滚动改变位置。 */
record UpdateNoticeLayout(double inner, double pad, double height, double heading, double versions,
                          double top, double viewport, double footer, boolean forced, boolean stacked) {
    static final double LINE = 25;
    static final double NOTES_PADDING = 16;

    static double width(double host) {
        return Math.max(1, Math.min(636, host - 32));
    }

    static double inset(double width) {
        return width < 460 ? 15 : 24;
    }

    static UpdateNoticeLayout fit(double width, double hostHeight, int lines, boolean failed, boolean forced) {
        double pad = inset(width);
        double inner = Math.max(1, width - 2 * pad);
        double available = Math.max(1, hostHeight - 28);
        boolean compact = available < 395 || width < 460;
        boolean stack = !forced && inner < 292;
        double heading = compact ? 56 : 82;
        double versions = failed ? 0 : compact ? 50 : 84;
        double top = heading + versions + (failed ? 0 : compact ? 33 : 46);
        double footer = (compact ? 86 : 99) + (stack ? 44 : 0);
        if (available - top - footer < 45 && !failed) {
            top -= versions;
            versions = 0;
        }
        double viewport = Math.max(1, Math.min(available - top - footer,
                NOTES_PADDING + LINE * Math.max(1, Math.min(lines, 9))));
        return new UpdateNoticeLayout(inner, pad, top + viewport + footer, heading, versions,
                top, viewport, footer, forced, stack);
    }

    boolean iconOnly() { return inner < 415; }
    double copyWidth() { return iconOnly() ? 38 : 119; }
    double buttonTop() { return footer - (stacked ? 44 : 0) - (footer >= 99 && !stacked ? 58 : 51); }
    double actionWidth() {
        return stacked ? inner - copyWidth() - 8 : Math.min(116, (inner - copyWidth() - 16) / 2);
    }
    double primaryWidth() {
        if (stacked) return inner;
        if (forced) return Math.min(176, inner - copyWidth() - 8);
        return Math.min(150, inner - copyWidth() - 16 - actionWidth());
    }
    double primaryX() { return inner - primaryWidth(); }
    double secondaryX() { return stacked ? copyWidth() + 8 : primaryX() - 8 - actionWidth(); }
}

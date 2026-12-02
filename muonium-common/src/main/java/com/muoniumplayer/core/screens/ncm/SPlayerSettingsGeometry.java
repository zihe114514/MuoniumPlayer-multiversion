package com.muoniumplayer.core.screens.ncm;

final class SPlayerSettingsGeometry {
    static final double DESIGN_WIDTH = 1100;
    static final double DESIGN_HEIGHT = 690;
    static final double SIDEBAR = 252;
    static final double PAD = 20;
    static final double MENU_ROW = 40;
    static final double MENU_GAP = 3;
    static final double CONTENT_X = 36;
    static final double CONTENT_TOP = 28;
    static final double ROW_GAP = 2;
    static final double RADIUS_MD = 6;
    static final double RADIUS_LG = 8;
    static final double RADIUS_XL = 20;
    static final double TITLE_CENTER_Y = 38.5;
    static final double SUBTITLE_CENTER_Y = 66.5;
    static final double TITLE_HIT_HEIGHT = 84;
    static final double SEARCH_TOP = 96;
    static final double SEARCH_HEIGHT = 34;
    static final double MENU_TOP = 149;
    static final double MENU_BOTTOM_RESERVE = 64;

    static double unit(double hostWidth) {
        double css = hostWidth / SPlayerStyle.UNIT;
        return SPlayerStyle.UNIT * Math.min(1.0, Math.max(.35, (css - 40) / DESIGN_WIDTH));
    }

    static double dialogWidth(double hostWidth) {
        return Math.max(1, Math.min(DESIGN_WIDTH * unit(hostWidth), hostWidth * .86));
    }

    private SPlayerSettingsGeometry() {}
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;

/** 全局设置的设计像素。缩放、裁剪、滚动定位和命中使用同一把尺。 */
final class SPlayerSettingsGeometry {
    static final double DESIGN_WIDTH = 1120;
    static final double DESIGN_HEIGHT = 660;
    static final double SIDEBAR = 236;
    static final double PAD = 14;
    static final double MENU_ROW = 42;
    static final double MENU_GAP = 1;
    static final double MENU_GROUP = 19;
    static final double CONTENT_X = 24;
    static final double CONTENT_TOP = 112;
    static final double CONTENT_BOTTOM = 16;
    static final double SWITCH_H = 24;
    static final double CONTROL_WIDTH = 200;
    static final double TITLE_CENTER_Y = 32;
    static final double TITLE_HIT_HEIGHT = 61;
    static final double SEARCH_TOP = 62;
    static final double SEARCH_HEIGHT = SettingsMetrics.CONTROL_H;
    static final double MENU_TOP = 104;
    static final double MENU_BOTTOM_RESERVE = 42;

    static double unit(double hostWidth) {
        return Math.max(.01, Math.min(SPlayerStyle.UNIT, hostWidth * .91 / DESIGN_WIDTH));
    }

    static double dialogWidth(double hostWidth) {
        return Math.max(1, DESIGN_WIDTH * unit(hostWidth));
    }

    static double dialogHeight(double hostHeight, double unit) {
        return Math.max(1, Math.min(DESIGN_HEIGHT * unit, hostHeight * .87));
    }

    static double menuHeight(double available, int categories, int groups) {
        double free = available - groups * MENU_GROUP - (categories + groups - 1) * MENU_GAP;
        return Math.max(30, Math.min(MENU_ROW, (free - 1) / Math.max(1, categories)));
    }

    static double sectionHeight() {
        return 36;
    }

    static double contentWidth(double dialogWidth) {
        return Math.max(1, dialogWidth - SIDEBAR - CONTENT_X * 2);
    }

    static double rowHeight(double labelHeight, double controlHeight, double pad) {
        return Math.max(labelHeight, controlHeight) + pad * 2;
    }

    private SPlayerSettingsGeometry() {}
}

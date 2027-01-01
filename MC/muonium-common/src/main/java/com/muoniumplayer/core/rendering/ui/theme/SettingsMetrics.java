package com.muoniumplayer.core.rendering.ui.theme;

/** 两个设置界面共用的设计像素。绘制和命中在各自宿主内只换算一次。 */
public final class SettingsMetrics {
    private SettingsMetrics() {
    }

    public static final double RADIUS_MD = 6, RADIUS_LG = 8, RADIUS_XL = 12;
    public static final double ROW_RADIUS = RADIUS_XL;
    public static final double ROW_PAD_X = 16, ROW_PAD_Y = 14, ROW_GAP = 10;
    public static final double SECTION_GAP = 32, SECTION_TITLE_LINE = 30, SECTION_TITLE_GAP = 12;

    public static final double TITLE = 24, SECTION = 18, BODY = 16, SMALL = 14, TINY = 12;
    public static final double BODY_LINE = 24, SMALL_LINE = 20;

    public static final double SWITCH_W = 40, SWITCH_KNOB = 16;
    public static final double CONTROL_H = 34;
    public static final double FIELD_W = 72, FIELD_GAP = 8;
    public static final double MENU_ROW = 34, MENU_PAD = 4;
    public static final double BUTTON_H = 32, BUTTON_PAD_X = 10;
}

package com.muoniumplayer.core.rendering.ui.control;

import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;

/** 线性滑条。外层确定拖动捕获与提交时机，轨道至少保留一个布局单位。 */
public final class SliderScale {
    private SliderScale() {
    }

    public static double trackWidth(double width, double unit) {
        return Math.max(1, width - SettingsMetrics.FIELD_W * unit - SettingsMetrics.FIELD_GAP * unit);
    }

    public static double ratio(double value, double min, double max) {
        return max > min ? Math.max(0, Math.min(1, (value - min) / (max - min))) : 0;
    }

    public static float valueAt(double x, double left, double width, float min, float max) {
        if (max <= min || width <= 0) return min;
        float t = (float) ratio(x - left, 0, width);
        return min + (max - min) * t;
    }
}

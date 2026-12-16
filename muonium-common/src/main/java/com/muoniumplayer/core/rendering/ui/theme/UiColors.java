package com.muoniumplayer.core.rendering.ui.theme;

public final class UiColors {
    private UiColors() {
    }

    /** 忽略输入透明度，按比例混合 RGB，返回不透明 ARGB。 */
    public static int mixOpaque(int from, int to, double amount) {
        double t = Math.max(0, Math.min(1, amount));
        int r = (int) Math.round(((from >>> 16) & 255) * (1 - t) + ((to >>> 16) & 255) * t);
        int g = (int) Math.round(((from >>> 8) & 255) * (1 - t) + ((to >>> 8) & 255) * t);
        int b = (int) Math.round((from & 255) * (1 - t) + (to & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public static int alpha(int rgb, double alpha, float widgetAlpha) {
        double value = Math.max(0.0, Math.min(1.0, alpha * widgetAlpha));
        return ((int) Math.round(value * 255.0) << 24) | (rgb & 0xFFFFFF);
    }
}

package com.muoniumplayer.core.rendering.ui.theme;

/** RGB 通道按比例混合。忽略两端的透明度，返回不透明 ARGB。 */
public final class UiColors {
    private UiColors() {
    }

    public static int mixOpaque(int from, int to, double amount) {
        double t = Math.max(0, Math.min(1, amount));
        int r = (int) Math.round(((from >>> 16) & 255) * (1 - t) + ((to >>> 16) & 255) * t);
        int g = (int) Math.round(((from >>> 8) & 255) * (1 - t) + ((to >>> 8) & 255) * t);
        int b = (int) Math.round((from & 255) * (1 - t) + (to & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}

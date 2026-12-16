package com.muoniumplayer.core.rendering.ui.control;

import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

/** 使用布局坐标和已合成的 ARGB，不做页面缩放。 */
public final class UiShapes {
    private UiShapes() {
    }

    public static void fill(double x, double y, double width, double height, double radius, int argb) {
        if ((argb >>> 24) == 0 || width <= 0 || height <= 0) return;
        SkijaShapes.roundedRect(x, y, width, height, Math.min(radius, Math.min(width, height) * .5), argb);
    }

    /**
     * 1 像素级细描边，外沿与矩形边界齐平（CSS {@code border} 的口径：描边画在盒子里面）。
     */
    public static void stroke(double x, double y, double width, double height, double radius,
                              double thickness, int argb) {
        if ((argb >>> 24) == 0 || width <= 0 || height <= 0 || SkijaClip.recording()) return;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return;
        double half = thickness * .5;
        double r = Math.max(0.0, Math.min(radius, Math.min(width, height) * .5) - half);
        RRect rect = RRect.makeXYWH((float) (x + half), (float) (y + half),
                (float) (width - thickness), (float) (height - thickness), (float) r);
        canvas.drawRRect(rect, SkijaGfx.stroke(argb, thickness));
    }

    public static void circle(double centerX, double centerY, double radius, int argb) {
        if ((argb >>> 24) == 0 || radius <= 0) return;
        SkijaShapes.roundedRect(centerX - radius, centerY - radius, radius * 2, radius * 2, radius, argb);
    }
}

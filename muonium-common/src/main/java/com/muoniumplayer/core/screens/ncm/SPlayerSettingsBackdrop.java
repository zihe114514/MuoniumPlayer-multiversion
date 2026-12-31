package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.motion.MotionCurve;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.render.skija.SkijaShapes;

/** 面板外的遮罩与软阴影。只保留转场的数值，不缓存背景、纹理或画布。 */
final class SPlayerSettingsBackdrop {
    private double overlay, from;
    private long stamp;
    private boolean started, wasClosing;

    private double sample(boolean closing, long now) {
        if (!started || closing != wasClosing) {
            started = true;
            wasClosing = closing;
            stamp = now;
            from = overlay;
        }
        double ms = closing ? SettingsMotion.OVERLAY_OUT_MS : SettingsMotion.OVERLAY_IN_MS;
        MotionCurve curve = closing ? SettingsMotion.EASE_IN : SettingsMotion.EASE_OUT;
        double t = Math.max(0, Math.min(1, (now - stamp) / (ms * 1_000_000.0)));
        overlay = from + ((closing ? 0 : 1) - from) * curve.at(t);
        return overlay;
    }

    void paint(AbstractWidget<?> host, AbstractWidget<?> dialog, double unit, double scale,
               double progress, boolean closing, long now) {
        float opacity = host.getAlpha();
        int mask = SPlayerStyle.a(0, .40 * sample(closing, now), opacity);
        double w = dialog.getWidth() * scale, h = dialog.getHeight() * scale;
        double x = dialog.getX() + (dialog.getWidth() - w) * .5;
        double y = dialog.getY() + (dialog.getHeight() - h) * .5;
        double radius = unit * SettingsMetrics.RADIUS_XL * scale;
        if ((mask >>> 24) != 0) {
            double left = host.getX(), top = host.getY();
            double right = left + host.getWidth(), bottom = top + host.getHeight();
            // 开合过程中背景透过面板可见。完全展开后只需覆盖外围，圆角处留足遮罩。
            if (progress < 1 || opacity < 1 || h <= 2 * radius) {
                SkijaShapes.rect(left, top, right, bottom, mask);
            } else {
                double a = y + radius, b = y + h - radius;
                SkijaShapes.rect(left, top, right, a, mask);
                SkijaShapes.rect(left, b, right, bottom, mask);
                SkijaShapes.rect(left, a, x, b, mask);
                SkijaShapes.rect(x + w, a, right, b, mask);
            }
        }
        shadow(x, y, w, h, radius, unit, progress, opacity);
    }

    static void shadow(double x, double y, double w, double h, double radius,
                       double unit, double progress, float opacity) {
        if (progress <= .001) return;
        // 同心圆角轮廓的覆盖率向外衰减，避免整块底板上重复计算大半径模糊。
        double step = unit * 3.5;
        for (int i = 0; i < 12; i++) {
            double spread = (i + 1) * step;
            double falloff = 1 - i / 12.0;
            SPlayerStyle.stroke(x - spread, y - spread, w + 2 * spread, h + 2 * spread,
                    radius + spread, step, SPlayerStyle.a(0, .22 * falloff * falloff * progress, opacity));
        }
    }
}

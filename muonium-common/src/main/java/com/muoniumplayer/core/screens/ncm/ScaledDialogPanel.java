package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.render.skija.SkijaGfx;

/** 搜索、播放速度、输出信息共用的弹窗坐标系。遮罩固定在宿主，正文和指针使用同一帧的缩放。 */
abstract class ScaledDialogPanel extends NCMPanel {
    private double centerX, centerY, halfWidth, halfHeight;
    private double scale = 1;
    private boolean visible;

    protected int backdropColor(float opacity) {
        return SPlayerStyle.a(0, .40, opacity);
    }

    protected final void drawFrame(double mouseX, double mouseY, int wheel,
                                   double left, double top, double width, double height,
                                   double zoom, float opacity, float scrim) {
        if (scrim > .003f) {
            SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), 0, backdropColor(scrim));
        }
        visible = opacity > .003f;
        if (!visible) return;
        halfWidth = width * .5;
        halfHeight = height * .5;
        centerX = getX() + left + halfWidth;
        centerY = getY() + top + halfHeight;
        scale = zoom;
        int delta = isDismissing() ? 0 : wheel;
        if (scale == 1) {
            super.renderWidget(mouseX, mouseY, delta);
            return;
        }
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(centerX, centerY);
            SkijaGfx.scale(scale, scale);
            SkijaGfx.translate(-centerX, -centerY);
            super.renderWidget(unscale(mouseX, centerX, scale), unscale(mouseY, centerY, scale), delta);
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    static double unscale(double coordinate, double center, double scale) {
        return center + (coordinate - center) / scale;
    }

    @Override
    public final void onMouseClickReceived(double x, double y, int button) {
        if (isDismissing() || !visible || isHidden()) return;
        double px = unscale(x, centerX, scale);
        double py = unscale(y, centerY, scale);
        if (Math.abs(px - centerX) > halfWidth || Math.abs(py - centerY) > halfHeight) {
            if (button == 0) requestClose();
            return;
        }
        clickDialog(px, py, button);
    }

    protected void clickDialog(double x, double y, int button) {
        super.onMouseClickReceived(x, y, button);
    }

    public abstract void requestClose();
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;

/** 同一次采样给绘制矩阵、鼠标与手势，两个轴各自按实际分辨率换算。 */
record PlayerCoordinates(double xScale, double yScale, double mouseX, double mouseY) {
    static PlayerCoordinates inLayout(int x, int y) {
        double xScale = WindowAdaptiveScale.inputScaleX();
        double yScale = WindowAdaptiveScale.inputScaleY();
        return at(x, y, xScale, yScale);
    }

    static PlayerCoordinates at(int x, int y, double sx, double sy) {
        return new PlayerCoordinates(sx, sy, x / sx, y / sy);
    }

    static PlayerCoordinates forEvent(int x, int y) {
        RenderSystem.refreshResolution();
        WindowAdaptiveScale.begin();
        try {
            return inLayout(x, y);
        } finally {
            WindowAdaptiveScale.end();
        }
    }
}

package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * 工作室界面层的几个共用画法：一行字、一枚实心块、一枚细描边、一圈柔和阴影。
 *
 * <p>都落在 {@link SPlayerStyle} 上（同一个 Skija 画布、同一套「描边画在盒子里面」的口径），
 * 这里只是把「设计像素 × 缩放」和「配色 + 透明度」两步包起来，让各个画法类少写几行重复的换算。</p>
 */
final class StudioDraw {

    private StudioDraw() {
    }

    /** 左对齐、垂直居中地画一行字；超宽截断。 */
    static void text(CFontRenderer font, String text, double x, double centerY, double maxWidth, int argb) {
        SPlayerStyle.text(font, text, x, centerY, maxWidth, argb);
    }

    /** 在一段宽度里水平居中、垂直居中地画一行字。 */
    static void centered(CFontRenderer font, String text, double x, double centerY, double width, int argb) {
        SPlayerStyle.textCentered(font, text, x, centerY, width, argb);
    }

    /** 实心圆角块。 */
    static void fill(HudItem.Rect r, double radiusCss, int argb) {
        SPlayerStyle.fill(r.x, r.y, r.width, r.height, StudioSkin.u(radiusCss), argb);
    }

    /** 细描边：外沿与矩形边界齐平（CSS border 的口径）。 */
    static void stroke(HudItem.Rect r, double radiusCss, double thicknessCss, int argb) {
        SPlayerStyle.stroke(r.x, r.y, r.width, r.height, StudioSkin.u(radiusCss), StudioSkin.u(thicknessCss), argb);
    }

    /** 圆。 */
    static void circle(double centerX, double centerY, double radius, int argb) {
        SPlayerStyle.circle(centerX, centerY, radius, argb);
    }

    /** 一圈柔和阴影，画在给定盒子的下面；调用方紧接着画盒子本身。 */
    static void shadow(HudItem.Rect r, double radiusCss, float alpha) {
        SPlayerStyle.shadowLg(r.x, r.y, r.width, r.height, StudioSkin.u(radiusCss), alpha);
    }

    /**
     * 一枚下箭头（chevron，两段圆头线段），绕 {@code (cx, cy)} 转 {@code angle} 弧度。
     * 图标表里取不到时用它顶上；下拉触发器上的箭头也走这里，好跟着补间旋转。
     */
    static void chevron(double cx, double cy, double halfWidth, double angle, int argb) {
        double c = Math.cos(angle), s = Math.sin(angle);
        double[][] points = {{-halfWidth, -halfWidth * .5}, {0, halfWidth * .5}, {halfWidth, -halfWidth * .5}};
        for (int i = 0; i < 2; i++) {
            double ax = cx + points[i][0] * c - points[i][1] * s;
            double ay = cy + points[i][0] * s + points[i][1] * c;
            double bx = cx + points[i + 1][0] * c - points[i + 1][1] * s;
            double by = cy + points[i + 1][0] * s + points[i + 1][1] * c;
            SPlayerStyle.line(ax, ay, bx, by, Math.max(1, StudioSkin.u(1.5)), argb);
        }
    }
}

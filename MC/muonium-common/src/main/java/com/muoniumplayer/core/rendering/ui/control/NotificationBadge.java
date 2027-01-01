package com.muoniumplayer.core.rendering.ui.control;

import com.muoniumplayer.core.rendering.ui.theme.UiColors;

/** 未读提示点。按钮可传入外圈宽度，菜单行只画实心点。 */
public final class NotificationBadge {
    private NotificationBadge() {
    }

    public static void draw(double cx, double cy, double radius, float progress, float opacity,
                            double rim, int background) {
        if (progress <= 0 || opacity <= 0) return;
        float alpha = progress * opacity;
        if (rim > 0) {
            UiShapes.circle(cx, cy, radius * progress + rim, UiColors.alpha(background, 1, alpha));
        }
        UiShapes.circle(cx, cy, radius * progress, UiColors.alpha(0xE05B66, 1, alpha));
    }
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/** 音源与账号入口共用的底板。仅收紧底色，不移动头像和点击区域。 */
final class HeaderPill {
    private HeaderPill() {}

    static void draw(double x, double y, double w, double h, int brand, float alpha, WidgetFeedback.Pulse pulse) {
        double inset = SPlayerStyle.px(1.6) * pulse.press();
        int tint = SPlayerStyle.mix(SPlayerStyle.onSurface(), brand, .45 + .35 * pulse.hover());
        SPlayerStyle.fill(x + inset, y + inset, w - 2 * inset, h - 2 * inset, h * .5 - inset,
                SPlayerStyle.a(tint, .065 + .075 * pulse.hover() + .10 * pulse.press(), alpha));
        if (pulse.hover() > 0) {
            SPlayerStyle.stroke(x, y, w, h, h * .5, SPlayerStyle.px(1),
                    SPlayerStyle.a(tint, .26 * pulse.hover(), alpha));
        }
    }
}

package com.muoniumplayer.party.ui;

import com.muoniumplayer.core.rendering.ui.motion.ExponentialFollow;
import com.muoniumplayer.core.screens.ncm.controls.SheetButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;

/** 一起听各页共用的动态色与动效。颜色逐帧读取，切换主题无需重建页面。 */
final class PartyStyle {
    private PartyStyle() {}

    static final int ERROR_COLOR = 0xF1767D;
    static final int STYLE_PLAIN = 0;
    static final int STYLE_PRIMARY = 1;
    static final int STYLE_DANGER = 2;
    static final int STYLE_ROW = 3;
    static final int STYLE_ROW_DANGER = 4;
    static final int STYLE_ROW_PRIMARY = 5;
    static final int STYLE_GHOST = 6;
    static final int STYLE_TRANSPORT = 7;

    static double follow(ExponentialFollow motion, double target, double halfLife) {
        return motion.update(target, halfLife / SheetClock.speed(), SPlayerStyle.frameNanos());
    }

    static SheetButton.Tone tone(int style) {
        return switch (style) {
            case STYLE_PRIMARY -> SheetButton.Tone.PRIMARY;
            case STYLE_DANGER, STYLE_ROW_DANGER -> SheetButton.Tone.DESTRUCTIVE;
            case STYLE_ROW_PRIMARY -> SheetButton.Tone.ACCENT;
            case STYLE_ROW, STYLE_GHOST, STYLE_TRANSPORT -> SheetButton.Tone.GHOST;
            default -> SheetButton.Tone.NORMAL;
        };
    }
}

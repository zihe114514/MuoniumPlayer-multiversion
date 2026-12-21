package com.muoniumplayer.party.ui;

import com.muoniumplayer.core.rendering.ui.motion.ExponentialFollow;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.party.MpPartyClient;

import static com.muoniumplayer.core.rendering.ui.theme.UiColors.mixOpaque;
import static com.muoniumplayer.core.screens.ncm.NCMScreen.ColorType.*;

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

    static double follow(ExponentialFollow motion, double target, double halfLife) {
        return motion.update(target, halfLife / SheetClock.speed(), SPlayerStyle.frameNanos());
    }

    static int paintButton(RoundedButtonWidget button, int style, double hover, double press) {
        int surface = NCMScreen.getColor(ELEMENT_BACKGROUND);
        int accent = NCMScreen.getColor(ACCENT);
        int text = NCMScreen.getColor(PRIMARY_TEXT);
        int fill;
        switch (style) {
            case STYLE_PRIMARY:
                fill = mixOpaque(accent, NCMScreen.getColor(ACCENT_HOVER), hover);
                text = SPlayerStyle.onPrimary();
                break;
            case STYLE_DANGER:
            case STYLE_ROW_DANGER:
                fill = mixOpaque(surface, ERROR_COLOR, .12 + hover * .18);
                text = mixOpaque(text, ERROR_COLOR, .44);
                break;
            case STYLE_ROW_PRIMARY:
                fill = mixOpaque(surface, accent, .12 + hover * .19);
                text = mixOpaque(text, accent, .42);
                break;
            case STYLE_ROW:
                fill = mixOpaque(NCMScreen.getColor(INPUT_BACKGROUND), NCMScreen.getColor(ELEMENT_HOVER), hover);
                break;
            case STYLE_GHOST:
                fill = mixOpaque(surface, NCMScreen.getColor(ELEMENT_HOVER), hover);
                text = mixOpaque(NCMScreen.getColor(SECONDARY_TEXT), text, .45 + hover * .55);
                break;
            default:
                fill = mixOpaque(surface, accent, .09 + hover * .17);
        }
        button.setColor(mixOpaque(fill, text, press * .14));
        return text;
    }

    /** Playback indicator only. It never consumes pointer events or samples the audio stream. */
    static void buildPlaybackPulse(final RoundedRectWidget card) {
        final ExponentialFollow level = new ExponentialFollow(0);
        for (int i = 0; i < 11; i++) {
            final int index = i;
            RoundedRectWidget bar = new RoundedRectWidget();
            card.addChild(bar);
            bar.setClickable(false).setRadius(1.5).setBeforeRenderCallback(() -> {
                if (index == 0) {
                    boolean live = MpPartyClient.currentTrack() != null && MpPartyClient.playing()
                            && !MpPartyClient.selfPaused();
                    follow(level, live ? 1 : 0, 65);
                }
                boolean visible = card.getWidth() >= 400 && level.value() > .01;
                bar.setAlpha(visible ? (float) (level.value() * .84) : 0f);
                if (!visible) return;
                double phase = SPlayerStyle.frameNanos() * 5e-9 + index * .93;
                double h = 4 + level.value() * (8 + 6 * Math.sin(phase) + 3 * Math.cos(phase * 1.7));
                bar.setBounds(3, h);
                bar.setPosition(card.getWidth() - 80 + index * 5, 40 - h * .5);
                bar.setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
            });
        }
    }
}

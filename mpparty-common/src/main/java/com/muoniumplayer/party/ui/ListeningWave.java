package com.muoniumplayer.party.ui;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.motion.ExponentialFollow;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.party.MpPartyClient;

/** 装饰波形只读房间状态。播放时起伏，暂停后平滑淡出。 */
public final class ListeningWave extends AbstractWidget<ListeningWave> {
    private final ExponentialFollow level = new ExponentialFollow(0);

    public ListeningWave(AbstractWidget<?> host) {
        host.addChild(this);
        setClickable(false);
        setBeforeRenderCallback(() -> setBounds(host.getWidth() - 76, 23, 54, 34));
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (getParent().getWidth() < 400 || getParent().getHeight() < 100) return;
        boolean playing = MpPartyClient.currentTrack() != null && MpPartyClient.playing()
                && !MpPartyClient.selfPaused();
        double live = PartyStyle.follow(level, playing ? 1 : 0, 140);
        if (live < .01) return;
        double phase = SPlayerStyle.frameNanos() * 5e-9;
        int count = 11;
        int color = SPlayerStyle.a(SPlayerStyle.primary(), live * .84, getAlpha());
        for (int i = 0; i < count; i++) {
            double envelope = Math.sin(Math.PI * (i + .5) / count);
            double pulse = Math.sin(phase + .93 * i);
            double resting = Math.cos(i * 1.7);
            double height = 3 + envelope * (16 + 11 * (resting + (pulse - resting) * live));
            double x = getX() + (i + .5) * getWidth() / count;
            roundedRect(x - 1.25, getY() + (getHeight() - height) / 2, 2.5, height, 1.25, color);
        }
    }
}

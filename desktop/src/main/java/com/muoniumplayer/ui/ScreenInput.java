package com.muoniumplayer.ui;

import com.muoniumplayer.player.FocusVolumeDucker;
import com.muoniumplayer.ui.components.ScrollInput;

/** 屏幕沿用客户端 tick 发布的失焦计数，控件只接收代次。 */
public final class ScreenInput {
    private ScreenInput() {}

    public static long focusStamp() {
        return FocusVolumeDucker.inactiveTicks();
    }

    public static ScrollInput.Capture scrollCapture() {
        return new ScrollInput.Capture(ScreenInput::focusStamp);
    }
}

package com.muoniumplayer.core.screens;

import com.muoniumplayer.core.ncm.music.FocusVolumeDucker;
import com.muoniumplayer.core.rendering.ui.ScrollInput;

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

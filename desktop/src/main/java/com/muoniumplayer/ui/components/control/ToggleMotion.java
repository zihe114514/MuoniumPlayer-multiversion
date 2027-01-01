package com.muoniumplayer.ui.components.control;

import com.muoniumplayer.ui.components.motion.SettingsMotion;
import com.muoniumplayer.ui.components.motion.Tween;

/** 每个开关持有自己的两条通道，宿主负责提供帧时间和在换页时释放。 */
public final class ToggleMotion {
    private final Tween knob;
    private final Tween track;

    public ToggleMotion(boolean on) {
        knob = SettingsMotion.switchKnob(on);
        track = SettingsMotion.switchTrack(on);
    }

    public void update(boolean on, long nowNanos) {
        knob.update(on ? 1 : 0, nowNanos);
        track.update(on ? 1 : 0, nowNanos);
    }

    public double position() {
        return knob.value();
    }

    public double tint() {
        return track.value();
    }
}

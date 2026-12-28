package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;

/** 两个顶栏菜单共用节拍，分别持有进度。面板先站稳，文字按行跟进。 */
public final class HeaderMenuMotion {
    private double phase;

    public float update(boolean open) {
        double elapsed = SPlayerStyle.isFrameActive() ? SPlayerStyle.frameMillis() : 1000.0 / 60;
        return advance(open, elapsed, SheetClock.speed());
    }

    float advance(boolean open, double millis, double speed) {
        double duration = open ? SettingsMotion.POPOVER_IN_MS : SettingsMotion.POPOVER_OUT_MS;
        double step = Math.min(50, Math.max(0, millis)) * speed / (duration * 3);
        phase = Math.max(0, Math.min(1, phase + (open ? step : -step)));
        return (float) (1 - (1 - phase) * (1 - phase) * (1 - phase));
    }

    public double row(int index, int count) {
        double delay = .44 * index / Math.max(1, count - 1);
        double t = SheetClock.window(phase, delay, delay + .56);
        return 1 - (1 - t) * (1 - t) * (1 - t);
    }
}

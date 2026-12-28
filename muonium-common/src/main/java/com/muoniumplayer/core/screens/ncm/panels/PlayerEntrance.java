package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.FrameDelta;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;

/** 一组控件共用一条时间线。按视觉顺序取样，隐藏的入口不占等待时间。 */
final class PlayerEntrance {
    private final FrameDelta elapsed = new FrameDelta();
    private double progress;

    void restart() {
        elapsed.reset();
        progress = 0;
    }

    void advance() {
        advance(SPlayerStyle.frameNanos(), SheetClock.speed());
    }

    void advance(long now, double speed) {
        if (complete()) return;
        double millis = Math.min(80, elapsed.sampleForward(now));
        progress = Math.min(1, progress + millis * speed / 1020);
    }

    boolean complete() {
        return progress >= 1;
    }

    float reveal(int index, int count) {
        double delay = count <= 1 ? 0 : .44 * index / (count - 1);
        double t = SheetClock.window(progress, delay, delay + .56);
        return (float) (1 - (1 - t) * (1 - t) * (1 - t));
    }

    static double lift(float reveal) {
        return SPlayerStyle.px(7) * (1 - reveal);
    }
}

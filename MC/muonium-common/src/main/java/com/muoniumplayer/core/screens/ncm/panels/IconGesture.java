package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.FrameDelta;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.render.skija.SkijaGfx;

/** 一次操作一段短动作。连点从当前角度继续，离开热区仍画到落稳。 */
public final class IconGesture {
    private final FrameDelta clock = new FrameDelta();
    private double phase = 1;
    private double duration;
    private double start;
    private double startHeight;
    private double angle;
    private double height;
    private double startBeat, beat;
    private double startTuck, tuck;
    private double lead, middle, tail;
    private double fromLead, fromMiddle, fromTail;

    public void reset() {
        phase = 1;
        angle = height = beat = tuck = lead = middle = tail = 0;
        clock.reset();
    }

    public void fire() {
        begin(1320);
    }

    /** 即将退场的菜单和卡片在前几帧就给出清晰反馈，不延迟路由。 */
    public void fireBriefly() {
        begin(660);
    }

    private void begin(double duration) {
        this.duration = duration;
        fromLead = lead;
        fromMiddle = middle;
        fromTail = tail;
        start = angle;
        startHeight = height;
        startBeat = beat;
        startTuck = tuck;
        phase = 0;
        clock.reset();
    }

    public boolean moving() {
        return phase < 1;
    }

    public void advance(long now, double speed) {
        if (!moving()) return;
        double millis = clock.sampleForward(now);
        if (millis > 600) {
            reset();
            return;
        }
        phase = Math.min(1, phase + Math.min(80, millis) * speed / duration);
        lead = pulse(fromLead, 0);
        middle = pulse(fromMiddle, .13);
        tail = pulse(fromTail, .26);
        double t = phase * phase * (3 - 2 * phase);
        double target = 360 * Math.ceil((start + 150) / 360);
        angle = start + (target - start) * t;
        // 掷出后有一次小回弹；角度和高度在连点时都保持连续。
        double arc = phase < .78 ? Math.sin(Math.PI * phase / .78)
                : .16 * Math.sin(Math.PI * (phase - .78) / .22);
        height = startHeight * (1 - t) + (1 - startHeight) * arc;
        double wave = Math.sin(phase * Math.PI);
        beat = startBeat * (1 - t) + Math.sin(phase * Math.PI * 2) * (1 - phase);
        tuck = startTuck * (1 - t) + (1 - startTuck) * wave * wave;
        if (!moving()) reset();
    }

    double angle() { return angle; }
    double height() { return height; }

    // 每条笔画从上次实际绘制的位置接续。起落均为零斜率，连点时不闪回静止图。
    private double pulse(double from, double delay) {
        double t = SheetClock.window(phase, delay, delay + .74);
        double u = t < .40 ? t / .40 : (1 - t) / .60;
        return (t < .40 ? from : 0) + (t < .40 ? 1 - from : 1) * u * u * (3 - 2 * u);
    }

    double lead() { return lead; }
    double middle() { return middle; }
    double tail() { return tail; }
    double beat() { return beat; }
    double tuck() { return tuck; }

    public void draw(String icon, double cx, double cy, double size, int ink) {
        draw(icon, cx, cy, size, ink, 0, 0);
    }

    void draw(String icon, double cx, double cy, double size, int ink, float hover, float press) {
        if (moving()) advance(SPlayerStyle.frameNanos(), SheetClock.speed());
        double scale = 1 + .055 * hover - .085 * press;
        paint(icon, cx, cy - SPlayerStyle.px(.85 * hover - press), size * scale, ink, false);
    }

    /** 由按钮逐帧推进时间；切换中的两枚图标共用本帧姿态。 */
    public void paint(String icon, double cx, double cy, double size, int ink, boolean solid) {
        if (!moving() || !SkijaGfx.active() || (phase == 0 && start == 0 && startHeight == 0
                && lead == 0 && middle == 0 && tail == 0)) {
            SPlayerIcons.drawWithFallback(icon, cx, cy, size, ink, solid);
            return;
        }
        if (size <= 0 || (ink >>> 24) == 0) return;
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(cx, cy);
            SkijaGfx.scale(size / 24, size / 24);
            SkijaGfx.translate(-12, -12);
            IconParts.draw(icon, this, ink, solid);
        } finally {
            SkijaGfx.popMatrix();
        }
    }
}

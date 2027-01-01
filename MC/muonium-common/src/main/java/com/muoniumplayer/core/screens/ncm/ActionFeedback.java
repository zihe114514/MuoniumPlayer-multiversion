package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;

/** 控件独占的指针反馈。按下、快速点按和触屏共用脉冲，松手后只回弹一次。 */
public final class ActionFeedback {
    private static final long RETURN_NANOS = 190_000_000L;
    private final WidgetFeedback.Pulse pulse = new WidgetFeedback.Pulse();
    private boolean returning, pending;
    private long releasedAt;
    private float rebound;

    public void click() {
        pending = true;
        pulse.click();
    }

    public void update(boolean hover, boolean held, long now) {
        float before = pulse.press();
        pulse.update(hover, held);
        pending = false;
        if (held || pulse.press() > before) {
            returning = false;
            rebound = 0;
        } else if (!returning && before >= .7f && pulse.press() < before) {
            returning = true;
            releasedAt = now;
        }
        if (returning) {
            double t = Math.max(0, (now - releasedAt) / (double) RETURN_NANOS);
            returning = t < 1;
            double bell = returning ? 4 * t * (1 - t) : 0;
            rebound = (float) (bell * bell);
        }
    }

    public void update(boolean hover) {
        update(hover, false, SPlayerStyle.frameNanos());
    }

    public void reset() {
        pulse.reset();
        returning = pending = false;
        rebound = 0;
    }

    public float hover() { return pulse.hover(); }
    public float press() { return pulse.press(); }
    public float rebound() { return rebound; }
    public boolean moving() { return pending || returning || pulse.press() != 0; }

    public float scale() {
        return 1 + .045f * hover() - .105f * press() + .036f * rebound;
    }
}

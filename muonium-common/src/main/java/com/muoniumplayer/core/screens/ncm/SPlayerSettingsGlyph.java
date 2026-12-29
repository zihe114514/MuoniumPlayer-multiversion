package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.screens.ncm.panels.IconGesture;

/** 悬停确实停在一项上才播放，滚动经过一整列时不同时触发所有图标。 */
public final class SPlayerSettingsGlyph {
    private final IconGesture gesture = new IconGesture();
    private long hoverStart;
    private boolean pointed, armed, selected;

    public void trigger() {
        gesture.fireBriefly();
        armed = false;
    }

    boolean moving() { return gesture.moving(); }

    public void update(boolean over, boolean chosen, long now) {
        if (over != pointed) {
            pointed = over;
            hoverStart = now;
            armed = over;
        }
        if (chosen && !selected) trigger();
        selected = chosen;
        if (armed && now - hoverStart >= 70_000_000L) {
            if (!moving()) trigger();
            armed = false;
        }
        gesture.advance(now, 1);
    }

    public void draw(String icon, double x, double y, double size, int ink) {
        gesture.paint(icon, x, y, size, ink, false);
    }
}

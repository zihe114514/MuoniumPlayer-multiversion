package com.muoniumplayer.core.screens.ncm;

import java.util.Objects;

/** 音量档、静音和顺序模式等图标切换。反向时沿原路径返回，第三个状态从占比更大的图标接手。 */
final class IconTransition {
    private String previous, current;
    private long changed;
    private double progress = 1;
    private int direction = 1;

    void clear() {
        previous = current = null;
        progress = 1;
    }

    void update(String glyph, long now) {
        if (previous != null) {
            progress = Math.min(1, Math.max(0, (now - changed) / 185_000_000.0));
            if (progress >= 1) previous = null;
        }
        if (Objects.equals(glyph, current)) return;
        if (glyph == null || current == null) {
            clear();
            current = glyph;
            return;
        }
        if (glyph.equals(previous)) {
            previous = current;
            direction = -direction;
            progress = 1 - progress;
        } else {
            if (progress >= .5) previous = current;
            direction = 1;
            progress = 0;
        }
        current = glyph;
        changed = now - Math.round(progress * 185_000_000.0);
    }

    boolean willChange(String glyph) {
        return current != null && glyph != null && !current.equals(glyph);
    }

    boolean stable(String glyph) { return previous == null && Objects.equals(glyph, current); }
    String previous() { return previous; }
    int direction() { return direction; }
    double mix() { return progress * progress * (3 - 2 * progress); }
}

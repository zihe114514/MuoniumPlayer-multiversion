package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.ncm.music.acoustics.TrackField;

/** 冻结按下时的轨道位置。点击切静音，越过阈值才移动，声道布局变化时放弃旧坐标。 */
record TrackGesture(TrackField start, int index, double pressX, double pressY,
                    double radius, double originX, double originY) {
    static TrackGesture begin(TrackField field, int index, double phase, double x, double y, double radius) {
        return new TrackGesture(field, index, x, y, radius, field.x(index, phase), field.y(index, phase));
    }

    boolean moving(TrackField current, double x, double y, boolean moved) {
        return current.count() == start.count() && (moved || Math.hypot(x - pressX, y - pressY) >= 4);
    }

    double right(double x) { return originX + (x - pressX) / radius; }
    double front(double y) { return originY - (y - pressY) / radius; }

    boolean click(TrackField current, boolean moved) {
        return !moved && start == current;
    }
}

package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.ncm.music.acoustics.TrackField;

/** 只在绘制侧保存归一化坐标。转场的终点随真实相位走，连续旋转不会反复起动补间。 */
final class TrackMotion {
    private static final int CHANNELS = 6;
    private final Point[] points = new Point[CHANNELS];
    private int count;

    private static final class Point {
        final EffectsMotion progress = new EffectsMotion(1);
        double x, y, fromX, fromY, targetX, targetY;
        TrackField.Preset preset;
        boolean entering, held;

        void sample(TrackField field, int i, double phase, long now, double duration, boolean added) {
            double right = field.x(i, phase), front = field.y(i, phase);
            boolean changed = held || preset != field.preset || !field.moving() && (targetX != right || targetY != front);
            held = false;
            if (duration == 0 || preset == null && !added) {
                progress.snap(1);
            } else if (changed || added) {
                fromX = added ? 0 : x;
                fromY = added ? 0 : y;
                entering = added;
                progress.snap(0);
                progress.retarget(1, now, duration);
            }
            preset = field.preset;
            targetX = right;
            targetY = front;
            double t = progress.value(now);
            x = t == 1 ? right : fromX + (right - fromX) * t;
            y = t == 1 ? front : fromY + (front - fromY) * t;
        }
    }

    TrackMotion() {
        for (int i = 0; i < CHANNELS; i++) points[i] = new Point();
    }

    void sample(TrackField field, double phase, long now, double duration, int captured) {
        for (int i = 0; i < field.count(); i++) {
            if (i == captured && i < count) points[i].held = true;
            else points[i].sample(field, i, phase, now, duration, count != 0 && i >= count);
        }
        count = field.count();
    }

    /** 即使松手发生在下一帧前，也不能把最后一段拖动误当作点击移动。 */
    void drag(TrackField field, int i) {
        points[i].sample(field, i, 0, 0, 0, false);
    }

    double x(int i) { return points[i].x; }
    double y(int i) { return points[i].y; }
    double reveal(int i, long now) {
        Point point = points[i];
        return point.entering ? point.progress.value(now) : 1;
    }
}

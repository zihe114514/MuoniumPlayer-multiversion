package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;

/** 菜单局部坐标中的高亮条。父菜单和子菜单分别持有，不参与行命中。 */
final class MenuSelectionMotion {
    private final Tween position = new Tween(0, 136, TransitionCurveCache.MOTION);
    private final Tween opacity = new Tween(0, 110, TransitionCurveCache.EXPO);
    private final ActionFeedback click = new ActionFeedback();
    private boolean placed;
    private int confirmed = -1;
    private final IconGesture action = new IconGesture();

    IconGesture action(int row) {
        return row == confirmed ? action : null;
    }

    void clear() {
        placed = false;
        confirmed = -1;
        click.reset();
        action.reset();
        opacity.jump(0);
    }

    void confirm(int index) {
        if (confirmed != index) action.reset();
        confirmed = index;
        action.fireBriefly();
        click.click();
    }

    int target(int hovered, boolean open) {
        return open ? hovered : confirmed;
    }

    void update(int index, double top, double height, long now) {
        if (index >= 0) {
            if (!placed || Math.abs(position.value() - top) > height * 2.5) position.jump(top);
            position.update(top, now);
            placed = true;
        }
        opacity.update(index >= 0 ? 1 : 0, now);
        if (index < 0 && opacity.value() == 0) placed = false;
        click.update(false, false, now);
    }

    double emphasis(double top, double height) {
        return opacity.value() * Math.max(0, 1 - Math.abs(top - position.value()) / height);
    }

    double top() { return position.value(); }
    double opacity() { return opacity.value(); }
    double pressed() { return click.press(); }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.ui.ScrollInput;
import com.muoniumplayer.core.settings.TouchSettings;

/** 经典歌词列的浏览偏移由单个面板持有。按住时不回中，松开后恢复跟随。 */
final class LyricBrowse {
    private static final long RETURN_NS = 3_000_000_000L;
    private double scrollOffset, scrollTarget;
    private long lastInput;
    private boolean lyricsTouchDragging;

    boolean manual() {
        return lyricsTouchDragging || Math.abs(scrollTarget) > .01 || Math.abs(scrollOffset) > .01;
    }

    boolean dragging() {
        return lyricsTouchDragging;
    }

    double offset() {
        return scrollOffset;
    }

    void reset() {
        lyricsTouchDragging = false;
        scrollOffset = scrollTarget = 0;
    }

    void follow() {
        scrollTarget = 0;
    }

    void wheel(int wheel, double strength, double height, long now) {
        scrollTarget = -ScrollInput.target(-scrollOffset, -scrollTarget, wheel, strength, height);
        lastInput = now;
    }

    void tick(long now) {
        scrollOffset = Interpolations.interpolate(scrollOffset, target(now), .25f);
    }

    double target(long now) {
        if (!lyricsTouchDragging && now - lastInput >= RETURN_NS) follow();
        return scrollTarget;
    }

    /** 甩动的最小速度（GUI 像素/ms）：低于它的松手只停住，不给惯性。 */
    private static final double LYRICS_FLING_MIN_VELOCITY = 0.05;

    /**
     * 歌词列的触屏拖动滚动：认领 → 1:1 跟手 → 松手甩动。
     *
     * <p><b>符号与 ScrollPanel 相反</b>：本页 scrollOffset 为正把内容向下推
     * （滚轮向上 dWheel&gt;0 是 {@code scrollTarget += strength}），所以手指向下滑
     * （dy&gt;0）是 {@code scrollTarget += dy}，甩动延续手指方向
     * {@code scrollTarget += signum(v)·distance}。拖动与甩动的每一帧都重置 3 秒
     * 自动回中计时——手在歌词上，自动跟唱就不许抢。</p>
     *
     * <p>歌词页没有可滚余量的概念（wheel 也不设限、靠自动回中收口），甩动距离同样交给
     * 3 秒计时兜底。</p>
     */
    void touch(boolean hoveringViewport, long now) {
        TouchGestures gestures = TouchGestures.get();
        if (!TouchSettings.ENABLED) {
            this.lyricsTouchDragging = false;
            return;
        }
        if (this.lyricsTouchDragging) {
            if (gestures.isVerticalDrag() && gestures.claimedBy() == this) {
                double dy = gestures.dy();
                if (dy != 0) {
                    scrollTarget += dy;
                    lastInput = now;
                }
                return;
            }
            this.lyricsTouchDragging = false;
            lastInput = now;
            if (!gestures.isPressed()) {
                double velocity = gestures.velocityY();
                if (Math.abs(velocity) > LYRICS_FLING_MIN_VELOCITY) {
                    double distance = Math.min(TouchSettings.FLING_MAX_DISTANCE,
                            (velocity * velocity) / (2.0 * TouchSettings.FLING_DECEL));
                    scrollTarget += Math.signum(velocity) * distance;
                    lastInput = now;
                }
            }
            return;
        }
        if (gestures.isVerticalDrag() && gestures.claimedBy() == null && hoveringViewport) {
            this.lyricsTouchDragging = gestures.claim(this);
        }
    }
}

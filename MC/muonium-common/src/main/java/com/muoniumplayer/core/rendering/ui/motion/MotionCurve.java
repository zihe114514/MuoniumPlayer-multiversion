package com.muoniumplayer.core.rendering.ui.motion;

/** 输入为归一化时间，允许回弹曲线的输出越过终点。 */
@FunctionalInterface
public interface MotionCurve {
    double at(double time);
}

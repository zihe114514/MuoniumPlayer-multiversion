package com.muoniumplayer.core.screens.ncm;

/** 一次滚轮只给一个入口。普通页面要等侧栏排版后，才能用本帧内容矩形分区。 */
record PlayerWheel(Target target, int delta) {
    enum Target { NONE, MODAL, LYRICS, CONTROLS, QUEUE, BASE, SIDEBAR, HEADER, PAGE }

    static PlayerWheel route(int delta, boolean modal, boolean lyrics, boolean menu,
                             boolean controls, boolean queue) {
        if (delta == 0) return new PlayerWheel(Target.NONE, 0);
        if (modal) return new PlayerWheel(Target.MODAL, delta);
        if (lyrics) return new PlayerWheel(Target.LYRICS, delta);
        if (menu) return new PlayerWheel(Target.NONE, 0);
        if (controls) return new PlayerWheel(Target.CONTROLS, delta);
        if (queue) return new PlayerWheel(Target.QUEUE, delta);
        return new PlayerWheel(Target.BASE, delta);
    }

    PlayerWheel resolveBase(double x, double y, double left, double top, double width, double height) {
        if (target != Target.BASE) return this;
        if (x < left || x >= left + width || y >= top + height) return new PlayerWheel(Target.SIDEBAR, delta);
        return new PlayerWheel(y < top ? Target.HEADER : Target.PAGE, delta);
    }

    int forTarget(Target receiver) {
        return receiver == target ? delta : 0;
    }
}

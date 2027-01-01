package com.muoniumplayer.core.screens.ncm;

/** 按下时绑定页面或浮层实例，期间换层或失焦后，即使回到原页面也不能补发。 */
final class PlayerPointer {
    enum Target { NONE, MODAL, LYRICS, CONTROLS, QUEUE, BASE, SIDEBAR, HEADER, PAGE }

    /** 已过滤浮层与窗口外点击。内容矩形取绘制后的布局，交界线属于右侧或下侧。 */
    static Target baseTarget(double x, double y, double left, double top, double width, double height) {
        if (x >= left + width) return Target.NONE;
        if (y >= top + height) return Target.CONTROLS;
        if (x < left) return Target.SIDEBAR;
        return y < top ? Target.HEADER : Target.PAGE;
    }

    private Object owner;
    private long focus;
    private boolean pressed;

    void press(Object owner, long focus) {
        this.owner = owner;
        this.focus = focus;
        pressed = true;
    }

    boolean changed(Object current, long stamp) {
        return pressed && (owner != current || focus != stamp);
    }

    boolean release(Object current, long stamp) {
        boolean valid = pressed && !changed(current, stamp);
        cancel();
        return valid;
    }

    void cancel() {
        pressed = false;
        owner = null;
    }
}

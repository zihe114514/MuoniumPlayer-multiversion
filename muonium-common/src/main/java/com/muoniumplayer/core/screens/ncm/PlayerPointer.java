package com.muoniumplayer.core.screens.ncm;

/** 按下时绑定页面或浮层实例，期间换层或失焦后，即使回到原页面也不能补发。 */
final class PlayerPointer {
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

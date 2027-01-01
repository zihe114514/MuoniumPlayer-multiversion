package com.muoniumplayer.ui;

import com.muoniumplayer.ui.components.ScrollInput;

/** Focus changes cancel pointer captures. Audio always keeps the user volume. */
public final class ScreenInput {
    private ScreenInput() {}

    private static long changes;

    public static void focusLost() { ++changes; }

    public static long focusStamp() {
        return changes;
    }

    public static ScrollInput.Capture scrollCapture() {
        return new ScrollInput.Capture(ScreenInput::focusStamp);
    }
}

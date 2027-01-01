package com.muoniumplayer.host;

/**
 * Input and screen actions supplied by the owner of the player surface.
 * Button indices are the player's left/right/middle indices. The wheel is consumed once per frame.
 * The parent is explicit: a nested chat or an overlay must not change the return destination.
 */
public interface PlayerControls<P> {
    void openPlayerEntry();
    boolean buttonDown(int button);
    int consumeWheel();
    void repeatEvents(boolean enabled);
    int escapeKey();
    int spaceKey();
    boolean isFindShortcut(int key);
}

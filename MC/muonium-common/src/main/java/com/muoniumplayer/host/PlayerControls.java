package com.muoniumplayer.host;

/**
 * Input and screen actions supplied by the owner of the player surface.
 * Button indices are the player's left/right/middle indices. The wheel is consumed once per frame.
 * The parent is explicit: a nested chat or an overlay must not change the return destination.
 */
public interface PlayerControls<P> {
    /** Only a game host can open its HUD editor. */
    interface Game<P> extends PlayerControls<P> {
        void openHudStudio();
        void replayGuide();
    }

    void openPlayerEntry();
    boolean buttonDown(int button);
    int consumeWheel();
    void repeatEvents(boolean enabled);
    int escapeKey();
    int spaceKey();
    boolean isFindShortcut(int key);
    void openAnnouncements(P parent);
}

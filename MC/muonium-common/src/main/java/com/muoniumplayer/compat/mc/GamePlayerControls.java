package com.muoniumplayer.compat.mc;

import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.host.PlayerControls;

/** Keep native input encoding and the host's actual parent screen descriptor out of the player page. */
public enum GamePlayerControls implements PlayerControls.Game<ExtensionScreen> {
    INSTANCE;

    @Override public void openPlayerEntry() { com.muoniumplayer.core.screens.onboarding.OnboardingManager.openPlayerEntry(); }
    @Override public void replayGuide() { com.muoniumplayer.core.screens.onboarding.OnboardingManager.replay(); }
    @Override public void openHudStudio() { SettingsHostAccess.openHudStudio(); }
    @Override public boolean buttonDown(int button) { return Mouse.isButtonDown(button); }
    @Override public int consumeWheel() { return Mouse.getDWheel(); }
    @Override public void repeatEvents(boolean enabled) { Keyboard.enableRepeatEvents(enabled); }
    @Override public int escapeKey() { return Keyboard.KEY_ESCAPE; }
    @Override public int spaceKey() { return Keyboard.KEY_SPACE; }
    @Override public boolean isFindShortcut(int key) {
        return KeyboardUtils.isKeyComboCtrl(key, Keyboard.KEY_F);
    }
    @Override public void openAnnouncements(ExtensionScreen parent) {
        GuiAnnouncements.open(parent);
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.testsupport.SettingsMotionContract;
import org.junit.jupiter.api.Test;

class SPlayerSettingsMotionContractTest {
    @Test
    void switchReversesFromTheLastRenderedValue() {
        var knob = SettingsMotion.switchKnob(false);
        SettingsMotionContract.verifySwitch(knob::update);
    }

    @Test
    void listStaggerStopsGrowingAfterTheSixthRow() {
        SettingsMotionContract.verifyStagger(SettingsMotion::itemEnter);
    }
}

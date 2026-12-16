package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.SettingsMotionContract;
import org.junit.jupiter.api.Test;

class SPlayerSettingsMotionContractTest {
    @Test
    void switchReversesFromTheLastRenderedValue() {
        var knob = new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.SWITCH_MS, SPlayerSettingsMotion.SWITCH);
        SettingsMotionContract.verifySwitch(knob::update);
    }

    @Test
    void listStaggerStopsGrowingAfterTheSixthRow() {
        SettingsMotionContract.verifyStagger((start, now, index) ->
                SPlayerSettingsMotion.enter(start, now, index, SPlayerSettingsMotion.ITEM_IN_MS, SPlayerSettingsMotion.SLIDE_ITEM));
    }
}

package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.testsupport.SettingsMotionContract;
import org.junit.jupiter.api.Test;

class StudioTweenContractTest {
    @Test
    void switchReversesFromTheLastRenderedValue() {
        var knob = new StudioTween.Tween(0, StudioTween.SWITCH_MS, StudioTween.SWITCH);
        SettingsMotionContract.verifySwitch(knob::update);
    }

    @Test
    void listStaggerStopsGrowingAfterTheSixthRow() {
        SettingsMotionContract.verifyStagger((start, now, index) ->
                StudioTween.enter(start, now, index, StudioTween.ITEM_IN_MS, StudioTween.SLIDE_ITEM));
    }
}

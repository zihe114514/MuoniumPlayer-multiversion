package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.testsupport.SettingsMotionContract;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class StudioTweenContractTest {
    @Test
    void switchReversesFromTheLastRenderedValue() {
        var page = new StudioTweens();
        var entry = firstToggle();
        var knob = page.switchKnob(entry);
        assertEquals(entry.isOn() ? 1 : 0, knob.value(), 0);
        assertSame(knob, page.switchKnob(entry));
        assertEquals(knob.value(), page.switchTrack(entry).value(), 0);
        knob.jump(0);
        SettingsMotionContract.verifySwitch(knob::update);
        page.beginPage(0);
        assertNotSame(knob, page.switchKnob(entry));
    }

    private static HudSettingsModel.Entry firstToggle() {
        for (var category : HudSettingsModel.categories()) {
            for (var group : category.groups) {
                for (var entry : group.entries) {
                    if (entry.kind == HudSettingsModel.Kind.TOGGLE) return entry;
                }
            }
        }
        throw new AssertionError("缺少开关条目");
    }

    @Test
    void listStaggerStopsGrowingAfterTheSixthRow() {
        var page = new StudioTweens();
        SettingsMotionContract.verifyStagger((start, now, index) -> {
            page.beginPage(start);
            // 工作室在基础进度上叠加 42% 初始可见度。
            return (page.reveal(index, now) - (double) .42f) / (1.0 - .42f);
        });
    }
}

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
        var toggle = page.toggle(entry);
        assertEquals(entry.isOn() ? 1 : 0, toggle.position(), 0);
        assertSame(toggle, page.toggle(entry));
        assertEquals(toggle.position(), toggle.tint(), 0);
        toggle.update(false, -2_000_000_000L);
        toggle.update(false, -1_000_000_000L);
        SettingsMotionContract.verifySwitch((target, now) -> {
            toggle.update(target != 0, now);
            return toggle.position();
        });
        page.beginPage(0);
        assertNotSame(toggle, page.toggle(entry));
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

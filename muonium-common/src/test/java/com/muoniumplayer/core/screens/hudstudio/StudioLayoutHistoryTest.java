package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.settings.HudConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StudioLayoutHistoryTest {
    @Test
    void wheelBurstsMergeButDragStartsANewUndoBranch() {
        float original = HudConfig.infoScale;
        try {
            var history = new StudioLayoutHistory();
            HudConfig.infoScale = original + .1f;
            assertTrue(history.record(HudItem.INFO, 100_000_000L));
            HudConfig.infoScale = original + .2f;
            assertTrue(history.record(HudItem.INFO, 400_000_000L));
            assertTrue(history.restore(false));
            assertEquals(original, HudConfig.infoScale);
            assertFalse(history.restore(false));
            assertTrue(history.restore(true));
            assertEquals(original + .2f, HudConfig.infoScale);
            HudConfig.infoScale = original + .3f;
            assertTrue(history.record(null, 0));
            assertTrue(history.restore(false));
            assertEquals(original + .2f, HudConfig.infoScale);
            HudConfig.infoScale = original + .4f;
            assertTrue(history.record(null, 0));
            assertFalse(history.restore(true));
        } finally {
            HudConfig.infoScale = original;
        }
    }
}

package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.settings.HudConfig;
import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.screens.hudstudio.HudItem.*;
import static org.junit.jupiter.api.Assertions.*;

class StudioPresetsTest {
    @Test void presetRespectsPlacementAndRestoresOriginalVisibility() {
        StudioPresets choices = new StudioPresets();
        boolean info = INFO.visible(), lyrics = LYRICS.visible(), island = ISLAND.visible();
        boolean spectrum = HudConfig.spectrumEnabled, inHud = HudConfig.spectrumInHud;
        boolean world = WORLD_LYRICS.visible();
        float x = HudConfig.infoX, y = HudConfig.lyricY, scale = HudConfig.dynamicIslandScale;
        try {
            choices.apply(1);
            assertTrue(ISLAND.visible());
            assertFalse(INFO.visible() || LYRICS.visible() || WORLD_LYRICS.visible() || SPECTRUM.visible());
            choices.apply(2);
            assertTrue(INFO.visible() && LYRICS.visible() && ISLAND.visible());
            assertFalse(WORLD_LYRICS.visible() || SPECTRUM.visible());
            choices.apply(3);
            assertTrue(INFO.visible() && ISLAND.visible() && SPECTRUM.visible() && WORLD_LYRICS.visible());
            assertFalse(LYRICS.visible());
            assertEquals(x, HudConfig.infoX);
            assertEquals(y, HudConfig.lyricY);
            assertEquals(scale, HudConfig.dynamicIslandScale);
        } finally {
            choices.apply(0);
        }
        assertEquals(info, INFO.visible());
        assertEquals(lyrics, LYRICS.visible());
        assertEquals(island, ISLAND.visible());
        assertEquals(world, WORLD_LYRICS.visible());
        assertEquals(spectrum, HudConfig.spectrumEnabled);
        assertEquals(inHud, HudConfig.spectrumInHud);
    }

    @Test void eachChoiceHasAnIndependentHitRegion() {
        var presets = new StudioPresets();
        for (int w : new int[]{427, 640, 854, 960, 1280, 1920}) {
            int h = w * 9 / 16;
            double unit = HudStudioScreen.firstRunScale(w, h);
            var chrome = new StudioChrome(StudioSkin.PANEL_WIDTH, text -> text.length() * 12.0);
            chrome.firstRun();
            chrome.setPanelCollapsed(false);
            var frame = chrome.layout(w, h, unit, 1);
            assertTrue(frame.bar.bottom() < frame.panel.y);
            assertTrue(frame.panel.bottom() <= h);
            assertTrue(frame.buttons.get(1).box.right() <= w);
            presets.layout(frame, h, unit);
            for (int i = 0; i < 4; i++) {
                double x = frame.bar.x + frame.bar.width / 2 + (i - 1.5) * 80 * unit;
                boolean hit = false;
                for (int y = 0; y < h; y++) {
                    if (presets.contains(x, y) && presets.hit(x, y).equals("preset" + i)) {
                        assertFalse(frame.overChrome(x, y));
                        hit = true;
                        break;
                    }
                }
                assertTrue(hit);
            }
        }
    }
}

package com.muoniumplayer.ui.player.panels;

import com.muoniumplayer.settings.DesktopLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SidebarSizeTest {
    private final SidebarSize sizing = new SidebarSize();
    @AfterEach void reset() { DesktopLayout.compact(false); }

    @Test void smallResizesDoNotOscillateOrOverwritePreference() {
        assertEquals(144, sizing.update(720, 144, 0));
        double shrink = sizing.update(580, 110, 16_000_000L);
        assertTrue(shrink < 144 && shrink > SidebarSize.RAIL);
        assertTrue(sizing.collapsed());
        sizing.update(606, 120, 32_000_000L);
        assertTrue(sizing.collapsed());
        sizing.update(650, 130, 48_000_000L);
        assertFalse(sizing.collapsed());
        assertFalse(DesktopLayout.compact());
    }

    @Test void manualFoldingSurvivesWideningAndNarrowLayoutsCanStillExpand() {
        sizing.update(720, 144, 1);
        sizing.toggle();
        sizing.update(920, 144, 20_000_000L);
        assertTrue(sizing.collapsed());
        sizing.update(460, 92, 40_000_000L);
        sizing.toggle();
        sizing.update(481, 95, 60_000_000L);
        assertFalse(sizing.collapsed());
        sizing.update(720, 144, 80_000_000L);
        assertFalse(sizing.collapsed());
    }
}

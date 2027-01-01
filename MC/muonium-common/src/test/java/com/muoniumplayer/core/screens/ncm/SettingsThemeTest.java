package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.rendering.ui.theme.UiColors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SettingsThemeTest {
    @Test
    void preservesBothSetsOfNeutralRolesAndFieldBlend() {
        assertArrayEquals(new int[]{0xF6F6F6, 0xFAFAFB, 0xFFFFFF, 0xFFFFFF, 0xFFFFFFFF,
                0x18181B, 0x71717A, 0xD4D4D8, 0xE4E4E7}, roles(new SettingsPalette(true, 0)));
        assertArrayEquals(new int[]{0x101014, 0x27272A, 0x18181C, 0x48484E, 0xFF2B2B30,
                0xE4E4E7, 0xA1A1AA, 0x52525B, 0x2E2E33}, roles(new SettingsPalette(false, 0)));
    }

    private static int[] roles(SettingsPalette p) {
        return new int[]{p.surface(), p.surfaceAlt(), p.panel(), p.bright(), p.field(),
                p.onSurface(), p.onSurfaceVariant(), p.outline(), p.outlineVariant()};
    }

    @Test
    void reusesOnlyMatchingFramesAndKeepsTheDisplayedAccent() {
        SettingsPalette old = SettingsPalette.resolve(null, false, 0xFF123456);
        assertSame(old, SettingsPalette.resolve(old, false, old.primary()));
        SettingsPalette mid = SettingsPalette.resolve(old, false, 0xFF667788);
        assertEquals(0xFF123456, old.primary());
        assertEquals(0xFF667788, mid.primary());
        assertEquals(0x40667788, SPlayerStyle.a(mid.primary(), .5, .5f));
        SettingsPalette light = SettingsPalette.resolve(mid, true, mid.primary());
        assertTrue(light.light());
        assertNotEquals(mid.surface(), light.surface());
        assertEquals(mid.primary(), light.primary());
    }

    @Test
    void clampsAndRoundsRgbChannelsWithoutBlendingOpacity() {
        assertEquals(0xFF112233, UiColors.mixOpaque(0x00112233, 0x80445566, -1));
        assertEquals(0xFF445566, UiColors.mixOpaque(0x00112233, 0x80445566, 2));
        assertEquals(0xFF2B3C4D, UiColors.mixOpaque(0x00112233, 0x80445566, .5));
    }

    @Test
    void distinguishesSidebarCategoriesFromDropdownChoices() {
        assertEquals(42, SPlayerSettingsGeometry.MENU_ROW);
        assertEquals(34, SettingsMetrics.MENU_ROW);
        assertEquals(24, SPlayerSettingsGeometry.SWITCH_H);
        assertEquals(200, SPlayerSettingsGeometry.CONTROL_WIDTH);
    }
}

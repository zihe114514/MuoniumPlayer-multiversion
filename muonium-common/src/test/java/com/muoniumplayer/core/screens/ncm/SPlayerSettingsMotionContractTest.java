package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.ncm.effects.EffectsPalette;
import com.muoniumplayer.testsupport.SettingsMotionContract;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SPlayerSettingsMotionContractTest {
    @Test
    void themeTransitionKeepsTextDistinctEvenWhenTheBackgroundTurnsGrey() {
        SettingsPalette p = new SettingsPalette(false, 0xFFE687AA);
        int previous = p.panel() & 255;
        for (int i = 0; i <= 500; i++) {
            p = SettingsPalette.resolve(p, i / 500.0, p.primary());
            assertSame(p, SettingsPalette.resolve(p, p.lightness(), p.primary()));
            assertTrue(Math.abs((p.panel() & 255) - previous) <= 1);
            previous = p.panel() & 255;
            assertTrue(EffectsPalette.contrast(p.onSurface(), p.surface()) >= 4.5);
            assertTrue(EffectsPalette.contrast(p.onSurfaceVariant(), p.panel()) >= 4.5);
        }
        assertEquals(new SettingsPalette(true, 0xFFE687AA), p);
        var half = new SettingsPalette(.5, p.primary());
        assertEquals(p, SettingsPalette.resolve(half, true, p.primary()));
    }

    @Test
    void replacingACaptionNeverSuperimposesTwoTextRuns() {
        assertEquals(1, SPlayerSettingsMotion.labelOpacity(1));
        for (int i = 0; i <= 100; i++) {
            double part = i * .01;
            double oldText = SPlayerSettingsMotion.labelOpacity(1 - part);
            double newText = SPlayerSettingsMotion.labelOpacity(part);
            assertEquals(0, oldText * newText);
        }
    }

    @Test
    void tapsKeepTheirMomentumOnReversalAndSettleWithoutExtraFrames() {
        var tap = new SPlayerSettingsMotion.Press();
        long now = -36_000_000L;
        tap.trigger(now);
        assertEquals(0, tap.value(now), 1e-9);
        double moving = tap.value(0);
        assertTrue(moving > 0 && moving < 1);
        double leaving = tap.value(90_000_000L);
        tap.trigger(90_000_000L);
        assertEquals(leaving, tap.value(90_000_000L), 1e-9);
        assertEquals(0, tap.value(2_000_000_000L), 1e-9);
    }

    @Test
    void sidebarFitsTheStandardViewportAndKeepsCompactTargetsUsable() {
        double scale = SPlayerSettingsGeometry.unit(928);
        double height = SPlayerSettingsGeometry.dialogHeight(473, scale) / scale
                - SPlayerSettingsGeometry.MENU_TOP - SPlayerSettingsGeometry.MENU_BOTTOM_RESERVE;
        double row = SPlayerSettingsGeometry.menuHeight(height, 14, 4);
        assertTrue(row >= 30);
        assertTrue(14 * row + 4 * SPlayerSettingsGeometry.MENU_GROUP + 17 * SPlayerSettingsGeometry.MENU_GAP <= height);
        assertTrue(SPlayerSettingsGeometry.menuHeight(200, 14, 4) >= 30);
        assertTrue(SPlayerSettingsGeometry.dialogWidth(530) < 530);
    }

    @Test
    void illustratedChoicesKeepTheirInputBoundsAndFollowTheModel() {
        int count = 0;
        var fonts = new SPlayerSettingsFonts();
        for (var category : com.muoniumplayer.core.screens.hud.HudSettingsModel.categories()) {
            for (var group : category.groups) {
                for (var item : group.entries) {
                    if (item.preview() == null) continue;
                    count++;
                    String[] choices = item.getChoices();
                    assertTrue(choices.length >= 2);
                    var samples = new SPlayerChoiceSamples(fonts, item.preview(), choices, 0);
                    double w = samples.width();
                    assertTrue(w <= 550, item.getLabel());
                    assertEquals(0, samples.hit(0, 0));
                    assertEquals(choices.length - 1, samples.hit(w - 1, samples.height() - 1));
                    assertEquals(-1, samples.hit(w, 1));
                    assertEquals(-1, samples.hit(1, samples.height()));
                    assertEquals(-1, samples.hit(-1, 1));
                }
            }
        }
        assertEquals(6, count);
    }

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

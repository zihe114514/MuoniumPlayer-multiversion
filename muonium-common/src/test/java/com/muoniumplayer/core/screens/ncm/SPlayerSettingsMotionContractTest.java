package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.ncm.effects.EffectsPalette;
import com.muoniumplayer.testsupport.SettingsMotionContract;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SPlayerSettingsMotionContractTest {
    @Test
    void iconsIgnoreBriefPassesAndSettleWithThePointerStillOverThem() {
        var glyph = new SPlayerSettingsGlyph();
        glyph.update(true, false, 0);
        glyph.update(false, false, 40_000_000L);
        assertFalse(glyph.moving());
        glyph.update(true, false, 100_000_000L);
        glyph.update(true, false, 190_000_000L);
        assertTrue(glyph.moving());
        for (int tick = 20; tick < 130; tick++) glyph.update(true, false, tick * 10_000_000L);
        assertFalse(glyph.moving());
        glyph.update(true, true, 1_300_000_000L);
        assertTrue(glyph.moving());
        glyph.update(false, true, 2_300_000_000L);
        assertFalse(glyph.moving());
    }

    @Test
    void choiceCaptionSettlesOnLatestValueWithoutShowingAnObsoleteSelection() {
        var label = new SPlayerSettingsMotion.Caption();
        label.update("经典", 0);
        assertEquals(1, label.opacity());
        label.update("浮名", 10_000_000L);
        label.update("流光", 41_000_000L);
        assertEquals("经典", label.text());
        assertTrue(label.opacity() < 1 && label.opacity() > 0);
        label.update("流光", 88_000_000L);
        assertEquals("流光", label.text());
        label.update("流光", 300_000_000L);
        assertEquals(1, label.opacity());
        assertEquals(0, label.offset());
    }

    @Test
    void sceneSamplesOnlyBelongToValueControls() {
        var covered = java.util.EnumSet.noneOf(com.muoniumplayer.core.screens.hud.HudSettingsModel.MotionSample.class);
        for (var page : com.muoniumplayer.core.screens.hud.HudSettingsModel.categories()) {
            for (var group : page.groups) {
                for (var entry : group.entries) {
                    if (entry.motionSample() == null) continue;
                    assertTrue(switch (entry.kind) {
                        case SLIDER, CHOICE, TOGGLE -> true;
                        default -> false;
                    }, entry.getLabel());
                    assertNull(entry.preview(), "一个位置只允许一个演示控件");
                    covered.add(entry.motionSample());
                }
            }
        }
        assertEquals(java.util.EnumSet.allOf(com.muoniumplayer.core.screens.hud.HudSettingsModel.MotionSample.class), covered);
    }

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

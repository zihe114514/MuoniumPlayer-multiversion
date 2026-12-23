package com.muoniumplayer.core.rendering.ui.control;

import com.muoniumplayer.testsupport.SettingsMotionContract;
import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.rendering.ui.control.ChoiceMenuLayout.Overflow.*;
import static org.junit.jupiter.api.Assertions.*;

class SettingsControlsTest {
    @Test
    void togglesStartAtTheModelValueAndReverseWithoutSharingState() {
        ToggleMotion on = new ToggleMotion(true);
        ToggleMotion off = new ToggleMotion(false);
        SettingsMotionContract.verifySwitch((target, now) -> {
            off.update(target != 0, now);
            return off.position();
        });
        assertEquals(1, on.position());
        assertEquals(1, on.tint());
        assertEquals(0, off.tint(), 1e-8);
    }

    @Test
    void sliderUsesTheSameEndpointsForLayoutHitAndDrag() {
        for (double unit : new double[]{.5, .73, 1, 2}) {
            double width = SliderScale.trackWidth(176 * unit, unit);
            assertEquals(96 * unit, width, 1e-9);
            assertEquals(-2, SliderScale.valueAt(-100, 5, width, -2, 6));
            assertEquals(6, SliderScale.valueAt(1000, 5, width, -2, 6));
            for (int i = 0; i <= 100; i++) {
                float value = SliderScale.valueAt(5 + width * i / 100, 5, width, -2, 6);
                assertEquals(i / 100d, SliderScale.ratio(value, -2, 6), 1e-6);
            }
        }
        assertEquals(1, SliderScale.trackWidth(40, 1));
        assertEquals(3, SliderScale.valueAt(99, 5, 0, 3, 10));
        assertEquals(0, SliderScale.ratio(6, 4, 4));
        assertEquals(0, SliderScale.ratio(-1, 0, 1));
        assertEquals(1, SliderScale.ratio(2, 0, 1));
    }

    @Test
    void parsesDraftsWithoutRoundingOrWritingInvalidValues() {
        assertEquals("102", SettingInput.trimSuffix("102%"));
        assertEquals("1.25", SettingInput.trimSuffix("1.25×"));
        assertEquals("-3", SettingInput.trimSuffix("-3 px"));
        assertEquals(102f, SettingInput.parseNumber("102%"));
        assertEquals(-1.25f, SettingInput.parseNumber(" -1.25 "));
        for (String invalid : new String[]{"", ".", "-", "a", "1..2", "9".repeat(50)}) {
            assertNull(SettingInput.parseNumber(invalid));
        }
        assertEquals(0x0AFF7F, SettingInput.hex(" #0aff7F "));
        assertEquals(0, SettingInput.hex("000000"));
        for (String invalid : new String[]{"", "#ABC", "12345678", "#0GGFFF", "##ffff00"}) {
            assertNull(SettingInput.hex(invalid));
        }
    }

    @Test
    void dropdownRowsExcludePaddingAndUseHalfOpenBounds() {
        for (double unit : new double[]{.5, .73, 1, 2}) {
            var menu = ChoiceMenuLayout.place(unit, 3, 10, 160, 40, 74, 0, 800, ALIGN_TOP);
            assertEquals(74 + 4 * unit, menu.y());
            double x = menu.itemX();
            assertEquals(-1, menu.itemAt(x, menu.y()));
            assertEquals(-1, menu.itemAt(x - .01, menu.itemY(0)));
            assertEquals(-1, menu.itemAt(x + menu.itemWidth(), menu.itemY(0)));
            for (int i = 0; i < 3; i++) {
                assertEquals(i, menu.itemAt(x, menu.itemY(i)));
                assertEquals(i, menu.itemAt(x, menu.itemY(i + 1) - .01));
            }
            assertEquals(-1, menu.itemAt(x, menu.itemY(3)));
        }
        var empty = ChoiceMenuLayout.place(1, 0, 0, 160, 0, 34, 0, 300, KEEP_VISIBLE);
        assertEquals(-1, empty.itemAt(20, empty.itemY(0)));
    }

    @Test
    void menusFlipAboveThenApplyTheAvailableSpacePolicy() {
        var above = ChoiceMenuLayout.place(1, 3, 0, 160, 190, 224, 8, 240, KEEP_VISIBLE);
        assertEquals(190 - 4 - 110, above.y());
        assertEquals(8, ChoiceMenuLayout.place(1, 3, 0, 160, 40, 74, 8, 160, ALIGN_TOP).y());
        assertEquals(50, ChoiceMenuLayout.place(1, 3, 0, 160, 40, 74, 8, 160, KEEP_VISIBLE).y());
    }

    @Test
    void pickerFitsBothEdgesAndSeparatesSvHueAndHexHits() {
        var anchor = new ColorPickerLayout.Anchor(490, 400, 434);
        var p = new ColorPickerLayout(1, anchor, 10, 10, 420, 500);
        assertEquals(420, p.x + p.w);
        assertEquals(392, p.y + p.h);
        assertTrue(p.inSv(p.svX, p.svY));
        assertFalse(p.inSv(p.svX + p.svSize, p.svY));
        assertTrue(p.inHue(p.hueX, p.hueY - 5));
        assertFalse(p.inHue(p.hexX, p.hexY));
        assertTrue(p.inHex(p.hexX, p.hexY));
        var below = new ColorPickerLayout(.5, new ColorPickerLayout.Anchor(8, 10, 27), 8, 8, 400, 300);
        assertEquals(8, below.x);
        assertEquals(31, below.y);
        assertEquals(78, below.svSize);
        var clipped = new ColorPickerLayout(1, null, 10, 10, 130, 110);
        assertEquals(10, clipped.x);
        assertEquals(10, clipped.y);
    }
}

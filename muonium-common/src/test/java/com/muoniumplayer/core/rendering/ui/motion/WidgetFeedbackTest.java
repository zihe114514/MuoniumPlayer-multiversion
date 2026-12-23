package com.muoniumplayer.core.rendering.ui.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WidgetFeedbackTest {
    @Test
    void hitchDoesNotSkipThePressAndHoldingDoesNotDecay() {
        WidgetFeedback.Pulse pulse = new WidgetFeedback.Pulse();
        try {
            WidgetFeedback.beginFrame(450);
            pulse.click();
            pulse.update(true, true);
            assertTrue(pulse.press() > 0 && pulse.press() < 1);
            WidgetFeedback.beginFrame(16);
            for (int i = 0; i < 20; i++) pulse.update(true, true);
            assertEquals(1f, pulse.press());
            pulse.update(true, false);
            assertTrue(pulse.press() > 0 && pulse.press() < 1);
            assertEquals(1f, pulse.hover());
        } finally {
            WidgetFeedback.endFrame();
        }
    }

    @Test
    void frameRateIndependentAndResetsOutsideFrame() {
        assertEquals(.28f, WidgetFeedback.approach(0, 1));
        try {
            WidgetFeedback.beginFrame(20);
            float once = WidgetFeedback.approach(0, 1);
            WidgetFeedback.beginFrame(10);
            assertEquals(once, WidgetFeedback.approach(WidgetFeedback.approach(0, 1), 1), 1e-6f);
            assertEquals(1f, WidgetFeedback.approach(.999f, 1));
            WidgetFeedback.beginFrame(0);
            assertEquals(.6f, WidgetFeedback.approach(.6f, 0));
        } finally {
            WidgetFeedback.endFrame();
        }
        assertEquals(.28f, WidgetFeedback.approach(0, 1));
    }

    @Test
    void clickPeaksAndReturnsWithoutLeakingIntoReusedIcons() {
        WidgetFeedback.Pulse pulse = new WidgetFeedback.Pulse();
        try {
            WidgetFeedback.beginFrame(16);
            pulse.click();
            pulse.update(true);
            assertEquals(WidgetFeedback.approach(0, 1), pulse.press());
            assertEquals(pulse.hover(), pulse.press());
            pulse.update(false);
            for (int i = 0; i < 20; i++) pulse.update(false);
            assertEquals(0f, pulse.press());
            assertEquals(0f, pulse.hover());

            pulse.click();
            pulse.update(true);
            pulse.reset();
            pulse.update(false);
            assertEquals(0f, pulse.press());
            assertEquals(0f, pulse.hover());
        } finally {
            WidgetFeedback.endFrame();
        }
    }
}

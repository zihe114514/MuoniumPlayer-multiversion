package com.muoniumplayer.core.rendering.ui.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WidgetFeedbackTest {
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
}

package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoverFlightTest {
    @Test void droppedFramesAndReversalRemainBounded() {
        double t = 0;
        for (int i = 0; i < 80; i++) {
            boolean opening = i < 5 || i >= 10 && i < 42;
            double next = TransitionCurveCache.advanceCover(t, i % 3 == 0 ? 160 : 16,
                    opening ? 360 : 260, opening);
            assertTrue(opening ? next >= t : next <= t);
            assertTrue(Math.abs(TransitionCurveCache.COVER.at(next) - TransitionCurveCache.COVER.at(t)) <= .14);
            t = next;
            if (i == 41) assertEquals(1, t);
        }
        assertEquals(0, t);
    }
}

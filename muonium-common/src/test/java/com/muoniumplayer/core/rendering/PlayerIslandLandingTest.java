package com.muoniumplayer.core.rendering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerIslandLandingTest {
    private final PlayerIslandLanding landing = new PlayerIslandLanding();

    @Test
    void ownershipDelayDoesNotSpendTheFirstVisibleFrame() {
        landing.start(-150_000_000L, 170, 26);
        landing.advance(0L);
        assertTrue(landing.active());
        assertEquals(0, landing.wave());
        assertEquals(170, landing.width(40));
        assertEquals(26, landing.height(16));
        landing.advance(16_000_000L);
        double shown = landing.wave();
        assertTrue(shown > 0 && shown < .1);
        landing.advance(15_000_000L);
        landing.advance(16_000_000L);
        assertEquals(shown, landing.wave());
        landing.advance(176_000_000L);
        assertTrue(landing.wave() > shown && landing.wave() < .5);
    }

    @Test
    void musicRowAndCompactTargetsStayContinuousAcrossRefreshRates() {
        for (int hz : new int[]{30, 60, 90, 120, 144, 240}) {
            landing.start(0, 162, 26);
            double peak = 0, previous = 162;
            int frame = 0;
            do {
                long nanos = Math.round(frame++ * 1_000_000_000.0 / hz);
                landing.advance(nanos);
                double width = landing.width(40);
                assertTrue(width <= previous && width >= 40);
                assertTrue(landing.height(16) >= 16 && landing.height(16) <= 26);
                assertEquals(162, landing.width(162));
                assertTrue(landing.wave() >= 0);
                peak = Math.max(peak, landing.wave());
                previous = width;
            } while (landing.active() && frame <= hz);
            assertFalse(landing.active());
            assertTrue(peak > .55 && peak < .6);
            assertEquals(40, landing.width(40));
            assertEquals(16, landing.height(16));
            assertEquals(0, landing.wave());
        }
    }

    @Test
    void staleHudIsDiscardedAndReopeningResetsBothClockAndPulse() {
        landing.start(10, 40, 16);
        landing.expire(260_000_010L);
        assertFalse(landing.active());
        landing.start(370_000_000L, 40, 16);
        landing.advance(370_000_000L);
        landing.advance(395_000_000L);
        assertTrue(landing.wave() > 0);
        landing.cancel();
        assertEquals(0, landing.wave());
        assertFalse(landing.active());
        landing.start(410_000_000L, 46, 14);
        landing.advance(416_000_000L);
        assertEquals(0, landing.wave());
        assertEquals(46, landing.width(40));
    }
}

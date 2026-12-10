package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkijaHudCacheTest {

    @BeforeEach
    void reset() {
        SkijaHudCache.resetForTest();
    }

    @Test
    void skipsIntermediateFramesWithinIntervalAndCompensatesDelta() {
        long t0 = 1_000_000_000L;
        assertTrue(SkijaHudCache.shouldRedrawAt(false, 1920, 1080, false, t0));
        assertEquals(0.5, SkijaHudCache.beginDrawAt(1920, 1080, 0.5, t0), 1e-6);
        SkijaHudCache.markValid();

        // 4ms later (~250 FPS): should reuse cached HUD
        long t1 = t0 + 4_000_000L;
        assertFalse(SkijaHudCache.shouldRedrawAt(false, 1920, 1080, true, t1));
        assertTrue(SkijaHudCache.isValid(1920, 1080));

        // 17ms later (> 60 FPS interval): should redraw with elapsed delta (~1.7)
        long t2 = t0 + 17_000_000L;
        assertTrue(SkijaHudCache.shouldRedrawAt(false, 1920, 1080, true, t2));
        double delta = SkijaHudCache.beginDrawAt(1920, 1080, 0.4, t2);
        assertEquals(1.7, delta, 1e-6);
    }

    @Test
    void bypassesThrottleOnScreenOpenOrResizeOrInvalidate() {
        long t0 = 2_000_000_000L;
        SkijaHudCache.beginDrawAt(1920, 1080, 1.0, t0);
        SkijaHudCache.markValid();

        long t1 = t0 + 1_000_000L;
        assertTrue(SkijaHudCache.shouldRedrawAt(true, 1920, 1080, true, t1));
        assertTrue(SkijaHudCache.shouldRedrawAt(false, 1280, 720, true, t1));

        SkijaHudCache.invalidate();
        assertFalse(SkijaHudCache.isValid(1920, 1080));
        assertTrue(SkijaHudCache.shouldRedrawAt(false, 1920, 1080, true, t1));
    }
}

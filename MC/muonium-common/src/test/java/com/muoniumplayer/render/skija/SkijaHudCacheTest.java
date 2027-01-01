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
    void invisibleHudMustClearOnceAndWakeOnResizeDirtinessOrFirstVisibleFrame() {
        var empty = new SkijaHudCache.EmptyHud();
        long t0 = 2_000_000_000L;
        SkijaHudCache.beginDrawAt(1920, 1080, 1, t0);
        SkijaHudCache.markValid();
        assertFalse(empty.skip(true, t0 + 1));
        assertTrue(SkijaHudCache.shouldRedrawAt(false, 1920, 1080, true, t0 + 1));
        SkijaHudCache.beginDrawAt(1920, 1080, 1, t0 + 1);
        SkijaHudCache.markValid();
        assertTrue(empty.skip(true, t0 + 2));
        assertFalse(empty.skip(true, t0 + 110_000_000L));
        assertTrue(empty.skip(true, t0 + 111_000_000L));
        SkijaHudCache.markDirty();
        assertFalse(empty.skip(true, t0 + 111_000_001L));
        SkijaHudCache.invalidate();
        assertFalse(empty.skip(true, t0 + 111_000_002L));
        SkijaHudCache.beginDrawAt(1280, 720, 1, t0 + 112_000_000L);
        SkijaHudCache.markValid();
        assertTrue(empty.skip(true, t0 + 112_000_001L));
        assertFalse(empty.skip(false, t0 + 112_000_002L));
        assertTrue(SkijaHudCache.shouldRedrawAt(false, 1280, 720, true, t0 + 112_000_002L));
    }

    @Test
    void playerListEdgesWakeIdleHudAndHoldingStillAllowsIdle() {
        long now = 1_000_000_000L;
        for (boolean pressed : new boolean[]{true, false}) {
            SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, now);
            now += 2_000_000_000L;
            SkijaHudCache.beginDrawAt(1920, 1080, 1, now);
            SkijaHudCache.markValid();
            SkijaHudCache.observePlayerList(!pressed);
            assertFalse(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, now + 50_000_000L));
            SkijaHudCache.observePlayerList(pressed);
            now += 51_000_000L;
            assertTrue(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, now));
            SkijaHudCache.beginDrawAt(1920, 1080, 1, now);
            SkijaHudCache.markValid();
            SkijaHudCache.observePlayerList(pressed);
            assertFalse(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, now + 1_000_000L));
            now += 17_000_000L;
            assertTrue(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, now));
        }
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

    @Test
    void dropsToIdleRateAfterHoldWindowAndRecoversImmediately() {
        long t0 = 3_000_000_000L;
        SkijaHudCache.beginDrawAt(1920, 1080, 1.0, t0);
        SkijaHudCache.markValid();

        // Enter idle and hold past 1.5s
        assertFalse(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, t0));
        long tIdle = t0 + 1_600_000_000L;
        assertTrue(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, tIdle));
        SkijaHudCache.beginDrawAt(1920, 1080, 1.0, tIdle);
        SkijaHudCache.markValid();

        // 50ms later while still idle: skipped under 10Hz idle cap
        assertFalse(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, tIdle + 50_000_000L));
        // 110ms later while idle: redrawn
        assertTrue(SkijaHudCache.shouldRedrawAt(false, true, 1920, 1080, true, tIdle + 110_000_000L));
        // Activity resumes: immediately uses 60Hz interval again
        assertTrue(SkijaHudCache.shouldRedrawAt(false, false, 1920, 1080, true, tIdle + 50_000_000L));
    }

    @Test
    void pausedSeekResumeAndLayerEdgesWakeWithoutBypassingNormalPlaybackCap() {
        var a = new SkijaHudCache.Activity();
        long now = 2_000_000_000L;
        a.observe(1, 2, 3, 400, true, false, true);
        for (int step = 0; step < 8; step++) {
            SkijaHudCache.beginDrawAt(800, 600, 1, now);
            SkijaHudCache.markValid();
            switch (step) {
                case 0 -> a.observe(1, 2, 3, 401, true, false, true);
                case 1 -> a.observe(1, 2, 3, 401, false, false, true);
                case 2 -> a.observe(1, 2, 3, 401, false, false, true);
                case 3 -> a.observe(1, 2, 3, 900, false, false, true);
                case 4 -> a.observe(1, 2, 3, 900, true, false, true);
                case 5 -> a.observe(1, 2, 4, 900, true, false, true);
                case 6 -> a.observe(1, 2, 4, 900, true, true, true);
                case 7 -> a.observe(2, 2, 4, 900, true, true, true);
            }
            assertEquals(step != 0 && step != 2, SkijaHudCache.shouldRedrawAt(
                    false, step == 1 || step == 2 || step == 3, 800, 600, true, ++now), "step " + step);
        }
    }
}

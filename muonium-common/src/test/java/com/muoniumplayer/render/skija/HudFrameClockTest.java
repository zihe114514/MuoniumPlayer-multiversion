package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class HudFrameClockTest {
    private static final long START = 1_000_000_000L;
    private static final long PERIOD = 1_000_000_000L / 60;

    @BeforeEach
    void reset() {
        SkijaHudCache.resetForTest();
    }

    @Test
    void carriesFractionalFramesAndDoesNotCatchUpAfterAStall() {
        for (int hz : new int[]{30, 59, 60, 75, 90, 120, 144, 165, 240}) {
            HudFrameClock.Cadence schedule = new HudFrameClock.Cadence();
            int draws = 0;
            for (int frame = 0; frame < hz * 10; frame++) {
                long time = START + frame * 1_000_000_000L / hz;
                if (schedule.due(time, PERIOD, false)) draws++;
                assertFalse(schedule.due(time, PERIOD, false));
            }
            assertEquals(Math.min(60, hz)*10, draws, "refresh rate " + hz);
            long wake = START + 20_000_000_000L;
            assertTrue(schedule.due(wake, PERIOD, false));
            assertFalse(schedule.due(wake + 1, PERIOD, false));
            assertTrue(schedule.due(wake + 2, PERIOD, true));
            assertFalse(schedule.due(wake + 3, PERIOD, false));
        }
    }

    @Test
    void twoComponentsShareTimeAndReadPositionOnceOnlyWithinAnActualDraw() {
        var clock = new HudFrameClock();
        var source = new AtomicLong(3000L);
        for (int i = 0; i < 2; i++) {
            long time = START + i * 23_000_000L;
            assertTrue(clock.baseDue(time, PERIOD, false));
            clock.enter();
            try {
                assertTrue(HudFrameClock.active());
                assertEquals(time, HudFrameClock.nanoTime());
                assertEquals(3000L + i, HudFrameClock.positionMillis(source::getAndIncrement));
                assertEquals(3000L + i, HudFrameClock.positionMillis(source::getAndIncrement));
            } finally {
                clock.leave();
            }
            assertEquals(i == 0 ? 1 : 2.3, clock.islandDelta(1), .000001);
        }
        assertFalse(HudFrameClock.active());
        assertEquals(3002L, HudFrameClock.positionMillis(source::getAndIncrement));
        assertEquals(3003L, HudFrameClock.positionMillis(source::getAndIncrement));
    }

    @Test
    void stationaryBaseAndActiveIslandHaveIndependentDeadlines() {
        var clock = new HudFrameClock();
        int base = 0, island = 0;
        for (int i = 0; i < 144; i++) {
            long time = START + i * 1_000_000_000L / 144;
            if (clock.baseDue(time, 100_000_000L, false)) base++;
            if (clock.islandDue(false)) island++;
        }
        assertEquals(10, base);
        assertEquals(Math.min(144, SkijaHudCache.fpsCap() == 0 ? 144 : SkijaHudCache.fpsCap()), island);
        assertTrue(clock.baseDue(START+1_000_000_000L, PERIOD, true));
        assertTrue(clock.islandDue(false));
        assertFalse(clock.baseDue(START+1_000_000_001L, PERIOD, false));
        assertTrue(clock.islandDue(true));
        clock.reset();
        assertTrue(clock.baseDue(START, PERIOD, false));
        assertEquals(.4, clock.islandDelta(.4));
    }

    @Test
    void sizeDirtyAndInteractionBypassBothClocksWithoutDelayingSubsequentIdleExit() {
        var clock = new HudFrameClock();
        for (int step = 0; step < 5; step++) {
            long time = START + step;
            if (step == 3) SkijaHudCache.markDirty();
            int width = step < 2 ? 800 : 960;
            boolean draw = SkijaHudCache.shouldRedrawAt(step == 4, false, width, 600, true, time, clock);
            assertEquals(step != 1 || !SkijaHudCache.isEnabled(), draw);
            if (draw) {
                SkijaHudCache.beginDrawAt(width, 600, 1, time);
                SkijaHudCache.markValid();
                assertTrue(clock.islandDue(false));
            }
        }
    }

    @Test
    void independentIslandKeepsElapsedTimeAcrossBaseCacheHits() {
        var clock = new HudFrameClock();
        assertTrue(clock.baseDue(START, 100_000_000L, true));
        assertEquals(.7, clock.islandDelta(.7));
        assertFalse(clock.baseDue(START + 25_000_000L, 100_000_000L, false));
        assertEquals(2.5, clock.islandDelta(.7));
        assertFalse(clock.baseDue(START + 45_000_000L, 100_000_000L, false));
        assertEquals(2.0, clock.islandDelta(.7));
        assertTrue(clock.baseDue(START + 400_000_000L, 100_000_000L, false));
        assertEquals(.7, clock.islandDelta(.7));
        assertFalse(clock.baseDue(START + 400_000_001L, 100_000_000L, false));
        assertTrue(clock.baseDue(START + 419_000_000L, PERIOD, false));
    }

    @Test
    void aFailedPlaybackReadDoesNotPublishAStaleValue() {
        var clock = new HudFrameClock();
        clock.baseDue(START, PERIOD, true);
        clock.enter();
        try {
            assertThrows(IllegalStateException.class, () -> HudFrameClock.positionMillis(() -> {
                throw new IllegalStateException("no playback owner");
            }));
            assertEquals(42L, HudFrameClock.positionMillis(() -> 42L));
        } finally {
            clock.leave();
        }
        assertFalse(HudFrameClock.active());
    }
}

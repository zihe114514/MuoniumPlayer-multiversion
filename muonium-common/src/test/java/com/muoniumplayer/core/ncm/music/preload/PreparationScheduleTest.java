package com.muoniumplayer.core.ncm.music.preload;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PreparationScheduleTest {
    private final PreparationSchedule schedule = new PreparationSchedule();

    @Test
    void shortTracksUseTheTailWindowAndUnknownDurationNeverTriggers() {
        assertFalse(schedule.armDue(10_000, 0, 8000));
        assertFalse(schedule.fmDue(5000, -1, 8000));
        assertFalse(schedule.naturalDue(10_000, 0, false));
        assertFalse(schedule.armDue(9999, 60_000, 8000));
        assertTrue(schedule.armDue(10_000, 60_000, 8000));
        assertTrue(schedule.armDue(2000, 10_000, 8000));
        assertFalse(schedule.fmDue(4999, 60_000, 8000));
        assertTrue(schedule.fmDue(5000, 60_000, 8000));
        assertTrue(schedule.fmDue(2000, 10_000, 8000));
        assertFalse(schedule.naturalDue(9999, 60_000, false));
        assertTrue(schedule.naturalDue(10_000, 60_000, false));
        assertFalse(schedule.naturalDue(29_999, 60_000, true));
        assertTrue(schedule.naturalDue(30_000, 60_000, true));
    }

    @Test
    void automixOwnsTheCooldownUntilExhaustionOrMissingTarget() {
        assertFalse(schedule.yieldToAutomix(false));
        for (long now = 0; now <= 40_000; now += 20_000) {
            assertTrue(schedule.yieldToAutomix(true));
            assertTrue(schedule.armReady(now));
            schedule.armStarted(now);
            assertFalse(schedule.armReady(now + 19_999));
        }
        assertFalse(schedule.armReady(60_000));
        assertFalse(schedule.yieldToAutomix(true));
        schedule.queueChanged();
        assertTrue(schedule.armReady(40_001));
        schedule.noArmTarget();
        assertFalse(schedule.yieldToAutomix(true));
    }

    @Test
    void changingTheNextSongDoesNotRefillFmRetriesForTheSameTrack() {
        for (long now = 0; now <= 30_000; now += 15_000) {
            assertTrue(schedule.fmReady(now));
            schedule.fmStarted(now);
            assertFalse(schedule.fmReady(now + 14_999));
            schedule.queueChanged();
        }
        assertFalse(schedule.fmReady(45_000));
        schedule.trackChanged();
        assertTrue(schedule.fmReady(45_000));
    }

    @Test
    void naturalFailureRestartsCooldownButDoesNotSpendAnotherAttempt() {
        for (long now = 0; now <= 18_000; now += 6000) {
            assertTrue(schedule.naturalReady(now));
            schedule.naturalStarted(now);
            schedule.deferNatural(now + 1000);
            assertFalse(schedule.naturalReady(now + 5999));
        }
        assertTrue(schedule.naturalExhausted());
        schedule.naturalAccepted();
        assertFalse(schedule.naturalExhausted());
        assertFalse(schedule.naturalReady(18_001));
        schedule.queueChanged();
        assertTrue(schedule.naturalReady(18_001));
    }
}

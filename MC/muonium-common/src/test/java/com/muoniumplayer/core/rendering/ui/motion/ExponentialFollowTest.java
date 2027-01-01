package com.muoniumplayer.core.rendering.ui.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExponentialFollowTest {
    private static final long MS = 1_000_000L;

    @Test
    void frameOriginsAndCounterWrapDoNotChangeElapsedTime() {
        var elapsed = new FrameDelta();
        for (long start : new long[]{0, -50 * MS, Long.MAX_VALUE - 10 * MS}) {
            elapsed.reset();
            assertEquals(12, elapsed.sample(start, 12), 0);
            assertEquals(start, elapsed.lastNanos());
            assertEquals(50, elapsed.sample(start + 50 * MS, 12), 0);
            assertEquals(0, elapsed.sample(start + 50 * MS, 12), 0);
            assertEquals(0, elapsed.sample(start + 40 * MS, 12), 0);
            assertEquals(10, elapsed.sample(start + 50 * MS, 12), 0);
        }
    }

    @Test
    void repeatedFramesAndAJumpDoNotConsumeThePreviousInterval() {
        var motion = new ExponentialFollow(0);
        assertEquals(0, motion.update(1, 50, -50 * MS), 0);
        assertEquals(.5, motion.update(1, 50, 0), 0);
        assertEquals(.5, motion.update(0, 50, 0), 0);
        assertEquals(.25, motion.update(0, 50, 50 * MS), 0);
        motion.jump(1);
        assertEquals(1, motion.value(), 0);
        assertEquals(1, motion.update(0, 50, 4000 * MS), 0);
        assertEquals(.25, motion.update(0, 50, 8000 * MS), 0);
        assertEquals(.125, motion.update(0, 50, 8050 * MS), 0);
    }

    @Test
    void settlingToleranceIsSpecificToTheConsumer() {
        var sheet = new ExponentialFollow(0);
        var prompt = new ExponentialFollow(0, .001);
        for (int sample = 0; sample <= 10; sample++) {
            sheet.update(1, 10, sample * 10 * MS);
            prompt.update(1, 10, sample * 10 * MS);
        }
        assertEquals(1, prompt.value(), 0);
        assertEquals(1 - 1.0 / 1024, sheet.value(), 0);
        assertEquals(1, sheet.update(1, 10, 140 * MS), 0);
        assertEquals(1, sheet.update(1, 10, 1000 * MS), 0);
        assertEquals(.5, sheet.update(0, 10, 1010 * MS), 0);
    }

    @Test
    void equalTimeMatchesAtDifferentRefreshRates() {
        for (int hz : new int[]{30, 60, 144}) {
            var motion = new ExponentialFollow(0);
            for (int i = 0; i * 1000 < 240 * hz; i++) {
                motion.update(1, 80, Math.round(i * 1e9 / hz));
            }
            assertEquals(.875, motion.update(1, 80, 240 * MS), 1e-12);
            assertTrue(motion.update(0, 80, 250 * MS) < .875);
        }
    }
}

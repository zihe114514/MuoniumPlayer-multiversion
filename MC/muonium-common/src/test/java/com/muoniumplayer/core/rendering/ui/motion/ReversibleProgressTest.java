package com.muoniumplayer.core.rendering.ui.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReversibleProgressTest {
    @Test void reversesFromLastFrameWithPerDirectionDurationAndSpeed() {
        var motion = new ReversibleProgress(200, 150, 40);
        assertEquals(0, motion.update(true, -40_000_000, 1));
        assertEquals(.2, motion.update(true, 0, 1), 1e-8);
        assertEquals(.2, motion.update(false, 0, 1), 1e-8);
        assertEquals(.1, motion.update(false, 15_000_000, 1), 1e-8);
        assertEquals(.5, motion.update(true, 55_000_000, 2), 1e-8);
        assertEquals(0, motion.update(false, 95_000_000, 2));
    }

    @Test void restoredMenuAndFreshRowDoNotShareProgressOrAdvanceOnAStaleFrame() {
        var menu = new ReversibleProgress(600, 360, 40);
        var row = new ReversibleProgress(220, 220, 64);
        menu.jump(true);
        assertEquals(1, menu.update(false, 0, 1));
        assertEquals(0, row.update(true, 0, 1));
        assertEquals(64.0 / 220, row.update(true, 1_000_000_000, 1), 1e-8);
        assertEquals(1 - 40.0 / 360, menu.update(false, 1_000_000_000, 1), 1e-8);
        assertEquals(1 - 40.0 / 360, menu.update(false, 900_000_000, 1), 1e-8);
        assertEquals(1 - 50.0 / 360, menu.update(false, 1_010_000_000, 1), 1e-8);
    }
}

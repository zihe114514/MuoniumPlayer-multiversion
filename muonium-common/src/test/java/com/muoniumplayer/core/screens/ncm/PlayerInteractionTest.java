package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerInteractionTest {
    private static final long MS = 1_000_000;

    @AfterEach
    void restoreClock() {
        WidgetFeedback.endFrame();
    }

    @Test
    void tapBetweenFramesCompressesThenSettlesAtDifferentRefreshRates() {
        for (int hz : new int[]{30, 60, 144, 240}) {
            WidgetFeedback.beginFrame(1000d / hz);
            ActionFeedback action = new ActionFeedback();
            action.click();
            assertTrue(action.moving());
            double smallest = 1, largest = 1;
            boolean rising = false;
            for (int i = 0; i <= hz; i++) {
                action.update(false, false, i * 1_000_000_000L / hz);
                smallest = Math.min(smallest, action.scale());
                largest = Math.max(largest, action.scale());
                if (action.rebound() > .1) rising = true;
                if (rising) assertTrue(action.press() < .7f);
            }
            assertTrue(smallest < .94 && smallest >= .89);
            assertTrue(largest > 1.02 && largest <= 1.04);
            assertEquals(1f, action.scale());
            assertFalse(action.moving());
        }
    }

    @Test
    void heldPointerStaysDownAndRebindingClearsAnInterruptedReturn() {
        WidgetFeedback.beginFrame(16);
        var tap = new ActionFeedback();
        for (int i = 0; i < 30; i++) tap.update(true, true, (i - 30) * 16 * MS);
        assertEquals(1, tap.press());
        assertEquals(0, tap.rebound());
        tap.update(true, false, 0);
        tap.update(true, false, 95 * MS);
        assertEquals(1, tap.rebound());
        tap.click();
        tap.update(true, true, 98 * MS);
        assertEquals(0, tap.rebound());
        tap.reset();
        assertEquals(1, tap.scale());
        assertEquals(0, tap.hover());
        assertFalse(tap.moving());
    }

    @Test
    void volumeOrPlayModeChangesReverseAtTheSamePaintedPosition() {
        IconTransition motion = new IconTransition();
        motion.update("low", -30 * MS);
        assertTrue(motion.stable("low"));
        motion.update("mute", 0);
        assertEquals("low", motion.previous());
        motion.update("mute", 65 * MS);
        double before = motion.mix();
        assertTrue(before > 0 && before < 1);
        motion.update("low", 65 * MS);
        assertEquals("mute", motion.previous());
        assertEquals(1 - before, motion.mix(), .000001);
        assertEquals(-1, motion.direction());
        motion.update("low", 130 * MS);
        assertTrue(motion.stable("low"));
        motion.update("high", 150 * MS);
        motion.update("mute", 160 * MS);
        assertEquals("low", motion.previous());
        motion.update("mute", 350 * MS);
        assertTrue(motion.stable("mute"));
        motion.clear();
        assertNull(motion.previous());
        assertTrue(motion.stable(null));
    }

    @Test
    void deletedKeywordsLeaveNoHitAndWrappingDoesNotFlyAcrossOtherRows() {
        var motion = new SearchHistoryMotion(0, 300, 54);
        motion.remember("removed", 0, 0, 80, true);
        motion.remember("next", 86, 0, 50, false);
        motion.remember("wrap", 0, 28, 70, false);
        assertTrue(motion.advance(0, 300));
        assertEquals(86, motion.x("next", 0, 0));
        assertEquals(0, motion.opacity("wrap", 0));
        assertTrue(motion.advance(90 * MS, 300));
        assertTrue(motion.x("next", 0, 0) > 0 && motion.x("next", 0, 0) < 86);
        assertEquals(56, motion.x("wrap", 56, 0));
        assertTrue(motion.height(26) > 26 && motion.height(26) < 54);
        assertFalse(motion.advance(100 * MS, 280));
        assertFalse(motion.advance(225 * MS, 300));
        assertEquals(0, motion.x("next", 0, 0));
        assertEquals(26, motion.height(26));
    }
}

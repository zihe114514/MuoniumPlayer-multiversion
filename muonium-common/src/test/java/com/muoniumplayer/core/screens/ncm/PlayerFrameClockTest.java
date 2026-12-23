package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerFrameClockTest {
    private static final long MS = 1_000_000L;

    @Test
    void sectionTransitionsAcceptZeroAndNegativeOriginsWithoutSwappingEarly() {
        for (long origin : new long[]{-200 * MS, 0, Long.MAX_VALUE - 50 * MS}) {
            var announcement = new AnnouncementMotion();
            var fonts = new FontPickerMotion();
            announcement.select(1);
            fonts.request("abc", 1);
            assertFalse(announcement.tick(origin, 3));
            assertFalse(fonts.tick(origin, 3));
            assertFalse(announcement.tick(origin + 70 * MS, 3));
            assertFalse(fonts.tick(origin + 70 * MS, 3));
            double alpha = announcement.alpha();
            assertFalse(announcement.tick(origin + 20 * MS, 3));
            assertEquals(alpha, announcement.alpha(), 0);
            assertFalse(announcement.tick(origin + 90 * MS, 3));
            assertTrue(fonts.tick(origin + 90 * MS, 3));
            assertEquals("abc", fonts.query());
            assertTrue(announcement.tick(origin + 120 * MS, 3));
            assertEquals(1, announcement.visible());
        }
    }

    @Test
    void frameZeroIsSharedAndTheNextFrameSeesTheActualInterval() {
        try {
            SPlayerStyle.beginFrame(0);
            assertTrue(SPlayerStyle.isFrameActive());
            assertEquals(0, SPlayerStyle.frameNanos());
            assertEquals(0, SPlayerSettingsMotion.now());
            SPlayerStyle.endFrame();
            SPlayerStyle.beginFrame(8 * MS);
            assertEquals(8, SPlayerStyle.frameMillis(), 0);
            float expected = (float) -Math.expm1(-5.53 * 8 / 140);
            assertEquals(expected, SPlayerStyle.approach(0, 1), 0);
            assertEquals(expected, SPlayerStyle.approach(0, 1), 0);
            SPlayerStyle.beginFrame(8 * MS);
            assertEquals(0, SPlayerStyle.approach(0, 1), 0);
        } finally {
            SPlayerStyle.endFrame();
        }
        assertFalse(SPlayerStyle.isFrameActive());
        assertEquals(.28f, SPlayerStyle.approach(0, 1), 0);
    }

    @Test
    void oneLongFrameKeepsThreeDistinctRecoveryPolicies() {
        var sheet = new SheetClock();
        var prompt = new NcmPromptMotion(0);
        try {
            SPlayerStyle.beginFrame(-100 * MS);
            assertEquals(0, sheet.tick(), 0);
            assertEquals(0, prompt.update(1, 50, SPlayerStyle.frameNanos()), 0);
            SPlayerStyle.beginFrame(0);
            assertEquals(100, SPlayerStyle.frameMillis(), 0);
            assertEquals(.75, prompt.update(1, 50, SPlayerStyle.frameNanos()), 0);
            sheet.restart();
            assertEquals(0, sheet.tick(), 0);
            SPlayerStyle.beginFrame(5000 * MS);
            assertEquals(1000.0 / 60, SPlayerStyle.frameMillis(), 0);
            assertEquals(.9375, prompt.update(1, 50, SPlayerStyle.frameNanos()), 0);
            assertEquals(Math.min(1, 250 * SheetClock.speed() / 460), sheet.tick(), 1e-12);
        } finally {
            SPlayerStyle.endFrame();
        }
    }

    @Test
    void cascadeAndPlainSheetsShareTimeButReverseAtTheirOwnSpeed() {
        var plain = new SheetClock();
        var cascade = SheetClock.cascade();
        try {
            SPlayerStyle.beginFrame(0);
            assertEquals(0, plain.tick(), 0);
            assertEquals(0, cascade.tick(), 0);
            SPlayerStyle.beginFrame(50 * MS);
            double speed = SheetClock.speed();
            double shown = plain.tick();
            assertEquals(50 * speed / 460, shown, 1e-12);
            assertEquals(shown, plain.tick(), 0);
            assertEquals(50 * speed / 1150, cascade.tick(), 1e-12);
            plain.requestDismiss();
            plain.restart();
            SPlayerStyle.beginFrame(150 * MS);
            assertEquals(shown, plain.tick(), 0);
            SPlayerStyle.beginFrame(160 * MS);
            assertEquals(shown - 10 * speed / 300, plain.tick(), 1e-12);
            SPlayerStyle.beginFrame(200 * MS);
            assertEquals(0, plain.tick(), 0);
            assertTrue(plain.isGone());
            assertFalse(cascade.isDismissing());
        } finally {
            SPlayerStyle.endFrame();
        }
    }

    @Test
    void iconSwapStartingAtZeroDoesNotSkipTheTransition() {
        var button = SPlayerButton.icon("play", SPlayerButton.Variant.SECONDARY)
                .iconSwap("pause", () -> true);
        button.advanceIconSwap(0);
        assertEquals(0, button.swapProgressForTest(), 0);
        button.advanceIconSwap(40 * MS);
        assertEquals(TransitionCurveCache.MOTION.at(40 * SheetClock.speed() / 300),
                button.swapProgressForTest(), 1e-12);
    }
}

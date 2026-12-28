package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.download.DownloadCatalog.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class DownloadMotionTest {
    private static final long MS = 1_000_000L;

    @Test void progressIsTimeBasedAndFinishesBeforeTheTrackLeaves() {
        for (int hz : new int[]{30, 60, 144}) {
            var motion = new DownloadMotion();
            motion.sample(DOWNLOADING, 10, -MS);
            motion.sample(DOWNLOADING, 65, 0);
            for (int i = 1; i <= hz; i++) {
                long now = 1000 * MS * i / hz;
                motion.sample(DOWNLOADING, 65, now);
                assertTrue(motion.fraction() >= .1 && motion.fraction() <= .65);
            }
            assertEquals(.65, motion.fraction());
            motion.sample(INSTALLED, 100, 1010 * MS);
            assertEquals(1, motion.flash(1010 * MS));
            motion.sample(INSTALLED, 100, 1440 * MS);
            assertEquals(1, motion.fraction());
            assertEquals(1, motion.visibility());
            motion.sample(INSTALLED, 100, 1700 * MS);
            assertEquals(0, motion.visibility());
            assertEquals(0, motion.flash(2000 * MS));
        }
    }

    @Test void interruptedAndRestartedTasksDoNotShowStaleProgress() {
        var motion = new DownloadMotion();
        motion.sample(DOWNLOADING, 78, 0);
        motion.sample(WAITING_NETWORK, 79, 10 * MS);
        assertEquals(.79, motion.fraction());
        motion.sample(DOWNLOADING, 5, 100 * MS);
        assertEquals(.05, motion.fraction());
        motion.sample(INSTALLING, -1, 200 * MS);
        assertTrue(motion.indeterminate());
        motion.sample(FAILED, 0, 300 * MS);
        assertEquals(0, motion.flash(300 * MS));
        motion.sample(DOWNLOADING, 30, 320 * MS);
        assertEquals(.30, motion.fraction());
        motion.sample(RESTART_REQUIRED, 100, 400 * MS);
        assertEquals(1, motion.flash(400 * MS));
    }

    @Test void rapidFilterChangesCommitOnlyTheLastChoiceAtZeroAlpha() {
        var filter = new DownloadMotion.Filter();
        filter.select(2);
        assertFalse(filter.interactive());
        assertFalse(filter.tick(0));
        assertFalse(filter.tick(60 * MS));
        assertTrue(filter.alpha() > 0 && filter.alpha() < 1);
        filter.select(13);
        assertTrue(filter.tick(140 * MS));
        assertEquals(13, filter.current());
        assertEquals(0, filter.alpha());
        assertFalse(filter.interactive());
        filter.tick(280 * MS);
        assertTrue(filter.interactive());
        filter.select(16);
        filter.tick(290 * MS);
        filter.tick(330 * MS);
        filter.select(13);
        assertFalse(filter.tick(340 * MS));
        assertFalse(filter.tick(480 * MS));
        assertTrue(filter.interactive());
    }
}

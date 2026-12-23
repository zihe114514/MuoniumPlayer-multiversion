package com.muoniumplayer.core.ncm.music.queue;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.CloudMusic.PlayMode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QueueNavigationTest {
    @Test
    void manualBoundariesDoNotWriteTheGlobalCursor() {
        int before = CloudMusic.curIdx;
        for (PlayMode mode : PlayMode.values()) {
            boolean sequential = mode == PlayMode.Sequential;
            assertEquals(-1, QueueNavigation.manual(0, 0, -1, mode));
            assertEquals(sequential ? -1 : 2, QueueNavigation.manual(0, 3, -1, mode));
            assertEquals(sequential ? -1 : 0, QueueNavigation.manual(2, 3, 1, mode));
            assertEquals(sequential ? -1 : 0, QueueNavigation.manual(0, 1, 1, mode));
            assertEquals(2, QueueNavigation.manual(3, 3, -1, mode));
            assertEquals(1, QueueNavigation.manual(0, 3, 1, mode));
        }
        assertEquals(before, CloudMusic.curIdx);
    }

    @Test
    void singleRepeatHonorsOnlyExplicitPendingCopies() {
        assertEquals(-1, preview(0, PlayMode.LoopSingle, false));
        assertEquals(0, finish(0, PlayMode.LoopSingle, false).index());
        assertEquals(1, preview(0, PlayMode.LoopSingle, true));
        assertEquals(1, finish(0, PlayMode.LoopSingle, true).index());
    }

    @Test
    void randomDoesNotPromiseTheFirstSongBeforeReshuffling() {
        assertEquals(-1, preview(2, PlayMode.Random, false));
        assertEquals(new QueueNavigation.Advance(0, true, true), finish(2, PlayMode.Random, false));
        assertEquals(0, preview(2, PlayMode.LoopInList, false));
        assertEquals(new QueueNavigation.Advance(0, true, false), finish(2, PlayMode.LoopInList, false));
        assertEquals(new QueueNavigation.Advance(3, false, false), finish(2, PlayMode.Sequential, false));
    }

    @Test
    void fmEndsLinearlyAndManualMoveIsNotAppliedTwice() {
        for (PlayMode mode : PlayMode.values()) {
            assertEquals(1, QueueNavigation.preview(0, 3, mode, true, false, false));
            assertEquals(-1, QueueNavigation.preview(2, 3, mode, true, false, false));
            assertEquals(3, QueueNavigation.finish(2, 3, mode, true, false, false).index());
            assertEquals(-1, QueueNavigation.preview(1, 3, mode, false, true, true));
            assertEquals(1, QueueNavigation.finish(1, 3, mode, false, true, true).index());
        }
    }

    private static int preview(int index, PlayMode mode, boolean pending) {
        return QueueNavigation.preview(index, 3, mode, false, pending, false);
    }

    private static QueueNavigation.Advance finish(int index, PlayMode mode, boolean pending) {
        return QueueNavigation.finish(index, 3, mode, false, pending, false);
    }
}

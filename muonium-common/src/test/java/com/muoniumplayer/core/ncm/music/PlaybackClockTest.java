package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackClockTest {
    private final AtomicLong ms = new AtomicLong();
    private final PlaybackClock clock = new PlaybackClock(() -> ms.get() * 1_000_000L);

    @Test void callbackGapsAreBoundedAndSmallJitterCannotRewind() {
        assertEquals(100, clock.position(1, 2, 100, 0, false, 500));
        ms.set(25);
        assertEquals(125, clock.position(1, 2, 100, 0, false, 500));
        assertEquals(125, clock.position(1, 2, 110, 0, false, 500));
        ms.set(2500);
        assertEquals(610, clock.position(1, 2, 110, 0, false, 500));
        assertEquals(600, clock.position(1, 2, 110, 600, false, 500));
    }

    @Test void resumingDoesNotCountTimeSpentPaused() {
        clock.position(1, 2, 750, 0, true, 500);
        ms.set(30_000);
        assertEquals(750, clock.position(1, 2, 750, 0, false, 500));
        ms.addAndGet(15);
        assertEquals(765, clock.position(1, 2, 750, 0, false, 500));
    }

    @Test void repeatedTrackSessionAndSeekDiscardEarlierAnchors() {
        clock.position(1, 2, 100, 0, false, 500);
        ms.set(50);
        assertEquals(150, clock.position(1, 2, 100, 0, false, 500));
        assertEquals(0, clock.position(2, 2, 0, 0, false, 500));
        assertEquals(5000, clock.position(2, 2, 5000, 0, false, 500));
        assertEquals(300, clock.position(2, 2, 300, 0, false, 500));
        assertEquals(250, clock.position(2, 3, 250, 0, false, 500));
    }
}

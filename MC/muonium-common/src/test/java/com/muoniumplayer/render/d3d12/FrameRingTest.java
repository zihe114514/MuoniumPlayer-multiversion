package com.muoniumplayer.render.d3d12;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrameRingTest {
    @Test void abandoningAReservedPanelStillWaitsForItsCommands() {
        FrameRing ring = new FrameRing();
        var first = ring.acquire(0, 0);
        ring.discard(first, 7);
        assertFalse(ring.hasPending());
        assertNull(ring.take());
        assertNotNull(ring.acquire(0, 0));
        assertNotNull(ring.acquire(0, 0));
        assertNull(ring.acquire(100, 6, 100));
        assertSame(first, ring.acquire(0, 7, 0));
        assertThrows(IllegalArgumentException.class, () -> ring.discard(first, 7));
    }

    @Test void displayCopiesAndGlReturnsCannotReleaseEachOther() {
        FrameRing ring = new FrameRing();
        FrameRing.Slot first = ring.acquire(0, 0, 0);
        ring.submit(first, 4, 1);
        ring.publish(4);
        ring.releaseLayer(ring.take(), 12);
        assertNotNull(ring.acquire(0, 0, 0));
        assertNotNull(ring.acquire(0, 0, 0));
        assertNull(ring.acquire(100, 4, 11));
        assertNull(ring.acquire(100, 3, 12));
        assertSame(first, ring.acquire(0, 4, 12));
        ring.submit(first, 5, 2);
        ring.publish(5);
        ring.release(ring.take(), 22);
        assertNull(ring.acquire(21, 5, 100));
        assertSame(first, ring.acquire(22, 5, 12));
        ring.submit(first, 6, 3);
        ring.publish(6);
        ring.releaseLayer(ring.take(), 0);
        assertNull(ring.acquire(22, 5, 12));
        assertSame(first, ring.acquire(22, 6, 12));
    }

    @Test void windowProducerRequiresBothFencesBeforeReplayingTransitionLists() {
        FrameRing ring = new FrameRing();
        for (int i = 1; i <= 3; i++) {
            ring.submit(ring.acquire(0, 0), 10L * i, i);
            ring.publish(10L * i);
            ring.release(ring.take(), i);
        }
        assertNull(ring.acquire(3, 9));
        assertNull(ring.acquire(0, 30));
        assertEquals(0, ring.acquire(1, 10).index());
        assertNull(ring.acquire(3, 19));
        assertEquals(1, ring.acquire(2, 20).index());
    }

    @Test void publishOnlyFinishedFramesAndSkipStaleOnes() {
        FrameRing ring = new FrameRing();
        for (int i = 1; i <= 3; i++) ring.submit(ring.acquire(0), i, 10L * i);
        assertNull(ring.acquire(0));
        ring.publish(0);
        assertNull(ring.take());
        ring.publish(1);
        assertTrue(ring.hasPending());
        ring.publish(3);
        assertFalse(ring.hasPending());
        FrameRing.Slot newest = ring.take();
        assertEquals(30, newest.revision());
        assertNull(ring.take());
        assertNotSame(newest, ring.acquire(0));
        assertNotSame(newest, ring.acquire(0));
        assertNull(ring.acquire(0));
    }

    @Test void queuedReturnDoesNotGrantWriteAccessUntilGlCompletes() {
        FrameRing ring = new FrameRing();
        FrameRing.Slot held = ring.acquire(0);
        ring.submit(held, 7, 9);
        ring.publish(7);
        assertSame(held, ring.take());
        ring.submit(ring.acquire(0), 8, 10);
        ring.submit(ring.acquire(0), 9, 11);
        assertNull(ring.acquire(100));
        ring.release(held, 7);
        assertNull(ring.acquire(6));
        assertSame(held, ring.acquire(7));
        assertEquals(7, held.returnValue());
        assertThrows(IllegalArgumentException.class, () -> ring.submit(held, 9, 12));
        assertThrows(IllegalStateException.class, () -> ring.release(held, 10));
    }

    @Test void slowReaderNeverRegressesWhenTheRingWraps() {
        FrameRing ring = new FrameRing();
        FrameRing.Slot displayed = null;
        long returned = 0;
        for (int i = 1; i <= 10_000; i++) {
            FrameRing.Slot writing = ring.acquire(returned);
            assertNotNull(writing);
            assertNotSame(displayed, writing);
            ring.submit(writing, i, i * 3L);
            ring.publish(i);
            if (i % 11 != 0) continue;
            FrameRing.Slot next = ring.take();
            assertEquals(i * 3L, next.revision());
            if (displayed != null) ring.release(displayed, returned = displayed.readyValue());
            displayed = next;
        }
    }
}

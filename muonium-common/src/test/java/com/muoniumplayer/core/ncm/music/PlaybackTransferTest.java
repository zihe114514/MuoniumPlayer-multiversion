package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackTransferTest {
    @Test
    void cancellationClosesAnExclusiveReaderOffCallerAndLeavesTheNextWorkerClean() throws Exception {
        PlaybackTransfer request = new PlaybackTransfer();
        AtomicInteger closed = new AtomicInteger();
        AtomicReference<Thread> worker = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        try (var scope = request.bind()) {
            var token = PlaybackTransfer.decodeToken();
            try (InputStream read = PlaybackTransfer.watch(new InputStream() {
                public int read() { return -1; }
                public void close() {
                    closed.incrementAndGet();
                    worker.set(Thread.currentThread());
                    done.countDown();
                }
            })) {
                request.cancel();
                request.cancel();
                assertTrue(token.isCancelled());
                assertTrue(done.await(3, TimeUnit.SECONDS));
                assertNotSame(Thread.currentThread(), worker.get());
            }
            assertEquals(1, closed.get());
            assertThrows(InterruptedIOException.class, () -> PlaybackTransfer.watch(InputStream.nullInputStream()));
        }
        assertFalse(PlaybackTransfer.cancelled());
        assertFalse(PlaybackTransfer.decodeToken().isCancelled());
    }

    @Test
    void completionBeforeWaitingIsRetainedAndInterruptionIsNotConsumed() {
        SelectionSignal signal = new SelectionSignal();
        signal.signal();
        assertTrue(signal.awaitTick(0));
        Thread.currentThread().interrupt();
        try {
            assertFalse(signal.awaitTick(0));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }
}

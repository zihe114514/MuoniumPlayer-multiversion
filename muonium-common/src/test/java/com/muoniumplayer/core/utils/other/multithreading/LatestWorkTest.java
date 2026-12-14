package com.muoniumplayer.core.utils.other.multithreading;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class LatestWorkTest {
    @Test void replacesBacklogAndInvalidatesAlreadyDispatchedTickets() throws Exception {
        LatestWork work = new LatestWork("test-latest", 1);
        CompletableFuture<LatestWork.Ticket> started = new CompletableFuture<>();
        CompletableFuture<LatestWork.Ticket> finished = new CompletableFuture<>();
        AtomicInteger obsolete = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        try {
            work.submit(ticket -> {
                started.complete(ticket);
                try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            LatestWork.Ticket first = started.get(5, TimeUnit.SECONDS);
            assertTrue(first.current());
            for (int i = 0; i < 1000; i++) work.submit(ticket -> obsolete.incrementAndGet());
            work.submit(finished::complete);
            assertFalse(first.current());
            assertFalse(finished.isDone());
            release.countDown();
            LatestWork.Ticket last = finished.get(5, TimeUnit.SECONDS);
            assertEquals(0, obsolete.get());
            assertTrue(last.current());
            work.invalidate();
            assertFalse(last.current());
        } finally {
            release.countDown();
            work.invalidate();
        }
    }
}

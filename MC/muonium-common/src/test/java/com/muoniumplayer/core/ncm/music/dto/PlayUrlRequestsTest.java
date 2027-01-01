package com.muoniumplayer.core.ncm.music.dto;

import com.muoniumplayer.core.utils.Tuple;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PlayUrlRequestsTest {
    @Test void differentQualityCannotBorrowInflightUrl() throws Exception {
        var requests = new PlayUrlRequests();
        var entered = new CountDownLatch(1);
        var waiting = new CountDownLatch(1);
        var first = new FutureTask<>(() -> requests.resolve("low", () -> {
            entered.countDown();
            try { assertTrue(waiting.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            return new Tuple<>("low", "mp3");
        }, 5));
        new Thread(first).start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        var high = new Tuple<>("high", "flac");
        waiting.countDown();
        assertSame(high, requests.resolve("high", () -> high, 5));
        assertNotNull(first.get(5, TimeUnit.SECONDS));
    }

    @Test void cancelledCallerDoesNotStartResolution() throws Exception {
        var task = new FutureTask<>(() -> {
            Thread.currentThread().interrupt();
            assertNull(new PlayUrlRequests().resolve("high", () -> fail("unexpected work"), 1));
            return Thread.currentThread().isInterrupted();
        });
        new Thread(task).start();
        assertTrue(task.get(5, TimeUnit.SECONDS));
    }

    @Test
    void waiterTimeoutDoesNotCancelOwnerOrCacheItsResult() throws Exception {
        var requests = new PlayUrlRequests();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var stream = new Tuple<>("first", "flac");
        var first = new FutureTask<>(() -> requests.resolve(() -> {
            entered.countDown();
            try {
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            return stream;
        }, 5));
        new Thread(first).start();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertNull(requests.resolve(() -> fail("second owner"), 0));
        } finally {
            release.countDown();
        }
        assertSame(stream, first.get(5, TimeUnit.SECONDS));
        assertNull(requests.resolve(() -> null, 5));
    }

    @Test
    void failedRequestDoesNotBlockRetry() {
        var requests = new PlayUrlRequests();
        assertThrows(IllegalStateException.class, () -> requests.resolve(
                () -> { throw new IllegalStateException("offline"); }, 1));
        var stream = new Tuple<>("retry", "flac");
        assertSame(stream, requests.resolve(() -> stream, 1));
    }

    @Test
    void interruptedSourceWaitCancelsWorkerAndPreservesInterrupt() throws Exception {
        var started = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var blocker = new CountDownLatch(1);
        var task = new FutureTask<>(() -> {
            String value = StreamResolver.await(() -> {
                started.countDown();
                try {
                    blocker.await();
                    return "late";
                } finally {
                    stopped.countDown();
                }
            }, "offline", 10, "test");
            return value == null && Thread.currentThread().isInterrupted();
        });
        Thread waiter = new Thread(task);
        waiter.start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            waiter.interrupt();
            assertTrue(task.get(5, TimeUnit.SECONDS));
            assertTrue(stopped.await(5, TimeUnit.SECONDS));
        } finally {
            blocker.countDown();
        }
    }
}

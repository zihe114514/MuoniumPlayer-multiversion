package com.muoniumplayer.core.utils.other.multithreading;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class BackgroundWorkTest {
    @Test
    void cancelOnlyTheSelectedJobAndReuseWorkersWithoutLeakingInterrupts() throws Exception {
        int workers = BackgroundWork.maxConcurrency();
        CountDownLatch entered = new CountDownLatch(workers);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        List<FutureTask<Void>> running = new ArrayList<>();
        AtomicBoolean stale = new AtomicBoolean();
        AtomicBoolean dirty = new AtomicBoolean();
        try {
            for (int i = 0; i < workers; i++) {
                running.add(BackgroundWork.submitCancellable(() -> {
                    entered.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException cancelled) {
                        interrupted.countDown();
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            FutureTask<Void> obsolete = BackgroundWork.submitCancellable(() -> stale.set(true));
            assertTrue(obsolete.cancel(true));
            FutureTask<Void> next = BackgroundWork.submitCancellable(
                    () -> dirty.set(Thread.currentThread().isInterrupted()));
            assertTrue(running.get(0).cancel(true));
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            next.get(5, TimeUnit.SECONDS);
            assertFalse(stale.get());
            assertFalse(dirty.get());
            assertFalse(next.cancel(true));
        } finally {
            release.countDown();
            for (FutureTask<Void> job : running) if (!job.isCancelled()) job.get(5, TimeUnit.SECONDS);
        }
    }
}

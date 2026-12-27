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
            // All ordinary workers are blocked. Manual playback must still run.
            BackgroundWork.submitPlayback(() -> dirty.set(Thread.currentThread().isInterrupted()))
                    .get(5, TimeUnit.SECONDS);
            assertFalse(dirty.get());
            var promotedCalls = new java.util.concurrent.atomic.AtomicInteger();
            FutureTask<Void> promoted = BackgroundWork.submitCancellable(promotedCalls::incrementAndGet,
                    BackgroundWork.Priority.PREPARE);
            BackgroundWork.promotePlayback(promoted);
            BackgroundWork.promotePlayback(promoted);
            promoted.get(5, TimeUnit.SECONDS);
            assertEquals(1, promotedCalls.get());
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

    @Test
    void deepBacklogDropsCancelledFuturesAndLeavesRoomForOldestMaintenance() throws Exception {
        int workers = BackgroundWork.maxConcurrency();
        CountDownLatch entered = new CountDownLatch(workers);
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch rest = new CountDownLatch(1);
        List<FutureTask<Void>> jobs = new ArrayList<>();
        List<Integer> order = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            for (int i = 0; i < workers; i++) {
                CountDownLatch gate = i == 0 ? first : rest;
                jobs.add(BackgroundWork.submitCancellable(() -> {
                    entered.countDown();
                    try { gate.await(); }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                }));
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            for (int i = 0; i < 500; i++) {
                assertTrue(BackgroundWork.submit(() -> order.add(-1)).cancel(false));
            }
            assertEquals(0, BackgroundWork.stats().queued());
            for (int i = 0; i < 128; i++) {
                int index = i;
                jobs.add(BackgroundWork.submitCancellable(() -> order.add(index)));
            }
            jobs.add(BackgroundWork.submitCancellable(() -> order.add(129), BackgroundWork.Priority.PREPARE));
            jobs.add(BackgroundWork.submitCancellable(() -> order.add(130), BackgroundWork.Priority.MANUAL));
            first.countDown();
            for (int i = workers; i < jobs.size(); i++) jobs.get(i).get(5, TimeUnit.SECONDS);
            assertEquals(0, order.get(0));
            assertTrue(order.indexOf(130) > 0 && order.indexOf(130) <= 2);
            assertTrue(order.indexOf(129) > order.indexOf(130) && order.indexOf(129) <= 6);
            assertEquals(130, order.size());
            assertFalse(order.contains(-1));
        } finally {
            first.countDown();
            rest.countDown();
            for (FutureTask<Void> job : jobs) job.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void manualAndNaturalPreparationOvertakeRecentMaintenanceButNotAnOldBacklog() throws Exception {
        int workers = BackgroundWork.maxConcurrency();
        CountDownLatch entered = new CountDownLatch(workers);
        CountDownLatch firstRelease = new CountDownLatch(1);
        CountDownLatch remainingRelease = new CountDownLatch(1);
        List<FutureTask<Void>> tasks = new ArrayList<>();
        List<String> order = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            for (int i = 0; i < workers; i++) {
                CountDownLatch gate = i == 0 ? firstRelease : remainingRelease;
                tasks.add(BackgroundWork.submitCancellable(() -> {
                    entered.countDown();
                    try {
                        gate.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            for (int i = 0; i < 18; i++) {
                String name = "normal" + i;
                tasks.add(BackgroundWork.submitCancellable(() -> order.add(name)));
            }
            tasks.add(BackgroundWork.submitCancellable(() -> order.add("natural"), BackgroundWork.Priority.PREPARE));
            tasks.add(BackgroundWork.submitCancellable(() -> order.add("manual"), BackgroundWork.Priority.MANUAL));
            assertTrue(BackgroundWork.stats().queued() >= 20);
            firstRelease.countDown();
            for (int i = workers; i < tasks.size(); i++) tasks.get(i).get(5, TimeUnit.SECONDS);
            assertEquals(20, order.size());
            assertEquals("normal0", order.get(0));
            assertTrue(order.indexOf("manual") < order.indexOf("natural"));
            assertTrue(order.indexOf("natural") < order.indexOf("normal17"));
            order.remove("manual");
            order.remove("natural");
            for (int i = 0; i < 18; i++) assertEquals("normal" + i, order.get(i));
        } finally {
            firstRelease.countDown();
            remainingRelease.countDown();
            for (FutureTask<Void> task : tasks) task.get(5, TimeUnit.SECONDS);
        }
    }
}

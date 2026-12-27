package com.muoniumplayer.core.ncm.music.preload;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AudioPrefetchTest {
    private final ArrayDeque<Runnable> waiting = new ArrayDeque<>();
    private final AudioPrefetch prefetch = new AudioPrefetch(new Object(), task -> {
        var completion = new CompletableFuture<Void>();
        waiting.add(() -> {
            try {
                task.run();
                completion.complete(null);
            } catch (Throwable failure) {
                completion.completeExceptionally(failure);
                throw failure;
            }
        });
        return completion;
    });

    @Test
    void cacheHitsDeferTheProbeButOnlyMissesChargeTheBudget() {
        assertFalse(prefetch.due(2999, 60_000));
        assertFalse(prefetch.due(3000, 0));
        assertTrue(prefetch.due(3000, 60_000));
        prefetch.start(0, () -> true, hit -> assertTrue(hit.current()));
        assertTrue(prefetch.running());
        waiting.remove().run();
        assertFalse(prefetch.ready(59_999));
        for (long now = 60_000; now <= 120_000; now += 60_000) {
            assertTrue(prefetch.ready(now));
            prefetch.start(now, () -> true, miss -> {
                assertTrue(miss.claimMiss());
                assertFalse(miss.claimMiss());
            });
            waiting.remove().run();
        }
        assertFalse(prefetch.ready(180_000));
        prefetch.reset();
        assertTrue(prefetch.ready(120_001));
    }

    @Test
    void cancellingDuringResolutionCannotChargeOrReleaseTheReplacement() {
        prefetch.start(0, () -> true, old -> {
            prefetch.reset();
            prefetch.start(1, () -> true, next -> assertTrue(next.claimMiss()));
            assertFalse(old.current());
            assertFalse(old.claimMiss());
        });
        waiting.remove().run();
        assertTrue(prefetch.running());
        prefetch.start(90_000, () -> true, ignored -> fail("duplicate"));
        assertEquals(1, waiting.size());
        waiting.remove().run();
        assertFalse(prefetch.running());
        assertTrue(prefetch.ready(60_001));
    }

    @Test
    void queueOrSessionChangesInvalidateWorkBeforeAndAfterCacheLookup() {
        var valid = new AtomicBoolean(true);
        prefetch.start(0, valid::get, ignored -> fail("stale queued work"));
        valid.set(false);
        waiting.remove().run();
        assertFalse(prefetch.running());
        valid.set(true);
        prefetch.start(60_000, valid::get, attempt -> {
            valid.set(false);
            assertFalse(attempt.claimMiss());
        });
        waiting.remove().run();
        prefetch.start(120_000, valid::get, ignored -> fail("invalid at submission"));
        assertTrue(waiting.isEmpty());
    }

    @Test
    void cancellingAPendingTaskPreservesCooldownAndSkipsItsBody() {
        prefetch.start(0, () -> true, ignored -> fail("cancelled before start"));
        prefetch.cancel();
        assertFalse(prefetch.running());
        assertFalse(prefetch.ready(59_999));
        waiting.remove().run();
        assertTrue(prefetch.ready(60_000));
    }

    @Test
    void cancellationFollowsTheOwnerOfTheTransfer() {
        var aborted = new AtomicBoolean();
        prefetch.start(0, () -> true, attempt -> {
            assertTrue(attempt.claimMiss());
            assertTrue(attempt.beginTransfer(null, null, () -> aborted.set(true)));
            prefetch.cancel();
            assertTrue(aborted.get());
        });
        waiting.remove().run();
        prefetch.reset();
        aborted.set(false);
        prefetch.start(1, () -> true, attempt -> {
            assertTrue(attempt.claimMiss());
            assertTrue(attempt.beginTransfer(null, null, () -> aborted.set(true)));
            var joined = prefetch.transferring(null, null);
            assertNotNull(joined);
            assertFalse(AudioPrefetch.waiting(joined, false, 8_000_000_000L, System.nanoTime()));
            attempt.noteProgress();
            assertTrue(AudioPrefetch.waiting(joined, false, 8_000_000_000L, System.nanoTime()));
            assertFalse(AudioPrefetch.waiting(joined, true, 90_000_000_000L, System.nanoTime()));
            prefetch.cancel();
            assertFalse(aborted.get());
            joined.cancel(false);
            assertTrue(aborted.get());
        });
        waiting.remove().run();
    }

    @Test
    void rejectedWorkReleasesTheSlotWithoutSpendingAMiss() {
        var rejected = new AudioPrefetch(new Object(), task ->
                CompletableFuture.failedFuture(new IllegalStateException("closed")));
        rejected.start(0, () -> true, ignored -> fail());
        assertFalse(rejected.running());
        assertFalse(rejected.ready(59_999));
        assertTrue(rejected.ready(60_000));
    }
}

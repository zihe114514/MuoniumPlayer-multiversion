package com.muoniumplayer.core.ncm.music.switching;

import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Share one lookup between prefetch and an explicit selection. Only the last waiter cancels it. */
final class SwitchRequests<K,V> {
    private static final class Job<V> extends FutureTask<V> {
        int users;
        Job(Callable<V> body) { super(body); }
    }

    private final Map<K, Job<V>> running = new HashMap<>();
    private final Executor executor;

    SwitchRequests(Executor executor) { this.executor = executor; }

    V resolve(K key, Callable<V> body, BooleanSupplier current) {
        if (Thread.currentThread().isInterrupted() || !current.getAsBoolean()) return null;
        Job<V> job;
        synchronized (running) {
            job = running.get(key);
            if (job == null) {
                job = new Job<>(body);
                running.put(key, job);
                try {
                    executor.execute(job);
                } catch (RejectedExecutionException saturated) {
                    running.remove(key, job);
                    PlaybackPerformance.Count.SWITCH_BUSY.mark();
                    return null;
                }
            } else PlaybackPerformance.Count.SWITCH_JOINED.mark();
            job.users++;
        }
        try {
            while (!Thread.currentThread().isInterrupted() && current.getAsBoolean()) {
                try {
                    V value = job.get(40, TimeUnit.MILLISECONDS);
                    return current.getAsBoolean() ? value : null;
                } catch (TimeoutException waiting) {
                    // The coordinator enforces the deadline. Recheck playback ownership between events.
                }
            }
            return null;
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return null;
        } catch (CancellationException cancelled) {
            return null;
        } catch (ExecutionException failed) {
            throw new IllegalStateException("Source search failed", failed.getCause());
        } finally {
            synchronized (running) {
                if (--job.users == 0) {
                    running.remove(key, job);
                    if (job.cancel(true)) PlaybackPerformance.Count.SWITCH_CANCELLED.mark();
                }
            }
        }
    }
}

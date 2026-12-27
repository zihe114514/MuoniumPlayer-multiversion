package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Per-account membership. The UI never waits for a provider, even during the first page. */
public final class FavoriteIndex {
    private static final long RETRY = TimeUnit.SECONDS.toNanos(15);
    private static final long FRESH = TimeUnit.MINUTES.toNanos(10);
    private static final Executor WORKERS = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), work -> {
                Thread thread = new Thread(work, "Muonium-Favorites");
                thread.setDaemon(true);
                return thread;
            });

    @FunctionalInterface
    public interface Loader {
        boolean load(Load page) throws Exception;
    }

    private final MusicPlatform platform;
    private final LongSupplier clock;
    private final Executor executor;
    private MusicSourceIdentity owner;
    private Set<String> known = new HashSet<>();
    private Set<String> limited = new HashSet<>();
    private Load active;
    private long nextAttempt;
    private boolean waiting;

    public FavoriteIndex(MusicPlatform platform) {
        this(platform, WORKERS, System::nanoTime);
    }

    FavoriteIndex(MusicPlatform platform, Executor executor, LongSupplier clock) {
        this.platform = platform;
        this.executor = executor;
        this.clock = clock;
    }

    public synchronized void clear() {
        owner = MusicSourceIdentity.capture(platform);
        known = new HashSet<>();
        limited = new HashSet<>();
        active = null;
        waiting = false;
    }

    private void checkAccount() {
        if (owner == null || owner.invalidated()) clear();
    }

    public synchronized boolean contains(String id) {
        checkAccount();
        if (active != null) {
            Boolean change = active.edits.get(id);
            if (change != null) return change;
            if (active.incoming.contains(id)) return true;
        }
        return known.contains(id) || limited.contains(id);
    }

    public synchronized void change(MusicSourceIdentity account, String id, boolean liked) {
        checkAccount();
        if (!owner.equals(account) || id == null || id.isBlank()) return;
        if (active != null) active.edits.put(id, liked);
        if (liked) known.add(id);
        else {
            known.remove(id);
            limited.remove(id);
        }
    }

    public void ensure(Loader loader) { request(false, loader); }

    public void request(boolean force, Loader loader) {
        Load job;
        synchronized (this) {
            checkAccount();
            if (active != null || !force && waiting && clock.getAsLong() - nextAttempt < 0) return;
            active = job = new Load(owner);
        }
        try {
            executor.execute(() -> {
                long start = System.nanoTime();
                boolean complete = false;
                try {
                    complete = job.current() && loader.load(job);
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                } catch (Exception failure) {
                    // Keep the previous complete snapshot. A later request can retry after backoff.
                } finally {
                    finish(job, complete);
                    PlaybackPerformance.elapsed(PlaybackPerformance.Metric.FAVORITE_LOAD, start);
                }
            });
        } catch (RejectedExecutionException busy) {
            finish(job, false);
        }
    }

    private synchronized void finish(Load job, boolean complete) {
        if (job != active || owner.invalidated()) return;
        if (complete) {
            for (var entry : job.edits.entrySet()) {
                if (entry.getValue()) job.incoming.add(entry.getKey());
                else job.incoming.remove(entry.getKey());
            }
            if (job.limited) limited = job.incoming;
            else {
                known = job.incoming;
                limited = new HashSet<>();
            }
            PlaybackPerformance.Count.FAVORITE_LOADED.mark();
        } else {
            PlaybackPerformance.Count.FAVORITE_RETRY.mark();
        }
        active = null;
        waiting = true;
        nextAttempt = clock.getAsLong() + (complete ? FRESH : RETRY);
    }

    public final class Load {
        private final MusicSourceIdentity account;
        private final Set<String> incoming = new HashSet<>();
        private final Map<String, Boolean> edits = new HashMap<>();
        private boolean limited;

        /** A traversal cap is not evidence of removals, and retrying immediately cannot extend it. */
        public boolean reachedLimit() {
            limited = true;
            return current();
        }

        private Load(MusicSourceIdentity account) { this.account = account; }

        public boolean current() {
            synchronized (FavoriteIndex.this) {
                return active == this && !account.invalidated() && !Thread.currentThread().isInterrupted();
            }
        }

        /** Publish only positive membership on partial pages. Absence is authoritative only at EOF. */
        public boolean page(Iterable<String> ids) {
            synchronized (FavoriteIndex.this) {
                if (!current()) return false;
                for (String id : ids) if (id != null && !id.isBlank()) incoming.add(id);
                return true;
            }
        }
    }
}

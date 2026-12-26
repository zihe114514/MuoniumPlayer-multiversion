package com.muoniumplayer.core.ncm.qq;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/** Combine visible rows and the playback bar into bounded read-only lookups. */
final class QQFavorites {
    private static final ScheduledExecutorService WORK = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Muonium-QQ-Favorites");
        thread.setDaemon(true);
        return thread;
    });
    private final Function<List<String>, Map<String, Boolean>> fetch;
    private final Map<String, Entry> cache = new LinkedHashMap<>(128, .75f, true);
    private final Set<String> pending = new LinkedHashSet<>();
    private final Set<String> fetching = new HashSet<>();
    private MusicSourceIdentity owner;
    private boolean scheduled;
    private long retryAt;
    private record Entry(boolean value, long expires) {}

    QQFavorites(Function<List<String>, Map<String, Boolean>> fetch) { this.fetch = fetch; }

    synchronized void reset() {
        owner = MusicSourceIdentity.capture(MusicPlatform.QQ);
        pending.clear();
        fetching.clear();
        cache.clear();
        scheduled = false;
        retryAt = 0;
    }

    synchronized boolean contains(String mid) {
        if (mid == null || mid.isBlank()) return false;
        if (owner == null || owner.invalidated()) reset();
        long now = System.nanoTime();
        Entry hit = cache.get(mid);
        if ((hit == null || now - hit.expires >= 0) && (retryAt == 0 || now - retryAt >= 0)
                && !fetching.contains(mid) && pending.size() < 128) {
            pending.add(mid);
            schedule();
        }
        return hit != null && hit.value;
    }

    synchronized void change(MusicSourceIdentity source, String mid, boolean value) {
        if (source.invalidated() || mid == null || mid.isBlank()) return;
        if (owner == null || owner.invalidated()) reset();
        pending.remove(mid);
        fetching.remove(mid);
        put(mid, value, TimeUnit.MINUTES.toNanos(10));
    }

    private void put(String mid, boolean liked, long ttl) {
        cache.put(mid, new Entry(liked, System.nanoTime() + ttl));
        if (cache.size() > 20000) cache.remove(cache.keySet().iterator().next());
    }

    private void schedule() {
        if (scheduled || pending.isEmpty()) return;
        scheduled = true;
        MusicSourceIdentity account = owner;
        WORK.schedule(() -> drain(account), 60, TimeUnit.MILLISECONDS);
    }

    private void drain(MusicSourceIdentity account) {
        List<String> ids = new ArrayList<>(20);
        synchronized (this) {
            if (owner != account || account.invalidated()) return;
            for (var it = pending.iterator(); it.hasNext() && ids.size() < 20;) {
                ids.add(it.next());
                it.remove();
            }
            fetching.addAll(ids);
        }
        Map<String, Boolean> result = Map.of();
        long started = System.nanoTime();
        try {
            if (!ids.isEmpty() && !account.invalidated()) result = fetch.apply(ids);
        } catch (RuntimeException ignored) {
            // Preserve already confirmed entries on network errors.
        } finally {
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.FAVORITE_LOAD, started);
        }
        synchronized (this) {
            if (owner != account || account.invalidated()) return;
            scheduled = false;
            for (String id : ids) {
                if (!fetching.remove(id)) continue;
                Boolean value = result.get(id);
                if (value != null) put(id, value, TimeUnit.MINUTES.toNanos(10));
            }
            if (result.size() != ids.size()) {
                pending.clear();
                retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                PlaybackPerformance.Count.FAVORITE_RETRY.mark();
            } else {
                PlaybackPerformance.Count.FAVORITE_LOADED.mark();
                schedule();
            }
        }
    }
}

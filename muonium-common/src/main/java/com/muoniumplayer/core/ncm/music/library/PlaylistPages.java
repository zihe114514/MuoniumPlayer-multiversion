package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import java.util.*;
import java.util.function.*;

/** One synchronous provider traversal per identity. Only the client consumes snapshots. */
public final class PlaylistPages {
    private record Key(MusicSourceIdentity source, long id, String remote, int limit) {}
    private static final Map<Key, PlaylistPages> ACTIVE = new HashMap<>();
    // Provider paging loops run synchronously inside the worker. Other callers have no sink.
    private static final ThreadLocal<PlaylistPages> CURRENT = new ThreadLocal<>();

    private final Key key;
    private final long started = System.nanoTime();
    private final List<BiConsumer<List<Music>, Boolean>> clients = new ArrayList<>();
    private volatile List<Music> first = List.of();
    private boolean failed, finished, previewSent;

    private final Consumer<Runnable> dispatch;
    private PlaylistPages(Key key, Consumer<Runnable> dispatch) {
        this.key = key;
        this.dispatch = dispatch;
    }

    public static void request(PlayList playlist, Supplier<List<Music>> read,
                               BiConsumer<List<Music>, Boolean> client) {
        request(playlist, read, client, MultiThreadingUtil::runAsync, MultiThreadingUtil::runOnMainThread);
    }

    static void request(PlayList playlist, Supplier<List<Music>> read, BiConsumer<List<Music>, Boolean> client,
                        Consumer<Runnable> worker, Consumer<Runnable> dispatch) {
        var key = new Key(MusicSourceIdentity.capture(playlist.getPlatform()), playlist.getId(),
                playlist.getPlatformPlaylistId(), playlist.getCount());
        PlaylistPages pages;
        boolean launch, replay;
        synchronized (ACTIVE) {
            pages = ACTIVE.get(key);
            launch = pages == null;
            if (launch) {
                pages = new PlaylistPages(key, dispatch);
                ACTIVE.put(key, pages);
            } else PlaybackPerformance.Count.LIST_JOIN.mark();
            pages.clients.add(client);
            replay = pages.previewSent;
        }
        PlaylistPages owner = pages;
        if (launch) worker.accept(() -> owner.read(read));
        else if (replay) dispatch.accept(() -> owner.replay(client));
    }

    private void replay(BiConsumer<List<Music>, Boolean> client) {
        if (!finished && !first.isEmpty() && !key.source.invalidated()) client.accept(first, false);
    }

    /** Emit a detached prefix before the next network request. Never publish live provider buffers. */
    public static void preview(Supplier<List<Music>> snapshot) {
        PlaylistPages owner = CURRENT.get();
        if (owner == null || !owner.first.isEmpty() || owner.key.source.invalidated()) return;
        List<Music> songs = snapshot.get();
        if (songs == null || songs.isEmpty()) return;
        owner.first = List.copyOf(songs);
        owner.dispatch.accept(() -> {
            if (!owner.finished && !owner.key.source.invalidated()) owner.publish(owner.first, false);
        });
    }

    public static <T> void preview(List<T> source, Function<T, Music> convert) {
        preview(() -> {
            List<Music> result = new ArrayList<>();
            for (T item : source) {
                if (item == null) continue;
                Music song = convert.apply(item);
                if (song != null) result.add(song);
            }
            return result;
        });
    }

    public static void interrupted() {
        PlaylistPages owner = CURRENT.get();
        if (owner != null) owner.failed = true;
    }

    private void read(Supplier<List<Music>> fetch) {
        List<Music> result = null;
        CURRENT.set(this);
        try {
            List<Music> songs = fetch.get();
            if (!failed && songs != null && songs.size() >= first.size()) result = List.copyOf(songs);
        } catch (RuntimeException failure) {
            MultiThreadingUtil.LOGGER.catching(failure);
        } finally {
            CURRENT.remove();
            List<Music> complete = result;
            dispatch.accept(() -> {
                synchronized (ACTIVE) {
                    ACTIVE.remove(key, this);
                    finished = true;
                }
                List<Music> delivered = key.source.invalidated() ? null : complete;
                if (delivered != null) PlaybackPerformance.elapsed(PlaybackPerformance.Metric.PLAYLIST_FULL, started);
                publish(delivered, true);
            });
        }
    }

    private void publish(List<Music> page, boolean complete) {
        List<BiConsumer<List<Music>, Boolean>> listeners;
        synchronized (ACTIVE) {
            listeners = List.copyOf(clients);
            if (!complete) previewSent = true;
        }
        for (var listener : listeners) {
            try { listener.accept(page, complete); }
            catch (RuntimeException failure) { MultiThreadingUtil.LOGGER.catching(failure); }
        }
    }
}

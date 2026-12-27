package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One mutation per account, playlist and song. Only acknowledged changes reach loaded views. */
public final class PlaylistChanges {
    private record Key(MusicSourceIdentity owner, String playlist, String track) {}
    private record View(MusicSourceIdentity owner, WeakReference<PlayList> list) {}
    private static final Map<Key, PlaylistChanges> ACTIVE = new HashMap<>();
    private static final List<View> VIEWS = new ArrayList<>();
    private final Key key;
    private final PlayList target;
    private final Music track;
    private final Set<Music> removals;
    private final long started = System.nanoTime();

    private PlaylistChanges(Key key, PlayList target, Music track, Set<Music> removals) {
        this.removals = removals;
        this.key = key;
        this.target = target;
        this.track = track;
    }

    private static String id(PlayList list) {
        String id = list.getPlatformPlaylistId();
        return id == null || id.isEmpty() ? "id/" + list.getId() : "remote/" + id;
    }

    public static synchronized void observe(PlayList list, MusicSourceIdentity owner) {
        VIEWS.removeIf(view -> view.owner.invalidated() || view.list.get() == null || view.list.get() == list);
        if (!owner.invalidated()) VIEWS.add(new View(owner, new WeakReference<>(list)));
    }

    /** Reconcile open likes views without changing the active playback queue or fetching metadata. */
    public static void favorite(Music track, boolean liked) {
        var owner = MusicSourceIdentity.capture(track.getSource());
        List<PlayList> candidates = new ArrayList<>();
        synchronized (PlaylistChanges.class) {
            for (View view : VIEWS) {
                PlayList list = view.list.get();
                if (list != null && owner.equals(view.owner)) candidates.add(list);
            }
        }
        for (PlayList list : candidates) {
            if (list.isFavoriteCollection() || PlaylistService.isFavoriteCollection(list)) {
                list.applyConfirmedTrack(track, liked, owner);
            }
        }
    }

    public static PlaylistChanges begin(PlayList list, Music track) {
        return reserve(list, track, Set.of());
    }

    public static PlaylistChanges beginRemoval(PlayList list, Set<Music> songs) {
        if (list == null || songs.isEmpty() || songs.stream().anyMatch(song -> song.getSource() != list.getPlatform()))
            return null;
        return reserve(list, null, Set.copyOf(songs));
    }

    private static synchronized PlaylistChanges reserve(PlayList list, Music track, Set<Music> removals) {
        if (list == null || list.isLocalPlaylist() || list.isSearchMode() || list.staleAccount()) return null;
        if (track != null && track.getSource() != list.getPlatform()) return null;
        var owner = MusicSourceIdentity.capture(list.getPlatform());
        var key = new Key(owner, id(list), track == null ? "" : track.getSourceId());
        for (var entry : ACTIVE.entrySet()) {
            Key other = entry.getKey();
            if (!other.owner.equals(owner) || !other.playlist.equals(key.playlist)) continue;
            if (key.equals(other) || !removals.isEmpty() || !entry.getValue().removals.isEmpty()) return null;
        }
        var change = new PlaylistChanges(key, list, track, removals);
        ACTIVE.put(key, change);
        return change;
    }

    public boolean current() {
        return !key.owner.invalidated() && target.getPlatform() == key.owner.platform()
                && key.playlist.equals(id(target));
    }

    /** Called by the client after the worker finishes. A closed popup does not undo a server change. */
    public boolean finish(boolean confirmed, boolean adding) {
        return finish(confirmed, adding, false);
    }

    public boolean finish(boolean confirmed, boolean adding, boolean alreadyPresent) {
        List<PlayList> update = new ArrayList<>();
        synchronized (PlaylistChanges.class) {
            if (!ACTIVE.remove(key, this)) return false;
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.PLAYLIST_WRITE, started);
            if (!current()) {
                PlaybackPerformance.Count.LIBRARY_STALE.mark();
                return false;
            }
            if (confirmed) {
                update.add(target);
                for (View view : VIEWS) {
                    PlayList other = view.list.get();
                    if (other != null && other != target && view.owner.equals(key.owner)
                            && key.playlist.equals(id(other))) update.add(other);
                }
            }
        }
        if (confirmed) {
            PlaybackPerformance.Count.PLAYLIST_OK.mark();
            for (PlayList list : update) {
                if (key.owner.invalidated()) return false;
                if (!removals.isEmpty()) list.applyConfirmedRemovals(removals, key.owner);
                else if (track == null) list.setSubscribed(adding);
                else if (!alreadyPresent || list.isMusicsLoaded()) list.applyConfirmedTrack(track, adding, key.owner);
            }
        } else PlaybackPerformance.Count.PLAYLIST_FAILED.mark();
        return true;
    }
}

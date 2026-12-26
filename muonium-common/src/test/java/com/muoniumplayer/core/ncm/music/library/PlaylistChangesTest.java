package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.*;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.junit.jupiter.api.Assertions.*;

class PlaylistChangesTest {
    private PlayList list() {
        var list = new PlayList(7L, "fixture", "", 0, 0L, null, "", 0L);
        list.setPlatform(MusicPlatform.BODIAN);
        list.setMusics(new CopyOnWriteArrayList<>());
        list.setMusicsLoaded(true);
        list.setMusicsQueried(true);
        return list;
    }

    private Music song() {
        var track = new Music("test","test","",54L,List.of(),List.of(),null,1000L,0L,0L,List.of());
        track.setSource(MusicPlatform.BODIAN);
        return track;
    }

    @Test void coalescesAcrossViewsAndAppliesAcknowledgmentOnce() {
        PlayList first = list(), second = list();
        Music track = song();
        PlaylistChanges.observe(second, MusicSourceIdentity.capture(MusicPlatform.BODIAN));
        var edit = PlaylistChanges.begin(first, track);
        assertNotNull(edit);
        assertNull(PlaylistChanges.begin(second, song()));
        assertTrue(first.musics.isEmpty());
        assertTrue(edit.finish(true, true));
        assertFalse(edit.finish(true, true));
        assertEquals(1, first.getCount());
        assertEquals(List.of(track), second.musics);
        assertTrue(PlaylistChanges.begin(second, track).finish(false, false));
        assertEquals(1, second.getCount());
        assertTrue(PlaylistChanges.begin(first, track).finish(true, false));
        assertTrue(second.musics.isEmpty());
    }

    @Test void confirmedHeartsOnlyChangeTheMatchingFavoritesView() {
        var owner = MusicSourceIdentity.capture(MusicPlatform.BODIAN);
        var liked = list();
        liked.setPlatformPlaylistId("liked-7");
        liked.setMusics(List.of());
        var normal = list();
        PlaylistChanges.observe(liked, owner);
        PlaylistChanges.observe(normal, owner);
        PlaylistChanges.favorite(song(), true);
        PlaylistChanges.favorite(song(), true);
        assertEquals(List.of(song()), liked.musics);
        assertTrue(normal.musics.isEmpty());
        PlaylistChanges.favorite(song(), false);
        assertTrue(liked.musics.isEmpty());
    }

    @Test void bulkRemovalUpdatesAllViewsOnceAndRejectsStaleResults() {
        var account = MusicSourceIdentity.capture(MusicPlatform.BODIAN);
        PlayList first = list(), second = list();
        Music track = song(), other = song();
        other.setSourceId("other");
        first.musics.addAll(List.of(track, other));
        second.musics.addAll(first.musics);
        PlaylistChanges.observe(second, account);
        var remove = PlaylistChanges.beginRemoval(first, java.util.Set.of(track));
        assertNull(PlaylistChanges.begin(first, track));
        assertTrue(remove.finish(true, false));
        assertEquals(List.of(other), first.musics);
        assertEquals(List.of(other), second.musics);
        var stale = PlaylistChanges.beginRemoval(first, java.util.Set.of(other));
        HomeRecommendations.invalidate(MusicPlatform.BODIAN);
        assertFalse(stale.finish(true, false));
        assertEquals(List.of(other), first.musics);
    }

    @Test void alreadyPresentDoesNotIncreaseUnloadedCount() {
        PlayList target = new PlayList(8L, "fixture", "", 100, 0L, null, "", 0L);
        target.setPlatform(MusicPlatform.BODIAN);
        assertTrue(PlaylistChanges.begin(target, song()).finish(true, true, true));
        assertEquals(100, target.getCount());
    }

    @Test void staleCallbacksCannotApplyToAnotherAccount() {
        PlayList target = list();
        var prior = PlaylistChanges.begin(target, song());
        HomeRecommendations.invalidate(MusicPlatform.BODIAN);
        assertFalse(prior.current());
        assertFalse(prior.finish(true, true));
        assertTrue(target.musics.isEmpty());
        var fresh = PlaylistChanges.begin(list(), song());
        assertNotNull(fresh);
        assertTrue(fresh.finish(true, true));
    }
}

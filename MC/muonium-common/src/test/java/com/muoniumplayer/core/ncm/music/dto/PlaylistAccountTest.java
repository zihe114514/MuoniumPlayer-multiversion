package com.muoniumplayer.core.ncm.music.dto;

import com.muoniumplayer.core.ncm.music.HomeRecommendations;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class PlaylistAccountTest {
    private Music song(long id) {
        Music track = new Music("test", "test", "", id, List.of(), List.of(), null, 1000L, 0L, 0L, List.of());
        track.setSource(MusicPlatform.BODIAN);
        track.setSourceId(String.valueOf(id));
        return track;
    }

    @Test void latePagesCannotResurrectRemovedTracksOrOverwriteNewAccount() {
        var list = new PlayList(7L, "fixture", "", 1, 0L, null, "", 0L);
        list.setPlatform(MusicPlatform.BODIAN);
        var first = MusicSourceIdentity.capture(MusicPlatform.BODIAN);
        list.setLoadedSource(first);
        list.setMusics(new CopyOnWriteArrayList<>());
        list.setMusicsQueried(true);
        list.receive(first, List.of(song(1)), false);
        assertTrue(list.hasPreview());
        list.applyConfirmedTrack(song(1), false, first);
        list.applyConfirmedTrack(song(2), true, first);
        list.receive(first, List.of(song(1)), true);
        assertEquals(List.of(song(2)), list.playableTracks());
        HomeRecommendations.invalidate(MusicPlatform.BODIAN);
        assertTrue(list.playableTracks().isEmpty());
        assertNull(com.muoniumplayer.core.ncm.music.library.PlaylistChanges.begin(list, song(1)));
        var second = MusicSourceIdentity.capture(MusicPlatform.BODIAN);
        list.setLoadedSource(second);
        list.setMusics(new CopyOnWriteArrayList<>());
        list.setMusicsLoaded(false);
        list.receive(first, List.of(song(1)), true);
        assertFalse(list.isMusicsLoaded());
        list.receive(second, List.of(song(3)), true);
        assertEquals(List.of(song(3)), list.playableTracks());
    }
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SidebarLibraryTest {
    @Test
    void onlyTheFirstOwnedListIsRepresentedByTheFixedLikedRow() {
        var saved = playlist(1, true);
        var liked = playlist(2, false);
        var other = playlist(3, false);
        var rows = List.of(saved, liked, other);
        for (var platform : List.of(MusicPlatform.NETEASE, MusicPlatform.GD)) {
            var library = SidebarLibrary.group(platform, rows);
            assertEquals(List.of(other), library.account());
            assertEquals(List.of(saved), library.subscribed());
        }
        for (var platform : List.of(MusicPlatform.QQ, MusicPlatform.KUGOU, MusicPlatform.BILIBILI,
                MusicPlatform.QISHUI, MusicPlatform.BODIAN, MusicPlatform.SPOTIFY, MusicPlatform.APPLE)) {
            var library = SidebarLibrary.group(platform, rows);
            assertEquals(rows, library.account());
            assertTrue(library.subscribed().isEmpty());
        }
    }

    @Test
    void youtubeDoesNotLoadAnotherPlatformsLists() {
        var library = SidebarLibrary.load(MusicPlatform.YOUTUBE, () -> fail("unexpected refresh"));
        assertTrue(library.account().isEmpty());
        assertTrue(library.subscribed().isEmpty());
        assertNull(library.status());
    }

    private static PlayList playlist(long id, boolean subscribed) {
        var playlist = new PlayList(id, "same title", "", 0, 0, null, "", 0);
        playlist.setSubscribed(subscribed);
        return playlist;
    }
}

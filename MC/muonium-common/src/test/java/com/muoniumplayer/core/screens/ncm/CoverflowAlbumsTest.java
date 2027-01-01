package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoverflowAlbumsTest {
    @Test
    void groupingKeepsPlaylistOrderAndRepeatedTracks() {
        CoverflowAlbums albums = new CoverflowAlbums();
        albums.addTracks(null);
        albums.addTracks(Arrays.asList(null, song(1, null, "无专辑")));
        assertTrue(albums.isEmpty());

        Album first = new Album(7, "七", "", List.of());
        Album second = new Album(2, "二", "", List.of());
        Music repeated = song(2, first, "重播");
        Music copy = repeated.queueIdentityCopy();
        albums.addTracks(List.of(repeated, song(1, second, "曲目")));
        albums.addTracks(List.of(copy));
        assertEquals(List.of(first, second), albums.search(""));
        assertEquals(2, albums.songs(first).size());
        assertSame(repeated, albums.songs(first).get(0));
        assertSame(copy, albums.songs(first).get(1));
    }

    @Test
    void searchPrioritizesAlbumTitlesAndReturnsOneRowPerAlbum() {
        CoverflowAlbums albums = new CoverflowAlbums();
        Album translated = new Album(1, "专辑", "", List.of());
        Album titled = new Album(2, "Night", "", List.of());
        Album bySong = new Album(3, null, "", List.of());
        albums.addTracks(List.of(song(1, translated, "夜", "NIGHT"), song(2, translated, "Night"),
                song(3, titled, "Night"), song(4, bySong, "midnight")));
        assertEquals(List.of(titled, translated, bySong), albums.search("niGHt"));
        assertTrue(albums.search("不存在").isEmpty());
        assertEquals(List.of(translated, titled, bySong), albums.search(""));
    }

    private static Music song(long id, Album album, String title, String... translations) {
        return new Music(title, title, "", id, List.of(), List.of(), album,
                200_000L, 0L, 0L, List.of(translations));
    }
}

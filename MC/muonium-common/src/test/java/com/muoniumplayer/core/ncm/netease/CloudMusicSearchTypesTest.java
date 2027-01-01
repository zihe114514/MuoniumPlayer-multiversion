package com.muoniumplayer.core.ncm.netease;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CloudMusicSearchTypesTest {
    @Test
    void categoryCodesMatchProviderSearchContract() {
        assertEquals(1, CloudMusicApi.SearchType.Single.getId());
        assertEquals(10, CloudMusicApi.SearchType.Album.getId());
        assertEquals(100, CloudMusicApi.SearchType.Singer.getId());
        assertEquals(1000, CloudMusicApi.SearchType.Playlist.getId());
    }
}

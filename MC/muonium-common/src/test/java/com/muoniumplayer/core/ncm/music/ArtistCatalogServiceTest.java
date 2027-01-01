package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ArtistCatalogServiceTest {
    @Test
    void onlyVerifiedArtistProvidersAreDispatched() {
        assertTrue(ArtistCatalogService.search(MusicPlatform.SPOTIFY, "artist", 0, 20).isEmpty());
        assertTrue(ArtistCatalogService.search(MusicPlatform.APPLE, "artist", 0, 20).isEmpty());
        assertTrue(ArtistCatalogService.search(MusicPlatform.LOCAL, "artist", 0, 20).isEmpty());
        assertTrue(ArtistCatalogService.search(MusicPlatform.NETEASE, "   ", 0, 20).isEmpty());
    }
}

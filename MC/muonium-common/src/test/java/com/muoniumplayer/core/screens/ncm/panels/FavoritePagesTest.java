package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FavoritePagesTest {
    @Test void playlistsCanRenderBeforeLikesArePublished() {
        assertTrue(FavoritePages.tabReady(0, true, false));
        assertFalse(FavoritePages.tabReady(0, false, true));
        for (int tab : new int[]{1, 2}) {
            assertTrue(FavoritePages.tabReady(tab, false, true));
            assertFalse(FavoritePages.tabReady(tab, true, false));
        }
    }
}

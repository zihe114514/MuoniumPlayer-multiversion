package com.muoniumplayer.core.ncm.netease;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.User;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NeteaseAccountSessionTest {
    @Test
    void lateRefreshCannotRestorePreviousAccountOrCloudMarkers() {
        var profile = CloudMusic.profile;
        var playlists = CloudMusic.playLists;
        var likes = CloudMusic.likeList;
        try {
            NeteaseAccountSession.clearAccount();
            long old = NeteaseAccountSession.currentGeneration();
            User first = new User(1L, "First", "", 0, "");
            assertTrue(NeteaseAccountSession.publish(old, first, List.of(), List.of(11L), Set.of(11L)));
            assertTrue(NeteaseAccountSession.isUserCloudSong(11L));
            NeteaseAccountSession.clearAccount();
            assertNull(CloudMusic.profile);
            assertNull(CloudMusic.likeList);
            assertNull(CloudMusic.playLists);
            assertFalse(NeteaseAccountSession.isUserCloudSong(11L));
            User second = new User(2L, "Second", "", 0, "");
            long current = NeteaseAccountSession.currentGeneration();
            assertTrue(NeteaseAccountSession.publish(current, second, List.of(), List.of(22L), Set.of(22L)));
            assertFalse(NeteaseAccountSession.publish(old, first, List.of(), List.of(11L), Set.of(11L)));
            assertSame(second, CloudMusic.profile);
            assertEquals(List.of(22L), CloudMusic.likeList);
            assertTrue(NeteaseAccountSession.isUserCloudSong(22L));
            assertFalse(NeteaseAccountSession.isUserCloudSong(11L));
        } finally {
            NeteaseAccountSession.clearAccount();
            CloudMusic.profile = profile;
            CloudMusic.playLists = playlists;
            CloudMusic.likeList = likes;
        }
    }
}

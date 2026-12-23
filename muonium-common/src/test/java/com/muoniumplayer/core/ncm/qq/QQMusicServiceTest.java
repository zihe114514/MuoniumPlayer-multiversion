package com.muoniumplayer.core.ncm.qq;

import com.muoniumplayer.core.music.source.MuCredentialStore;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class QQMusicServiceTest {
    @Test
    void logoutInvalidatesOnlyQqAndRejectsLateProfile(@TempDir Path temp) {
        var store = new MuCredentialStore(temp.resolve("fixture.json"));
        var api = new MuQQApi();
        var service = new QQMusicService(api, store, () -> fail("Must not initialize a live account"));
        var qq = MusicSourceIdentity.capture(MusicPlatform.QQ);
        var netease = MusicSourceIdentity.capture(MusicPlatform.NETEASE);
        api.setMusicid("first");
        api.setMusicKey("offline-fixture");
        long old = service.currentGeneration();
        var first = new QQUserInfo("first", "First", "first-avatar");
        service.publishProfile(old, first);
        assertEquals("First", service.accountName());
        service.logout();
        assertTrue(qq.invalidated());
        assertFalse(netease.invalidated());
        assertFalse(service.areQQUserPlaylistsLoaded());
        assertTrue(service.getQQUserPlaylistsSnapshot().isEmpty());
        assertEquals("", service.getQQAvatarUrl());
        api.setMusicid("second");
        api.setMusicKey("offline-fixture");
        long current = service.currentGeneration();
        service.publishProfile(current, new QQUserInfo("second", "Second", "second-avatar"));
        service.publishProfile(old, first);
        assertEquals("Second", service.accountName());
        assertEquals("second-avatar", service.getQQAvatarUrl());
        assertTrue(service.getQQUserPlaylistsSnapshot().isEmpty());
    }
}

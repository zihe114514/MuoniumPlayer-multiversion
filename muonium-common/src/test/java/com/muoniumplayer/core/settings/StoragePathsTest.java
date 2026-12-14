package com.muoniumplayer.core.settings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class StoragePathsTest {
    @TempDir Path home;

    @Test void desktopRootsFollowUserAndAndroidStaysLocal() {
        Path base = home.resolve("base");
        String user = home.toString();
        assertEquals(base.resolve("MuoniumPlayer/auth"),
                AccountStorage.resolve("Windows 11", user, Map.of("LOCALAPPDATA", base.toString()), false));
        assertEquals(home.resolve("AppData/Local/MuoniumPlayer/auth"), AccountStorage.resolve("Windows 10", user, Map.of(), false));
        for (String os : new String[]{"Darwin", "Mac OS X"}) {
            assertEquals(home.resolve("Library/Caches/MuoniumPlayer/auth"), AccountStorage.resolve(os, user, Map.of(), false));
        }
        assertEquals(base.resolve("MuoniumPlayer/auth"),
                AccountStorage.resolve("Linux", user, Map.of("XDG_CACHE_HOME", base.toString()), false));
        assertEquals(home.resolve(".cache/MuoniumPlayer/auth"),
                AccountStorage.resolve("Linux", user, Map.of("XDG_CACHE_HOME", "relative"), false));
        assertNull(AccountStorage.resolve("Linux", user, Map.of("ANDROID_ROOT", "/system"), false));
        assertNull(AccountStorage.resolve("Linux", user, Map.of(), true));
        assertNull(AccountStorage.resolve("Linux", "", Map.of(), false));
    }

    @Test void importingOnlyOnceRetainsOriginalAndNeverReversesLogout() throws IOException {
        Path first = Files.writeString(home.resolve("instance1"), "fixture-one");
        Path second = Files.writeString(home.resolve("instance2"), "fixture-two");
        Path dest = home.resolve("shared/auth/fixture.json");
        AccountStorage.importOnce(dest, first);
        assertEquals("fixture-one", Files.readString(dest));
        assertTrue(Files.exists(first));
        AccountStorage.importOnce(dest, second);
        assertEquals("fixture-one", Files.readString(dest));
        Files.delete(dest);
        AccountStorage.importOnce(dest, first);
        assertFalse(Files.exists(dest));
        assertTrue(Files.exists(second));
    }

    @Test void concurrentInstancesPublishCompleteVersionsAndDoNotRestoreLoggedOutData() throws Exception {
        Path target = home.resolve("shared/auth/a.json");
        String a = "a".repeat(128000), b = "b".repeat(128000);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> { AccountStorage.save(target, a); return true; });
            var second = pool.submit(() -> { AccountStorage.save(target, b); return true; });
            assertTrue(first.get());
            assertTrue(second.get());
            String value = Files.readString(target);
            assertTrue(a.equals(value) || b.equals(value));
            Files.delete(target);
            AccountStorage.importOnce(target, Files.writeString(home.resolve("old"), "stale"));
            assertFalse(Files.exists(target));
        } finally { pool.shutdownNow(); }
    }

    @Test void onlyDedicatedChildCanBeSelected() throws IOException {
        Path path = MediaStorage.child(home, true);
        assertEquals(home.toRealPath().resolve("MuoniumPlayer-cache"), path);
        assertEquals(path, MediaStorage.child(home, false));
        Path other = Files.createDirectory(home.resolve("other"));
        Files.createDirectory(other.resolve("MuoniumPlayer-cache"));
        assertThrows(IOException.class, () -> MediaStorage.child(other, true));
        assertThrows(IOException.class, () -> MediaStorage.child(Path.of("."), true));
    }
}

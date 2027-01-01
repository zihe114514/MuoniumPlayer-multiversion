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

    private final Map<java.lang.reflect.Field, Object> saved = new java.util.HashMap<>();

    private void replace(Class<?> owner, String name, Object value) throws Exception {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        saved.put(field, field.get(null));
        field.set(null, value);
    }

    private Path temporaryVault() throws Exception { return bind(home.resolve("shared/auth/vault-v1")); }

    Path bind(Path vault) throws Exception {
        replace(AccountStorage.class, "originalRoot", vault.getParent());
        replace(AccountStorage.class, "protectedRoot", vault);
        replace(AccountStorage.class, "failed", false);
        replace(AccountStorage.class, "cleanupFailed", false);
        replace(AccountStorage.class, "reauthenticate", false);
        // Do not write keys to a developer's desktop keychain during unit tests.
        if (!System.getProperty("os.name").startsWith("Windows")) {
            // A damaged credential in another test can latch the provider failure flag.
            replace(AccountStorage.class, "providerUnavailable", false);
            replace(DesktopSecrets.class, "key", new javax.crypto.spec.SecretKeySpec(new byte[32], "AES"));
        }
        return vault;
    }

    @org.junit.jupiter.api.AfterEach void restoreVault() throws Exception {
        for (var entry : saved.entrySet()) entry.getKey().set(null, entry.getValue());
    }

    @Test void accountVaultIsIndependentOfBothInstanceFlags() {
        if (UserStorage.SYSTEM_HOME == null) {
            assertFalse(ConfigPaths.sharedAccounts());
            return;
        }
        Path expected = UserStorage.SYSTEM_HOME.resolve("auth/vault-v1");
        assertTrue(ConfigPaths.sharedAccounts());
        assertEquals(expected, ConfigPaths.MUSIC_AUTH.getParent());
        assertEquals(expected, ConfigPaths.NETEASE_COOKIE.toPath().getParent());
        assertEquals(expected, ConfigPaths.QISHUI_AUTH.toPath().getParent());
        assertEquals(expected, ConfigPaths.SPOTIFY_AUTH.toPath().getParent());
        assertEquals(expected, ConfigPaths.APPLE_MUSIC_DIR.toPath().getParent());
    }

    @Test void refusesPlaintextOutsideVault() throws Exception {
        temporaryVault();
        Path path = home.resolve("auth.json");
        assertThrows(IOException.class, () -> AccountStorage.save(path, "fixture"));
        assertFalse(Files.exists(path));
    }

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

    @Test void importingOnlyOnceErasesOldCopiesAndNeverReversesLogout() throws Exception {
        Path first = Files.writeString(home.resolve("instance1"), "fixture-one");
        Path second = Files.writeString(home.resolve("instance2"), "fixture-two");
        Path dest = temporaryVault().resolve("fixture.json");
        AccountStorage.importOnce(dest, first);
        assertEquals("fixture-one", AccountStorage.text(dest));
        assertFalse(java.util.Arrays.equals("fixture-one".getBytes(java.nio.charset.StandardCharsets.UTF_8), Files.readAllBytes(dest)));
        assertFalse(Files.exists(first));
        AccountStorage.importOnce(dest, second);
        assertEquals("fixture-one", AccountStorage.text(dest));
        Files.delete(dest);
        Files.writeString(first, "stale");
        AccountStorage.importOnce(dest, first);
        assertFalse(Files.exists(dest));
        assertFalse(Files.exists(first));
        assertFalse(Files.exists(second));
    }

    @Test void removesBackupsAndCorruptVaultWithoutFollowingLinks() throws Exception {
        Path dest = temporaryVault().resolve("test.json");
        Path old = Files.writeString(home.resolve("test.json"), "fixture");
        Files.writeString(home.resolve("test.json.bak"), "stale");
        Files.writeString(home.resolve("untouched.json"), "unrelated");
        Files.createDirectories(dest.getParent());
        Files.writeString(dest, "damaged");
        Path copy = Files.writeString(dest.resolveSibling("test.json.recovery-" + java.util.UUID.randomUUID()), "old");
        AccountStorage.importOnce(dest, old);
        assertFalse(Files.exists(old));
        assertFalse(Files.exists(dest));
        assertFalse(Files.exists(copy));
        assertFalse(Files.exists(home.resolve("test.json.bak")));
        assertTrue(Files.exists(home.resolve("untouched.json")));
    }

    @Test void concurrentInstancesPublishCompleteVersionsAndDoNotRestoreLoggedOutData() throws Exception {
        Path target = temporaryVault().resolve("a.json");
        String a = "a".repeat(128000), b = "b".repeat(128000);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> { AccountStorage.save(target, a); return true; });
            var second = pool.submit(() -> { AccountStorage.save(target, b); return true; });
            assertTrue(first.get());
            assertTrue(second.get());
            String value = AccountStorage.text(target);
            assertFalse(java.util.Arrays.equals(value.getBytes(java.nio.charset.StandardCharsets.UTF_8), Files.readAllBytes(target)));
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

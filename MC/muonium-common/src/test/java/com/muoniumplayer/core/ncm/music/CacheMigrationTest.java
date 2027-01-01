package com.muoniumplayer.core.ncm.music;

import java.nio.file.*;
import java.nio.channels.FileChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CacheMigrationTest {
    @TempDir Path temp;

    @Test void verifiedCopiesNeverOverwriteAndLegacyReclaimRequiresLease() throws Exception {
        Path root = Files.createDirectory(temp.resolve("cache")).toRealPath();
        Path old = Files.createDirectory(root.resolve(".session-1"));
        Path lease = Files.createFile(old.resolve(".session.lock"));
        Path src = Files.createDirectories(old.resolve("lyrics"));
        Path dest = Files.createDirectories(root.resolve("lyrics"));
        Files.writeString(src.resolve("aa.json"), "first");
        Files.writeString(src.resolve("ab.json"), "conflict");
        Files.writeString(src.resolve("secret.txt"), "never copy");
        Files.writeString(dest.resolve("ab.json"), "existing");
        CacheMigration job = new CacheMigration(s -> {});
        try (var channel = FileChannel.open(lease, StandardOpenOption.WRITE); var hold = channel.lock()) {
            job.mergePartition(old, root);
            assertFalse(Files.exists(dest.resolve("aa.json")));
        }
        job.mergePartition(old, root);
        assertEquals("first", Files.readString(dest.resolve("aa.json")));
        assertFalse(Files.exists(src.resolve("aa.json")));
        assertEquals("existing", Files.readString(dest.resolve("ab.json")));
        assertEquals("conflict", Files.readString(src.resolve("ab.json")));
        assertTrue(Files.exists(src.resolve("secret.txt")));
        assertFalse(Files.exists(dest.resolve("secret.txt")));
        job.mergePartition(old, root);
        assertEquals("conflict", Files.readString(src.resolve("ab.json")));
    }

    @Test void ordinaryMigrationRetainsOriginalAndSkipsPinnedTrack() throws Exception {
        Path root = temp.toRealPath();
        Path old = Files.createDirectory(root.resolve("old"));
        Path dest = Files.createDirectory(root.resolve("new"));
        Path song = Files.createDirectories(old.resolve("music")).resolve("netease_12_HQ.mp3");
        Files.writeString(song, "original");
        CacheMigration job = new CacheMigration(s -> {});
        try (var pin = CacheGuard.pin(old, "netease_12")) {
            job.transfer(old, dest, false);
            assertFalse(Files.exists(dest.resolve("music/netease_12_HQ.mp3")));
        }
        job.transfer(old, dest, false);
        assertEquals(-1, Files.mismatch(song, dest.resolve("music/netease_12_HQ.mp3")));
        assertThrows(java.io.IOException.class, () -> CacheMigration.requireSpace(dest, Long.MAX_VALUE));
    }
}

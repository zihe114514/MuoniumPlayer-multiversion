package com.muoniumplayer.core.ncm.music;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CacheGuardTest {
    @TempDir Path root;

    @Test void readersAndWriterBlockDeletionWithoutBlockingUnrelatedSongs() throws Exception {
        Path song = Files.writeString(root.resolve("cloud_song_123_HQ.flac"), "data");
        Path sidecar = Files.writeString(root.resolve("cloud_song_123_HQ.flac.native-f32.decoded.wav"), "data");
        Path other = Files.writeString(root.resolve("cloud_song_124_HQ.flac"), "data");
        String key = CacheGuard.key(song);
        assertEquals("cloud_song_123", key);
        try (var pin = CacheGuard.pin(root, key)) {
            try (var second = CacheGuard.pin(root, key)) {
                assertFalse(CacheGuard.delete(root, song));
            }
            assertFalse(CacheGuard.delete(root, sidecar));
            assertTrue(CacheGuard.delete(root, other));
        }
        try (var writer = CacheGuard.writer(root, key)) {
            assertFalse(CacheGuard.delete(root, song));
        }
        assertTrue(CacheGuard.delete(root, song));
        assertTrue(CacheGuard.delete(root, sidecar));
    }

    @Test void audioWaitsAreBoundedWithoutTakingOwnershipFromTheWriter() throws Exception {
        String key = "qq_42";
        var local = new java.util.concurrent.locks.ReentrantLock();
        var pool = Executors.newSingleThreadExecutor();
        local.lock();
        try (var writer = CacheGuard.writer(root, key)) {
            pool.submit(() -> {
                assertThrows(IllegalStateException.class, () -> PlaybackFiles.acquirePreparation(local, 0, 30));
                assertThrows(CacheGuard.Busy.class, () -> CacheGuard.audioWriter(root, key, 30));
                assertNull(CacheGuard.tryWriter(root, key));
                Thread.currentThread().interrupt();
                try {
                    assertThrows(IllegalStateException.class, () -> PlaybackFiles.acquirePreparation(local, 0, 5000));
                    assertTrue(Thread.currentThread().isInterrupted());
                    assertThrows(java.io.InterruptedIOException.class, () -> CacheGuard.audioWriter(root, key, 5000));
                    assertTrue(Thread.currentThread().isInterrupted());
                } finally { Thread.interrupted(); }
                return null;
            }).get(3, TimeUnit.SECONDS);
        } finally {
            local.unlock();
            pool.shutdownNow();
        }
        try (var acquired = CacheGuard.audioWriter(root, key, 100)) {
            assertNotNull(acquired);
        }
    }

    @Test void rechecksThePublishedFileInsideTheLock() throws Exception {
        AtomicInteger downloads = new AtomicInteger();
        Path song = root.resolve("netease_8_HQ.mp3");
        var pool = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<String> fetch = () -> {
                try (var writer = CacheGuard.writer(root, "netease_8")) {
                    if (Files.notExists(song)) {
                        downloads.incrementAndGet();
                        Thread.sleep(50);
                        Files.writeString(song, "complete");
                    }
                    return Files.readString(song);
                }
            };
            var a = pool.submit(fetch);
            var b = pool.submit(fetch);
            assertEquals("complete", a.get(5, TimeUnit.SECONDS));
            assertEquals("complete", b.get(5, TimeUnit.SECONDS));
            assertEquals(1, downloads.get());
        } finally { pool.shutdownNow(); }
    }

    @Test void quotaIncludesOtherMediaAndProtectsActiveAudio() throws Exception {
        Path lyrics = Files.createDirectories(root.resolve("lyrics")).resolve("abcdef.json");
        Files.write(lyrics, new byte[64]);
        assertEquals(192, MediaCache.audioBudget(root, 256, System.currentTimeMillis()));
        assertEquals(0, MediaCache.audioBudget(root, 0, System.currentTimeMillis()));
        Path song = Files.createDirectories(root.resolve("music")).resolve("netease_8_HQ.mp3");
        Files.write(song, new byte[32]);
        try (var pin = CacheGuard.pin(root, "netease_8")) {
            var scan = MediaCache.scan(root, MediaCache.Kind.AUDIO, null, file -> false, System.currentTimeMillis());
            assertEquals(0, scan.freed());
            assertEquals(1, scan.skipped());
            assertTrue(Files.exists(song));
        }
    }
    @Test void quotaEvictsDecodedCopyBeforeTheOriginalAndSkipsLeasedTracks() throws Exception {
        Path music = Files.createDirectories(root.resolve("music"));
        Path song = Files.writeString(music.resolve("netease_91_HQ.mp3"), "compressed");
        Path pcm = Files.write(music.resolve("netease_91_HQ.mp3.native-f32.decoded.wav"), new byte[800]);
        long later = System.currentTimeMillis() + 120000;
        try (var lease = CacheGuard.pin(root, "netease_91")) {
            MediaCache.audioBudget(root, 1024, later);
            assertTrue(Files.exists(pcm));
        }
        MediaCache.audioBudget(root, 1024, later);
        assertFalse(Files.exists(pcm));
        assertEquals("compressed", Files.readString(song));
    }

    @Test void evictionRechecksFileAfterScan() throws Exception {
        Path file = Files.writeString(root.resolve("abc.json"), "old");
        var info = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class);
        var item = new CacheManager.Candidate(file, info, 0);
        Files.writeString(file, "replacement");
        assertFalse(item.retire(root));
        assertEquals("replacement", Files.readString(file));
        Path pcm = Files.writeString(root.resolve("song.mp3.native-f32.decoded.wav"), "decoded");
        assertTrue(CacheManager.orphan(pcm));
        Files.writeString(root.resolve("song.mp3"), "song");
        assertFalse(CacheManager.orphan(pcm));
    }
}

package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.cache.CacheFileNames;

import com.muoniumplayer.core.audio.ffmpeg.AudioInput;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegAudioDecoder;
import com.muoniumplayer.core.audio.ffmpeg.OutputSpec;
import com.muoniumplayer.core.audio.ffmpeg.PcmBlock;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OnlinePlaybackTest {
    @Test void startupReserveDependsOnThroughputAndPlaybackSpeed() {
        assertFalse(ProgressiveMusic.readyForStart(19199, 1, 1, true));
        assertTrue(ProgressiveMusic.readyForStart(19200, 100_000_000, 1, true));
        assertFalse(ProgressiveMusic.readyForStart(19200, 100_000_001, 1, true));
        assertFalse(ProgressiveMusic.readyForStart(19200, 1, 1.25f, true));
        assertFalse(ProgressiveMusic.readyForStart(19200, 1, 1, false));
        assertTrue(ProgressiveMusic.readyForStart(28800, 500_000_000, 2, false));
    }

    @Test void cachedStartRequiresFullDurationAndOrdinaryPlayback() {
        assertTrue(CachedStart.complete(180000, false, 179950));
        assertFalse(CachedStart.complete(180000, false, 120000));
        assertFalse(CachedStart.complete(30000, false, 30000));
        assertFalse(CachedStart.complete(0, true, 90000));
        assertFalse(CachedStart.complete(180000, false, -1));
        var song = new Music("test", "test", "", 42, List.of(), List.of(),
                new Album(42, "album", "", List.of()), 180000, 0L, 0L, List.of());
        assertTrue(song.allowsCachedStart());
        song.setVipRestricted(true);
        assertFalse(song.allowsCachedStart());
        song.setVipRestricted(false);
        song.setSource(MusicPlatform.APPLE);
        assertFalse(song.allowsCachedStart());
        song.setSource(MusicPlatform.QQ);
        song.setPartyStreamUrl("https://example.invalid/room");
        assertFalse(song.allowsCachedStart());
    }

    @Test void extensionHintCannotMaskReportedTypeDeletionOrNewFile(@TempDir Path dir) throws Exception {
        String key = "netease_42_test";
        Path first = dir.resolve(key + ".wav");
        byte[] wav = NativeAudioPreparationTest.wave(48000, 2, new float[48000]);
        Files.write(first, wav);
        assertEquals(first.toFile(), AudioCacheFiles.findCachedAudioFile(dir.toFile(), key, null));
        Files.delete(first);
        assertNull(AudioCacheFiles.findCachedAudioFile(dir.toFile(), key, null));
        Files.write(first, wav);
        assertEquals(first.toFile(), AudioCacheFiles.findCachedAudioFile(dir.toFile(), key, "wav"));
    }

    @TempDir Path temp;

    @Test void bufferedTransfersCheckDeclaredSizeAndCancellationBetweenReads() throws Exception {
        byte[] bytes = new byte[135_000];
        new java.util.Random(7).nextBytes(bytes);
        var token = new CancellationToken();
        for (int size : new int[]{-1, 0, bytes.length}) {
            assertArrayEquals(bytes, OnlineAudio.readEntity(new java.io.ByteArrayInputStream(bytes), size, token));
        }
        for (int size : new int[]{bytes.length - 1, bytes.length + 1, Integer.MAX_VALUE}) {
            assertThrows(java.io.IOException.class, () -> OnlineAudio.readEntity(
                    new java.io.ByteArrayInputStream(bytes), size, token));
        }
        var input = new java.io.ByteArrayInputStream(bytes) {
            @Override public int read(byte[] target, int offset, int count) {
                token.cancel();
                return super.read(target, offset, count);
            }
        };
        assertThrows(java.io.InterruptedIOException.class, () -> OnlineAudio.readEntity(input, bytes.length, token));
        assertTrue(input.available() > 0);
    }

    @Test void appleResponseReaderEnforcesTheLimitDuringStreaming() throws Exception {
        byte[] body = new byte[73_117];
        new java.util.Random(11).nextBytes(body);
        var method = com.muoniumplayer.core.ncm.apple.AppleNativeEngine.class
                .getDeclaredMethod("readBounded", java.io.InputStream.class, int.class);
        method.setAccessible(true);
        assertArrayEquals(body, (byte[]) method.invoke(null,
                new java.io.ByteArrayInputStream(body), body.length));
        assertNull(method.invoke(null, new java.io.ByteArrayInputStream(body), body.length - 1));
        assertNull(method.invoke(null, new java.io.ByteArrayInputStream(body), body.length - 32_768));
    }

    @Test void bufferedContainerCanSeekRelativeToStartCurrentAndEnd() throws Exception {
        AudioInput input = AudioInput.buffered(new byte[]{2, 5, 7, 9});
        assertEquals(4, input.contentLength());
        assertEquals(3, input.seekBuffered(-1, 2));
        assertEquals(9, input.sequentialStream().read());
        assertEquals(1, input.seekBuffered(-3, 1));
        assertEquals(5, input.sequentialStream().read());
        assertEquals(-1, input.seekBuffered(Long.MAX_VALUE, 1));
        assertEquals(-1, input.seekBuffered(-1, 0));
        assertEquals(7, input.sequentialStream().read());
        assertEquals(0, input.seekBuffered(0, 0));
    }

    @Test void indexedMemoryContainersDecodeWithTheBundledBridge() throws Exception {
        for (String codec : List.of("m4a", "alac", "aiff", "wma")) {
            byte[] bytes = NativeFileFixtures.audio(codec);
            try (var decoder = FfmpegAudioDecoder.open(AudioInput.buffered(bytes),
                    OutputSpec.stereo(48000), new CancellationToken())) {
                assertTrue(decoder.read(new PcmBlock(4096, 2)) > 0, codec);
            }
        }
    }

    @Test void titleDoesNotChangeEvictionOrTrackIdentity() throws Exception {
        String key = "netease_441_Standard";
        String name = CacheFileNames.readableKey(key, "  晚风: / edit..\\version?  ");
        assertEquals(key + ".【晚风 edit version】", name);
        assertEquals(key, MusicAudioCache.groupOf(name + ".mp3.native-f32.decoded.wav"));
        assertEquals(key, CacheFileNames.readableKey(key, "../"));
        Path music = Files.createDirectories(temp.resolve("music"));
        Files.write(music.resolve(name + ".mp3"), new byte[19]);
        Files.write(music.resolve(name + ".mp3.native-f32.decoded.wav"), new byte[101]);
        Files.write(music.resolve("netease_441_Higher.flac"), new byte[7]);
        var snapshot = MediaCache.scan(temp, null, null, p -> false, 0);
        assertEquals(127, snapshot.total());
        assertEquals(1, snapshot.tracks().size());
        assertEquals(127, MediaCache.scan(temp, MediaCache.Kind.AUDIO, "netease_441", p -> false, 0).freed());
    }

    @Test void progressiveStemsWaitForPublicationAndNeverExposePartialDownloads() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(repackage.com.jsyn.data.ProgressivePcmSample.supported());
        byte[] wav = NativeAudioPreparationTest.wave(48000, 2, new float[48000 * 6 * 2]);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/song", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, wav.length);
            try (var output = exchange.getResponseBody()) { output.write(wav); }
            finally { exchange.close(); }
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/song";
        var hold = new java.util.concurrent.CountDownLatch(1);
        try {
            Path dest = temp.resolve("published.wav");
            try (var stream = ProgressiveMusic.open(url, Map.of(), 6000, temp, (raw, type) -> {
                try {
                    if (!hold.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("timeout");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException();
                }
                return Files.move(raw, dest).toFile();
            })) {
                assertNull(stream.stemSource());
                assertTrue(stream.awaitingStemSource());
                hold.countDown();
                stream.awaitDecoded();
                assertEquals(dest.toFile(), stream.stemSource());
                assertFalse(stream.awaitingStemSource());
                assertArrayEquals(wav, Files.readAllBytes(dest));
                assertEquals(1, requests.get());
            }
            var song = new Music("test", "test", "", 42, List.of(), List.of(),
                    new Album(42, "album", "", List.of()), 6000, 0L, 0L, List.of());
            var source = new OnlineAudio(url, Map.of(), "wav", song, "");
            Path directory = Files.createDirectory(temp.resolve("music"));
            var publications = new java.util.concurrent.atomic.AtomicInteger();
            try (var owner = CacheGuard.writer(temp, song.getStableKey());
                 var stream = ProgressiveMusic.open(source, 6000, directory, (raw, type) -> {
                     publications.incrementAndGet();
                     return null;
                 })) {
                stream.awaitDecoded();
                assertNull(stream.failure());
                assertNull(stream.stemSource());
                assertEquals(0, publications.get());
                assertEquals(2, requests.get());
                assertNull(CacheGuard.tryWriter(temp, song.getStableKey()));
            }
            try (var files = Files.list(directory)) { assertEquals(0, files.count()); }
            try (var failed = ProgressiveMusic.open(url, Map.of(), 6000, temp, (raw, type) -> null)) {
                failed.awaitDecoded();
                assertFalse(failed.awaitingStemSource());
                assertNull(failed.stemSource());
                assertNull(failed.failure());
            }
        } finally {
            hold.countDown();
            server.stop(0);
        }
    }

    @Test void finishedStreamHasIndependentAnalysisWindowsAndNoDiskPath() throws Exception {
        float[] samples = new float[48000 * 6 * 2];
        java.util.Arrays.fill(samples, .25f);
        byte[] wav = NativeAudioPreparationTest.wave(48000, 2, samples);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/music", exchange -> {
            exchange.sendResponseHeaders(200, wav.length);
            try (var output = exchange.getResponseBody()) { output.write(wav); }
            finally { exchange.close(); }
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/music";
        try {
            var song = new Music("test", "test", "", 42, List.of(), List.of(),
                    new Album(42, "album", "", List.of()), 6000, 0L, 0L, List.of());
            for (String reported : List.of("wav", "m4a")) {
                var source = new OnlineAudio(url, Map.of(), reported, song, "");
                try (var stream = ProgressiveMusic.open(source, 6000, null, null)) {
                    stream.awaitDecoded();
                    assertFalse(stream.pending());
                    assertFalse(stream.awaitingStemSource());
                    assertNull(stream.stemSource());
                    assertNull(stream.failure());
                    try (var analysis = stream.analysis()) {
                        assertNotNull(analysis);
                        assertEquals(48000, analysis.sampleRate());
                        assertEquals(4800, analysis.readMono(5900, 300).length);
                        assertEquals(.25f, analysis.readMono(0, 100)[20], .001f);
                        assertEquals(0, analysis.readMono(9000, 5).length);
                    }
                }
            }
        } finally { server.stop(0); }
    }
}

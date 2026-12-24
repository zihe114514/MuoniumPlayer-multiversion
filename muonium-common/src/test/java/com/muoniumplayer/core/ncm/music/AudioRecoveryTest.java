package com.muoniumplayer.core.ncm.music;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import repackage.com.jsyn.data.ProgressivePcmSample;

import static org.junit.jupiter.api.Assertions.*;

class AudioRecoveryTest {
    private HttpServer server;
    private ExecutorService workers;
    private String url;
    private final AtomicInteger calls = new AtomicInteger();

    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        workers = Executors.newFixedThreadPool(4);
        server.setExecutor(workers);
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/track";
    }

    @AfterEach void stop() {
        server.stop(0);
        workers.shutdownNow();
    }

    private InputStream open() throws IOException {
        return ResumableAudio.open(url, Map.of("Referer", "https://localhost/test"), null, 1500, 1500, null);
    }

    @Test void truncatedEntityResumesWithoutDuplicatingBytes() throws Exception {
        byte[] data = new byte[100000];
        new Random(23).nextBytes(data);
        server.createContext("/track", exchange -> {
            try (exchange) {
                int request = calls.incrementAndGet();
                exchange.getResponseHeaders().set("Connection", "close");
                var h = exchange.getRequestHeaders();
                if (!"https://localhost/test".equals(h.getFirst("Referer"))) { exchange.sendResponseHeaders(400, -1); return; }
                exchange.getResponseHeaders().add("ETag", "\"one\"");
                if (request == 1) {
                    exchange.sendResponseHeaders(200, data.length);
                    exchange.getResponseBody().write(data, 0, 4096);
                    exchange.getResponseBody().flush();
                } else {
                    if (!"bytes=4096-".equals(h.getFirst("Range")) || !"\"one\"".equals(h.getFirst("If-Range"))) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    exchange.getResponseHeaders().add("Content-Range", "bytes 4096-99999/100000");
                    exchange.sendResponseHeaders(206, data.length - 4096);
                    exchange.getResponseBody().write(data, 4096, data.length - 4096);
                }
            }
        });
        server.start();
        try (var input = open()) { assertArrayEquals(data, input.readAllBytes()); }
        assertEquals(2, calls.get());
    }

    @Test void unvalidatedReplayMustMatchEveryDeliveredByte() throws Exception {
        server.createContext("/track", exchange -> {
            try (exchange) {
                int n = calls.incrementAndGet();
                exchange.getResponseHeaders().set("Connection", "close");
                exchange.sendResponseHeaders(200, 64);
                var data = new byte[64];
                if (n == 4) data[7] = 1;
                exchange.getResponseBody().write(data, 0, n % 2 == 1 ? 24 : 64);
                exchange.getResponseBody().flush();
            }
        });
        server.start();
        try (var input = open()) { assertArrayEquals(new byte[64], input.readAllBytes()); }
        try (var input = open()) { assertThrows(ProtocolException.class, input::readAllBytes); }
        assertEquals(4, calls.get());
    }

    @Test void serverCannotSubstituteADifferentEntityAtTheSameOffset() throws Exception {
        server.createContext("/track", exchange -> {
            try (exchange) {
                int n = calls.incrementAndGet();
                exchange.getResponseHeaders().set("Connection", "close");
                exchange.getResponseHeaders().set("ETag", n == 1 ? "\"one\"" : "\"two\"");
                if (n > 1) exchange.getResponseHeaders().set("Content-Range", "bytes 24-63/64");
                exchange.sendResponseHeaders(n == 1 ? 200 : 206, n == 1 ? 64 : 40);
                exchange.getResponseBody().write(new byte[n == 1 ? 24 : 40]);
                exchange.getResponseBody().flush();
            }
        });
        server.start();
        try (var input = open()) { assertThrows(ProtocolException.class, input::readAllBytes); }
        assertEquals(2, calls.get());
    }

    @Test void expiredUrlRefreshUsesTheOriginalTrackOnce() throws Exception {
        var refreshed = new AtomicInteger();
        var album = new com.muoniumplayer.core.ncm.music.dto.Album(1L, "album", "", List.of());
        var song = new com.muoniumplayer.core.ncm.music.dto.Music("test", "test", "", 1L, List.of(),
                List.of(), album, 16000, 0L, 0L, List.of()) {
            @Override public com.muoniumplayer.core.utils.Tuple<String, String> getPlayUrl() {
                refreshed.incrementAndGet();
                return new com.muoniumplayer.core.utils.Tuple<>(url + "?fresh", "wav");
            }
        };
        server.createContext("/track", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                if (!"fresh".equals(exchange.getRequestURI().getQuery())) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                exchange.sendResponseHeaders(200, 64);
                exchange.getResponseBody().write(new byte[64]);
            }
        });
        server.start();
        try (var input = ResumableAudio.open(url, null, null, 1000, 1000, song)) {
            assertEquals(64, input.readAllBytes().length);
        }
        assertEquals(2, calls.get());
        assertEquals(1, refreshed.get());
    }

    @Test void interruptionAfterStartPublishesExactlyOneCompleteFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        Assumptions.assumeTrue(ProgressivePcmSample.supported());
        byte[] wav = NativeAudioPreparationTest.wave(48000, 2, new float[48000 * 6 * 2]);
        var allowDrop = new CountDownLatch(1);
        var publications = new AtomicInteger();
        server.createContext("/track", exchange -> {
            try (exchange) {
                int n = calls.incrementAndGet();
                exchange.getResponseHeaders().set("Connection", "close");
                exchange.getResponseHeaders().set("ETag", "\"resume\"");
                if (n == 1) {
                    exchange.sendResponseHeaders(200, wav.length);
                    exchange.getResponseBody().write(wav, 0, 768000);
                    exchange.getResponseBody().flush();
                    try { allowDrop.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                } else {
                    if (!"bytes=768000-".equals(exchange.getRequestHeaders().getFirst("Range"))) {
                        exchange.sendResponseHeaders(416, -1);
                        return;
                    }
                    exchange.getResponseHeaders().set("Content-Range", "bytes 768000-" + (wav.length - 1) + "/" + wav.length);
                    exchange.sendResponseHeaders(206, wav.length - 768000);
                    exchange.getResponseBody().write(wav, 768000, wav.length - 768000);
                }
            }
        });
        server.start();
        var file = dir.resolve("complete.wav");
        try (var stream = ProgressiveMusic.open(url, Map.of(), 6000, dir, (raw, type) -> {
            publications.incrementAndGet();
            return java.nio.file.Files.move(raw, file).toFile();
        })) {
            assertTrue(stream.pending());
            assertEquals(0, publications.get());
            allowDrop.countDown();
            stream.awaitDecoded();
            assertEquals(6000, stream.bufferedMillis());
            assertEquals(2, calls.get());
            assertEquals(1, publications.get());
            assertArrayEquals(wav, java.nio.file.Files.readAllBytes(file));
        } finally { allowDrop.countDown(); }
    }

    @Test void cancelledTransferDoesNotRetry() throws Exception {
        server.createContext("/track", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                exchange.sendResponseHeaders(200, 64);
                exchange.getResponseBody().write(new byte[64]);
            }
        });
        server.start();
        var transfer = new PlaybackTransfer();
        try (var scope = transfer.bind(); var input = PlaybackTransfer.watch(open())) {
            transfer.cancel();
            assertThrows(InterruptedIOException.class, input::read);
        }
        assertEquals(1, calls.get());
    }

    @Test void transientFailuresHaveAFiniteBudget() {
        server.createContext("/track", exchange -> {
            try (exchange) { calls.incrementAndGet(); exchange.sendResponseHeaders(503, -1); }
        });
        server.start();
        assertThrows(IOException.class, this::open);
        assertEquals(3, calls.get());
    }

    @Test void seekWindowNeverMakesTheHoleReadable() throws Exception {
        try (var pcm = ProgressivePcmSample.inMemory(6000)) {
            pcm.append(new float[20], 10);
            pcm.appendWindow(100, 100, new float[]{.5f, -.25f}, 1);
            assertEquals(10, pcm.availableEnd(50));
            assertEquals(101, pcm.availableEnd(100));
            assertEquals(0, pcm.readDouble(198));
            assertEquals(.5, pcm.readDouble(200));
            pcm.finishWindow(101);
            assertFalse(pcm.tailComplete(50));
            assertTrue(pcm.tailComplete(100));
            pcm.append(new float[180], 90);
            assertEquals(101, pcm.availableEnd(50));
            pcm.append(new float[4], 2);
            assertEquals(102, pcm.availableEnd(100));
            assertEquals(.5, pcm.readDouble(200));
        }
    }

    @Test void weakFeedBuildsReserveWithoutSlowingTheFastPath() {
        assertEquals(19200, ProgressiveMusic.startupReserve(50_000_000, 1f, 19200));
        assertEquals(48000, ProgressiveMusic.startupReserve(900_000_000, 1f, 28800));
        assertEquals(96000, ProgressiveMusic.startupReserve(900_000_000, 2f, 28800));
    }

    @Test void resumeBecomesPlayableBeforeSequentialDownloadFinishes() throws Exception {
        checkSeek(true);
    }

    @Test void aLaterDragOverridesAnUnresolvedTargetWithoutReadingTheHole() throws Exception {
        checkSeek(false);
    }

    private void checkSeek(boolean resume) throws Exception {
        float[] samples = new float[48000 * 16 * 2];
        samples[48000 * 11 * 2] = .375f;
        samples[48000 * 11 * 2 + 1] = -.25f;
        byte[] data = NativeAudioPreparationTest.wave(48000, 2, samples);
        var step = new CountDownLatch(resume ? 0 : 1);
        var release = new CountDownLatch(1);
        var ranges = new AtomicInteger();
        server.createContext("/track", exchange -> {
            try (exchange) {
                var h = exchange.getResponseHeaders();
                h.add("Accept-Ranges", "bytes");
                h.add("ETag", "\"stable\"");
                String range = exchange.getRequestHeaders().getFirst("Range");
                if (range == null) {
                    exchange.sendResponseHeaders(200, data.length);
                    var out = exchange.getResponseBody();
                    out.write(data, 0, 384000);
                    out.flush();
                    try {
                        step.await(10, TimeUnit.SECONDS);
                        out.write(data, 384000, 192000);
                        out.flush();
                        release.await(10, TimeUnit.SECONDS);
                    }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); return; }
                    out.write(data, 576000, data.length - 576000);
                } else {
                    int pos = Integer.parseInt(range.substring(6, range.length() - 1));
                    if (pos > 384000) ranges.incrementAndGet();
                    h.add("Content-Range", "bytes " + pos + "-" + (data.length - 1) + "/" + data.length);
                    exchange.sendResponseHeaders(206, data.length - pos);
                    exchange.getResponseBody().write(data, pos, data.length - pos);
                }
            }
        });
        server.start();
        try {
            var song = new OnlineAudio(url, Map.of(), "wav", null, "");
            long start = System.nanoTime();
            try (var stream = ProgressiveMusic.open(song, 16000, null, null, resume ? 11000 : 0)) {
                if (!resume) {
                    stream.prioritize(6f);
                    stream.prioritize(11f);
                    step.countDown();
                    long until = System.nanoTime() + 5_000_000_000L;
                    while (stream.bufferedAt(11000) < 11600 && System.nanoTime() < until) Thread.sleep(5);
                }
                var field = ProgressiveMusic.class.getDeclaredField("pcm");
                field.setAccessible(true);
                var pcm = (ProgressivePcmSample) field.get(stream);
                assertEquals(.375, pcm.readDouble(48000 * 11 * 2), 1e-6);
                assertEquals(-.25, pcm.readDouble(48000 * 11 * 2 + 1), 1e-6);
                assertEquals(0, pcm.readDouble(48000 * 6 * 2));
                assertTrue(ranges.get() > 0);
                assertTrue(stream.bufferedAt(11000) >= 11600);
                assertTrue(stream.bufferedMillis() < 1500);
                System.out.printf("resume=%s prefixMs=%d targetMs=11000 aheadMs=%d elapsedMs=%.1f%n",
                        resume, stream.bufferedMillis(), stream.bufferedAt(11000) - 11000,
                        (System.nanoTime() - start) / 1e6);
                release.countDown();
                stream.awaitDecoded();
                assertEquals(16000, stream.bufferedMillis());
            }
        } finally { step.countDown(); release.countDown(); }
    }
}

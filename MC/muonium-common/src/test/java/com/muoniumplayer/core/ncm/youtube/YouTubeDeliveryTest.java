package com.muoniumplayer.core.ncm.youtube;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class YouTubeDeliveryTest {
    @Test void compressedMetadataIsBoundedAfterInflation() throws IOException {
        byte[] payload = "{\"title\":\"推荐\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var buffer = new java.io.ByteArrayOutputStream();
        try (var output = new java.util.zip.GZIPOutputStream(buffer)) {
            output.write(payload);
        }
        assertEquals(YouTubeMusicService.metadataText(payload, "", payload.length),
                YouTubeMusicService.metadataText(buffer.toByteArray(), "gzip", payload.length));
        assertThrows(IOException.class, () ->
                YouTubeMusicService.metadataText(buffer.toByteArray(), "gzip", payload.length - 1));
    }

    @Test void homeSeparatesSongsFromPlaylistMenusAndParsesFixedDuration() {
        var data = JsonParser.parseString("""
                {"contents":[
                  {"musicTwoRowItemRenderer":{"title":{"simpleText":"Mix"},
                      "navigationEndpoint":{"browseEndpoint":{"browseId":"VLPLabcdef123"}},
                      "menu":{"watchEndpoint":{"videoId":"wrong"}}}},
                  {"musicResponsiveListItemRenderer":{
                      "playlistItemData":{"videoId":"abcdefghijk"},
                      "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Track"}]}}}],
                      "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:15"}]}}}]}},
                  {"musicTwoRowItemRenderer":{"title":{"simpleText":"Duplicate"},
                      "navigationEndpoint":{"watchEndpoint":{"videoId":"abcdefghijk"}}}},
                  {"musicTwoRowItemRenderer":{"title":{"simpleText":"Other"},
                      "subtitle":{"runs":[{"text":"Song"},{"text":"Singer","navigationEndpoint":{"browseEndpoint":{}}}]},
                      "navigationEndpoint":{"watchEndpoint":{"videoId":"ABCDEFGHIJK"}}}}
                ]}
                """).getAsJsonObject();
        var home = YouTubeMusicService.homeFeed(data, 60);
        assertEquals("VLPLabcdef123", home.playlist());
        assertEquals(List.of("abcdefghijk", "ABCDEFGHIJK"), home.tracks().stream().map(t -> t.videoId).toList());
        assertEquals(195_000L, home.tracks().get(0).durationMillis);
        assertEquals("Singer", home.tracks().get(1).artist);
        assertEquals(1, YouTubeMusicService.homeFeed(data, 1).tracks().size());
        assertTrue(YouTubeMusicService.homeFeed(JsonParser.parseString("{}").getAsJsonObject(), 60).tracks().isEmpty());
    }

    @Test void refreshCannotSpliceAnotherTrackWithTheSameItag() {
        var formats = JsonParser.parseString("""
                [{"itag":140,"contentLength":"101","url":"https://example.org/a?xtags=en&lmt=1"},
                 {"itag":140,"contentLength":"100","url":"https://example.org/b?xtags=fr&lmt=1"},
                 {"itag":140,"contentLength":"100","url":"https://example.org/c?xtags=en&lmt=2"},
                 {"itag":140,"contentLength":"100","url":"https://example.org/d?xtags=en&lmt=1"}]
                """).getAsJsonArray();
        String previous = "https://example.org/old?xtags=en&lmt=1";
        assertEquals("https://example.org/d?xtags=en&lmt=1",
                YouTubeMusicService.matchingStreamUrl(formats, 140, previous, 100));
        assertEquals("", YouTubeMusicService.matchingStreamUrl(formats, 140, previous, 99));
    }

    @Test void automaticProxyIsLocalAndHttpsOnly() {
        assertEquals("127.0.0.1:7890", YouTubeProxySettings.localProxy("127.0.0.1:7890"));
        assertEquals("localhost:8080", YouTubeProxySettings.localProxy("http=localhost:80;https=localhost:8080"));
        for (String unsafe : List.of("https=remote:80", "127.0.0.1:99999", "socks=localhost:80",
                "http=localhost:80", "localhost:80@remote:80", "socks5://localhost:80")) {
            assertEquals("", YouTubeProxySettings.localProxy(unsafe));
        }
    }

    private static InputStream stream(HttpServer server, int length) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/test";
        return new YouTubeMusicService.ChunkedAudioStream("test", 0, url, length,
                HttpClient.newBuilder().proxy(ProxySelector.of(null)).build());
    }

    @Test void multipleRangesUseTheSameUrlAndDeliverAllBytes() throws Exception {
        byte[] bytes = new byte[2_000_000];
        new java.util.Random(42).nextBytes(bytes);
        var ranges = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/test", exchange -> {
            try (exchange) {
                String range = exchange.getRequestHeaders().getFirst("Range");
                ranges.add(range);
                if (ranges.size() == 1) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                String[] pair = range.substring(6).split("-");
                int start = Integer.parseInt(pair[0]);
                int end = Integer.parseInt(pair[1]);
                exchange.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + bytes.length);
                exchange.sendResponseHeaders(206, end - start + 1);
                exchange.getResponseBody().write(bytes, start, end - start + 1);
            }
        });
        server.start();
        try (var input = stream(server, bytes.length)) {
            assertEquals(bytes.length, input.available());
            assertArrayEquals(bytes, input.readAllBytes());
            assertEquals(List.of("bytes=0-1048575", "bytes=0-262143", "bytes=262144-1310719",
                    "bytes=1310720-1999999"), ranges);
        } finally {
            server.stop(0);
        }
    }

    @Test void closingCancelsAnExchangeWithAStalledBody() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        server.createContext("/test", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 100);
                exchange.getResponseBody().write(1);
                exchange.getResponseBody().flush();
                started.countDown();
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var worker = Executors.newSingleThreadExecutor();
        try (var input = stream(server, 100)) {
            var read = worker.submit(() -> assertThrows(IOException.class, () -> input.read()));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            input.close();
            read.get(3, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            worker.shutdownNow();
            server.stop(0);
        }
    }
}

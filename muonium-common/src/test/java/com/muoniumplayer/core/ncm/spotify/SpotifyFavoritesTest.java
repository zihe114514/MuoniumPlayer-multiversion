package com.muoniumplayer.core.ncm.spotify;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class SpotifyFavoritesTest {
    @BeforeEach void login() {
        SpotifyMusicService.clearForTest();
        SpotifyAuthStore.putForTest("test-only", "test", System.currentTimeMillis() + 3600000);
    }

    @AfterEach void clear() {
        SpotifyMusicService.clearForTest();
        SpotifyWebApiClient.resetTransportForTest();
        SpotifyAuthStore.clearForTest();
    }

    @Test void blockedTransportCannotBlockRenderingAndTenThousandSongsUseOneScan() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var requests = new AtomicInteger();
        var caller = new AtomicReference<Thread>();
        var transport = new AtomicReference<Thread>();
        SpotifyWebApiClient.setTransportForTest(request -> {
            transport.set(Thread.currentThread());
            int page = requests.getAndIncrement();
            if (page == 0) {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("test deadline");
                } catch (InterruptedException cancelled) { throw new IOException(cancelled); }
            }
            StringBuilder body = new StringBuilder("{\"total\":10000,\"items\":[");
            for (int i = 0; i < 50; i++) {
                if (i > 0) body.append(',');
                body.append("{\"track\":{\"id\":\"id").append(page * 50 + i).append("\"}}");
            }
            return new SpotifyWebApiClient.Response(200, -1, body.append("]}").toString());
        });
        ExecutorService ui = Executors.newSingleThreadExecutor();
        try {
            Future<?> reads = ui.submit(() -> {
                caller.set(Thread.currentThread());
                for (int i=0; i<10000; i++) assertFalse(SpotifyMusicService.isTrackLiked("id9999"));
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            reads.get(3, TimeUnit.SECONDS);
            assertEquals(1, requests.get());
            assertNotSame(caller.get(), transport.get());
            SpotifyMusicService.noteTrackLikedLocal("id0", false);
            SpotifyMusicService.noteTrackLikedLocal("just-added", true);
            release.countDown();
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!SpotifyMusicService.isTrackLiked("id9999") && System.nanoTime() < until)
                java.util.concurrent.locks.LockSupport.parkNanos(1000000);
            assertTrue(SpotifyMusicService.isTrackLiked("id9999"));
            assertTrue(SpotifyMusicService.isTrackLiked("just-added"));
            assertFalse(SpotifyMusicService.isTrackLiked("id0"));
            assertEquals(200, requests.get());
        } finally {
            release.countDown();
            ui.shutdownNow();
        }
    }

    @Test void shortIntermediatePagesAreNotTheEndOfTheLibrary() {
        var calls = new AtomicInteger();
        SpotifyWebApiClient.setTransportForTest(request -> {
            String id = calls.getAndIncrement() == 0 ? "first" : "second";
            return new SpotifyWebApiClient.Response(200, -1,
                    "{\"total\":2,\"items\":[{\"track\":{\"id\":\"" + id + "\"}}]}");
        });
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!SpotifyMusicService.isTrackLiked("second") && System.nanoTime() < until)
            java.util.concurrent.locks.LockSupport.parkNanos(1000000);
        assertTrue(SpotifyMusicService.isTrackLiked("second"));
        assertTrue(SpotifyMusicService.isTrackLiked("first"));
        assertEquals(2, calls.get());
    }

    @Test void oldUnauthorizedResponseDoesNotLogOutANewAccount() {
        var attempts = new AtomicInteger();
        SpotifyWebApiClient.setTransportForTest(request -> {
            attempts.incrementAndGet();
            var next = new JsonObject();
            next.addProperty("access_token", "replacement-test");
            SpotifyAuthStore.saveTokenResponse(next);
            return new SpotifyWebApiClient.Response(401, -1, "{}");
        });
        var previous = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        assertThrows(IOException.class, () -> SpotifyWebApiClient.getJson("/me", null));
        assertTrue(previous.invalidated());
        assertTrue(SpotifyAuthStore.snapshot().tokenReady());
        assertEquals(1, attempts.get());
    }

    @Test void ordinaryRefreshKeepsAccountAndPermissions() {
        var previous = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        var token = new JsonObject();
        token.addProperty("access_token", "refreshed-test");
        SpotifyAuthStore.saveTokenResponse(token, false);
        assertFalse(previous.invalidated());
        assertTrue(SpotifyAuthStore.snapshot().canRefresh());
    }
}

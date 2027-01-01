package com.muoniumplayer.core.ncm.qq;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.HomeRecommendations;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class QQFavoritesTest {
    @Test void missingMembershipCannotConfirmAnUnlike() {
        var fans = new JsonObject();
        fans.addProperty("one", 1);
        fans.addProperty("two", false);
        fans.addProperty("bad", "unknown");
        assertEquals(Map.of("one", true, "two", false),
                MuQQApi.readMembership(fans, List.of("one", "two", "bad", "absent")));
    }

    @Test void concurrentReadCannotUndoAConfirmedWriteOrLeakAcrossAccounts() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var index = new QQFavorites(ids -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                try { release.await(4, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            return Map.of("id", false);
        });
        try {
            for (int i = 0; i < 10000; i++) assertFalse(index.contains("id"));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            var owner = MusicSourceIdentity.capture(MusicPlatform.QQ);
            index.change(owner, "id", true);
            assertTrue(index.contains("id"));
            assertEquals(1, calls.get());
            HomeRecommendations.invalidate(MusicPlatform.QQ);
            index.change(owner, "id", true);
            assertFalse(index.contains("id"));
        } finally {
            release.countDown();
            index.reset();
        }
    }
}

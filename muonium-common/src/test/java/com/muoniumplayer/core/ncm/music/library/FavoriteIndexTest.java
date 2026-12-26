package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.HomeRecommendations;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class FavoriteIndexTest {
    private final ArrayDeque<Runnable> workers = new ArrayDeque<>();
    private final AtomicLong clock = new AtomicLong();
    private final MusicPlatform platform = MusicPlatform.SPOTIFY;
    private final FavoriteIndex index = new FavoriteIndex(platform, workers::add, clock::get);

    @Test void publishesPositivePagesOnlyAndNewEditsWinOverLateResults() {
        var owner = MusicSourceIdentity.capture(platform);
        index.ensure(load -> {
            assertTrue(load.page(List.of("old", "kept")));
            assertTrue(index.contains("old"));
            index.change(owner, "old", false);
            index.change(owner, "new", true);
            assertFalse(index.contains("old"));
            assertTrue(load.page(List.of("old", "other")));
            return true;
        });
        for (int i = 0; i < 10000; i++) index.ensure(load -> fail("duplicate work"));
        assertEquals(1, workers.size());
        workers.remove().run();
        assertFalse(index.contains("old"));
        assertTrue(index.contains("new"));
        assertTrue(index.contains("kept"));
        assertTrue(index.contains("other"));
        index.ensure(load -> fail("fresh data"));
        assertTrue(workers.isEmpty());
    }

    @Test void failureKeepsSnapshotAndHonorsRetryDelay() {
        index.ensure(load -> load.page(List.of("saved")));
        workers.remove().run();
        index.request(true, load -> {
            load.page(List.of("partial"));
            throw new java.io.IOException("offline");
        });
        workers.remove().run();
        assertTrue(index.contains("saved"));
        index.ensure(load -> fail("too soon"));
        assertTrue(workers.isEmpty());
        clock.addAndGet(TimeUnit.SECONDS.toNanos(16));
        index.ensure(load -> true);
        workers.remove().run();
        assertFalse(index.contains("saved"));
    }

    @Test void cappedScanKeepsKnownEntriesWithoutStartingARetryLoop() {
        var source = MusicSourceIdentity.capture(platform);
        index.change(source, "outside-window", true);
        index.ensure(load -> load.page(List.of("inside-window")) && load.reachedLimit());
        workers.remove().run();
        assertTrue(index.contains("outside-window"));
        assertTrue(index.contains("inside-window"));
        index.change(source, "inside-window", false);
        assertFalse(index.contains("inside-window"));
        clock.addAndGet(TimeUnit.SECONDS.toNanos(16));
        index.ensure(load -> fail("cap cannot be fixed by retrying"));
        assertTrue(workers.isEmpty());
    }

    @Test void switchedAccountRejectsPagesAndLateWrites() {
        var owner = MusicSourceIdentity.capture(platform);
        index.ensure(load -> {
            load.page(List.of("previous"));
            HomeRecommendations.invalidate(platform);
            assertFalse(load.page(List.of("late")));
            index.change(owner, "unsent", true);
            index.ensure(next -> next.page(List.of("current")));
            return true;
        });
        workers.remove().run();
        workers.remove().run();
        assertTrue(index.contains("current"));
        for (String stale : List.of("previous", "unsent", "late")) assertFalse(index.contains(stale));
    }
}

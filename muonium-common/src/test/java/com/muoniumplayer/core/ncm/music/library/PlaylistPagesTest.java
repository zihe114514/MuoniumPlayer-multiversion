package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaylistPagesTest {
    private static Music song(int id) {
        return new Music("Song", "Song", "", id, List.of(), List.of(), null, 9000L, 0L, 0L, List.of());
    }

    @Test void oneRequestPublishesDetachedPrefixBeforeTailAndReplaysToLateJoiner() {
        var list = new PlayList(12345, "Test", "", 3, 0L, null, "", 0L);
        var jobs = new ArrayDeque<Runnable>();
        List<Integer> seen = new ArrayList<>();
        BiConsumer<List<Music>, Boolean> client = (tracks, complete) -> seen.add(tracks.size());
        PlaylistPages.request(list, () -> {
            List<Music> buffer = new ArrayList<>(List.of(song(1)));
            PlaylistPages.preview(() -> buffer);
            assertEquals(List.of(1, 1), seen);
            PlaylistPages.request(list, () -> fail("late duplicate"), client, jobs::add, Runnable::run);
            assertEquals(List.of(1, 1, 1), seen);
            buffer.add(song(2));
            buffer.add(song(2));
            return buffer;
        }, client, jobs::add, Runnable::run);
        PlaylistPages.request(list, () -> fail("duplicate"), client, jobs::add, Runnable::run);
        assertEquals(1, jobs.size());
        jobs.remove().run();
        assertEquals(List.of(1,1,1,3,3,3), seen);
    }

    @Test void interruptedTraversalNeverCommitsHalfAPlaylistAndCanRetry() {
        var list = new PlayList(12346, "Test", "", 3, 0L, null, "", 0L);
        List<Integer> seen = new ArrayList<>();
        BiConsumer<List<Music>, Boolean> client = (tracks, complete) -> seen.add(tracks == null ? -1 : tracks.size());
        PlaylistPages.request(list, () -> {
            PlaylistPages.preview(() -> List.of(song(1)));
            PlaylistPages.interrupted();
            return List.of(song(1));
        }, client, Runnable::run, Runnable::run);
        PlaylistPages.request(list, () -> List.of(song(1), song(2)), client, Runnable::run, Runnable::run);
        assertEquals(List.of(1, -1, 2), seen);
    }

    @Test void editsDuringWriteAreCoalescedAndFailureReachesEveryWaitingClient() throws Exception {
        var release = new CountDownLatch(1);
        var began = new CountDownLatch(1);
        var writes = new java.util.concurrent.atomic.AtomicInteger();
        LibraryWriter writer = new LibraryWriter(edits -> {
            int write = writes.incrementAndGet();
            edits.run();
            if (write == 1) {
                began.countDown();
                try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException failure) { throw new AssertionError(failure); }
            } else if (write == 2) throw new IllegalStateException("disk full");
        });
        try {
            var first = writer.submit(() -> 1);
            assertTrue(began.await(5, TimeUnit.SECONDS));
            var second = writer.submit(() -> 2);
            var third = writer.submit(() -> 3);
            assertFalse(first.isDone());
            release.countDown();
            assertEquals(1, first.get(5, TimeUnit.SECONDS));
            assertThrows(java.util.concurrent.CompletionException.class, second::join);
            assertThrows(java.util.concurrent.CompletionException.class, third::join);
            assertEquals(2, writes.get());
            assertEquals(4, writer.submit(() -> 4).get(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            writer.finish();
        }
    }
}

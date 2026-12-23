package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.dto.PlayList;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AccountPlaylistsTest {
    private final ArrayDeque<Runnable> workers = new ArrayDeque<>();
    private final AccountPlaylists playlists = new AccountPlaylists("test", workers::add);
    private final PlayList first = new PlayList(1L, "first", "", 0, 0L, null, "", 0L);
    private final PlayList second = new PlayList(2L, "second", "", 0, 0L, null, "", 0L);

    @Test
    void logoutDuringFetchCannotPublishOrClearTheNextAccountsLoadingFlag() {
        playlists.refresh(false, () -> {
            assertFalse(Thread.holdsLock(playlists));
            playlists.clear();
            playlists.refresh(false, () -> List.of(second), null);
            return List.of(first);
        }, ignored -> fail("Old account callback"));
        workers.remove().run();
        assertFalse(playlists.loaded());
        assertTrue(playlists.loading());
        assertTrue(playlists.snapshot().isEmpty());
        workers.remove().run();
        assertEquals(List.of(second), playlists.snapshot());
        assertTrue(playlists.loaded());
        assertFalse(playlists.loading());
    }

    @Test
    void editedPlaylistWinsOverPendingRefreshAndTheSnapshotsAreIsolated() {
        var source = new ArrayList<>(List.of(second));
        playlists.refresh(true, () -> {
            playlists.reload(() -> source);
            throw new IOException("old request");
        }, ignored -> fail("Superseded callback"));
        workers.remove().run();
        source.clear();
        playlists.snapshot().clear();
        assertTrue(playlists.loaded());
        assertEquals(List.of(second), playlists.snapshot());
        playlists.clear();
        assertTrue(playlists.snapshot().isEmpty());
        assertFalse(playlists.loaded());
    }

    @Test
    void backgroundRetryIsThrottledButTheUserCanRetryImmediately() {
        var callbacks = new AtomicInteger();
        playlists.refresh(false, () -> { throw new IOException("offline"); }, result -> {
            assertFalse(Thread.holdsLock(playlists));
            assertFalse(result.isSuccess());
            callbacks.incrementAndGet();
        });
        playlists.refresh(false, List::of, ignored -> fail("Duplicate request"));
        assertEquals(1, workers.size());
        workers.remove().run();
        playlists.refresh(false, List::of, ignored -> fail("Automatic retry too early"));
        assertTrue(workers.isEmpty());
        playlists.refresh(true, () -> List.of(first), result -> {
            assertTrue(result.isSuccess());
            assertEquals(1, result.getPlaylistCount());
            callbacks.incrementAndGet();
        });
        playlists.refresh(true, List::of, busy -> assertFalse(busy.isSuccess()));
        workers.remove().run();
        assertEquals(2, callbacks.get());
        assertEquals(List.of(first), playlists.snapshot());
        playlists.refresh(false, () -> fail("Already loaded"), result -> assertTrue(result.isSuccess()));
        assertTrue(workers.isEmpty());
    }

    @Test
    void queuedWorkIsDiscardedBeforeReadingTheNextAccount() {
        playlists.refresh(false, () -> fail("Should not fetch"), ignored -> fail("Stale callback"));
        playlists.clear();
        workers.remove().run();
        assertFalse(playlists.loading());
        assertFalse(playlists.loaded());
    }
}

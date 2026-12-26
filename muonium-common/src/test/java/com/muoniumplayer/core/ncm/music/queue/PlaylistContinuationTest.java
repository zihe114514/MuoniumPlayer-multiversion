package com.muoniumplayer.core.ncm.music.queue;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Music;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaylistContinuationTest {
    private static Music song(int id) {
        return new Music("test", "test", "", id, List.of(), List.of(), null, 120000L, 0L, 0L, List.of());
    }

    @Test void aManualRunExtendsOnceAcrossEverySource() {
        for (MusicPlatform source : MusicPlatform.values()) {
            List<Music> prefix = new ArrayList<>();
            for (int i = 1; i <= 50; i++) {
                Music track = song(i);
                track.setSource(source);
                prefix.add(track);
            }
            PlaybackQueue queue = new PlaybackQueue(prefix);
            PlayNextLedger ledger = new PlayNextLedger();
            Music first = song(51);
            ledger.enqueue(queue, 12, first);
            Music copy = queue.get(13);
            assertTrue(queue.appendContinuation(50, java.util.Collections.nCopies(9950, first), false));
            assertEquals(10001, queue.size());
            assertEquals(1, ledger.pendingRun(queue, 12));
            assertSame(copy, queue.get(13));
            assertSame(prefix.get(13), queue.get(14));
            assertSame(first, queue.get(51));
            assertFalse(queue.appendContinuation(50, List.of(first), false));
        }
    }

    @Test void rejectsUntrackedMutationsButAcceptsVerifiedRemovalAndReplacement() {
        PlaybackQueue queue = new PlaybackQueue(List.of(song(1), song(2)));
        PlayNextLedger ledger = new PlayNextLedger();
        ledger.enqueue(queue, 0, song(4));
        assertTrue(ledger.remove(queue, 0, 0));
        Music peer = song(8);
        queue.replaceSlot(1, peer);
        assertTrue(queue.appendContinuation(2, List.of(song(3)), false));
        assertSame(peer, queue.get(1));
        PlaybackQueue other = new PlaybackQueue(List.of(song(1), song(2)));
        other.set(1, song(7));
        assertFalse(other.appendContinuation(2, List.of(song(3)), false));
    }

    @Test void restoreOriginalSlotsAroundPendingDuplicatesAndNewPages() {
        Music same = song(5), selected = song(5), inserted = song(5);
        List<Music> batch = List.of(same, selected, song(6));
        var q = new PlaybackQueue(batch);
        var ledger = new PlayNextLedger();
        ledger.enqueue(q, 1, inserted);
        Music copy = q.get(2);
        assertEquals(0, q.shuffle(1, 1, null));
        assertSame(selected, q.get(0));
        assertSame(copy, q.get(1));
        assertEquals(1, ledger.pendingRun(q, 0));
        assertTrue(q.appendContinuation(3, List.of(song(7), song(8)), true));
        assertEquals(1, q.sequential(0, ledger.pendingRun(q, 0)));
        assertSame(same, q.get(0));
        assertSame(selected, q.get(1));
        assertSame(copy, q.get(2));
        assertEquals(List.of(same, selected, inserted, song(6), song(7), song(8)), q);
    }

    @Test void bulkAdmissionAndMoveKeepSeparateOccurrencesAndOneVersion() {
        PlayNextLedger ledger = new PlayNextLedger();
        PlaybackQueue queue = new PlaybackQueue(List.of(song(1), song(2)));
        Music one = song(2), two = song(2);
        assertEquals(2, ledger.enqueueBatch(queue, 0, List.of(one, two)));
        assertEquals(1L, queue.version());
        assertTrue(ledger.move(queue, 0, 0, 1));
        assertSame(two, queue.get(1));
        assertTrue(queue.appendContinuation(2, List.of(song(3)), false));
        assertEquals(2, ledger.dropPending(queue, 0));
        assertEquals(List.of(song(1), song(2), song(3)), queue);
    }

    @Test void archiveRejoinsAroundEditedWindowWithoutDroppingHiddenPending() {
        List<Music> source = new ArrayList<>();
        for (int i = 1; i <= 30; i++) source.add(song(i));
        PlaybackQueue window = new PlaybackQueue(source.subList(10, 19));
        PlayNextLedger ledger = new PlayNextLedger();
        ledger.restore(window, 4, 4);
        ledger.enqueue(window, 4, song(99));
        Music anchor = window.get(4);
        int run = ledger.pendingRun(window, 4);
        int extra = window.completeArchive(new PlaybackQueue(source), 10, 14, 8);
        assertEquals(4, extra);
        ledger.restore(window, 14, run + extra);
        assertEquals(9, ledger.pendingRun(window, 14));
        assertSame(anchor, window.get(14));
        assertEquals(31, window.size());
        assertEquals(song(20), window.get(19));
        assertEquals(song(99), window.get(23));
        assertEquals(song(30), window.get(30));
    }

    @Test void anAdditionalManualStepConsumesOnlyTheReachedSlots() {
        PlaybackQueue replacement = new PlaybackQueue(List.of(song(1), song(2), song(3)));
        assertEquals(2, replacement.stageAfter(1, List.of(song(8), song(9))));
        assertEquals(2, replacement.stageAfter(2, List.of(song(10))));
        assertEquals(List.of(song(1), song(2), song(8), song(9), song(10), song(3)), replacement);
        assertEquals(1, replacement.takeStaged(3));
        assertEquals(0, replacement.takeStaged(1));
    }

    @Test void clearingDuringRecoveryAlsoClearsUnseenPendingEntries() {
        List<Music> source = new ArrayList<>();
        for (int i = 1; i <= 30; i++) source.add(song(i));
        PlaybackQueue window = new PlaybackQueue(source.subList(10, 19));
        PlayNextLedger ledger = new PlayNextLedger();
        ledger.restore(window, 4, 4);
        assertEquals(4, ledger.dropPending(window, 4));
        assertEquals(0, window.completeArchive(new PlaybackQueue(source), 10, 14, 8));
        assertEquals(22, window.size());
        assertEquals(song(24), window.get(15));
    }
}

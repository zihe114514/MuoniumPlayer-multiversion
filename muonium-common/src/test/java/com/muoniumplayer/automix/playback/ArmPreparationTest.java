package com.muoniumplayer.automix.playback;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.*;

class ArmPreparationTest {
    @Test
    void lateAnalysisAfterNewSelectionCanOnlyReturnItsOwnDeck() {
        List<Runnable> tasks = new ArrayList<>();
        List<String> accepted = new ArrayList<>(), released = new ArrayList<>(), completed = new ArrayList<>();
        var first = new ArmPreparation();
        var next = new ArmPreparation();
        var a = new CompletableFuture<Void>();
        var b = new CompletableFuture<Void>();
        first.submit("A", r -> { tasks.add(r); return a; }, accepted::add, released::add, () -> completed.add("A"));
        first.cancel();
        next.submit("B", r -> { tasks.add(r); return b; }, accepted::add, released::add, () -> completed.add("B"));
        tasks.get(1).run();
        b.complete(null);
        tasks.get(0).run();
        first.cancel();
        assertEquals(List.of("B"), accepted);
        assertEquals(List.of("A"), released);
        assertEquals(List.of("A", "B"), completed);
    }

    @Test
    void cancellationAfterClaimDoesNotCloseHandedOffDeck() {
        var preparation = new ArmPreparation();
        var future = new CompletableFuture<Void>();
        List<Runnable> work = new ArrayList<>();
        List<String> result = new ArrayList<>();
        preparation.submit("A", r -> { work.add(r); return future; }, deck -> {
            result.add(deck);
            preparation.cancel();
        }, ignored -> fail("already transferred"), () -> result.add("done"));
        work.get(0).run();
        assertEquals(List.of("A", "done"), result);
    }

    @Test
    void rejectionAndCancellationBeforeAttachmentReturnUnclaimedDecksOnce() {
        var preparation = new ArmPreparation();
        List<String> result = new ArrayList<>();
        assertThrows(RejectedExecutionException.class, () -> preparation.submit("A",
                r -> { throw new RejectedExecutionException(); }, ignored -> fail(), result::add, () -> result.add("done")));
        var cancelled = new ArmPreparation();
        cancelled.cancel();
        var task = new FutureTask<Void>(() -> null);
        cancelled.attach(task);
        assertTrue(task.isCancelled());
        cancelled.submit("B", r -> fail(), ignored -> fail(), result::add, () -> result.add("done"));
        assertEquals(List.of("A", "done", "B", "done"), result);
    }
}

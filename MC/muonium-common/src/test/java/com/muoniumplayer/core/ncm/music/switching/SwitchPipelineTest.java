package com.muoniumplayer.core.ncm.music.switching;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.Candidate;
import com.muoniumplayer.core.utils.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class SwitchPipelineTest {
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final List<MusicPlatform> pair = List.of(MusicPlatform.QQ, MusicPlatform.KUGOU);

    @AfterEach void stop() { workers.shutdownNow(); }

    private static Candidate candidate(MusicPlatform source, long id, double score) {
        var music = new Music("Song", "Song", "", id, List.of(), List.of(), null, 210000L, 0L, 0L, List.of());
        music.setSource(source);
        music.setSourceId(Long.toString(id));
        return new Candidate(music, source, score, 100);
    }

    private static void block(CountDownLatch started, CountDownLatch interrupted) {
        started.countDown();
        try { new CountDownLatch(1).await(); }
        catch (InterruptedException cancel) {
            interrupted.countDown();
            Thread.currentThread().interrupt();
        }
    }

    private static void expect(CountDownLatch latch) {
        try { assertTrue(latch.await(3, TimeUnit.SECONDS)); }
        catch (InterruptedException error) { throw new AssertionError(error); }
    }

    @Test void preferredStrongVersionCanFinishAfterAnotherPlayableMatch() {
        var otherReady = new CountDownLatch(1);
        var result = new SwitchPipeline(workers, workers, 3000, 3000, 5000, MusicPlatform.QQ)
                .run(pair, 210000L, () -> true, platform -> {
                    if (platform == MusicPlatform.QQ) expect(otherReady);
                    return List.of(candidate(platform, 1, platform == MusicPlatform.QQ ? .99 : 1));
                }, track -> {
                    if (!track.isQQ()) otherReady.countDown();
                    return Tuple.of("test", "flac");
                });
        assertEquals(MusicPlatform.QQ, result.match().music.getSource());
    }

    @Test void preferredPlatformNeverForcesAWeakOrUnplayableVersion() {
        for (double score : new double[]{.8, 1}) {
            var result = new SwitchPipeline(workers, workers, 3000, 3000, 5000, MusicPlatform.QQ)
                    .run(pair, 210000L, () -> true,
                            platform -> List.of(candidate(platform, 1, platform == MusicPlatform.QQ ? score : .99)),
                            track -> track.isQQ() && score == 1 ? null : Tuple.of("test", "flac"));
            assertEquals(MusicPlatform.KUGOU, result.match().music.getSource());
        }
    }

    @Test void fastMatchDoesNotWaitForAnotherStrongCandidate() throws Exception {
        var started = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var race = new SwitchPipeline(workers, workers, 9000, 9000, 12000);
        var result = workers.submit(() -> race.run(pair, 210000L, () -> true, platform -> {
            if (platform == MusicPlatform.KUGOU) expect(started);
            return List.of(candidate(platform, 1, 1.0));
        }, track -> {
            if (track.isQQ()) { block(started, cancelled); return null; }
            return Tuple.of("test", "flac");
        }));
        var match = result.get(5, TimeUnit.SECONDS).match();
        assertNotNull(match);
        assertEquals(MusicPlatform.KUGOU, match.music.getSource());
        expect(cancelled);
    }

    @Test void committedTopRankCancelsSlowerLowerRankAndDeduplicates() throws Exception {
        var lower = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var checks = new AtomicInteger();
        var result = workers.submit(() -> new SwitchPipeline(workers, workers, 9000, 9000, 12000)
                .run(pair, 210000, () -> true, source -> {
                    Candidate hit = candidate(source, 5L, source == MusicPlatform.QQ ? .97 : .89);
                    return List.of(hit, hit);
                }, track -> {
                    checks.incrementAndGet();
                    if (track.isQQ()) { expect(lower); return Tuple.of("best", "flac"); }
                    block(lower, cancelled);
                    return null;
                }));
        assertEquals("best", result.get(5, TimeUnit.SECONDS).match().url.getA());
        expect(cancelled);
        assertEquals(2, checks.get());
    }

    @Test void priorityBeatsCompletionOrderForOrdinaryMatches() throws Exception {
        var second = new CountDownLatch(1);
        var result = new SwitchPipeline(workers, workers, 9000, 9000, 12000)
                .run(pair, 210000, () -> true, source -> List.of(
                        candidate(source, 2L, source == MusicPlatform.QQ ? .96 : .91)), track -> {
                    if (track.isQQ()) expect(second);
                    else second.countDown();
                    return Tuple.of("valid", "flac");
                });
        assertEquals(MusicPlatform.QQ, result.match().music.getSource());
    }

    @Test void timeoutKeepsCompletedResultAndInterruptsStalledSearch() {
        var interrupted = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var result = new SwitchPipeline(workers, workers, 500, 2000, 4000)
                .run(pair, 210000, () -> true, source -> {
                    if (source == MusicPlatform.QQ) { block(started, interrupted); return List.of(); }
                    expect(started);
                    return List.of(candidate(source, 3L, .93));
                }, track -> Tuple.of("complete", "flac"));
        assertTrue(result.incomplete());
        assertEquals("complete", result.match().url.getA());
        expect(interrupted);
    }

    @Test void rejectedWorkIsTransientAndNeverRunsOnTheCaller() {
        Executor busy = task -> { throw new RejectedExecutionException(); };
        var result = new SwitchPipeline(busy, workers, 500, 2000, 4000)
                .run(pair, 210000, () -> true, source -> fail("caller ran search"), track -> fail("validation"));
        assertTrue(result.incomplete());
        assertNull(result.match());
    }

    @Test void obsoleteSelectionReleasesItsOwnWaitButKeepsAnotherSubscriber() throws Exception {
        var shared = new SwitchRequests<String, String>(workers);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        long before = PlaybackPerformance.Count.SWITCH_JOINED.total();
        var owner = workers.submit(() -> shared.resolve("same", () -> {
            entered.countDown();
            if (!release.await(6, TimeUnit.SECONDS)) throw new AssertionError("stalled");
            return "ok";
        }, first::get));
        expect(entered);
        var waiter = workers.submit(() -> shared.resolve("same", () -> fail("duplicate"), () -> true));
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (PlaybackPerformance.Count.SWITCH_JOINED.total() == before && System.nanoTime() < until)
            java.util.concurrent.locks.LockSupport.parkNanos(100000);
        assertTrue(PlaybackPerformance.Count.SWITCH_JOINED.total() > before);
        first.set(false);
        assertNull(owner.get(3, TimeUnit.SECONDS));
        release.countDown();
        assertEquals("ok", waiter.get(3, TimeUnit.SECONDS));
    }

    @Test void obsoleteSelectionCancelsEvenAnAlreadyKnownTrackRefresh() throws Exception {
        var entered = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var current = new AtomicBoolean(true);
        var stalled = workers.submit(() -> {
            block(entered, interrupted);
            return "obsolete";
        });
        expect(entered);
        var waiting = workers.submit(() -> CrossSourceSwitcher.await(stalled, 6000, current::get));
        current.set(false);
        assertNull(waiting.get(2, TimeUnit.SECONDS));
        expect(interrupted);
        assertTrue(stalled.isCancelled());
    }

    @Test void obsoleteLastWaiterCancelsWorkAndAllowsImmediateReplay() throws Exception {
        var shared = new SwitchRequests<String, String>(workers);
        var entered = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var current = new AtomicBoolean(true);
        var result = workers.submit(() -> shared.resolve("same", () -> {
            block(entered, interrupted);
            return "stale";
        }, current::get));
        expect(entered);
        current.set(false);
        assertNull(result.get(3, TimeUnit.SECONDS));
        expect(interrupted);
        assertEquals("fresh", shared.resolve("same", () -> "fresh", () -> true));
    }
}

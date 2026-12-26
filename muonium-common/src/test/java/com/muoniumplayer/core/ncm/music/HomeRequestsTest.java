package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.HomeRecommendations.Page;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HomeRequestsTest {
    private static final MusicPlatform QQ = MusicPlatform.QQ;
    private static Page page(String title, boolean complete) {
        return new Page(List.of(), title, complete, false, true);
    }

    @Test void retainedViewRequiresTheSameCompletedSnapshotAndSource() {
        Page result = page("ready", true);
        var requests = new HomeRequests((platform, prior, progress) -> result, Runnable::run, 5000);
        var view = requests.subscribe(QQ, Runnable::run, ignored -> {});
        view.close();
        for (int i = 0; i < 100; i++) assertTrue(view.ownsComplete(result.playlists()));
        assertFalse(view.ownsComplete(new ArrayList<>(result.playlists())));
        requests.invalidate(QQ);
        assertFalse(view.ownsComplete(result.playlists()));
    }

    @Test
    void twoLayoutsAndRepeatedOpensUseOneWorkerAndCloseDetachesOnlyOneView() {
        List<Runnable> jobs = new ArrayList<>();
        List<Runnable> main = new ArrayList<>();
        List<Page> displayed = new ArrayList<>();
        Page result = page("ok", true);
        HomeRequests requests = new HomeRequests((source, old, publish) -> result, jobs::add, 5000);
        for (int i = 0; i < 100; i++) requests.subscribe(QQ, main::add, displayed::add).close();
        HomeRequests.Subscription classic = requests.subscribe(QQ, main::add, displayed::add);
        requests.subscribe(QQ, main::add, displayed::add);
        assertEquals(1, jobs.size());
        jobs.remove(0).run();
        assertEquals(2, main.size());
        classic.close();
        main.forEach(Runnable::run);
        assertEquals(List.of(result), displayed);
        requests.subscribe(QQ, Runnable::run, displayed::add);
        assertTrue(jobs.isEmpty());
        assertEquals(List.of(result, result), displayed);
    }

    @Test
    void openingRequestWithoutAViewKeepsRunningAndHandsItsFirstBatchToTheNextSubscriber() {
        List<Runnable> jobs = new ArrayList<>();
        List<Page> seen = new ArrayList<>();
        Page early = page("early", false);
        Page done = page("done", true);
        HomeRequests[] owner = new HomeRequests[1];
        owner[0] = new HomeRequests((source, old, publish) -> {
            publish.accept(early);
            // The home page joins while the first batch is already published and the worker still runs.
            owner[0].subscribe(source, Runnable::run, seen::add);
            return done;
        }, jobs::add, 5000);
        owner[0].subscribe(QQ, Runnable::run, ignored -> {}).close();
        assertEquals(1, jobs.size());
        jobs.remove(0).run();
        assertEquals(List.of(early, done), seen);
        assertTrue(jobs.isEmpty(), "the joining subscriber must reuse the running worker");
    }

    @Test
    void switchingAccountsDropsQueuedCallbacksAndLateCompletion() {
        List<Runnable> jobs = new ArrayList<>();
        List<Runnable> main = new ArrayList<>();
        List<Page> displayed = new ArrayList<>();
        HomeRequests[] owner = new HomeRequests[1];
        Page current = page("new", true);
        AtomicInteger count = new AtomicInteger();
        owner[0] = new HomeRequests((platform, old, publish) -> {
            if (count.incrementAndGet() == 1) {
                publish.accept(page("old-progress", false));
                owner[0].invalidate(platform);
                owner[0].subscribe(platform, main::add, displayed::add);
                return page("old", true);
            }
            return current;
        }, jobs::add, 5000);
        HomeRequests.Subscription first = owner[0].subscribe(QQ, main::add, displayed::add);
        jobs.remove(0).run();
        jobs.remove(0).run();
        assertTrue(first.invalidated());
        main.forEach(Runnable::run);
        assertEquals(List.of(current), displayed);
        owner[0].subscribe(QQ, Runnable::run, displayed::add);
        assertEquals(List.of(current, current), displayed);
    }

    @Test
    void partialPagesCanRetryAndOutOfOrderDispatchCannotRegress() {
        List<Runnable> jobs = new ArrayList<>();
        List<Runnable> main = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        HomeRequests requests = new HomeRequests((source, old, publish) -> {
            if (old == null) {
                publish.accept(page("early", false));
                return page("partial", false);
            }
            return page("complete", true);
        }, jobs::add, 5000);
        requests.subscribe(QQ, main::add, p -> seen.add(p.title()));
        jobs.remove(0).run();
        main.remove(1).run();
        main.remove(0).run();
        requests.subscribe(QQ, Runnable::run, p -> seen.add(p.title()));
        jobs.remove(0).run();
        assertEquals(List.of("partial", "partial", "complete"), seen);
    }

    @Test
    void failureDoesNotPoisonRetryOrAnotherPlatform() {
        List<Runnable> jobs = new ArrayList<>();
        List<Page> seen = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        HomeRequests requests = new HomeRequests((source, old, publish) -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("offline");
            return page(source.name(), true);
        }, jobs::add, 5000);
        requests.subscribe(QQ, Runnable::run, seen::add);
        requests.subscribe(MusicPlatform.BODIAN, Runnable::run, seen::add);
        assertEquals(2, jobs.size());
        jobs.remove(0).run();
        jobs.remove(0).run();
        requests.subscribe(QQ, Runnable::run, seen::add);
        jobs.remove(0).run();
        assertTrue(seen.get(0).failed());
        assertEquals("BODIAN", seen.get(1).title());
        assertEquals("QQ", seen.get(2).title());
    }

    @Test
    void expiredWorkerCannotClobberNewRequest() throws Exception {
        List<Runnable> jobs = new ArrayList<>();
        CompletableFuture<Page> timeout = new CompletableFuture<>();
        HomeRequests requests = new HomeRequests((source, old, progress) -> page("ok", true), jobs::add, 500);
        requests.subscribe(QQ, Runnable::run, timeout::complete);
        assertTrue(timeout.get(5, TimeUnit.SECONDS).failed());
        List<Page> seen = new ArrayList<>();
        requests.subscribe(QQ, Runnable::run, seen::add);
        jobs.remove(0).run();
        assertTrue(seen.isEmpty());
        jobs.remove(0).run();
        assertEquals("ok", seen.get(0).title());
    }
}

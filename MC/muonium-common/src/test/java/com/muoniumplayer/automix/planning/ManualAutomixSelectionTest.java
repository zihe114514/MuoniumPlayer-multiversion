package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.automix.planning.AutomixPlan;

import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.PlaybackPresentation;
import com.muoniumplayer.core.ncm.music.PlaybackSession;

import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.utils.Tuple;
import com.muoniumplayer.testsupport.NoActiveLxSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import com.muoniumplayer.automix.playback.ArmPreparation;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/** 真跑后台准备的取消/失败发布以及淡化数值；不打开网络、Minecraft 或音频设备。 */
class ManualAutomixSelectionTest {
    private Class<?> ownerType;
    private Class<?> selectionType;
    private Object owner;
    private PlaybackSession session;
    private List<Music> oldQueue;
    private long oldGeneration;
    private Thread oldPlayThread;
    private Music oldPlaying;

    @BeforeEach
    void setUp() throws Exception {
        ownerType = Class.forName(CloudMusic.class.getName() + "$PlayThread");
        selectionType = Class.forName(ownerType.getName() + "$ManualSelection");
        oldQueue = CloudMusic.playList;
        oldPlayThread = CloudMusic.playThread;
        oldPlaying = CloudMusic.currentlyPlaying;
        oldGeneration = CloudMusic.generation.get();
        List<Music> queue = new ArrayList<>();
        CloudMusic.playList = queue;
        Constructor<?> constructor = ownerType.getDeclaredConstructor(List.class, int.class);
        constructor.setAccessible(true);
        owner = constructor.newInstance(queue, 0);
        session = new PlaybackSession(CloudMusic.generation.incrementAndGet(), "test", 1L);
        set(owner, "session", session);
    }

    @AfterEach
    void tearDown() throws Exception {
        call(owner, "cancelManualSelection");
        CloudMusic.playList = oldQueue;
        CloudMusic.playThread = oldPlayThread;
        CloudMusic.currentlyPlaying = oldPlaying;
        CloudMusic.generation.set(oldGeneration);
        Thread.interrupted();
    }

    @Test
    void cancelledBeforeWorkerStartsDoesNotResolveAnything() throws Exception {
        Music song = new StubSong() {
            @Override public Tuple<String, String> getPlayUrl() { fail("cancelled request resolved a URL"); return null; }
        };
        Object selection = selection(song);
        set(owner, "manualSelection", selection);
        call(owner, "cancelManualSelection");
        prepare(selection);
        assertNull(get(selection, "ready"));
        assertNull(get(selection, "failure"));
        assertTrue(session.isActive());
    }

    @Test
    void nextAfterUnavailableQqRowKeepsAudibleTrackAndRespectsQueueChanges() throws Exception {
        verifyFailedNavigation(104003, "QqUnavailable", false);
    }

    @Test
    void deviceLimitSkipsFailedRowOnlyUntilAccessChanges() throws Exception {
        verifyFailedNavigation(104013, "AccessDenied", true);
    }

    @Test
    void missingStreamDoesNotTrapNextOnSameRow() throws Exception {
        verifyFailedNavigation(0, "IllegalStateException", false);
    }

    private void verifyFailedNavigation(int code, String reason, boolean accessChanged) throws Exception {
        Music unavailable = new StubSong() {
            @Override public boolean isQQ() { return true; }
            @Override public Tuple<String, String> getPlayUrl() {
                setQqResultCode(code);
                return null;
            }
        };
        WaitingSong next = new WaitingSong();
        try (Active active = new Active(new StubSong(), unavailable, next)) {
            var ctor = selectionType.getDeclaredConstructor(List.class, int.class, boolean.class, PlaybackSession.class);
            ctor.setAccessible(true);
            Object failed = ctor.newInstance(CloudMusic.playList, 1, false, session);
            set(failed, "queueRevision", CloudMusic.queueRevision);
            set(owner, "manualSelection", failed);
            set(failed, "cacheChecked", true);
            var settings = com.muoniumplayer.core.ncm.music.switching.SwitchSourceSettings.class;
            Field enabled = settings.getDeclaredField("enabled");
            enabled.setAccessible(true);
            boolean previous = com.muoniumplayer.core.ncm.music.switching.SwitchSourceSettings.isEnabled();
            try {
                enabled.setBoolean(null, false);
                prepare(failed);
            } finally {
                enabled.setBoolean(null, previous);
            }
            assertEquals(reason, get(failed, "failure").getClass().getSimpleName());
            call(owner, "cancelManualSelection");
            Method remember = ownerType.getDeclaredMethod("rememberUnavailable", selectionType);
            remember.setAccessible(true);
            remember.invoke(owner, failed);
            assertEquals(0, CloudMusic.curIdx);
            assertSame(next, get(active.move(1), "selectedSong"));
            assertEquals(0, CloudMusic.curIdx);
            call(owner, "cancelManualSelection");
            if (accessChanged) com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.invalidateAccess();
            else CloudMusic.queueRevision++;
            assertSame(unavailable, get(active.move(1), "selectedSong"));
        } finally {
            next.release.countDown();
        }
    }

    @Test
    void failureIsPublishedWithoutReplacingOldQueueOrSession() throws Exception {
        RuntimeException failure = new IllegalStateException("controlled resolver failure");
        Music song = new StubSong() {
            @Override public Tuple<String, String> getPlayUrl() { throw failure; }
        };
        List<Music> playingQueue = CloudMusic.playList;
        Object selection = selection(song);
        set(owner, "manualSelection", selection);
        prepare(selection);
        assertSame(failure, get(selection, "failure"));
        assertNull(get(selection, "ready"));
        assertSame(playingQueue, CloudMusic.playList);
        assertSame(session, get(owner, "session"));
        assertTrue(session.isActive());
    }

    @Test
    void lateResolverThatIgnoresInterruptCannotPublishOverNewSelection() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Music song = new StubSong() {
            @Override public Tuple<String, String> getPlayUrl() {
                entered.countDown();
                boolean waiting = true;
                while (waiting) {
                    try { release.await(); waiting = false; }
                    catch (InterruptedException ignored) { /* simulate a non-cooperative provider */ }
                }
                throw new IllegalStateException("obsolete result");
            }
        };
        Object first = selection(song);
        Object latest = selection(new StubSong());
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        java.util.concurrent.FutureTask<Void> task = new java.util.concurrent.FutureTask<>(() -> {
            try { prepare(first); } catch (Throwable failure) { workerFailure.set(failure); }
        }, null);
        Thread worker = new Thread(task);
        worker.setDaemon(true);
        set(first, "preparation", task);
        set(owner, "manualSelection", first);
        worker.start();
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            call(owner, "cancelManualSelection");
            set(owner, "manualSelection", latest);
        } finally {
            release.countDown();
            worker.join(2000L);
        }
        assertFalse(worker.isAlive());
        assertTrue(task.isCancelled());
        assertNull(workerFailure.get());
        assertNull(get(first, "ready"));
        assertNull(get(first, "failure"));
        assertSame(latest, get(owner, "manualSelection"));
        assertTrue(session.isActive());
    }

    @Test
    void invalidatedPlaybackSessionCannotStartResolution() throws Exception {
        Object selection = selection(new StubSong() {
            @Override public Tuple<String, String> getPlayUrl() { fail("invalid session resolved a URL"); return null; }
        });
        set(owner, "manualSelection", selection);
        session.invalidate();
        prepare(selection);
        assertNull(get(selection, "failure"));
        assertNull(get(selection, "ready"));
    }

    @Test
    void manualFadeStartsAtBeginningWithSpectralHandoverWithoutAnalysis() throws Exception {
        Method method = ownerType.getDeclaredMethod("manualSelectionPlan");
        method.setAccessible(true);
        AutomixPlan plan = (AutomixPlan) method.invoke(null);
        assertEquals(0L, plan.incomingCueMillis);
        assertEquals(1_200L, plan.overlapMillis);
        assertEquals(0f, plan.incomingGain(0));
        assertEquals(1f, plan.outgoingGain(0));
        assertEquals(1f, plan.incomingGain(1));
        assertEquals(0f, plan.outgoingGain(1), 1e-6);
        for (int i = 0; i <= 100; i++) {
            double progress = i / 100.0;
            double incoming = plan.incomingGain(progress);
            double outgoing = plan.outgoingGain(progress);
            double hump = Math.sin(progress * Math.PI);
            assertEquals(Math.pow(10.0, -1.25 * hump * hump / 10.0),
                    incoming * incoming + outgoing * outgoing, 1e-6);
            assertEquals(0f, plan.outgoingVocalDepth(progress));
            if (progress > .20) {
                assertTrue(plan.outgoingMidDb(progress) < 0f);
                assertTrue(plan.outgoingHighDb(progress) < 0f);
            }
            if (progress < .20) assertTrue(plan.incomingBassDb(progress) < 0f);
            if (progress > .20) assertTrue(plan.outgoingBassDb(progress) <= 0f);
            assertEquals(0f, plan.incomingVocalDepth(progress));
            assertEquals(1f, plan.outgoingTempo(progress, plan.overlapMillis));
            assertEquals(1f, plan.outgoingPitch(progress, plan.overlapMillis));
        }
    }

    @Test
    void presentationImmediatelyShowsSelectionWithoutChangingAudibleSessionAndRollsBack() throws Exception {
        Music audible = new StubSong();
        Music selected = new StubSong();
        CloudMusic.currentlyPlaying = audible;
        CloudMusic.playThread = (Thread) owner;
        Object selection = selection(selected);
        set(owner, "manualSelection", selection);
        PlaybackPresentation preview = CloudMusic.playbackPresentation();
        assertSame(selected, preview.displayTrack);
        assertSame(audible, preview.audibleTrack);
        assertTrue(preview.preparing);
        assertSame(audible, CloudMusic.currentlyPlaying);
        assertSame(session, get(owner, "session"));
        call(owner, "cancelManualSelection");
        PlaybackPresentation restored = CloudMusic.playbackPresentation();
        assertSame(audible, restored.displayTrack);
        assertFalse(restored.preparing);
    }

    @Test
    void islandSelectionPreviewNeverBorrowsTheOldClockAndOnlyTheActiveRequestIsPresented() throws Exception {
        Music audible = new StubSong();
        Music selected = new StubSong();
        CloudMusic.currentlyPlaying = audible;
        CloudMusic.playThread = (Thread) owner;
        PlaybackSession oldSession = CloudMusic.currentSession;
        PlaybackSession current = new PlaybackSession(CloudMusic.generation.get(), audible.getStableKey(), audible.getId());
        CloudMusic.currentSession = current;
        try {
            Object selection = selection(selected);
            set(owner, "manualSelection", selection);
            CloudMusic.PlaybackSnapshot actual = new CloudMusic.PlaybackSnapshot(current.sessionId,
                    audible.getId(), 82_000L, 180_000L, true, null, audible);
            CloudMusic.PlaybackSnapshot preview = CloudMusic.islandPresentationSnapshot(actual);
            assertTrue(preview.preparing);
            assertSame(selected, preview.music);
            assertEquals(-1L, preview.sessionId, "pending identity is not an audio session");
            assertTrue(preview.requestNanos > 0L);
            assertNull(preview.player);
            assertEquals(0L, preview.positionMs);
            assertFalse(preview.playing);
            assertSame(audible, CloudMusic.currentlyPlaying);
            call(owner, "cancelManualSelection");
            assertSame(actual, CloudMusic.islandPresentationSnapshot(actual));
            set(owner, "manualSelection", selection(selected));
            current.invalidate();
            assertSame(actual, CloudMusic.islandPresentationSnapshot(actual), "invalid session cannot publish a pending island");
        } finally {
            CloudMusic.currentSession = oldSession;
        }
    }

    @Test
    void normalPreparingSessionIsVisibleBeforeAudibleAndStopsAdvertisingPreparationAfterFailure() throws Exception {
        Music selected = new StubSong();
        CloudMusic.currentlyPlaying = selected;
        CloudMusic.playThread = (Thread) owner;
        PlaybackSession oldSession = CloudMusic.currentSession;
        PlaybackSession current = new PlaybackSession(CloudMusic.generation.get(), selected.getStableKey(), selected.getId());
        CloudMusic.currentSession = current;
        set(owner, "session", current);
        set(owner, "preparingSong", true);
        CloudMusic.PlaybackSnapshot actual = new CloudMusic.PlaybackSnapshot(current.sessionId,
                selected.getId(), 67_000L, 180_000L, false, null, selected);
        try {
            CloudMusic.PlaybackSnapshot view = CloudMusic.islandPresentationSnapshot(actual);
            assertTrue(view.preparing);
            assertEquals(current.sessionId, view.sessionId);
            assertSame(selected, view.music);
            assertEquals(0L, view.positionMs);
            assertEquals(0L, view.requestNanos);
            set(owner, "preparingSong", false);
            assertSame(actual, CloudMusic.islandPresentationSnapshot(actual), "failed resolver must not pretend to be preparing forever");
            set(owner, "preparingSong", true);
            current.invalidate();
            assertSame(actual, CloudMusic.islandPresentationSnapshot(actual));
        } finally {
            set(owner, "preparingSong", false);
            CloudMusic.currentSession = oldSession;
        }
    }

    @Test
    void staleIslandCommandsCannotPauseOrSeekTheNewlyCommittedSession() {
        Music old = new StubSong(), currentTrack = new StubSong();
        PlaybackSession previous = CloudMusic.currentSession;
        Music oldPlaying = CloudMusic.currentlyPlaying;
        CloudMusic.currentlyPlaying = currentTrack;
        CloudMusic.currentSession = new PlaybackSession(CloudMusic.generation.get(), currentTrack.getStableKey(), currentTrack.getId());
        CloudMusic.PlaybackSnapshot stale = new CloudMusic.PlaybackSnapshot(CloudMusic.generation.get() - 1L,
                old.getId(), 0L, 180_000L, true, null, old);
        try {
            assertFalse(CloudMusic.seekToMillis(60_000f, stale));
            assertEquals(CloudMusic.PlayPauseResult.UNAVAILABLE, CloudMusic.togglePlayPause(stale));
        } finally {
            CloudMusic.currentSession = previous;
            CloudMusic.currentlyPlaying = oldPlaying;
        }
    }

    @Test
    void invalidOrSupersededSelectionCannotRemainHighlighted() throws Exception {
        CloudMusic.playThread = (Thread) owner;
        Music first = new StubSong();
        Music latest = new StubSong();
        set(owner, "manualSelection", selection(first));
        assertSame(first, CloudMusic.playbackPresentation().displayTrack);
        set(owner, "manualSelection", selection(latest));
        assertSame(latest, CloudMusic.playbackPresentation().displayTrack);
        session.invalidate();
        assertFalse(CloudMusic.playbackPresentation().preparing);
        assertSame(CloudMusic.currentlyPlaying, CloudMusic.playbackPresentation().displayTrack);
    }

    @Test
    void cancellationReturnsWhileDecoderCleanupIsBlockedAndCannotStopTheNewOwner() throws Exception {
        BlockingPlayer deck = (BlockingPlayer) unsafe().allocateInstance(BlockingPlayer.class);
        deck.cleanupEntered = new CountDownLatch(1);
        deck.releaseCleanup = new CountDownLatch(1);
        deck.cleanupFinished = new CountDownLatch(1);
        set(owner, "ownedPlayer", deck);
        Thread newer = new Thread();
        CloudMusic.playThread = newer;
        boolean previousPlaying = CloudMusic.playing.getAndSet(true);
        try {
            assertTimeoutPreemptively(Duration.ofMillis(500), () -> call(owner, "cancelPlayback"));
            assertTrue(deck.stopped);
            assertFalse(session.isActive());
            assertTrue(CloudMusic.playing.get(), "旧会话取消不能把新会话置为停止");
            assertSame(newer, CloudMusic.playThread);
            assertTrue(deck.cleanupEntered.await(2, TimeUnit.SECONDS));
            assertEquals(1L, deck.cleanupFinished.getCount(), "关闭应仍在后台等待，不阻塞取消入口");
        } finally {
            deck.releaseCleanup.countDown();
            assertTrue(deck.cleanupFinished.await(2, TimeUnit.SECONDS));
            CloudMusic.playing.set(previousPlaying);
        }
    }

    @Test
    void obsoleteThreadCannotPublishItsStartIndex() throws Exception {
        int previousIndex = CloudMusic.curIdx;
        try {
            CloudMusic.curIdx = 17;
            CloudMusic.playThread = new Thread();
            ((Thread) owner).run();
            assertEquals(17, CloudMusic.curIdx);
        } finally {
            CloudMusic.curIdx = previousIndex;
        }
    }

    private static sun.misc.Unsafe unsafe() throws Exception {
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (sun.misc.Unsafe) field.get(null);
    }

    @Test
    void repeatedNextUsesTheRequestedRowAndClaimsNaturalPreparationOnlyOnce() throws Exception {
        int priorIndex = CloudMusic.curIdx;
        AudioPlayer priorPlayer = CloudMusic.player;
        long priorRevision = CloudMusic.queueRevision;
        RewindPlayer outgoing = (RewindPlayer) unsafe().allocateInstance(RewindPlayer.class);
        RewindPlayer incoming = (RewindPlayer) unsafe().allocateInstance(RewindPlayer.class);
        incoming.closed = new CountDownLatch(1);
        try {
            List<Music> queue = CloudMusic.playList;
            queue.addAll(List.of(new StubSong(), new StubSong(), new StubSong(), new StubSong()));
            CloudMusic.curIdx = 0;
            CloudMusic.player = outgoing;
            CloudMusic.playThread = (Thread) owner;
            set(owner, "ownedPlayer", outgoing);
            Constructor<?> selection = selectionType.getDeclaredConstructor(List.class, int.class,
                    boolean.class, PlaybackSession.class, boolean.class);
            selection.setAccessible(true);
            Object natural = selection.newInstance(queue, 1, false, session, true);
            set(natural, "queueRevision", priorRevision);
            Constructor<?> armed = Class.forName(ownerType.getName() + "$ArmedTrack")
                    .getDeclaredConstructor(Music.class, java.io.File.class, AudioPlayer.class,
                            int.class, long.class, long.class);
            armed.setAccessible(true);
            Object prepared = armed.newInstance(queue.get(1), null, incoming, 1, session.sessionId, priorRevision);
            set(natural, "ready", prepared);
            set(owner, "naturalSelection", natural);
            Method step = ownerType.getDeclaredMethod("requestManualStep", int.class);
            step.setAccessible(true);
            assertEquals(true, step.invoke(owner, 1));
            Object pending = get(owner, "manualSelection");
            assertNull(get(owner, "naturalSelection"));
            assertNull(get(natural, "ready"));
            assertSame(prepared, get(pending, "ready"));
            assertNull(get(pending, "preparation"));
            assertEquals(1, incoming.closed.getCount());
            Collections.swap(queue, 1, 2);
            assertEquals(true, step.invoke(owner, 1));
            assertSame(queue.get(3), CloudMusic.playbackPresentation().displayTrack);
            assertEquals(0, CloudMusic.curIdx);
            assertSame(outgoing, CloudMusic.player);
            assertTrue(incoming.closed.await(5, TimeUnit.SECONDS));
        } finally {
            call(owner, "cancelNaturalSelection");
            call(owner, "cancelManualSelection");
            CloudMusic.curIdx = priorIndex;
            CloudMusic.player = priorPlayer;
            CloudMusic.queueRevision = priorRevision;
        }
    }

    @Test
    void changingSelectionWhileRewindingReleasesOnlyTheClaimedDeck() throws Exception {
        StubSong song = new StubSong();
        Object original = selection(song), newer = selection(new StubSong());
        RewindPlayer outgoing = (RewindPlayer) unsafe().allocateInstance(RewindPlayer.class);
        RewindPlayer incoming = (RewindPlayer) unsafe().allocateInstance(RewindPlayer.class);
        incoming.entered = new CountDownLatch(1);
        incoming.proceed = new CountDownLatch(1);
        incoming.closed = new CountDownLatch(1);
        Class<?> armed = Class.forName(ownerType.getName() + "$ArmedTrack");
        Constructor<?> constructor = armed.getDeclaredConstructor(Music.class, java.io.File.class,
                AudioPlayer.class, int.class, long.class, long.class);
        constructor.setAccessible(true);
        Object track = constructor.newInstance(song, null, incoming, 0, session.sessionId, 0L);
        set(track, "plan", AutomixPlan.naturalQuickMix(1200));
        set(original, "ready", track);
        set(owner, "manualSelection", original);
        set(owner, "ownedPlayer", outgoing);
        Method commit = ownerType.getDeclaredMethod("tryManualSelectionHandover", AudioPlayer.class);
        commit.setAccessible(true);
        java.util.concurrent.FutureTask<Boolean> task = new java.util.concurrent.FutureTask<>(
                () -> (boolean) commit.invoke(owner, outgoing));
        Thread worker = new Thread(task, "manual-rewind-test");
        worker.start();
        try {
            assertTrue(incoming.entered.await(5, TimeUnit.SECONDS));
            assertFalse(incoming.heldStateLock);
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
                synchronized (CloudMusic.PLAYER_STATE_LOCK) {
                    call(owner, "cancelManualSelection");
                    set(owner, "manualSelection", newer);
                }
            });
            assertEquals(1, incoming.closed.getCount());
            incoming.proceed.countDown();
            assertFalse(task.get(5, TimeUnit.SECONDS));
            assertTrue(incoming.closed.await(5, TimeUnit.SECONDS));
            assertFalse(incoming.started);
            assertSame(newer, get(owner, "manualSelection"));
            assertSame(outgoing, get(owner, "ownedPlayer"));
            assertTrue(session.isActive());
        } finally {
            incoming.proceed.countDown();
            worker.join(5000);
        }
    }

    private static final class RewindPlayer extends AudioPlayer {
        CountDownLatch entered, proceed, closed;
        volatile boolean heldStateLock, started;
        RewindPlayer() { super((java.io.File) null); }
        @Override public boolean isUsable() { return true; }
        @Override public boolean isPrepared() { return true; }
        @Override public boolean isPausing() { return false; }
        @Override public float getTotalTimeMillis() { return 180000f; }
        @Override public float getCurrentTimeMillis() { return 12000f; }
        @Override public void resetAutomixProcessing() {}
        @Override void enableManualTransitionProcessing() {}
        @Override public void prepareStart(float ms) {
            heldStateLock = Thread.holdsLock(CloudMusic.PLAYER_STATE_LOCK);
            entered.countDown();
            try {
                if (!proceed.await(8, TimeUnit.SECONDS)) throw new AssertionError("rewind stuck");
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
        @Override public void startPrepared() { started = true; }
        @Override void stopForReplacement() {}
        @Override public synchronized void close() { closed.countDown(); }
    }

    private static final class BlockingPlayer extends AudioPlayer {
        CountDownLatch cleanupEntered, releaseCleanup, cleanupFinished;
        volatile boolean stopped;

        private BlockingPlayer() { super((java.io.File) null); }
        @Override void stopForReplacement() { stopped = true; }
        @Override public synchronized void close() {
            cleanupEntered.countDown();
            try {
                releaseCleanup.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                cleanupFinished.countDown();
            }
        }
    }

    private Object selection(Music song) throws Exception {
        Constructor<?> constructor = selectionType.getDeclaredConstructor(List.class, int.class,
                boolean.class, PlaybackSession.class, boolean.class);
        constructor.setAccessible(true);
        return constructor.newInstance(new ArrayList<>(Collections.singletonList(song)), 0, true, session, false);
    }

    private void prepare(Object selection) throws Exception {
        Method method = ownerType.getDeclaredMethod("prepareManualSelection", selectionType);
        method.setAccessible(true);
        method.invoke(owner, selection);
    }

    private static Object get(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void call(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(target);
    }

    private final class Active implements AutoCloseable {
        final int index = CloudMusic.curIdx;
        final AudioPlayer player = CloudMusic.player;
        final long revision = CloudMusic.queueRevision;
        final Method step = ownerType.getDeclaredMethod("requestManualStep", int.class);
        final RewindPlayer outgoing = (RewindPlayer) unsafe().allocateInstance(RewindPlayer.class);

        Active(Music... queue) throws Exception {
            step.setAccessible(true);
            CloudMusic.playList.addAll(List.of(queue));
            CloudMusic.curIdx = 0;
            CloudMusic.playThread = (Thread) owner;
            CloudMusic.player = outgoing;
            set(owner, "ownedPlayer", outgoing);
        }

        Object move(int direction) throws Exception {
            assertEquals(true, step.invoke(owner, direction));
            return get(owner, "manualSelection");
        }

        @Override public void close() throws Exception {
            call(owner, "cancelNaturalSelection");
            call(owner, "cancelManualSelection");
            call(owner, "cancelArmPreparation");
            CloudMusic.curIdx = index;
            CloudMusic.player = player;
            CloudMusic.queueRevision = revision;
        }
    }

    private static class WaitingSong extends StubSong {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final RuntimeException failure = new IllegalStateException("controlled failure");

        @Override public Tuple<String, String> getPlayUrl() {
            calls.incrementAndGet();
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("resolution never released");
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            throw failure;
        }
    }

    @Test
    void promoteRunningNaturalRequestWithoutResolvingTwice() throws Exception {
        WaitingSong song = new WaitingSong();
        try (Active active = new Active(new StubSong(), song)) {
            var constructor = selectionType.getDeclaredConstructor(List.class, int.class, boolean.class,
                    PlaybackSession.class, boolean.class);
            constructor.setAccessible(true);
            Object natural = constructor.newInstance(CloudMusic.playList, 1, false, session, true);
            set(natural, "queueRevision", CloudMusic.queueRevision);
            set(owner, "naturalSelection", natural);
            Method run = ownerType.getDeclaredMethod("prepareNaturalSelection", selectionType);
            run.setAccessible(true);
            FutureTask<Void> job = new FutureTask<>(() -> { run.invoke(owner, natural); return null; });
            set(natural, "preparation", job);
            new Thread(job).start();
            assertTrue(song.entered.await(3, TimeUnit.SECONDS));
            assertSame(natural, active.move(1));
            assertNull(get(owner, "naturalSelection"));
            assertEquals(false, get(natural, "naturalAdvance"));
            assertSame(job, get(natural, "preparation"));
            song.release.countDown();
            job.get(3, TimeUnit.SECONDS);
            assertEquals(1, song.calls.get());
            assertSame(song.failure, get(natural, "failure"));
            assertSame(active.outgoing, CloudMusic.player);
        } finally { song.release.countDown(); }
    }

    @Test
    void burstKeepsOnlyLastRequestAndDoesNotCommitTheAudibleIndex() throws Exception {
        WaitingSong first = new WaitingSong(), middle = new WaitingSong(), last = new WaitingSong();
        try (Active active = new Active(new StubSong(), first, middle, last)) {
            Object request = active.move(1);
            assertTrue(first.entered.await(3, TimeUnit.SECONDS));
            FutureTask<?> obsolete = (FutureTask<?>) get(request, "preparation");
            for (int i = 0; i < 64; i++) {
                set(request, "requestNanos", System.nanoTime());
                request = active.move(i < 2 || i % 2 != 0 ? 1 : -1);
                assertEquals(true, get(request, "deferred"));
                assertNull(get(request, "preparation"));
            }
            assertTrue(obsolete.isCancelled());
            assertSame(last, CloudMusic.playbackPresentation().displayTrack);
            assertEquals(0, CloudMusic.curIdx);
            set(request, "requestNanos", System.nanoTime() - SelectionSignal.QUIET_TIME);
            Method check = ownerType.getDeclaredMethod("checkPreparation", selectionType);
            check.setAccessible(true);
            check.invoke(owner, request);
            assertTrue(last.entered.await(3, TimeUnit.SECONDS));
            assertEquals(0, middle.calls.get());
            assertEquals(1, last.calls.get());
            assertSame(active.outgoing, CloudMusic.player);
        } finally {
            first.release.countDown();
            middle.release.countDown();
            last.release.countDown();
        }
    }

    @Test
    void repeatedPlaylistClickReusesTaskButRetainsLatestSuccessors() throws Exception {
        WaitingSong song = new WaitingSong();
        try (Active active = new Active(new StubSong(), song)) {
            Method request = ownerType.getDeclaredMethod("requestManualSelection", List.class, int.class, boolean.class);
            request.setAccessible(true);
            assertEquals(true, request.invoke(owner, new ArrayList<>(List.of(song)), 0, true));
            Object pending = get(owner, "manualSelection");
            assertTrue(song.entered.await(3, TimeUnit.SECONDS));
            List<Music> changed = new ArrayList<>(List.of(song, new StubSong()));
            assertEquals(true, request.invoke(owner, changed, 0, true));
            assertSame(pending, get(owner, "manualSelection"));
            assertSame(changed, get(pending, "songs"));
            assertEquals(1, song.calls.get());
        } finally { song.release.countDown(); }
    }

    @Test
    void adoptedAutomixTransferFallsBackOnlyIfStillRequested() throws Exception {
        WaitingSong song = new WaitingSong();
        // A loading script intentionally prevents adoption. Exercise the built-in transfer path.
        try (var ignored = new NoActiveLxSource(); Active active = new Active(new StubSong(), song)) {
            ArmPreparation arm = new ArmPreparation();
            FutureTask<Void> job = new FutureTask<>(() -> null);
            arm.attach(job);
            var constructor = Class.forName(ownerType.getName() + "$ArmTransfer").getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            set(owner, "armPreparation", arm);
            set(owner, "transferableArm", constructor.newInstance(arm, song, 1, session.sessionId,
                    CloudMusic.queueRevision, CloudMusic.quality, new PlaybackTransfer()));
            Object manual = active.move(1);
            assertSame(job, get(manual, "preparation"));
            assertFalse(arm.cancelled());
            assertNull(get(owner, "armPreparation"));
            Method finish = ownerType.getDeclaredMethod("finishArmPreparation", ArmPreparation.class);
            finish.setAccessible(true);
            finish.invoke(owner, arm);
            assertTrue(song.entered.await(3, TimeUnit.SECONDS));
            assertNotSame(job, get(manual, "preparation"));
            call(owner, "cancelManualSelection");
            finish.invoke(owner, arm);
            assertNull(get(owner, "manualSelection"));
            assertEquals(1, song.calls.get());
        } finally { song.release.countDown(); }
    }

    @Test
    void stepWhileAutomaticDeckIsClaimedCountsFromThatDeck() throws Exception {
        try (Active active = new Active(new StubSong(), new StubSong(), new StubSong())) {
            Constructor<?> armed = Class.forName(ownerType.getName() + "$ArmedTrack")
                    .getDeclaredConstructor(Music.class, java.io.File.class, AudioPlayer.class,
                            int.class, long.class, long.class);
            armed.setAccessible(true);
            set(owner, "skipInFlight", armed.newInstance(CloudMusic.playList.get(1), null, null, 1,
                    session.sessionId, CloudMusic.queueRevision));
            assertSame(CloudMusic.playList.get(2), get(active.move(1), "selectedSong"));
        }
    }

    @Test
    void coldBurstKeepsOneWaitingOwnerAndNoStaleStartOffset() throws Exception {
        int index = CloudMusic.curIdx;
        boolean priorDontAdd = CloudMusic.dontAdd;
        boolean priorPlaying = CloudMusic.playing.get();
        var queue = CloudMusic.playList;
        queue.addAll(List.of(new StubSong(), new StubSong(), new StubSong(), new StubSong()));
        Thread replacement = null;
        Method step = ownerType.getDeclaredMethod("requestManualStep", int.class);
        step.setAccessible(true);
        try {
            synchronized (CloudMusic.PLAYER_STATE_LOCK) {
                CloudMusic.curIdx = 0;
                CloudMusic.playThread = (Thread) owner;
                set(owner, "pendingStartNanos", System.nanoTime());
                set(owner, "startOffsetMillis", 9000L);
                ((Thread) owner).start();
                try {
                    set(owner, "pendingStartNanos", 0L);
                    assertEquals(true, step.invoke(owner, 1));
                    replacement = CloudMusic.playThread;
                    assertNotSame(owner, replacement);
                    assertEquals(true, step.invoke(replacement, 1));
                    assertEquals(true, step.invoke(replacement, 1));
                    assertEquals(true, step.invoke(replacement, -1));
                    assertSame(replacement, CloudMusic.playThread);
                    assertSame(queue, CloudMusic.playList);
                    assertEquals(2, CloudMusic.curIdx);
                    assertEquals(0L, get(replacement, "startOffsetMillis"));
                } finally {
                    if (replacement != null) call(replacement, "cancelPlayback");
                    call(owner, "cancelPlayback");
                }
            }
            ((Thread) owner).join(3000);
            assertFalse(((Thread) owner).isAlive());
            replacement.join(3000);
            assertFalse(replacement.isAlive());
        } finally {
            CloudMusic.curIdx = index;
            CloudMusic.dontAdd = priorDontAdd;
            CloudMusic.playing.set(priorPlaying);
        }
    }

    @Test
    void inFlightPrefetchNeverOccupiesASelectionWorkerAndFailureRetriesOnTheNormalPath() throws Exception {
        WaitingSong song = new WaitingSong();
        try (Active active = new Active(new StubSong(), song)) {
            var prefetch = (com.muoniumplayer.core.ncm.music.preload.AudioPrefetch) get(owner, "audioPrefetch");
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            try {
                prefetch.start(0, () -> true, attempt -> {
                    if (!attempt.claimMiss() || !attempt.beginTransfer(song, CloudMusic.quality)) return;
                    started.countDown();
                    try { release.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    finally { attempt.finishTransfer(null); }
                });
                assertTrue(started.await(3, TimeUnit.SECONDS));
                assertNull(prefetch.transferring(new StubSong(), CloudMusic.quality));
                Object pending = active.move(1);
                Method check = ownerType.getDeclaredMethod("checkPreparation", selectionType);
                check.setAccessible(true);
                check.invoke(owner, pending);
                assertNull(get(pending, "preparation"));
                assertEquals(0, song.calls.get());
                var result = (java.util.concurrent.CompletableFuture<?>) get(pending, "prefetch");
                release.countDown();
                assertNull(result.get(3, TimeUnit.SECONDS));
                check.invoke(owner, pending);
                assertTrue(song.entered.await(3, TimeUnit.SECONDS));
                assertEquals(1, song.calls.get());
            } finally { release.countDown(); }
        } finally { song.release.countDown(); }
    }

    @Test
    void manualStepCanTakeOverNaturalWaitWithoutDuplicatingTheTransfer() throws Exception {
        WaitingSong song = new WaitingSong();
        try (Active active = new Active(new StubSong(), song)) {
            var constructor = selectionType.getDeclaredConstructor(List.class, int.class, boolean.class,
                    PlaybackSession.class, boolean.class);
            constructor.setAccessible(true);
            Object natural = constructor.newInstance(CloudMusic.playList, 1, false, session, true);
            var transfer = new java.util.concurrent.CompletableFuture<java.io.File>();
            set(natural, "queueRevision", CloudMusic.queueRevision);
            set(natural, "prefetch", transfer);
            set(owner, "naturalSelection", natural);
            Object pending = active.move(1);
            assertSame(transfer, get(pending, "prefetch"));
            assertNull(get(owner, "naturalSelection"));
            assertNull(get(pending, "preparation"));
            assertEquals(0, song.calls.get());
            transfer.complete(null);
            Method check = ownerType.getDeclaredMethod("checkPreparation", selectionType);
            check.setAccessible(true);
            check.invoke(owner, pending);
            assertTrue(song.entered.await(3, TimeUnit.SECONDS));
            assertEquals(1, song.calls.get());
        } finally { song.release.countDown(); }
    }

    @Test
    void repeatedCacheMissYieldsWorkerAndDefersOnlyTheProvider() throws Exception {
        WaitingSong first = new WaitingSong(), second = new WaitingSong(), target = new WaitingSong();
        try (Active active = new Active(new StubSong(), first, second, target)) {
            Object pending = active.move(1);
            set(pending, "requestNanos", System.nanoTime() - 80_000_000L);
            pending = active.move(1);
            assertTrue(second.entered.await(3, TimeUnit.SECONDS));
            set(pending, "requestNanos", System.nanoTime() - 80_000_000L);
            Object last = active.move(1);
            long deadline = System.nanoTime() + 3_000_000_000L;
            while (!Boolean.TRUE.equals(get(last, "deferred")) && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            assertEquals(true, get(last, "cacheChecked"));
            assertNull(get(last, "preparation"));
            assertEquals(0, target.calls.get());
            set(last, "requestNanos", System.nanoTime() - 200_000_000L);
            Method check = ownerType.getDeclaredMethod("checkPreparation", selectionType);
            check.setAccessible(true);
            check.invoke(owner, last);
            assertTrue(target.entered.await(3, TimeUnit.SECONDS));
            assertEquals(1, target.calls.get());
            assertSame(active.outgoing, CloudMusic.player);
        } finally {
            first.release.countDown();
            second.release.countDown();
            target.release.countDown();
        }
    }

    private static class StubSong extends Music {
        StubSong() {
            super("manual-test", "manual-test", "", 991L, Collections.emptyList(), Collections.emptyList(),
                    new Album(991L, "test", "", Collections.emptyList()),
                    180_000L, 0L, 0L, Collections.emptyList());
        }
        @Override public Tuple<String, String> getPlayUrl() { throw new AssertionError("unexpected resolution"); }
    }
}

package com.muoniumplayer.automix;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Paths;
import static org.junit.jupiter.api.Assertions.*;

/** 音频设备外验证接线顺序；异步状态和增益曲线由 ManualAutomixSelectionTest 真跑。 */
class ManualAutomixSelectionStaticTest {
    private String source() throws Exception {
        return Files.readString(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "CloudMusic.java")));
    }

    private String policy() throws Exception {
        return Files.readString(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "AutomixHandover.java")));
    }

    @Test
    void selectionIsOfferedBeforeStoppingTheOldThread() throws Exception {
        String entry = region(source(), "private static void startPlaybackList(", "public static boolean isPersonalFmActive()");
        assertTrue(entry.indexOf("requestManualSelection(") < entry.indexOf("stopExistingPlayThread()"));
        String request = region(source(), "private boolean requestManualSelection(", "private boolean manualSelectionCurrent(");
        assertFalse(request.contains("AutomixSettings.isEnabled()"),
                "manual selection must remain available when automatic automix is disabled");
        assertTrue(request.contains("awaitingPlaybackAction"));
        assertTrue(request.contains("outgoing.isPausing() && (playing.get() || !outgoing.isFinished())"),
                "pause remains paused, while a naturally ended deck can wait for its prepared successor");
        assertFalse(request.contains("personalFmActive"),
                "queued FM tracks use the same prepared-deck handover while a successor exists");
        assertTrue(request.contains("MpPartyClient.inRoom()"));
        assertTrue(request.contains("NeteaseListenTogetherService.isActive()"));
        assertTrue(request.contains("KuGouListenTogetherService.isActive()"));
        assertTrue(request.contains("selection.preparation = BackgroundWork.submitPlayback("));
        assertFalse(request.contains("Thread.interrupted()"), "不能在任务入口吞掉刚刚发出的取消信号");
        String cancellation = region(source(), "private void cancelManualSelection()", "ready.deck.stopForReplacement()");
        assertTrue(cancellation.contains("selection.preparation.cancel(true)"));
        assertFalse(source().contains("selection.worker"), "旧任务不能中断线程池后续工作");
        assertFalse(request.contains("join("));
        assertFalse(request.contains("getPlayUrl()"));
        assertFalse(request.contains("player.close()"));
        assertFalse(request.contains("beginNewSession("));
    }

    @Test
    void aReusedDeckMustMatchTheSelectedEntryAndSkipDuplicatePreparation() throws Exception {
        String request = region(source(), "private boolean requestManualSelection(", "private boolean manualSelectionCurrent(");
        String reuse = region(request, "ArmedTrack ready = armed;", "selection.ready = ready;");
        assertTrue(reuse.contains("ready.index == index && ready.song == selection.selectedSong"));
        assertTrue(reuse.contains("armStillValid(ready.generation, ready.queueRevision)"));
        assertTrue(reuse.contains("armed = null;"));
        String missing = region(request, "if (selection.ready == null) {", "catch (RuntimeException rejected)");
        assertTrue(missing.contains("BackgroundWork.submitPlayback("));
        assertTrue(missing.contains("prepareManualSelection(selection))"));
        assertEquals(request.indexOf("BackgroundWork.submitPlayback("), request.lastIndexOf("BackgroundWork.submitPlayback("));
    }

    @Test
    void readinessNeedsNoBeatStemOrEnvelopeAnalysis() throws Exception {
        String cloud = source();
        String manualPrepare = region(cloud, "private void prepareManualSelection(", "private void prepareNaturalSelection(");
        assertTrue(manualPrepare.contains("prepareSelectionDeck(selection, false)"));
        String prepare = region(cloud, "private void prepareSelectionDeck(ManualSelection selection, boolean natural)",
                "private boolean selectionCurrent(");
        assertTrue(prepare.contains("new AudioPlayer(file)"));
        assertTrue(prepare.contains("deck.setFadeGain(0f)"));
        assertTrue(prepare.contains("deck.prepareStart(0f)"));
        assertTrue(prepare.contains("selection.ready = ready"));
        assertTrue(prepare.contains("!deck.isUsable() || !deck.isPrepared()"),
                "a deck whose streamed window was not safely prepared must not be published as ready");
        assertFalse(prepare.contains("AutomixPlanner.plan("));
        assertFalse(prepare.contains("warmAdvancedEnvelope"));
        assertFalse(prepare.contains("attachVocalMaterial"));
        assertFalse(prepare.contains("BackgroundWork"));
        assertFalse(prepare.contains("initializePlayer("));
    }

    @Test
    void pendingSelectionHasPriorityAndPauseDoesNotAutoResume() throws Exception {
        String tick = region(source(), "private void waitForPlaybackCompletion()", "private void handlePlaybackCompletion()");
        assertTrue(tick.indexOf("tryManualSelectionHandover(") < tick.indexOf("tryManualNextHandover("));
        assertTrue(tick.indexOf("if ((activePlayer.isFinished() || !playing.get()) && manualSelection == null) break")
                < tick.indexOf("if (tryManualSelectionHandover(activePlayer))"));
        assertTrue(tick.contains("if (manualSelection != null) {"));
        String handover = region(source(), "private boolean tryManualSelectionHandover(", "private void cancelManualSelection()");
        assertTrue(handover.contains("if (outgoing.isPausing() && !outgoing.isFinished()) return false"),
                "a deliberate pause stays paused; natural completion can still accept a ready successor");
        assertTrue(handover.contains("cancelArmedTrack()"));
        assertFalse(handover.contains("stopCurrentPlayback()"));
    }

    @Test
    void ownershipMovesOnlyAfterSuccessfulStartAndOldFadeIsReleased() throws Exception {
        String commit = region(source(), "long overlapOverrideMillis, ManualSelection selection)", "private void finishAutomixFade()");
        String policy = policy();
        int start = policy.indexOf("incoming.startPrepared()");
        int accepted = policy.indexOf("return !incoming.isPausing()");
        int checked = commit.indexOf("if (!handover.start(outgoing, incoming,");
        int previousFade = commit.indexOf("if (selection != null) finishAutomixFade()");
        int queue = commit.indexOf("installQueue(songs, target)");
        int session = commit.indexOf("CloudMusic.beginNewSession(track.song)");
        assertTrue(start >= 0 && accepted > start && checked > 0 && previousFade > checked);
        assertTrue(queue > previousFade && session > queue);
        assertTrue(commit.contains("boolean selectionOwnerValid = selection == null"));
        assertTrue(commit.contains("? manualSelection == null"));
        assertTrue(commit.contains("selection.naturalAdvance ? naturalSelection == selection"));
        assertTrue(commit.contains(": manualSelection == selection"));
        assertTrue(commit.contains("selection.ready = null"));
        String cancel = region(source(), "private void cancelPlayback()", "private boolean playListChanged()");
        assertTrue(cancel.contains("cancelManualSelection()"));
        String run = region(source(), "public void run()", "private boolean shouldContinuePlayback()");
        assertTrue(run.substring(run.indexOf("finally {")).contains("cancelManualSelection()"));
    }

    @Test
    void pendingSearchQueueAndCacheWritersAreHandledSeparatelyFromPlayback() throws Exception {
        String cloud = source();
        assertTrue(cloud.contains("final List<Music> installedQueue = selectedPlaybackQueue()"));
        assertTrue(cloud.contains("selectedPlaybackQueue() != installedQueue"));
        String files = Files.readString(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "PlaybackFiles.java")));
        String cache = region(files, "static File cachedAudioFile(", "private static File cachedAudioFileLocked(");
        assertTrue(cache.contains("var lock = audioPreparationLock(song, playUrl);"));
        assertTrue(cache.contains("if (!downloadIfMissing)"));
        assertTrue(cache.indexOf("if (!downloadIfMissing)") < cache.indexOf("var lock = audioPreparationLock"));
        String decode = region(files, "static File resolvePlayableAudioFile(", "private static File resolvePlayableAudioFileLocked(");
        assertTrue(decode.contains("var lock = audioPreparationLock(song, sourceFile.getAbsolutePath());"));
        for (String path : java.util.List.of(cache, decode)) {
            assertTrue(path.contains("try (var guard = "));
            assertTrue(path.contains("CacheGuard.song("));
            assertTrue(path.contains("finally {") && path.indexOf("lock.unlock();") > path.indexOf("finally {"));
        }
    }

    @Test
    void manualNextUsesTheSameDspAndRestoresTheSongBeginning() throws Exception {
        String cloud = source();
        String handover = region(cloud, "long overlapOverrideMillis, ManualSelection selection)",
                "private void finishAutomixFade()");
        assertTrue(handover.contains("selection != null && selection.naturalAdvance"));
        String policy = policy();
        assertTrue(policy.contains("natural ? AutomixPlan.naturalQuickMix(overrideMillis)"));
        assertTrue(policy.contains("manual ? AutomixPlan.manualQuickMix(overrideMillis, enabled) : prepared"));
        assertTrue(policy.contains("manual && (prepared == null || !prepared.manualQuickMix)"));
        assertTrue(policy.contains("if (rewind) incoming.prepareStart(0f)"));
        assertTrue(policy.contains("boolean manual = !natural && overrideMillis > 0"));
        int reset = policy.indexOf("incoming.resetAutomixProcessing()");
        assertTrue(reset >= 0 && reset < policy.indexOf("incoming.startPrepared()"));
        int prepare = handover.indexOf("prepared = handover.prepare(incoming)");
        int commitLock = handover.lastIndexOf("synchronized (PLAYER_STATE_LOCK)", handover.indexOf("int target = handoverIndex("));
        int start = handover.indexOf("if (!handover.start(outgoing, incoming,");
        assertTrue(prepare > 0 && prepare < commitLock && commitLock < start);
        assertTrue(handover.indexOf("outgoing.enableManualTransitionProcessing()") > start);
        String engine = Files.readString(ProjectPaths.sharedJava().resolve(Paths.get(
                "com", "muoniumplayer", "automix", "playback", "AutomixTransitionEngine.java")));
        String writer = region(engine, "private void writeTransitionFrame(Transition<D> fade, double progress)",
                "private void writeTransitionFrameOnAudioThread(");
        assertTrue(writer.contains("fade.plan.outgoingMidDb(progress)"));
        assertTrue(writer.contains("fade.plan.outgoingHighDb(progress)"));
        String audio = Files.readString(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "AudioPlayer.java")));
        String cue = region(audio, "private float cueTo(", "private void primeStreamWindow(");
        assertTrue(cue.contains("this.player.cue(safeMillis / 1000F)"));
        assertFalse(cue.contains("if (safeMillis > 0.0f)"));
        String enable = region(audio, "void enableManualTransitionProcessing()", "private void attachAutomixChain()");
        assertTrue(enable.contains("!this.automixChain.isAttachedTo(this.player)"));
        assertFalse(enable.contains("resetTo("));
        assertFalse(enable.contains("resetDepthTo("));
        String attach = region(audio, "private void attachAutomixChain()", "private int channelCount()");
        assertTrue(attach.contains("if (!AutomixSettings.isEnabled()) return"));
        assertTrue(attach.contains("!this.manualTransitionProcessing"));
    }

    @Test
    void ordinaryPlaybackPreparesOutsideTheStateLockAndNeverJoinsTheOldThread() throws Exception {
        String cloud = source();
        String stop = region(cloud, "private static void stopExistingPlayThread()", "static void stopExistingPlayThreadForLiveStream()");
        assertFalse(stop.contains(".join("));
        String init = region(cloud, "private boolean initializeAndPlaySong(", "private void waitForPlaybackCompletion()");
        assertTrue(init.indexOf("preparedPlayer = PlaybackDeckFactory.initializePlayer(") < init.indexOf("synchronized (PLAYER_STATE_LOCK)"));
        assertTrue(init.contains("accepted = isSessionUsable(targetSession)"));
        assertTrue(init.contains("AudioPlayer.releaseLater(() -> PlaybackDeckFactory.closeQuietly(preparedPlayer))"));
        String factory = Files.readString(ProjectPaths.sharedJava().resolve(
                "com/muoniumplayer/core/ncm/music/PlaybackDeckFactory.java"));
        String decoder = region(factory, "static AudioPlayer initializePlayer(", "static void closeQuietly(");
        assertTrue(decoder.contains("new AudioPlayer(musicFile)"));
        assertFalse(decoder.contains("CloudMusic.player ="));
        assertFalse(decoder.contains(".setAudio("));
        String previous = region(cloud, "private void stopPreviousPlayer()", "private void handleUnplayableSong(");
        assertFalse(previous.contains("sleep("));
        assertTrue(previous.contains("AudioPlayer.releaseLater("));
    }

    @Test
    void manualAndNaturalCrossfadesDoNotStopTheOutgoingDeckBeforeIncomingIsReady() throws Exception {
        String cloud = source();
        String request = region(cloud, "private boolean requestManualSelection(List<Music> queue, int index, boolean replaceQueue)",
                "private boolean manualSelectionCurrent(");
        assertFalse(request.contains("AutomixSettings.isEnabled()"));
        assertTrue(request.contains("new ManualSelection(queue, index, replaceQueue, session, false)"));
        assertTrue(request.indexOf("prepareManualSelection(selection)") < request.indexOf("return true;"));

        String prepare = region(cloud, "private void maybePrepareNextForCrossfade(", "private void resetArmState()");
        assertTrue(prepare.contains("schedule.naturalDue(position, duration, audioPrefetch.running())"));
        assertTrue(prepare.contains("naturalSelection = selection"));
        assertTrue(prepare.contains("prepareNaturalSelection(selection), BackgroundWork.Priority.PREPARE)"));
        assertFalse(prepare.contains("AutomixPlanner.plan("));

        String natural = region(cloud, "private boolean tryNaturalSelectionHandover(", "private boolean tryManualSelectionHandover(");
        assertTrue(natural.contains("selection.queueRevision != queueRevision"));
        assertTrue(natural.contains("peekNextIndex() != selection.index"));
        assertTrue(natural.contains("performAutomixHandover(outgoing, track, NATURAL_QUICK_MIX_MILLIS, selection)"));
        String automix = region(cloud, "private boolean tryAutomixHandover(", "private boolean performAutomixHandover(AudioPlayer outgoing, ArmedTrack track)");
        assertTrue(automix.contains("track.rearmPending || track.deck == null || !track.deck.isPrepared()"),
                "natural handover must wait for a safely re-armed deck");

        String ordinary = region(cloud, "private void performOrdinaryNextAfterFailedHandover()", "private boolean tryAutomixHandover(");
        assertTrue(ordinary.contains("stepLocal(1, this)"));
        String step = region(cloud, "private static void stepLocal(", "private static void noteIslandTrackSelection(");
        assertTrue(step.contains("playThread != expected") && step.contains("active.stopForReplacement()"), "hard-switch fallback remains only for failed/unavailable preparation");
    }

    @Test
    void naturalSelectionRemainsSeparateFromManualQueueOwnership() throws Exception {
        String cloud = source();
        String naturalHandover = region(cloud, "private boolean tryNaturalSelectionHandover(", "private void cancelNaturalSelection()");
        assertTrue(naturalHandover.contains("naturalSelection != selection"));
        assertTrue(naturalHandover.contains("performAutomixHandover(outgoing, track, NATURAL_QUICK_MIX_MILLIS, selection)"));
        String commit = region(cloud, "long overlapOverrideMillis, ManualSelection selection)",
                "private void finishAutomixFade()");
        assertTrue(commit.contains("selection.naturalAdvance ? naturalSelection == selection"));
        assertFalse(naturalHandover.contains("manualSelection = selection"));
        String plan = Files.readString(ProjectPaths.sharedJava().resolve(Paths.get("com", "muoniumplayer", "automix", "planning", "AutomixPlan.java")));
        assertTrue(plan.contains("static AutomixPlan naturalQuickMix(long overlapMillis)"));
        assertTrue(plan.contains("0L, 0f, \"natural quick mix\", null, 0f, 0f, false"));
    }

    @Test
    void naturalAdvanceDoesNotCutCurrentTrackEarlyWhenAutomixIsDisabled() throws Exception {
        String cloud = source();
        String naturalBlock = region(cloud, "if (natural != null && natural.ready != null) {",
                "return NaturalStep.WAIT;");
        assertTrue(naturalBlock.contains("boolean allowEarlyOverlap = AutomixSettings.isEnabled();"),
                "关闭无缝切换时只允许在当前曲自然播完后切下一首，不提前截断尾奏");
        assertTrue(naturalBlock.contains("allowEarlyOverlap && remaining <= NATURAL_QUICK_MIX_MILLIS"),
                "提前 1.2s 自然交叠仅在开启无缝切换时触发");
    }

    private static String region(String source, String from, String to) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, from);
        int end = source.indexOf(to, start);
        assertTrue(end > start, to);
        return source.substring(start, end);
    }
}

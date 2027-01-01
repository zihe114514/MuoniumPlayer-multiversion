package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.queue.PlaybackQueue;
import com.muoniumplayer.core.ncm.music.queue.QueueNavigation;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「一键排列」<b>落排</b>那一步的回归测试。
 *
 * <p>排布是在后台按几十秒前的那份队列算出来的，落的那一刻队列早可能已经不是那个队列了：用户
 * 又插了一首「下一首播放」、正在播的这首结束让 {@code curIdx} 前移一格、或者某首被换成了别的源。
 * 上一版只比长度，而「少一首又多一首」长度正好不变 —— 照一份过期的排布去搬，用户自己排的顺序
 * 会被搅乱，而且搅乱之后没有任何地方会报错，要等几首歌播过去才发现。</p>
 *
 * <p>这一组用例全部是<b>真跑</b> {@link CloudMusic#reorderQueuedNext(int[], List)}：待播段由账本
 * 登记出来，队列就是普通的 {@code List<Music>}，不启动 Minecraft、不碰灵动岛、不联网。</p>
 */
class QueueReorderIdentityTest {

    private long originalRevision;

    @Test
    void shuffleKeepsTheSelectedOccurrenceAndAvoidsAnImmediateRepeat() {
        List<Music> songs = queue(4);
        Music playing = songs.get(2);
        songs.set(0, song(playing.getId()));
        assertTrue(QueueNavigation.shuffleAroundCurrent(songs, 2, playing));
        assertSame(playing, songs.get(0));
        QueueNavigation.shuffleNextCycle(songs, playing);
        assertFalse(playing.equals(songs.get(0)));
        assertEquals(4, songs.size());
        assertFalse(QueueNavigation.shuffleAroundCurrent(List.of(playing), 0, playing));
    }

    @Test
    void repeatedRoomBroadcastDoesNotInvalidatePreparedDeck() {
        synchronized (CloudMusic.playNextLedger) {
            List<Music> original = CloudMusic.playList;
            int previousIndex = CloudMusic.curIdx;
            long revision = CloudMusic.queueRevision;
            try {
                List<Music> queue = queue(3);
                Music current = queue.get(0);
                Music next = song(22);
                CloudMusic.playList = queue;
                CloudMusic.curIdx = 0;
                assertFalse(CloudMusic.setRoomNextTrack(current));
                assertTrue(CloudMusic.setRoomNextTrack(next));
                assertEquals(List.of(current, next), queue);
                assertFalse(CloudMusic.setRoomNextTrack(next));
                assertEquals(revision + 1, CloudMusic.queueRevision);
                assertTrue(CloudMusic.setRoomNextTrack(null));
                assertFalse(CloudMusic.setRoomNextTrack(null));
                assertEquals(List.of(current), queue);
                assertEquals(revision + 2, CloudMusic.queueRevision);
            } finally {
                CloudMusic.playList = original;
                CloudMusic.curIdx = previousIndex;
                CloudMusic.queueRevision = revision;
            }
        }
    }

    @Test
    void delayedClearCannotEraseAReplacementOrANewerSessionOfTheSameSong() {
        var old = queue(2);
        var next = new ArrayList<>(old);
        long generation = CloudMusic.generation.get();
        CloudMusic.installQueue(next, 1);
        long revision = CloudMusic.queueRevision;
        assertFalse(CloudMusic.clearStoppedQueue(old, generation, null));
        assertFalse(CloudMusic.clearStoppedQueue(next, generation - 1, null));
        assertSame(next, CloudMusic.playList);
        assertEquals(1, CloudMusic.curIdx);
        assertEquals(revision, CloudMusic.queueRevision);
    }

    @Test
    void replacingQueueCommitsIndexAndInvalidatesOldUndoExactlyOnce() {
        var original = queue(3);
        CloudMusic.installQueue(original, 0);
        CloudMusic.playNextLedger.enqueue(original, 0, original.get(1));
        var undo = CloudMusic.removeQueuedNextForUndo(0, original.get(1));
        var replacement = queue(4);
        long revision = CloudMusic.queueRevision;
        CloudMusic.installQueue(replacement, 2);
        assertSame(replacement, CloudMusic.playList);
        assertEquals(2, CloudMusic.curIdx);
        assertEquals(revision + 1, CloudMusic.queueRevision);
        assertEquals(0, CloudMusic.getQueuedNextCount());
        assertFalse(undo.restore());
    }

    @Test
    void undoRestoresExactDuplicateOnceAndRejectsStaleEdits() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        Music original = songs.get(2);
        for (int i = 0; i < 3; i++) CloudMusic.playNextLedger.enqueue(songs, 0, original);
        Music second = songs.get(2);
        var undo = CloudMusic.removeQueuedNextForUndo(1, second);
        assertTrue(undo.restore());
        assertSame(second, CloudMusic.getQueuedNextSongs().get(1));
        assertFalse(undo.restore());
        var stale = CloudMusic.removeQueuedNextForUndo(1, second);
        assertTrue(CloudMusic.moveQueuedNext(0, 1));
        assertFalse(stale.restore());
        assertEquals(2, CloudMusic.getQueuedNextCount());
    }

    @Test
    void queueAfterPendingStepDoesNotMoveTheAudibleSong() {
        Music playing = song(101L), previous = song(100L), next = song(102L);
        var queue = new PlaybackQueue(List.of(previous, playing, next));
        CloudMusic.installQueue(queue, 1);
        synchronized (CloudMusic.playNextLedger) {
            Music inserted = song(103L);
            assertEquals(1, CloudMusic.enqueueAfterSelection(queue, 0, List.of(inserted)));
            assertSame(playing, queue.get(CloudMusic.curIdx));
            assertSame(inserted, queue.get(1));
            assertEquals(1, CloudMusic.playNextLedger.pendingRun(queue, 0));
            Music last = song(104L);
            assertEquals(1, CloudMusic.enqueueAfterSelection(queue, 3, List.of(last)));
            assertSame(playing, queue.get(CloudMusic.curIdx));
            assertSame(last, queue.get(4));
        }
    }

    @Test
    void tailEditsKeepTheImmediateTargetButAHeadChangeInvalidatesIt() {
        Music playing = song(200L);
        CloudMusic.installQueue(new PlaybackQueue(List.of(playing, song(201L))), 0);
        CloudMusic.playNextLedger.enqueue(CloudMusic.playList, 0, song(202L));
        CloudMusic.playNextLedger.enqueue(CloudMusic.playList, 0, song(203L));
        CloudMusic.playNextLedger.enqueue(CloudMusic.playList, 0, song(204L));
        long before = CloudMusic.queueRevision;
        assertTrue(CloudMusic.moveQueuedNext(1, 2));
        assertTrue(CloudMusic.sameNext(before, CloudMusic.queueRevision));
        assertTrue(CloudMusic.removeQueuedNext(2));
        assertTrue(CloudMusic.sameNext(before, CloudMusic.queueRevision));
        assertTrue(CloudMusic.moveQueuedNext(1, 0));
        assertFalse(CloudMusic.sameNext(before, CloudMusic.queueRevision));
    }

    @BeforeEach
    void prepareQueue() {
        originalRevision = CloudMusic.queueRevision;
        restorePristineQueue();
    }

    @AfterEach
    void restorePristineQueue() {
        CloudMusic.queueRevision = originalRevision;
        // 这两个是全局静态字段，别的用例可能假定「刚进游戏」的那个状态。
        CloudMusic.playList = new ArrayList<>();
        CloudMusic.curIdx = 0;
        CloudMusic.playNextLedger.clear();
    }

    @Test
    @DisplayName("手动把歌单中紧接着的那首排到下一首，清空待播不能删掉歌单原件")
    void clearingAnInsertedCopyPreservesTheOriginal() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        Music original = songs.get(1);
        assertEquals(1, CloudMusic.playNextLedger.enqueue(songs, 0, original));

        assertTrue(CloudMusic.isQueuedNext(original), "原歌单行仍能显示待播角标");
        assertEquals(1, CloudMusic.clearQueuedNextSongs());
        assertSame(original, songs.get(1));
        assertEquals(3, songs.size());
        assertFalse(CloudMusic.isQueuedNext(original));
    }

    @Test
    @DisplayName("同一首歌排两次，删掉一次或开始播放时只消费对应的一格")
    void repeatedRequestsAreIndependent() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        Music original = songs.get(2);
        for (int rank = 1; rank <= 3; rank++) {
            assertEquals(rank, CloudMusic.playNextLedger.enqueue(songs, 0, original));
        }

        assertTrue(CloudMusic.removeQueuedNext(1));
        assertEquals(2, CloudMusic.getQueuedNextCount());
        CloudMusic.curIdx = 1;
        PlaybackQueueEdits.noteQueuedTrackStarted(songs.get(1));
        assertEquals(1, CloudMusic.getQueuedNextCount());
        assertSame(songs.get(2), CloudMusic.getQueuedNextSongs().get(0));
        assertTrue(CloudMusic.isQueuedNext(original));
    }

    @Test
    void lateSourceSwitchCannotReplaceAnEqualSongAtTheSameIndex() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        Music expected = songs.get(1);
        Music moved = song(expected.getId());
        songs.set(1, moved);
        Music replacement = song(91L);
        assertEquals(expected, moved);
        assertFalse(PlaybackQueueEdits.replaceSource(songs, 1, expected, replacement));
        assertFalse(PlaybackQueueEdits.replaceSource(songs, songs.size(), expected, replacement));
        assertSame(moved, songs.get(1));
        assertFalse(expected.isCrossSourceSwitched());
        assertFalse(replacement.isCrossSourceSwitched());
        assertEquals(originalRevision, CloudMusic.queueRevision);
    }

    @Test
    void switchingInAPanelDoesNotMigratePendingTracksInThePlayer() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        CloudMusic.playNextLedger.enqueue(songs, 0, song(80L));
        Music pending = songs.get(1);
        List<Music> panel = new ArrayList<>(songs);
        Music replacement = song(90L);
        assertTrue(PlaybackQueueEdits.replaceSource(panel, 1, pending, replacement));
        assertSame(replacement, panel.get(1));
        assertSame(pending, songs.get(1));
        assertSame(pending, CloudMusic.getQueuedNextSongs().get(0));
        assertEquals(originalRevision, CloudMusic.queueRevision);
    }

    @Test
    void readOnlyQueueKeepsItsPendingIdentityAndBadges() {
        List<Music> songs = queue(3);
        CloudMusic.playNextLedger.enqueue(songs, 0, song(80L));
        CloudMusic.playList = Collections.unmodifiableList(songs);
        Music pending = songs.get(1);
        Music replacement = song(91L);
        assertThrows(UnsupportedOperationException.class,
                () -> PlaybackQueueEdits.replaceSource(CloudMusic.playList, 1, pending, replacement));
        assertSame(pending, CloudMusic.getQueuedNextSongs().get(0));
        assertFalse(pending.isCrossSourceSwitched());
        assertFalse(replacement.isCrossSourceSwitched());
        assertEquals(originalRevision, CloudMusic.queueRevision);
    }

    @Test
    @DisplayName("当前曲换源时，同曲的待播副本跟着换源，清空仍只移除插入的那一格")
    void switchingTheCurrentTrackKeepsTheQueuedCopy() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        Music current = songs.get(0);
        CloudMusic.playNextLedger.enqueue(songs, 0, current);
        Music replacement = song(20L);
        replacement.setSource(MusicPlatform.KUWO);
        replacement.setUnblockedSourceLabel("lx/酷我");
        long before = CloudMusic.queueRevision;
        assertTrue(PlaybackQueueEdits.replaceSource(songs, 0, current, replacement));
        assertEquals(before + 1, CloudMusic.queueRevision);
        assertTrue(current.isCrossSourcePeerOf(songs.get(1)));
        assertTrue(replacement.isCrossSourcePeerOf(songs.get(1)));

        assertTrue(CloudMusic.isQueuedNext(current));
        assertEquals(replacement, songs.get(1));
        assertEquals("lx/酷我", songs.get(1).getUnblockedSourceLabel());
        PlaybackQueueEdits.noteQueuedTrackStarted(replacement);
        assertEquals(1, CloudMusic.clearQueuedNextSongs());
        assertSame(replacement, songs.get(0));
        assertEquals(3, songs.size());
    }

    @Test
    @DisplayName("同曲重复出现时，手动点播跟随选中的对象移动，撤销后不回退到原件")
    void selectionUsesTheActualQueueEntry() {
        List<Music> songs = queue(4);
        CloudMusic.playList = songs;
        Music original = songs.get(0);
        CloudMusic.playNextLedger.enqueue(songs, 0, original);
        CloudMusic.playNextLedger.enqueue(songs, 0, original);
        Music selected = songs.get(2);
        assertEquals(2, CloudMusic.findQueueEntry(songs, 2, selected));
        assertTrue(CloudMusic.moveQueuedNext(1, 0));
        assertEquals(1, CloudMusic.findQueueEntry(songs, 2, selected));
        assertTrue(CloudMusic.moveQueuedNext(0, 1));
        assertSame(selected, songs.get(2));
        assertTrue(CloudMusic.removeQueuedNext(1));
        assertEquals(-1, CloudMusic.findQueueEntry(songs, 2, selected));
    }

    @Test
    @DisplayName("同曲多次换源后，清空待播仍保留歌单中原有的同曲位置")
    void replacingPendingDuplicatesDoesNotMergeThemWithTheOriginal() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        Music original = songs.get(1);
        CloudMusic.playNextLedger.enqueue(songs, 0, original);
        CloudMusic.playNextLedger.enqueue(songs, 0, original);
        Music first = songs.get(1);
        Music replacement = song(60L);
        assertTrue(PlaybackQueueEdits.replaceSource(songs, 1, first, replacement));

        assertEquals(2, CloudMusic.getQueuedNextCount());
        assertTrue(CloudMusic.isQueuedNext(original));
        assertEquals(2, CloudMusic.clearQueuedNextSongs());
        assertEquals(3, songs.size());
        assertEquals(replacement, songs.get(1));
        assertEquals(0, CloudMusic.playNextLedger.tracked());
    }

    @Test
    @DisplayName("一键排列顺序没变时保留预备，真实重排只作废一次")
    void onlyRealChangesInvalidatePreparation() {
        CloudMusic.playList = queue(4);
        List<Music> snapshot = markPending(1, 2);
        assertTrue(CloudMusic.reorderQueuedNext(new int[]{0, 1}, snapshot));
        assertFalse(CloudMusic.moveQueuedNext(1, 1));
        assertFalse(CloudMusic.moveQueuedNext(0, 2));
        assertFalse(CloudMusic.removeQueuedNext(2));
        assertEquals(originalRevision, CloudMusic.queueRevision);
        assertTrue(CloudMusic.reorderQueuedNext(new int[]{1, 0}, snapshot));
        assertEquals(originalRevision + 1, CloudMusic.queueRevision);
    }

    @Test
    @DisplayName("长度没变、内容变了：一个都不改")
    void sameLengthDifferentSongsIsRefused() {
        List<Music> songs = queue(4);
        CloudMusic.playList = songs;
        List<Music> snapshot = markPending(1, 3);          // 第 1..3 格是用户排的待播

        // 扫描期间用户把第 2 格换成了另一首：待播段还是三格长。
        Music outsider = song(9L);
        CloudMusic.playNextLedger.forget(songs.get(2));
        songs.set(2, outsider);
        CloudMusic.playNextLedger.remember(outsider);

        assertFalse(CloudMusic.reorderQueuedNext(new int[]{2, 0, 1}, snapshot),
                "只比长度会接受这次改动，而它用的是一份过期的排布");
        assertSame(snapshot.get(0), songs.get(1), "对得上的那几格也不该被搬动——整件事要整个作废");
        assertSame(outsider, songs.get(2));
        assertSame(snapshot.get(2), songs.get(3));
    }

    @Test
    @DisplayName("比的是身份，不是 equals：同一首歌的另一个实例不算对得上")
    void identityNotEquality() {
        List<Music> songs = queue(3);
        CloudMusic.playList = songs;
        List<Music> snapshot = markPending(1, 2);

        Music sameSongDifferentInstance = song(songs.get(2).getId());
        assertTrue(sameSongDifferentInstance.equals(songs.get(2)),
                "前提：这两位在 equals 看来是同一首");
        songs.set(2, sameSongDifferentInstance);

        assertFalse(CloudMusic.reorderQueuedNext(new int[]{1, 0}, snapshot),
                "实例都换了说明这一格被人重写过（换源、重新解析），快照不能再信");
    }

    @Test
    @DisplayName("快照对得上就按它排，而且只改扫过的那几格")
    void reordersOnlyTheScannedPrefix() {
        List<Music> songs = queue(6);
        CloudMusic.playList = songs;
        Music a = songs.get(1), b = songs.get(2), c = songs.get(3);
        Music tail4 = songs.get(4), tail5 = songs.get(5);
        List<Music> snapshot = markPending(1, 3);          // 第 4、5 格不是待播：这次没量它们

        assertTrue(CloudMusic.reorderQueuedNext(new int[]{2, 0, 1}, snapshot));
        assertSame(c, songs.get(1));
        assertSame(a, songs.get(2));
        assertSame(b, songs.get(3));
        assertSame(tail4, songs.get(4), "没量的那些必须原位不动");
        assertSame(tail5, songs.get(5));
        assertSame(songs.get(0), CloudMusic.playList.get(0), "正在播的那格不属于待播段");
        assertEquals(0, CloudMusic.curIdx, "排列不许动播放指针");
    }

    @Test
    @DisplayName("正在播的换了：curIdx 前移会让快照整体错位，必须拒绝")
    void refusesWhenCurrentTrackAdvanced() {
        List<Music> songs = queue(5);
        CloudMusic.playList = songs;
        List<Music> snapshot = markPending(1, 3);

        CloudMusic.curIdx = 2;                             // 这一期间播过去了两首

        assertFalse(CloudMusic.reorderQueuedNext(new int[]{2, 1, 0}, snapshot),
                "同一个下标现在指的是别的歌");
        assertSame(songs.get(3), snapshot.get(2), "确认快照与队列确实错位了，不是巧合通过的用例");
    }

    @Test
    @DisplayName("半排列与越界一律拒绝")
    void refusesHalfPermutation() {
        List<Music> songs = queue(4);
        CloudMusic.playList = songs;
        List<Music> snapshot = markPending(1, 3);
        List<Music> copy = new ArrayList<>(songs);

        assertFalse(CloudMusic.reorderQueuedNext(new int[]{0, 0, 1}, snapshot), "重复的下标会让一首歌凭空消失");
        assertFalse(CloudMusic.reorderQueuedNext(new int[]{0, 1, 3}, snapshot), "越界的下标会让队列里多出 null");
        assertFalse(CloudMusic.reorderQueuedNext(new int[]{1, 0}, snapshot),
                "排布比快照短就是半排列：剩下的格子没有归宿");
        assertEquals(copy, songs, "三次拒绝都得一根手指都没碰过队列");
    }

    @Test
    @DisplayName("待播段比快照短（用户删了几首）也拒绝")
    void refusesWhenPendingRunShrank() {
        List<Music> songs = queue(5);
        CloudMusic.playList = songs;
        List<Music> snapshot = markPending(1, 3);

        CloudMusic.playNextLedger.forget(songs.get(3));    // 用户撤销了一首的排队
        CloudMusic.playNextLedger.forget(songs.get(4));

        assertFalse(CloudMusic.reorderQueuedNext(new int[]{2, 1, 0}, snapshot));
        assertEquals(5, songs.size(), "拒绝的时候不许顺手改长度");
    }

    @Test
    void cachedViewTracksSlotEditsBadgesAndStaleGestures() {
        PlaybackQueue songs = new PlaybackQueue(queue(6));
        CloudMusic.playList = songs;
        markPending(1, 4);
        List<Music> seen = CloudMusic.queuedNextView(null);
        assertSame(seen, CloudMusic.queuedNextView(null));
        assertTrue(CloudMusic.isQueuedNext(song(1002)));
        Music other = song(90);
        assertFalse(CloudMusic.isQueuedNext(other));
        other.setCrossSourcePeerKey("pair");
        seen.get(1).setCrossSourcePeerKey("pair");
        assertTrue(CloudMusic.isQueuedNext(other));
        Collections.swap(songs.subList(1, 5), 0, 1);
        assertFalse(CloudMusic.removeQueuedNext(0, seen.get(0)));
        assertFalse(CloudMusic.moveQueuedNext(2, 0, seen.get(2), seen.get(0)));
        assertEquals(originalRevision, CloudMusic.queueRevision);
        List<Music> swapped = CloudMusic.queuedNextView(seen);
        assertSame(seen.get(1), swapped.get(0));
        assertTrue(CloudMusic.moveQueuedNext(2, 0, swapped.get(2), swapped.get(0)));
        assertTrue(CloudMusic.removeQueuedNext(0, swapped.get(2)));
        assertFalse(CloudMusic.isQueuedNext(swapped.get(2)));
        assertEquals(3, CloudMusic.getQueuedNextCount());
        CloudMusic.curIdx = 1;
        assertEquals(2, CloudMusic.queuedNextView(swapped).size());
        songs.set(2, song(songs.get(2).getId()));
        assertTrue(CloudMusic.queuedNextView(swapped).isEmpty());
        assertEquals(0, CloudMusic.getQueuedNextCount());
    }

    private static List<Music> queue(int size) {
        List<Music> songs = new ArrayList<>(size);
        for (int index = 0; index < size; index++) songs.add(song(1000L + index));
        return songs;
    }

    /**
     * 把 {@code from..to}（含）这些格登记成「用户用下一首播放排进去的」，并返回同一份前缀快照——
     * 也就是 {@link CloudMusic#getQueuedNextSongs()} 在那一刻会给后台的东西。
     */
    private static List<Music> markPending(int from, int to) {
        for (int index = from; index <= to; index++) {
            CloudMusic.playNextLedger.remember(CloudMusic.playList.get(index));
        }
        return CloudMusic.getQueuedNextSongs();
    }

    private static Music song(long id) {
        return new Music("测试曲 " + id, "测试曲 " + id, "", id,
                new ArrayList<Artist>(), Collections.<String>emptyList(),
                new Album(id, "测试专辑 " + id, "", Collections.<String>emptyList()),
                200_000L, 0L, 0L, Collections.<String>emptyList());
    }
}

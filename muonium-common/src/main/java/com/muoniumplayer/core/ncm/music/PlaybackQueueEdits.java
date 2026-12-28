package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.queue.PlayNextLedger;
import com.muoniumplayer.core.ncm.music.queue.PlaybackQueue;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher;
import com.muoniumplayer.core.ncm.music.CloudMusic.QueuedRemoval;
import com.muoniumplayer.core.ncm.music.CloudMusic.PlayNextResult;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.party.MpPartyClient;

import java.util.Collections;
import java.util.List;

import static com.muoniumplayer.core.ncm.music.CloudMusic.curIdx;
import static com.muoniumplayer.core.ncm.music.CloudMusic.currentlyPlaying;
import static com.muoniumplayer.core.ncm.music.CloudMusic.play;
import static com.muoniumplayer.core.ncm.music.CloudMusic.playList;
import static com.muoniumplayer.core.ncm.music.CloudMusic.playNextLedger;
import static com.muoniumplayer.core.ncm.music.CloudMusic.queueRevision;

/** 待播段编辑、换源、私人 FM 续接和房间队尾替换。队列与修订号在同一把账本锁内更新。 */
final class PlaybackQueueEdits {
    private PlaybackQueueEdits() {}

    /**
     * 手动换源、播放失败和预备救援共用同一次写入。搜索返回时原位置可能已被重排，
     * 必须核对对象身份。面板私有列表只更新行，活队列同时转移待播身份并作废旧计划。
     */
    static boolean replaceSource(List<Music> queue, int index, Music expected, Music replacement) {
        synchronized (playNextLedger) {
            if (queue == null || expected == null || replacement == null || index < 0
                    || index >= queue.size() || queue.get(index) != expected) return false;
            boolean active = queue == playList;
            boolean migrated = active && playNextLedger.replacePendingIdentity(expected, replacement);
            try {
                if (queue instanceof PlaybackQueue owned) owned.replaceSlot(index, replacement);
                else queue.set(index, replacement);
            } catch (UnsupportedOperationException readOnly) {
                if (migrated) playNextLedger.replacePendingIdentity(replacement, expected);
                throw readOnly;
            }
            CrossSourceSwitcher.propagateUnblockLabel(expected, replacement);

            // 同曲各占一个对象，沿用刚建立的配对键，避免起播时消费其他格的待播资格。
            for (int i = 0; i < queue.size(); i++) {
                Music sibling = queue.get(i);
                if (sibling == null || sibling == expected || sibling == replacement || !sibling.equals(expected)) continue;
                Music copy = replacement.queueIdentityCopy();
                copy.setUnblockedSourceLabel(replacement.getUnblockedSourceLabel());
                copy.setCrossSourcePeerKey(replacement.getCrossSourcePeerKey());
                CrossSourceSwitcher.propagateUnblockLabel(sibling, copy);
                if (queue instanceof PlaybackQueue owned) owned.replaceSlot(i, copy);
                else queue.set(i, copy);
                if (active) playNextLedger.replacePendingIdentity(sibling, copy);
            }
            if (active) queueRevision++;
            if (active) PlaybackResumeStore.queueEdited();
            return true;
        }
    }

    private static void userQueueChanged() {
        queueRevision++;
        PlaybackResumeStore.queueEdited();
    }

    /** 用户加入队列的曲目是否仍在等待播放。 */
    static boolean hasQueuedNext() {
        synchronized (playNextLedger) {
            return playNextLedger.hasPending(playList, curIdx);
        }
    }

    /** 仍在等待播放的用户队列曲目数量；用户队列为空时为 0。 */
    static int getQueuedNextCount() {
        synchronized (playNextLedger) {
            return playNextLedger.pendingRun(playList, curIdx);
        }
    }

    /** 该曲目是否是当前用户队列中正在等待播放的曲目之一。 */
    static boolean isQueuedNext(Music song) {
        synchronized (playNextLedger) {
            return playNextLedger.isPending(playList, curIdx, song);
        }
    }

    /** 普通起播和无缝交接各消费自己的那一格。 */
    static void noteQueuedTrackStarted(Music song) {
        playNextLedger.forget(song);
    }

    /** 紧跟已有的待播段插入。没有活队列时直接起播。 */
    static PlayNextResult playNext(Music song) {
        if (song == null) return PlayNextResult.REJECTED;
        if (MpPartyClient.interceptPlayNext(song)) return PlayNextResult.ROOM_HANDLED;
        int rank = enqueue(List.of(song.queueIdentityCopy()));
        if (rank < 0) return PlayNextResult.REJECTED;
        if (rank == 0) {
            DownloadDynamicIsland.showQueuedNextStarted(song.getName());
            return PlayNextResult.STARTED;
        }
        DownloadDynamicIsland.showQueuedNext(song.getName(), rank);
        return PlayNextResult.QUEUED;
    }

    static int playNextBatch(List<Music> chosen) {
        if (chosen == null || chosen.isEmpty()) return 0;
        long start = System.nanoTime();
        try {
            List<Music> entries = new java.util.ArrayList<>(chosen.size());
            for (Music song : chosen) {
                if (song != null && !MpPartyClient.interceptPlayNext(song)) entries.add(song.queueIdentityCopy());
            }
            // A room owns its own confirmation. Do not synthesize local success for intercepted songs.
            if (entries.isEmpty() || MpPartyClient.inRoom()) return 0;
            int rank = enqueue(entries);
            if (rank < 0) return 0;
            PlaybackPerformance.Count.QUEUE_BATCHES.mark();
            PlaybackPerformance.Count.QUEUE_INSERTED.add(entries.size());
            DownloadDynamicIsland.showModelOperationResult("待播队列", rank == 0
                    ? "已从第一首开始播放，共 " + entries.size() + " 首"
                    : "已将 " + entries.size() + " 首加入待播队列", true);
            return entries.size();
        } finally {
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.QUEUE_BATCH, start);
        }
    }

    private static int enqueue(List<Music> entries) {
        synchronized (CloudMusic.PLAYER_STATE_LOCK) {
            synchronized (playNextLedger) {
                int staged = CloudMusic.stageNextForSelection(entries);
                if (staged > 0) return staged;
                List<Music> queue = playList;
                int current = curIdx;
                if (queue != null && current >= 0 && current < queue.size()
                        && (currentlyPlaying != null || CloudMusic.playThread != null)) {
                    int rank = playNextLedger.enqueueBatch(queue, current, entries);
                    userQueueChanged();
                    if (rank > entries.size()) CloudMusic.tailChanged();
                    return rank;
                }
            }
        }
        return CloudMusic.startQueuedBatch(entries) ? 0 : -1;
    }

    static List<Music> getQueuedNextSongs() {
        synchronized (playNextLedger) {
            return playNextLedger.pending(playList, curIdx);
        }
    }

    /** 界面传回本入口给出的上一次只读快照，顺序未变时沿用同一对象。 */
    static List<Music> queuedNextView(List<Music> previous) {
        synchronized (playNextLedger) {
            return playNextLedger.view(playList, curIdx, previous);
        }
    }

    /** 移动待播段内的一格，两个下标都相对下一首。 */
    static boolean moveQueuedNext(int fromOffset, int toOffset) {
        return moveQueuedNext(fromOffset, toOffset, null, null);
    }

    /** 拖动时按用户实际看到的源、目标槽位校验，避免切歌或排序后搬错对象。 */
    static boolean moveQueuedNext(int fromOffset, int toOffset, Music source, Music target) {
        synchronized (playNextLedger) {
            List<Music> queue = playList;
            int current = curIdx;
            if (source != null && (!playNextLedger.matches(queue, current, fromOffset, source)
                    || !playNextLedger.matches(queue, current, toOffset, target))) return false;
            if (!playNextLedger.move(queue, current, fromOffset, toOffset)) return false;
            userQueueChanged();
            if (fromOffset > 0 && toOffset > 0) CloudMusic.tailChanged();
            return true;
        }
    }

    /**
     * 按后台扫描的快照重排待播前缀。过期或非法的排布返回 false。
     * 顺序未变也算成功，此时保留 AUTOMIX 已经准备好的下一首。
     */
    static boolean reorderQueuedNext(int[] order, List<Music> expected) {
        synchronized (playNextLedger) {
            PlayNextLedger.ReorderResult result = playNextLedger.reorder(playList, curIdx, order, expected);
            if (result == PlayNextLedger.ReorderResult.CHANGED) queueRevision++;
            if (result == PlayNextLedger.ReorderResult.CHANGED) {
                if (order[0] == 0) CloudMusic.tailChanged();
                PlaybackResumeStore.queueEdited();
            }
            return result != PlayNextLedger.ReorderResult.REJECTED;
        }
    }

    /** 从用户队列里移除第 {@code offset} 格，0 表示下一首。 */
    static boolean removeQueuedNext(int offset) {
        return removeQueuedNext(offset, null);
    }

    static QueuedRemoval removeQueuedNextForUndo(int offset, Music expected) {
        synchronized (playNextLedger) {
            if (expected == null || curIdx < 0 || !removeQueuedNext(offset, expected)) return null;
            return new QueuedRemoval(offset, expected);
        }
    }

    static boolean removeQueuedNext(int offset, Music expected) {
        synchronized (playNextLedger) {
            List<Music> queue = playList;
            int current = curIdx;
            if (expected != null && !playNextLedger.matches(queue, current, offset, expected)) return false;
            if (!playNextLedger.remove(queue, current, offset)) return false;
            userQueueChanged();
            if (offset > 0) CloudMusic.tailChanged();
            return true;
        }
    }

    /**
     * 清空用户队列：把所有待播曲目从 {@code playList} 里删掉，恢复到没用过"下一首播放"的顺序。
     *
     * @return 被移除的曲目数量
     */
    static int clearQueuedNextSongs() {
        synchronized (playNextLedger) {
            int removed = playNextLedger.dropPending(playList, curIdx);
            if (removed > 0) userQueueChanged();
            return removed;
        }
    }

    /** 整队替换或进入新的循环时作废待播记录，保留列表里的曲目。 */
    static void clearQueuedNext() {
        synchronized (playNextLedger) {
            playNextLedger.clear();
            queueRevision++;
        }
    }

    /**
     * 把私人 FM 预备好的下一首接到活队列尾部。必须在主线程调用。
     *
     * <p>FM 会话原本每首歌都是一条独立的单曲队列，{@code peekNextIndex()} 因此永远看不到下一首，无缝
     * 切换在私人 FM 下从来没有生效过。这里让队列真的长出下一格：automix 看到 {@code queueRevision}
     * 变化后会重新预测并提前预解码，普通切歌路径也不再需要"播完再请求"。</p>
     *
     * <p>校验都是为了让一次迟到的预备安全作废：用户可能已经退出 FM、换成了别的歌单（{@code playList}
     * 换成另一条实例）、或者这一格已经被填上了。任一条不成立就返回 false，调用方当作没预备过，旧的
     * "播完再请求下一批"兜底路径照旧生效。</p>
     *
     * @param expectedQueue 发起预备时的活队列实例
     * @param song          预备好的曲目
     * @return 是否真的接上了
     */
    static boolean appendPrefetchedPersonalFmTrack(List<Music> expectedQueue, Music song) {
        if (expectedQueue == null || song == null) return false;
        synchronized (playNextLedger) {
            if (!CloudMusic.isPersonalFmActive() || playList != expectedQueue) return false;
            int size = expectedQueue.size();
            // 只在"队尾就是正在播的这一首"时接：已经有下一首，或者下标已经越界，都不该再动队列。
            if (curIdx < 0 || curIdx + 1 != size) return false;

            Music tail = expectedQueue.get(size - 1);
            // 接口偶尔会把刚推过的那一首再推一遍，连着播同一首不是无缝切换该有的效果。
            if (tail != null && tail.getId() == song.getId()) return false;

            expectedQueue.add(song);
            queueRevision++;
        }
        return true;
    }

    /**
     * 一起听房间：把房间预告的「下一首」接进本机队列当前曲目之后（传 null 则撤下来）。
     *
     * <p>房间的换歌是服务端一首一首下发的，{@code MpPlayback} 起播时队列只有一首，于是
     * {@code peekNextIndex()} 恒为 -1，{@code maybeArmNextTrack} 直接把尝试次数打满 ——
     * 无缝切换在房间里从来没有生效过。这里让队列真的长出下一格：automix 看到
     * {@code queueRevision} 变化后会重新预测并提前预解码，换歌时才有东西可交叠。</p>
     *
     * <p>校验与 {@link #appendPrefetchedPersonalFmTrack} 同款：只在「当前曲目确实在播」
     * 且队列还是那一条时才动它。一次迟到的调用因此绝不会去改用户自己的歌单 —— 房间之外
     * 这个入口从来没有被调用过。</p>
     *
     * <p>多出来的格子一律先收回再放，保证队列永远是「当前 + 至多一首下一首」：房间的下一首
     * 会随服务端广播变化，留着旧的那一首会让交接落到错误的曲目上。</p>
     *
     * @param next 房间的下一首；{@code null} 表示这一刻没有下一首
     * @return 队列是否真的变了
     */
    static boolean setRoomNextTrack(Music next) {
        synchronized (playNextLedger) {
            List<Music> queue = playList;
            if (queue == null || curIdx < 0 || curIdx >= queue.size()) return false;
            // 房间的「下一首」就是正在播的这一首：没有任何东西可预置。
            if (next != null && next == queue.get(curIdx)) return false;

            boolean changed = false;
            // 已经正好是「当前 + 这一首」时什么都不做：重复调用会白白递增修订号，把刚预备好的
            // 播放牌一次次作废（调用方每秒都会补装一次），结果每次换歌都来不及交叠。
            if (queue.size() == curIdx + 2 && queue.get(curIdx + 1) == next) return false;
            while (queue.size() > curIdx + 1) {
                queue.remove(queue.size() - 1);
                changed = true;
            }
            if (next != null) {
                queue.add(next);
                changed = true;
            }
            if (changed) queueRevision++;
            return changed;
        }
    }
}

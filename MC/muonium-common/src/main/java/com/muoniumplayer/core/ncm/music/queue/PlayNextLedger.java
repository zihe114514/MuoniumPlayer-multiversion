package com.muoniumplayer.core.ncm.music.queue;

import com.muoniumplayer.core.ncm.music.dto.Music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 只登记「下一首播放」插入的独立对象。来源和 ID 相同的两次点播各占一格，
 * 歌单原件不在账上。只有紧跟当前播放位置的连续登记段可以编辑。
 *
 * <p>所有操作共用此对象的监视器。CloudMusic 在同一把锁内读取活队列和指针、
 * 提交编辑、更新修订号。这里不调用播放器、界面或外部服务。</p>
 */
public final class PlayNextLedger {
    private final Set<Music> queued = Collections.newSetFromMap(new IdentityHashMap<>());

    // 只为能追踪所有槽位写入的自有队列缓存。外部 List 继续逐格按身份核对。
    private PendingSnapshot snapshot;

    private static final class PendingSnapshot {
        final PlaybackQueue queue;
        final long version;
        final int current;
        final List<Music> entries;
        private Set<Music> badges;

        PendingSnapshot(PlaybackQueue queue, int current, List<Music> entries) {
            this.queue = queue;
            this.version = queue.version();
            this.current = current;
            this.entries = List.copyOf(entries);
        }

        boolean hasBadge(Music song) {
            if (entries.isEmpty()) return false;
            if (badges == null) badges = new HashSet<>(entries);
            if (badges.contains(song)) return true;
            // 换源配对键可在原对象上追加，不在快照里冻结它。
            if (!song.getCrossSourcePeerKey().isEmpty()) {
                for (Music entry : entries) if (entry.isCrossSourcePeerOf(song)) return true;
            }
            return false;
        }
    }

    private PendingSnapshot snapshot(PlaybackQueue queue, int current) {
        if (snapshot == null || snapshot.queue != queue || snapshot.version != queue.version()
                || snapshot.current != current) {
            snapshot = new PendingSnapshot(queue, current, pending(queue, current));
        }
        return snapshot;
    }

    /** 将新副本插在已有待播段末尾，返回其从 1 开始的排位。 */
    private PlaybackQueue appendQueue;
    private long appendVersion;
    private int appendAnchor;
    private int appendCount;

    /** Copies are prepared before taking the ledger. Commit the complete run in one shift. */
    public synchronized int enqueueBatch(List<Music> queue, int current, List<Music> entries) {
        if (entries.isEmpty() || current < 0 || current >= queue.size()) return 0;
        int index = insertIndex(queue, current);
        if (queue instanceof PlaybackQueue owned) owned.insertPending(current, index, entries);
        else queue.addAll(index, entries);
        queued.addAll(entries);
        snapshot = null;
        appendQueue = queue instanceof PlaybackQueue owned ? owned : null;
        appendVersion = appendQueue == null ? -1 : appendQueue.version();
        appendAnchor = current;
        appendCount = index - current - 1 + entries.size();
        return appendCount;
    }

    public synchronized int enqueue(List<Music> queue, int current, Music song) {
        int index = insertIndex(queue, current);
        Music entry = song.queueIdentityCopy();
        if (queue instanceof PlaybackQueue owned && current >= 0 && current < queue.size())
            owned.insertPending(current, index, List.of(entry));
        else queue.add(index, entry);
        remember(entry);
        int rank = Math.max(1, index - Math.max(0, current));
        if (queue instanceof PlaybackQueue owned && current >= 0 && index > current) {
            appendQueue = owned;
            appendVersion = owned.version();
            appendAnchor = current;
            appendCount = rank;
        }
        return rank;
    }

    public synchronized void remember(Music entry) {
        if (entry != null && queued.add(entry)) {
            snapshot = null;
            appendQueue = null;
        }
    }

    public synchronized void forget(Music entry) {
        if (queued.remove(entry)) {
            snapshot = null;
            appendQueue = null;
        }
    }

    public synchronized void clear() {
        snapshot = null;
        queued.clear();
        appendQueue = null;
    }

    /** 登记数可包含因乱序等原因落在连续段之外的曲目。 */
    /** Restore only the contiguous pending segment, retaining per-slot object identity. */
    public synchronized void restore(List<Music> queue, int current, int count) {
        clear();
        int end = current + Math.min(count, queue.size() - current - 1);
        for (int i = current + 1; i <= end; i++) remember(queue.get(i));
    }

    public synchronized int tracked() {
        return queued.size();
    }

    synchronized boolean contains(Music entry) {
        return queued.contains(entry);
    }

    public synchronized boolean replacePendingIdentity(Music replaced, Music replacement) {
        if (replacement != null && replaced != replacement && queued.remove(replaced)) {
            snapshot = null;
            appendQueue = null;
            queued.add(replacement);
            return true;
        }
        return false;
    }

    public synchronized boolean hasPending(List<Music> queue, int current) {
        return !queued.isEmpty() && queued.contains(at(queue, current + 1));
    }

    public synchronized int pendingRun(List<Music> queue, int current) {
        if (queued.isEmpty()) return 0;
        if (appendQueue != null && appendQueue == queue && appendAnchor == current
                && appendVersion == appendQueue.version()) return appendCount;
        if (snapshot != null && snapshot.queue == queue && snapshot.current == current
                && snapshot.version == snapshot.queue.version()) return snapshot.entries.size();
        int run = 0;
        while (queued.contains(at(queue, current + 1 + run))) run++;
        return run;
    }

    /** 切歌时指针可短暂为负，沿用从队首之后插入的约定。 */
    synchronized int insertIndex(List<Music> queue, int current) {
        int size = queue == null ? 0 : queue.size();
        int anchor = Math.max(0, current);
        if (anchor >= size) return size;
        return anchor + 1 + pendingRun(queue, anchor);
    }

    /** 返回独立的列表快照，保留每个队列项的引用供异步排序校验。 */
    public synchronized List<Music> pending(List<Music> queue, int current) {
        if (queued.isEmpty()) return Collections.emptyList();
        List<Music> result = null;
        for (int i = current + 1; ; i++) {
            Music entry = at(queue, i);
            if (!queued.contains(entry)) return result == null ? Collections.emptyList() : result;
            if (result == null) result = new ArrayList<>(queued.size());
            result.add(entry);
        }
    }

    /** 活队列仍允许原地编辑，逐格按对象校验。稳定帧复用上次的只读列表。 */
    public synchronized List<Music> view(List<Music> queue, int current, List<Music> previous) {
        if (queued.isEmpty()) return List.of();
        if (queue instanceof PlaybackQueue owned) return snapshot(owned, current).entries;
        if (previous != null) {
            int offset = 0;
            while (true) {
                Music entry = at(queue, current + 1 + offset);
                if (!queued.contains(entry)) {
                    if (offset == previous.size()) return previous;
                    break;
                }
                if (offset >= previous.size() || previous.get(offset) != entry) break;
                offset++;
            }
        }
        List<Music> result = pending(queue, current);
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    /** 歌单行可以绑定原件或换源前的曲目。只有显示角标时才按内容或换源配对匹配。 */
    public synchronized boolean isPending(List<Music> queue, int current, Music song) {
        if (song == null || queued.isEmpty()) return false;
        if (queue instanceof PlaybackQueue owned) return snapshot(owned, current).hasBadge(song);
        for (int i = current + 1; ; i++) {
            Music entry = at(queue, i);
            if (!queued.contains(entry)) return false;
            if (song.equals(entry) || entry.isCrossSourcePeerOf(song)) return true;
        }
    }

    public synchronized boolean matches(List<Music> queue, int current, int offset, Music expected) {
        return offset >= 0 && expected != null && at(queue, current + 1 + offset) == expected;
    }

    public synchronized boolean move(List<Music> queue, int current, int from, int to) {
        if (from == to || from < 0 || to < 0 || Math.max(from, to) >= pendingRun(queue, current)) return false;
        int first = current + 1 + Math.min(from, to);
        int end = current + 2 + Math.max(from, to);
        if (queue instanceof PlaybackQueue owned) owned.move(current + 1 + from, current + 1 + to);
        else Collections.rotate(queue.subList(first, end), from < to ? -1 : 1);
        return true;
    }

    public enum ReorderResult { REJECTED, UNCHANGED, CHANGED }

    /** 只改扫描过的前缀。快照失效、排布非法或顺序未变时不触碰活队列。 */
    public synchronized ReorderResult reorder(List<Music> queue, int current, int[] order, List<Music> expected) {
        if (order == null || order.length < 2) return ReorderResult.REJECTED;
        if (expected == null || expected.size() != order.length) return ReorderResult.REJECTED;
        int size = pendingRun(queue, current);
        if (size < order.length) return ReorderResult.REJECTED;
        for (int i = 0; i < order.length; i++) {
            int slot = current + 1 + i;
            if (queue.get(slot) != expected.get(i)) return ReorderResult.REJECTED;
        }
        boolean[] seen = new boolean[order.length];
        Music[] reordered = new Music[order.length];
        boolean changed = false;
        for (int i = 0; i < order.length; i++) {
            int index = order[i];
            if (index < 0 || index >= order.length || seen[index]) return ReorderResult.REJECTED;
            seen[index] = true;
            reordered[i] = queue.get(current + 1 + index);
            changed |= index != i;
        }
        if (!changed) return ReorderResult.UNCHANGED;
        if (queue instanceof PlaybackQueue owned) {
            for (int i = 0; i < order.length; i++) owned.replaceSlot(current + 1 + i, reordered[i]);
        } else {
            for (int i = 0; i < order.length; i++) queue.set(current + 1 + i, reordered[i]);
        }
        return ReorderResult.CHANGED;
    }

    public synchronized boolean remove(List<Music> queue, int current, int offset) {
        if (offset < 0 || offset >= pendingRun(queue, current)) return false;
        int index = current + 1 + offset;
        if (queue instanceof PlaybackQueue owned) {
            forget(queue.get(index));
            owned.removePending(index, index + 1, false);
        } else forget(queue.remove(index));
        return true;
    }

    /** 一次移除连续段，ArrayList 只搬一次后面的歌单。 */
    public synchronized int dropPending(List<Music> queue, int current) {
        int run = pendingRun(queue, current);
        if (run == 0) return 0;
        snapshot = null;
        appendQueue = null;
        int start = current + 1;
        for (int i = 0; i < run; i++) queued.remove(queue.get(start + i));
        if (queue instanceof PlaybackQueue owned) owned.removePending(start, start + run, true);
        else queue.subList(start, start + run).clear();
        return run;
    }

    private static Music at(List<Music> queue, int index) {
        if (queue == null || index < 0 || index >= queue.size()) return null;
        return queue.get(index);
    }
}

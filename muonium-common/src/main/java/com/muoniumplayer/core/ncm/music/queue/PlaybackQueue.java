package com.muoniumplayer.core.ncm.music.queue;

import com.muoniumplayer.core.ncm.music.dto.Music;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.RandomAccess;
import java.util.Collections;
import java.util.Comparator;

/**
 * 播放器拥有的浅拷贝。只追踪列表结构和槽位身份，曲目的播放侧元数据仍然共享。
 * AbstractList 的迭代器、子区间和排序最终都经过这里的写入口，包括不改变长度的 set。
 * 写入与待播快照读取共用播放器持有的 PlayNextLedger 监视器。
 */
public final class PlaybackQueue extends AbstractList<Music> implements RandomAccess {
    private final ArrayList<Music> tracks;
    private long version;
    private final int initialSize;
    private boolean continuationAllowed = true;
    // Only present while shuffled. Equal ranks are inserted songs attached to the same original slot.
    private ArrayList<Integer> order;
    private int maxRank;
    private boolean clearedPending;
    private int staged;
    private int stagedAnchor;
    // The rest of an archived pending run belongs before new appends at the window boundary.
    private int archiveBoundary;

    public List<Integer> orderSnapshot() {
        return order == null ? List.of() : List.copyOf(order);
    }

    public void restoreOrder(List<Integer> ranks) {
        if (ranks == null || ranks.isEmpty() || ranks.size() != size()) return;
        order = new ArrayList<>(ranks);
        maxRank = Collections.max(order);
    }

    public void insertPending(int anchor, int index, List<Music> entries) {
        if (entries.isEmpty()) return;
        if (order != null) order.addAll(index, Collections.nCopies(entries.size(), order.get(anchor)));
        tracks.addAll(index, entries);
        if (index < archiveBoundary) archiveBoundary += entries.size();
        changed();
    }

    public int stagedCount() { return staged; }

    public void stagePending(int anchor, int count) {
        stagedAnchor = anchor;
        staged = Math.max(0, Math.min(size() - anchor - 1, count));
    }

    public int stageAfter(int anchor, List<Music> entries) {
        int remaining = takeStaged(anchor);
        insertPending(anchor, anchor + 1 + remaining, entries);
        stagePending(anchor, remaining + entries.size());
        return staged;
    }

    public int takeStaged(int current) {
        int count = staged == 0 || current < stagedAnchor ? 0 : Math.max(0, stagedAnchor + staged - current);
        staged = 0;
        return count;
    }

    void removePending(int first, int end, boolean all) {
        clearedPending |= all;
        if (first < archiveBoundary) archiveBoundary -= Math.min(archiveBoundary, end) - first;
        if (order != null) order.subList(first, end).clear();
        tracks.subList(first, end).clear();
        changed();
    }

    public void replaceSlot(int slot, Music replacement) {
        if (tracks.set(slot, replacement) != replacement) version++;
    }

    private void changed() {
        version++;
        modCount++;
    }

    private void unrelatedEdit() {
        continuationAllowed = false;
        order = null;
    }

    /** Shuffle only ordinary entries. An explicit selection stays first together with its pending run. */
    public int shuffle(int anchor, int pending, Music avoidFirst) {
        if (tracks.isEmpty()) return 0;
        if (order == null) {
            order = new ArrayList<>(size());
            for (int i = 0; i < size(); i++) order.add(i);
            maxRank = size() - 1;
        }
        List<Integer> slots = new ArrayList<>(size());
        for (int i = 0; i < size(); i++) if (anchor < 0 || i < anchor || i > anchor + pending) slots.add(i);
        Collections.shuffle(slots);
        if (anchor >= 0) {
            int rank = order.get(anchor);
            List<Integer> head = new ArrayList<>(pending + 1);
            for (int i = anchor; i <= anchor + pending; i++) {
                order.set(i, rank);
                head.add(i);
            }
            slots.addAll(0, head);
        } else if (avoidFirst != null && avoidFirst.equals(get(slots.get(0)))) {
            for (int i = 1; i < slots.size(); i++) {
                if (!avoidFirst.equals(get(slots.get(i)))) { Collections.swap(slots, 0, i); break; }
            }
        }
        rearrange(slots, true);
        return 0;
    }

    public int sequential(int anchor, int pending) {
        if (order == null || anchor < 0 || anchor >= size()) return anchor;
        List<Integer> slots = new ArrayList<>(size());
        for (int i = 0; i < size(); i++) if (i <= anchor || i > anchor + pending) slots.add(i);
        slots.sort(Comparator.comparingInt(order::get));
        int current = slots.indexOf(anchor);
        if (pending > 0) {
            List<Integer> run = new ArrayList<>(pending);
            for (int i = 1; i <= pending; i++) run.add(anchor + i);
            slots.addAll(current + 1, run);
        }
        rearrange(slots, false);
        return current;
    }

    private void rearrange(List<Integer> slots, boolean shuffled) {
        List<Music> old = snapshotEntries();
        ArrayList<Integer> ranks = shuffled ? new ArrayList<>(slots.size()) : null;
        int at = 0;
        for (int slot : slots) {
            tracks.set(at++, old.get(slot));
            if (shuffled) ranks.add(order.get(slot));
        }
        order = ranks;
        version++;
    }

    /** Splice both sides of the saved window without replacing its live entries or manual edits. */
    public int completeArchive(PlaybackQueue archive, int first, int selected, int savedPending) {
        int end = first + initialSize;
        if (!continuationAllowed || first < 0 || end > archive.size() || selected < first || selected >= end) return -1;
        continuationAllowed = false;
        int after = Math.min(archive.size(), selected + 1 + savedPending);
        int suffix = clearedPending ? Math.max(end, after) : end;
        int extra = Math.max(0, after - suffix);
        if (order != null && archive.order != null) {
            if (extra > 0) order.addAll(archiveBoundary, archive.order.subList(suffix, after));
            order.addAll(0, archive.order.subList(0, first));
            order.addAll(archive.order.subList(suffix + extra, archive.size()));
            maxRank = archive.maxRank;
        } else order = null;
        if (extra > 0) tracks.addAll(archiveBoundary, archive.tracks.subList(suffix, after));
        tracks.addAll(0, archive.tracks.subList(0, first));
        tracks.addAll(archive.tracks.subList(suffix + extra, archive.size()));
        changed();
        return extra;
    }

    /** Accept exactly one continuation of this source, even after typed edits to pending slots. */
    public boolean appendContinuation(int prefixSize, List<Music> tail, boolean random) {
        if (!continuationAllowed || initialSize != prefixSize || tail.isEmpty()) return false;
        continuationAllowed = false;
        if (order != null) {
            List<Integer> slots = new ArrayList<>(tail.size());
            for (int i = 0; i < tail.size(); i++) slots.add(i);
            if (random) Collections.shuffle(slots);
            for (int slot : slots) {
                tracks.add(tail.get(slot));
                order.add(maxRank + 1 + slot);
            }
            maxRank += tail.size();
        } else {
            tracks.addAll(tail);
            if (random) Collections.shuffle(tracks.subList(tracks.size() - tail.size(), tracks.size()));
        }
        changed();
        return true;
    }


    public PlaybackQueue(List<Music> songs) {
        tracks = new ArrayList<>(songs);
        initialSize = songs.size();
        archiveBoundary = initialSize;
    }

    public long version() { return version; }

    void move(int from, int to) {
        tracks.add(to, tracks.remove(from));
        if (order != null) order.add(to, order.remove(from));
        version++;
        modCount++;
    }

    /** Caller owns the queue ledger. Copy just the references, never the song payloads. */
    public List<Music> snapshotEntries() { return new ArrayList<>(tracks); }

    /** Called under the queue ledger lock. A changed slot invalidates the entire preview. */
    public boolean extendPreview(long expectedVersion, int prefixSize, List<Music> tail) {
        return version == expectedVersion && tracks.size() == prefixSize && !tail.isEmpty() && addAll(tail);
    }
    @Override public int size() { return tracks.size(); }
    @Override public Music get(int index) { return tracks.get(index); }

    @Override public Music set(int index, Music value) {
        Music previous = tracks.set(index, value);
        if (previous != value) { unrelatedEdit(); version++; }
        return previous;
    }

    @Override public void add(int index, Music value) {
        tracks.add(index, value);
        unrelatedEdit();
        modCount++;
        version++;
    }

    @Override public boolean addAll(int index, Collection<? extends Music> songs) {
        if (!tracks.addAll(index, songs)) return false;
        unrelatedEdit();
        modCount++;
        version++;
        return true;
    }

    @Override public boolean addAll(Collection<? extends Music> songs) {
        return addAll(size(), songs);
    }

    @Override public Music remove(int index) {
        Music previous = tracks.remove(index);
        unrelatedEdit();
        modCount++;
        version++;
        return previous;
    }

    @Override protected void removeRange(int from, int to) {
        tracks.subList(from, to).clear();
        unrelatedEdit();
        modCount++;
        version++;
    }
}

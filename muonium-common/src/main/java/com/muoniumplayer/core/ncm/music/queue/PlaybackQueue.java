package com.muoniumplayer.core.ncm.music.queue;

import com.muoniumplayer.core.ncm.music.dto.Music;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.RandomAccess;

/**
 * 播放器拥有的浅拷贝。只追踪列表结构和槽位身份，曲目的播放侧元数据仍然共享。
 * AbstractList 的迭代器、子区间和排序最终都经过这里的写入口，包括不改变长度的 set。
 * 写入与待播快照读取共用播放器持有的 PlayNextLedger 监视器。
 */
public final class PlaybackQueue extends AbstractList<Music> implements RandomAccess {
    private final ArrayList<Music> tracks;
    private long version;

    public PlaybackQueue(List<Music> songs) {
        tracks = new ArrayList<>(songs);
    }

    public long version() { return version; }

    void move(int from, int to) {
        tracks.add(to, tracks.remove(from));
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
        if (previous != value) version++;
        return previous;
    }

    @Override public void add(int index, Music value) {
        tracks.add(index, value);
        modCount++;
        version++;
    }

    @Override public boolean addAll(int index, Collection<? extends Music> songs) {
        if (!tracks.addAll(index, songs)) return false;
        modCount++;
        version++;
        return true;
    }

    @Override public boolean addAll(Collection<? extends Music> songs) {
        return addAll(size(), songs);
    }

    @Override public Music remove(int index) {
        Music previous = tracks.remove(index);
        modCount++;
        version++;
        return previous;
    }

    @Override protected void removeRange(int from, int to) {
        tracks.subList(from, to).clear();
        modCount++;
        version++;
    }
}

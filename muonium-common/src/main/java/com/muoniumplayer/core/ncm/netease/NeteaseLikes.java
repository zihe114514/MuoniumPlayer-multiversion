package com.muoniumplayer.core.ncm.netease;

import java.util.AbstractList;
import java.util.HashSet;
import java.util.List;
import java.util.RandomAccess;
import java.util.Set;

/** Publish order and membership together. No scans on the per-frame heart icon path. */
final class NeteaseLikes extends AbstractList<Long> implements RandomAccess {
    private final List<Long> ids;
    private final Set<Long> index;

    NeteaseLikes(List<Long> source) {
        ids = List.copyOf(source);
        index = new HashSet<>(ids);
    }

    @Override public int size() { return ids.size(); }
    @Override public Long get(int i) { return ids.get(i); }
    @Override public boolean contains(Object id) { return index.contains(id); }
}

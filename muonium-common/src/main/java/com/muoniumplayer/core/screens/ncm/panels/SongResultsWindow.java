package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import java.util.*;
import java.util.function.IntFunction;

/** A paged result has a variable footer after the fixed-height song slots. */
class SongResultsWindow extends ScrollPanel {
    private final Map<Integer, MusicWidget> visible = new HashMap<>();
    private final List<MusicWidget> spare = new ArrayList<>();
    private PlayList playlist;
    private IntFunction<MusicWidget> create;
    private AbstractWidget<?> footer;
    private double extra;
    private int count, first = -1;
    private int[] filtered;

    void resetRows() {
        visible.values().forEach(MusicWidget::onViewportExit);
        visible.clear();
        spare.clear();
        playlist = null;
        create = null;
        count = 0;
        filtered = null;
        footer = null;
        first = -1;
        extra = 0;
        setUniformVerticalItemHeight(0);
    }

    void songs(PlayList list, IntFunction<MusicWidget> create, String text) {
        if (playlist != list) {
            resetRows();
            playlist = list;
            setUniformVerticalItemHeight(30);
        }
        this.create = create;
        first = -1;
        List<Music> data = list.musics;
        filtered = null;
        count = data.size();
        if (text != null && !text.isEmpty()) {
            filtered = new int[count];
            count = 0;
            for (int i = 0; i < data.size(); i++)
                if (PlaylistPanel.matchesMusicFilter(data.get(i), text)) filtered[count++] = i;
        }
        invalidateLayout();
    }

    void footer(AbstractWidget<?> widget, double height, double padding) {
        footer = widget;
        if (widget != null) widget.setParent(this);
        first = -1;
        extra = padding + (widget == null ? 0 : height - 30);
        invalidateLayout();
    }

    @Override protected int uniformRowCount() { return count + (footer == null ? 0 : 1); }
    @Override protected double uniformContentLength() { return super.uniformContentLength() + extra; }

    @Override protected int prepareUniformWindow(int from, int end) {
        if (first == from && getChildren().size() == end - from) return from;
        long start = System.nanoTime();
        first = from;
        for (var iterator = visible.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            int slot = entry.getKey();
            if (slot >= from && slot < end && slot < count && entry.getValue().sourceIndex() == original(slot)) continue;
            MusicWidget row = entry.getValue();
            iterator.remove();
            row.clearViewportHover();
            row.onViewportExit();
            spare.add(row);
        }
        getChildren().clear();
        for (int slot = from; slot < end; slot++) {
            if (slot == count) getChildren().add(footer);
            else {
                MusicWidget row = visible.get(slot);
                if (row == null) {
                    row = acquire(original(slot));
                    row.setParent(this);
                    visible.put(slot, row);
                }
                getChildren().add(row);
            }
        }
        // Reuse the entire outgoing window first. Bound only the unmatched alternate styles.
        if (spare.size() > 16) spare.subList(0, spare.size() - 16).clear();
        PlaybackPerformance.elapsed(PlaybackPerformance.Metric.LIST_LAYOUT, start);
        return from;
    }

    private int original(int slot) { return filtered == null ? slot : filtered[slot]; }

    private MusicWidget acquire(int index) {
        if (!spare.isEmpty()) {
            Music song = playlist.musics.get(index);
            var style = MusicWidget.RowStyle.of(song, playlist);
            for (int i = spare.size() - 1; i >= 0; i--) {
                if (!spare.get(i).rowStyle().equals(style)) continue;
                MusicWidget row = spare.remove(i);
                row.rebind(song, index);
                row.setHidden(false);
                return row;
            }
        }
        return create.apply(index);
    }
}

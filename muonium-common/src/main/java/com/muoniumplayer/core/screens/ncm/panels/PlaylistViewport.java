package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntFunction;

/** Owns only the current viewport and a bounded reserve of alternate row styles. */
final class PlaylistViewport extends ScrollPanel {
    private static final int SPARES = 12;
    private final List<MusicWidget> spare = new ArrayList<>();
    private final List<AbstractWidget<?>> window = new ArrayList<>();
    private final PanelItemEntrance.RevealQueue reveal;
    private final IntFunction<MusicWidget> factory;
    private int firstRow = -1;
    private List<Music> songs = List.of();
    private PlayList playlist;
    private PlaylistSearchIndex search = new PlaylistSearchIndex(songs);
    private final BitSet entered = new BitSet();
    private float[] opacity;
    private boolean tail;

    PlaylistViewport(PanelItemEntrance.RevealQueue reveal, IntFunction<MusicWidget> factory) {
        this.reveal = reveal;
        this.factory = factory;
    }

    void replace(PlayList playlist, List<Music> songs) {
        for (AbstractWidget<?> child : getChildren()) child.clearViewportHover();
        getChildren().clear();
        window.clear();
        spare.clear();
        entered.clear();
        opacity = null;
        firstRow = -1;
        this.playlist = playlist;
        this.songs = songs;
        search = new PlaylistSearchIndex(songs);
        tail = false;
    }

    void reserveTail() { tail = true; }

    void prepareSearch() { search.prepare(128); }

    void filter(String text) {
        if (search.filter(text)) {
            firstRow = -1;
            // Input can arrive before the next render. Never dispatch it to the old results.
            for (AbstractWidget<?> child : getChildren()) child.clearViewportHover();
        }
    }

    int rowOf(int source) { return search.rowOf(source); }

    @Override protected int uniformRowCount() {
        return search.size();
    }

    @Override protected double uniformContentLength() {
        return super.uniformContentLength() + (tail ? 30.0 : 0.0);
    }

    @Override protected double getChildrenHeightSum() {
        return uniformContentLength();
    }

    @Override public void scrollToEndImmediately() {
        scrollToOffsetImmediately(uniformContentLength());
    }

    @Override protected int prepareUniformWindow(int first, int end) {
        int from = Math.min(first, search.size());
        int to = Math.min(end, search.size());
        if (firstRow == from && getChildren().size() == to - from) return first;
        window.clear();
        for (int i = from; i < to; i++) window.add(null);

        // Keep overlapping rows intact, including their running animations and hover.
        for (AbstractWidget<?> child : getChildren()) {
            MusicWidget row = (MusicWidget) child;
            int index = row.sourceIndex();
            int pos = search.rowOf(index);
            if (pos >= from && pos < to) {
                window.set(pos - from, row);
            } else {
                if (row.entranceStarted()) entered.set(index);
                if (row.coverOpacity() > 0) {
                    if (opacity == null) opacity = new float[songs.size()];
                    opacity[index] = row.coverOpacity();
                }
                row.clearViewportHover();
                row.onViewportExit();
                spare.add(row);
            }
        }
        for (int i = from; i < to; i++) {
            if (window.get(i - from) != null) continue;
            int index = search.original(i);
            MusicWidget row = acquire(index);
            row.setParent(this);
            if (!entered.get(index) && !NCMPlayerConfig.isSPlayerUiEnabled()) row.setEntranceAnimation(reveal);
            if (opacity != null) row.restoreCoverOpacity(opacity[index]);
            window.set(i - from, row);
        }
        if (spare.size() > SPARES) spare.subList(0, spare.size() - SPARES).clear();
        getChildren().clear();
        getChildren().addAll(window);
        firstRow = from;
        return first;
    }

    private MusicWidget acquire(int index) {
        if (!spare.isEmpty()) {
            Music music = songs.get(index);
            MusicWidget.RowStyle style = MusicWidget.RowStyle.of(music, playlist);
            for (int i = spare.size() - 1; i >= 0; i--) {
                MusicWidget row = spare.get(i);
                if (!row.rowStyle().equals(style)) continue;
                spare.remove(i);
                row.rebind(music, index);
                return row;
            }
        }
        return factory.apply(index);
    }
}

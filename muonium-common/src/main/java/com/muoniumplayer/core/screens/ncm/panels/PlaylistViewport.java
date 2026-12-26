package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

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
    private double unfilteredOffset;
    private boolean filtering;
    private float previewAlpha;
    private double previewY;
    private int previewRow = -1;
    private String preview = "";
    private final java.util.IdentityHashMap<MusicWidget, Double> shifts = new java.util.IdentityHashMap<>();
    private long shiftStart;

    PlaylistViewport(PanelItemEntrance.RevealQueue reveal, IntFunction<MusicWidget> factory) {
        this.reveal = reveal;
        this.factory = factory;
    }

    private static final int ASYNC_SIZE = 2000;
    private record Query(List<Music> data, PlaylistSearchIndex.Sort sort, String text,
                         boolean reset, Runnable applied) {}
    private PlaylistSearchIndex.Sort order = PlaylistSearchIndex.Sort.ORIGINAL;
    private Query queued;
    private boolean running;

    /** Keep the visible order intact during a sort. At most one running and one newest query. */
    void query(PlaylistSearchIndex.Sort requested, String text, boolean reset, Runnable applied) {
        if (songs.size() < ASYNC_SIZE || (requested == PlaylistSearchIndex.Sort.ORIGINAL && text.isBlank())) {
            queued = null;
            if (reset || order != requested) sort(requested, text);
            else filter(text);
            applied.run();
            return;
        }
        queued = new Query(songs, requested, text, reset || queued != null && queued.reset, applied);
        if (!running) compute();
    }

    private void compute() {
        Query request = queued;
        PlaylistSearchIndex previous = search;
        PlaylistSearchIndex.Sort prior = order;
        running = true;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            PlaylistSearchIndex next;
            try {
                next = previous.derive(prior, request.sort, request.text);
            } catch (RuntimeException failure) {
                com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.LOGGER.catching(failure);
                next = null;
            }
            PlaylistSearchIndex result = next;
            com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runOnMainThread(() -> {
                running = false;
                if (queued != request) {
                    if (queued != null) compute();
                    return;
                }
                queued = null;
                if (songs != request.data || result == null) return;
                search = result;
                order = request.sort;
                shifts.clear();
                if (request.reset) unfilteredOffset = 0;
                else if (!filtering) unfilteredOffset = actualScrollOffset;
                filtering = !request.text.isBlank();
                firstRow = previewRow = -1;
                scrollToOffsetImmediately(filtering || request.reset ? 0 : unfilteredOffset);
                for (AbstractWidget<?> child : getChildren()) child.clearViewportHover();
                request.applied.run();
            });
        });
    }

    void replace(PlayList playlist, List<Music> songs) {
        queued = null;
        order = PlaylistSearchIndex.Sort.ORIGINAL;
        shifts.clear();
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
        previewRow = -1;
        previewAlpha = 0;
        filtering = false;
        tail = false;
    }

    void extend(List<Music> next, PlaylistSearchIndex.Sort order, String text) {
        songs = next;
        if (opacity != null) opacity = java.util.Arrays.copyOf(opacity, next.size());
        firstRow = previewRow = -1;
        search = new PlaylistSearchIndex(next);
        queued = null;
        this.order = PlaylistSearchIndex.Sort.ORIGINAL;
        if (order != PlaylistSearchIndex.Sort.ORIGINAL || !text.isBlank()) query(order, text, true, () -> {});
        invalidateLayout();
    }

    void reserveTail() { tail = true; }

    void prepareSearch() { if (songs.size() < ASYNC_SIZE) search.prepare(128); }

    void filter(String text) {
        if (search.filter(text)) {
            shifts.clear();
            if (!filtering) unfilteredOffset = actualScrollOffset;
            filtering = text != null && !text.trim().isEmpty();
            scrollToOffsetImmediately(filtering ? 0 : unfilteredOffset);
            previewRow = -1;
            firstRow = -1;
            // Input can arrive before the next render. Never dispatch it to the old results.
            for (AbstractWidget<?> child : getChildren()) child.clearViewportHover();
        }
    }

    int rowOf(int source) { return search.rowOf(source); }

    void sort(PlaylistSearchIndex.Sort sort, String text) {
        order = sort;
        shifts.clear();
        search = new PlaylistSearchIndex(songs);
        search.sort(sort);
        search.filter(text);
        filtering = text != null && !text.trim().isEmpty();
        firstRow = previewRow = -1;
        unfilteredOffset = 0;
        scrollToOffsetImmediately(0);
        for (AbstractWidget<?> child : getChildren()) child.clearViewportHover();
    }

    List<Music> visibleSongs() {
        List<Music> result = new ArrayList<>(search.size());
        for (int row = 0; row < search.size(); row++) result.add(songs.get(search.original(row)));
        return result;
    }

    /** 本地增删只对齐仍在窗口里的控件。列表上方发生变动时，把第一首仍在的歌留在原高度。 */
    void updateLocal(List<Music> next, PlaylistSearchIndex.Sort sort, String filter) {
        var retained = new java.util.IdentityHashMap<Music, MusicWidget>();
        for (AbstractWidget<?> child : getChildren()) {
            MusicWidget row = (MusicWidget) child;
            retained.put(row.music, row);
            row.clearViewportHover();
        }
        songs = next;
        search = new PlaylistSearchIndex(next);
        queued = null;
        order = PlaylistSearchIndex.Sort.ORIGINAL;
        if (next.size() >= ASYNC_SIZE && (sort != order || !filter.isBlank())) {
            query(sort, filter, true, () -> {});
        } else {
            order = sort;
            search.sort(sort);
            search.filter(filter);
        }
        entered.clear();
        opacity = null;
        firstRow = previewRow = -1;
        tail = !next.isEmpty();
        window.clear();
        double anchor = Double.POSITIVE_INFINITY;
        double offset = actualScrollOffset;
        for (int i = 0; i < next.size() && !retained.isEmpty(); i++) {
            MusicWidget row = retained.remove(next.get(i));
            if (row == null) continue;
            row.moveToIndex(i);
            window.add(row);
            int pos = search.rowOf(i);
            double y = row.getRelativeY();
            if (pos >= 0 && y > -30 && y < anchor) {
                anchor = y;
                offset = pos * 30 - y;
            }
        }
        for (MusicWidget row : retained.values()) row.onViewportExit();
        getChildren().clear();
        getChildren().addAll(window);
        scrollToOffsetImmediately(offset);
        shifts.clear();
        for (AbstractWidget<?> child : window) {
            MusicWidget row = (MusicWidget) child;
            int pos = search.rowOf(row.sourceIndex());
            double delta = row.getRelativeY() - (pos * 30 - actualScrollOffset);
            if (pos >= 0 && Math.abs(delta) > .5) shifts.put(row, Math.max(-30, Math.min(30, delta)));
        }
        shiftStart = SPlayerStyle.frameNanos();
    }

    @Override public void onRender(double mouseX, double mouseY) {
        super.onRender(mouseX, mouseY);
        if (shifts.isEmpty()) return;
        double t = (SPlayerStyle.frameNanos() - shiftStart) / 180_000_000.0;
        if (t >= 1 || isScrollActive()) {
            shifts.clear();
            return;
        }
        double remaining = (1 - t) * (1 - t) * (1 - t);
        for (AbstractWidget<?> child : getChildren()) {
            Double delta = shifts.get(child);
            if (delta != null) child.setPosition(child.getRelativeX(), child.getRelativeY() + delta * remaining);
        }
    }

    @Override protected void afterRenderChildren(double mouseX, double mouseY) {
        super.afterRenderChildren(mouseX, mouseY);
        double thumb = draggedThumbCenter();
        boolean show = Double.isFinite(thumb) && search.size() > 0 && getWidth() > 80 && getHeight() > 28;
        previewAlpha = SPlayerStyle.approach(previewAlpha, show ? 1f : 0f);
        if (previewAlpha < .01f) return;
        if (show) {
            int row = Math.min(search.size() - 1, (int) (actualScrollOffset / 30));
            if (row != previewRow) {
                previewRow = row;
                preview = (row + 1) + " / " + search.size() + "   " + songs.get(search.original(row)).getName();
            }
            previewY = Math.max(getY() + 12, Math.min(getY() + getHeight() - 12, thumb));
        }
        if (previewRow < 0) return;
        var font = SPlayerStyle.textXs(true);
        double width = Math.min(Math.min(getWidth() - 18, 190), font.getStringWidthD(preview) + 18);
        double x = getX() + getWidth() - width - 12;
        float opacity = getAlpha() * previewAlpha;
        SPlayerStyle.fill(x, previewY - 10, width, 20, 8, SPlayerStyle.a(SPlayerStyle.primary(), .96, opacity));
        SPlayerStyle.text(font, preview, x + 9, previewY, width - 18, SPlayerStyle.a(SPlayerStyle.onPrimary(), 1, opacity));
    }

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
        long start = System.nanoTime();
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
                shifts.remove(row);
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
            if (!entered.get(index) && reveal.canArm()) row.setEntranceAnimation(reveal);
            if (opacity != null) row.restoreCoverOpacity(opacity[index]);
            window.set(i - from, row);
        }
        if (spare.size() > SPARES) spare.subList(0, spare.size() - SPARES).clear();
        getChildren().clear();
        getChildren().addAll(window);
        firstRow = from;
        com.muoniumplayer.core.ncm.music.PlaybackPerformance.elapsed(
                com.muoniumplayer.core.ncm.music.PlaybackPerformance.Metric.LIST_LAYOUT, start);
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

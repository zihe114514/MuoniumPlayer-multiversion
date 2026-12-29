package com.muoniumplayer.core.widget.impl;

import com.muoniumplayer.compat.d3d12.CompositionLyrics.Span;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.settings.DesktopLyricSetting;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;

/** One Blossom timeline and viewport. Used only on the render thread under the lyrics lock. */
final class BlossomLayout {
    private final List<LyricLine> lyrics;
    private final Function<LyricLine, Row> measure;
    private final long[] endPrefix;
    private final Row[] rows;
    private final double[] tops;
    private final BitSet pending = new BitSet();
    private boolean prepared;

    BlossomLayout(List<LyricLine> lyrics, double boxHeight, Function<LyricLine, Row> measure) {
        this.lyrics = lyrics;
        this.measure = measure;
        int n = lyrics.size();
        endPrefix = new long[n];
        rows = new Row[n];
        tops = new double[n + 1];
        tops[0] = boxHeight * .7;
        long max = Long.MIN_VALUE;
        for (int i = 0; i < n; i++) {
            max = Math.max(max, endMs(lyrics.get(i)));
            endPrefix[i] = max;
        }
    }

    static long endMs(LyricLine line) {
        return line.timestamp + Math.max(0L, line.duration);
    }

    /** First unfinished row, or the last row. Overlapping rows need not finish in start order. */
    int activeIndex(long positionMs) {
        int lo = 0, hi = endPrefix.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (endPrefix[mid] <= positionMs) lo = mid + 1;
            else hi = mid;
        }
        return Math.min(lo, endPrefix.length - 1);
    }

    private Row measureRow(int index) {
        Row row = measure.apply(lyrics.get(index));
        rows[index] = row;
        pending.set(index, row.pending);
        return row;
    }

    /** Single-line mode must not shape an entire song. Retry provisional metrics on the next draw. */
    Row singleRow(int index) {
        return rows[index] == null || pending.get(index) ? measureRow(index) : rows[index];
    }

    /** Returns true when the spring targets may have moved, even if the active row did not. */
    boolean prepareList() {
        if (!prepared) {
            for (int i = 0; i < rows.length; i++) {
                tops[i + 1] = tops[i] + singleRow(i).height;
            }
            prepared = true;
            return true;
        }
        int changed = rows.length;
        for (int i = pending.nextSetBit(0); i >= 0; i = pending.nextSetBit(i + 1)) {
            double previous = rows[i].height;
            if (measureRow(i).height != previous) changed = Math.min(changed, i);
        }
        for (int i = changed; i < rows.length; i++) tops[i + 1] = tops[i] + rows[i].height;
        return changed < rows.length;
    }

    Row row(int index) { return rows[index]; }
    double top(int index) { return tops[index]; }

    static final class Row {
        final String[] plainRows;
        final float[] wordWidths;
        final int[] rowStart;
        final double[] rowWidths;
        final boolean pending;
        final int mainRows;
        final double height;
        final double mainCenter;
        // Only the first and last words can animate letter by letter. These are invalidated
        // with this row on font, lyric or viewport changes, not once per animation frame.
        private LyricWordRun firstWord, lastWord;
        private double origin, columnWidth;
        private DesktopLyricSetting.Align alignment;
        double[] wordX;
        int[] physicalRow;
        private java.util.ArrayList<List<Span>> timelines;

        /** Horizontal placement is independent of vertical springs, current lift and sweep progress. */
        boolean place(double x, double width, DesktopLyricSetting.Align align) {
            if (wordX != null && origin == x && columnWidth == width && alignment == align) return false;
            if (wordX == null) {
                wordX = new double[wordWidths.length];
                physicalRow = new int[wordWidths.length];
            }
            origin = x;
            columnWidth = width;
            alignment = align;
            timelines = null;
            return true;
        }

        /** Only visited independent-overlay rows create a timeline. An earlier recording can still own it. */
        List<Span> timeline(int row, List<LyricLine.Word> words, long lastEnd) {
            if (timelines == null)
                timelines = new java.util.ArrayList<>(java.util.Collections.nCopies(mainRows, null));
            var existing = timelines.get(row);
            if (existing != null) return existing;
            int first = rowStart[row], end = rowStart[row + 1];
            Span[] spans = new Span[end - first];
            for (int i = first; i < end; ++i) {
                long start = words.get(i).timestamp;
                long stop = i + 1 < words.size() ? words.get(i + 1).timestamp : lastEnd;
                spans[i - first] = new Span(start, Math.max(start + 1, stop), wordX[i], wordX[i] + wordWidths[i]);
            }
            var created = List.of(spans);
            timelines.set(row, created);
            return created;
        }

        LyricWordRun emphasis(boolean first, String word, ToDoubleFunction<String> widthOf) {
            if (first) {
                if (firstWord == null) firstWord = new LyricWordRun(word, widthOf);
                return firstWord;
            }
            if (lastWord == null) lastWord = new LyricWordRun(word, widthOf);
            return lastWord;
        }

        Row(String[] plainRows, double rowH, double mainStep) {
            this.plainRows = plainRows;
            wordWidths = null;
            rowStart = null;
            rowWidths = null;
            pending = false;
            mainRows = Math.max(1, plainRows.length);
            height = rowH + (mainRows - 1) * mainStep;
            mainCenter = height * .5;
        }

        Row(float[] widths, boolean pending, double wrapW, double rowH, double mainStep) {
            this.wordWidths = widths;
            this.pending = pending;
            plainRows = null;
            int[] starts = new int[widths.length + 2];
            int count = 1;
            double width = 0;
            for (int i = 0; i < widths.length; i++) {
                if (width > 0 && width + widths[i] > wrapW) {
                    starts[count++] = i;
                    width = 0;
                }
                width += widths[i];
            }
            starts[count] = widths.length;
            rowStart = Arrays.copyOf(starts, count + 1);
            rowWidths = new double[count];
            for (int r = 0; r < count; r++) {
                for (int i = starts[r]; i < starts[r + 1]; i++) rowWidths[r] += widths[i];
            }
            mainRows = count;
            height = rowH + (count - 1) * mainStep;
            mainCenter = height * .5;
        }
    }
}

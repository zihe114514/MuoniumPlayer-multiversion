package com.muoniumplayer.core.lyrics;

import java.util.Arrays;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/** One render owner's state. Values never retain the lyric line used as their weak key. */
public final class LyricViewState<R extends LyricViewState.Row> {
    private final WeakHashMap<LyricLine, R> rows = new WeakHashMap<>();
    private final Supplier<R> factory;

    public LyricViewState(Supplier<R> factory) {
        this.factory = factory;
    }

    public R row(LyricLine line) {
        R row = rows.get(line);
        if (row == null) {
            row = factory.get();
            rows.put(line, row);
        }
        row.refresh(line);
        return row;
    }

    public void clear() { rows.clear(); }

    // Producers only invalidate. A hidden view can consume any number of changes on its next draw.
    public static void resetPosition(LyricLine line) { line.positionRevision++; }
    public static void resetEmphasis(LyricLine line) { line.emphasisRevision++; }
    public static void resetSeek(LyricLine line) { line.seekRevision++; }

    public static class Row {
        private long positionRevision, emphasisRevision, seekRevision;
        private WeakHashMap<LyricLine.Word, Word> words;
        public boolean shouldUpdatePosition;
        public double scrollWidth, offsetX, targetOffsetX;
        public float lineAlpha = .4f;
        public double offsetY = Double.MIN_VALUE;

        public Word word(LyricLine.Word word) {
            if (words == null) words = new WeakHashMap<>();
            return words.computeIfAbsent(word, Word::new);
        }

        final void refresh(LyricLine line) {
            if (positionRevision != line.positionRevision) {
                positionRevision = line.positionRevision;
                shouldUpdatePosition = false;
            }
            if (emphasisRevision != line.emphasisRevision) {
                emphasisRevision = line.emphasisRevision;
                clearEmphasis();
            }
            if (seekRevision != line.seekRevision) {
                seekRevision = line.seekRevision;
                scrollWidth = offsetX = targetOffsetX = 0;
                offsetY = Double.MIN_VALUE;
                lineAlpha = .4f;
                if (words != null) for (Word word : words.values()) {
                    word.alpha = 0;
                    word.progress = 0;
                }
            }
        }

        public void clearEmphasis() {
            if (words != null) for (Word word : words.values()) Arrays.fill(word.emphasizes, 0);
        }
    }

    public static final class Word {
        public final double[] emphasizes;
        public float alpha;
        public double progress;

        private Word(LyricLine.Word word) { emphasizes = new double[word.word.length()]; }
    }
}

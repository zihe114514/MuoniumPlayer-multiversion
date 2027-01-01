package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.lyrics.LyricLine;
import com.muoniumplayer.core.lyrics.LyricLine.Word;
import com.muoniumplayer.core.lyrics.LyricViewState;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;

/** One panel's metrics. Font references are borrowed, never closed here. */
final class LyricLineMetrics extends LyricViewState.Row {
    double height;
    double posY;
    float alpha = .4f;
    float hoveringAlpha;

    private boolean heightComputed = false;
    /** Width used for the last successful height calculation; line wrapping is width-dependent. */
    private double heightComputedWidth = Double.NaN;
    private CFontRenderer heightFont, heightTranslationFont;
    private long heightFontRevision, heightTranslationFontRevision;
    private String heightText, heightTranslation;
    private int heightWordCount;
    private long measuredRevision = -1;

    private final WrappedRows[] wrappedRows = new WrappedRows[4];
    private int nextWrappedRow;

    private static final class WrappedRows {
        final CFontRenderer font;
        final long fontRevision;
        final String text;
        final double width;
        final String[] rows;
        WrappedRows(CFontRenderer font, String text, double width) {
            this.font = font;
            this.fontRevision = font.metricsRevision();
            this.text = text;
            this.width = width;
            this.rows = font.fitWidth(text, width);
        }
    }

    /** Borrowed immutable rows; four slots bound memory for lyric/translation/romanization layouts. */
    String[] wrappedRows(CFontRenderer font, String text, double width) {
        for (WrappedRows entry : wrappedRows) {
            if (entry != null && entry.font == font && entry.fontRevision == font.metricsRevision()
                    && Math.abs(entry.width - width) < 0.5 && entry.text.equals(text)) return entry.rows;
        }
        WrappedRows entry = new WrappedRows(font, text, width);
        wrappedRows[nextWrappedRow] = entry;
        nextWrappedRow = (nextWrappedRow + 1) % wrappedRows.length;
        return entry.rows;
    }

    void computeHeight(LyricLine line, double width) {
        var words = line.words;
        String lyric = line.lyric;
        String translationText = line.translationText;

        CFontRenderer fr = FontManager.pf65bold;
        CFontRenderer frTranslation = FontManager.pf34bold;
        if (heightComputed && measuredRevision == line.layoutRevision() && Math.abs(heightComputedWidth - width) < 0.5
                && heightFont == fr && heightTranslationFont == frTranslation
                && heightFontRevision == fr.metricsRevision()
                && heightTranslationFontRevision == frTranslation.metricsRevision()
                && java.util.Objects.equals(heightText, lyric)
                && java.util.Objects.equals(heightTranslation, translationText)
                && heightWordCount == words.size()) return;

        boolean canSetComputed = true;

        if (!words.isEmpty()) {
            double height = fr.getHeight();

            double w = 0;
            for (Word word : words) {

                if (!fr.areGlyphsLoaded(word.word)) {
                    canSetComputed = false;
                }

                double wordWidth = fr.getStringWidthD(word.word);

                if (w + wordWidth > width) {
                    w = wordWidth;
                    height += fr.getHeight() * .85 + 4;
                } else {
                    w += wordWidth;
                }

            }

            this.height = height;
        } else {

            if (!fr.areGlyphsLoaded(lyric)) {
                canSetComputed = false;
            }

            int length = wrappedRows(fr, lyric, width).length;
            this.height = length * fr.getHeight() * .85 + length * 4;
        }

        if (translationText != null) {
            if (!fr.areGlyphsLoaded(translationText)) {
                canSetComputed = false;
            }

            String[] strings = wrappedRows(frTranslation, translationText, width);
            height += frTranslation.getHeight() * strings.length + 4 * (strings.length - 1) + 8;
        }

        measuredRevision = line.layoutRevision();
        heightComputed = canSetComputed;
        heightComputedWidth = canSetComputed ? width : Double.NaN;
        heightFont = fr;
        heightTranslationFont = frTranslation;
        heightFontRevision = fr.metricsRevision();
        heightTranslationFontRevision = frTranslation.metricsRevision();
        heightText = lyric;
        heightTranslation = translationText;
        heightWordCount = words.size();
    }

}

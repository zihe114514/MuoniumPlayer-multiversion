package com.muoniumplayer.core.widget.impl;

import java.util.function.ToDoubleFunction;

/**
 * Layout-owned code point slices. The full prefix includes kerning, so summing isolated
 * character widths would move the sweep. Never retain the renderer or the prefix strings.
 */
final class LyricWordRun {
    final String[] glyphs;
    final double[] offsets;

    LyricWordRun(String text, ToDoubleFunction<String> widthOf) {
        int n = text.codePointCount(0, text.length());
        glyphs = new String[n];
        offsets = new double[n + 1];
        int from = 0;
        for (int i = 0; i < n; i++) {
            int end = text.offsetByCodePoints(from, 1);
            glyphs[i] = text.substring(from, end);
            offsets[i + 1] = widthOf.applyAsDouble(text.substring(0, end));
            from = end;
        }
    }

    double width(int index) {
        return offsets[index + 1] - offsets[index];
    }
}

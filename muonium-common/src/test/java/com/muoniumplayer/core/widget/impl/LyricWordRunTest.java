package com.muoniumplayer.core.widget.impl;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToDoubleFunction;

import static org.junit.jupiter.api.Assertions.*;

class LyricWordRunTest {
    private static double width(String s) {
        return 10 * s.codePointCount(0, s.length()) - (s.contains("AV") ? 2 : 0);
    }

    @Test void prefixWidthsPreserveKerningAndSurrogatePairs() {
        LyricWordRun run = new LyricWordRun("AV🎵字", LyricWordRunTest::width);
        assertArrayEquals(new String[]{"A", "V", "🎵", "字"}, run.glyphs);
        assertArrayEquals(new double[]{0, 10, 18, 28, 38}, run.offsets);
        assertEquals(8, run.width(1));
    }

    @Test void emphasisDoesNotRebuildRunsAndRowsOwnTheirMeasurements() {
        AtomicInteger calls = new AtomicInteger();
        ToDoubleFunction<String> metric = s -> { calls.incrementAndGet(); return width(s); };
        var row = new BlossomLayout.Row(new float[]{18, 20}, false, 60, 20, 13);
        var first = row.emphasis(true, "AV", metric);
        var last = row.emphasis(false, "Go", metric);
        for (int i = 0; i < 600; i++) {
            assertSame(first, row.emphasis(true, "AV", metric));
            assertSame(last, row.emphasis(false, "Go", metric));
        }
        assertEquals(4, calls.get());
        var replacement = new BlossomLayout.Row(new float[]{20, 20}, false, 60, 20, 13);
        assertNotSame(first, replacement.emphasis(true, "AV", metric));
    }

    @Test void wrappedSweepUsesOriginalWordProgressAcrossKerningAndEmojiBoundaries() {
        var line = new LyricLine(0, "AV🎵字");
        line.words.add(new LyricLine.Word(line.getLyric(), 0, 1000));
        var layout = KaraokeLayoutBuilder.build(LyricWordRunTest::width, line, 10);
        assertArrayEquals(new String[]{"A", "V", "🎵", "字"}, layout.primaryLines);
        var third = layout.segments.get(2);
        assertEquals(2, third.characterOffset);
        assertEquals(4, third.totalCharacterCount);
        assertEquals(0, third.front(0));
        assertEquals(1, third.front(.5)); // 38 × .5 - 18, not 38 × .5 - 20
        assertEquals(10, third.front(1));
        assertEquals(10, layout.lineAdvance(2));
        assertEquals(3, layout.segments.get(3).characterOffset);
    }
}

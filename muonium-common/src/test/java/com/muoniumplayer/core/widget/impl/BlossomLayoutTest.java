package com.muoniumplayer.core.widget.impl;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.Test;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BlossomLayoutTest {
    private static LyricLine line(long start, long duration) {
        LyricLine line = new LyricLine(start, "abc");
        line.duration = duration;
        return line;
    }

    @Test void firstUnfinishedRowMatchesLinearScanAcrossOverlapsGapsAndSeeks() {
        Random random = new Random(17);
        List<LyricLine> lyrics = new ArrayList<>();
        for (int i = 0; i < 120; i++) lyrics.add(line((i / 2) * 1000L, random.nextInt(2750) - 150));
        BlossomLayout layout = new BlossomLayout(lyrics, 120, l -> fail("timing must not measure any text"));
        for (int i = 0; i < 3000; i++) {
            long pos = i < lyrics.size() ? BlossomLayout.endMs(lyrics.get(i)) : random.nextInt(70000) - 1000;
            int expected = 0;
            while (expected < lyrics.size() - 1 && pos >= BlossomLayout.endMs(lyrics.get(expected))) expected++;
            assertEquals(expected, layout.activeIndex(pos), "position=" + pos);
        }
    }

    @Test void hotFramesDoNotWalkTheSongOrMeasureRowsAgain() {
        class CountedSong extends AbstractList<LyricLine> {
            int reads;
            public int size() { return 500; }
            public LyricLine get(int i) { reads++; return line(i * 100L, 100); }
        }
        CountedSong lyrics = new CountedSong();
        BlossomLayout layout = new BlossomLayout(lyrics, 100, l -> new BlossomLayout.Row(new String[]{"abc"}, 20, 10));
        assertTrue(layout.prepareList());
        lyrics.reads = 0;
        for (int frame = 0; frame < 600; frame++) {
            assertFalse(layout.prepareList());
            int active = layout.activeIndex(frame * 16L);
            assertEquals(70 + 20 * active, layout.top(active));
            assertEquals(10, layout.row(active).mainCenter);
        }
        assertEquals(0, lyrics.reads);
    }

    @Test void provisionalZeroWidthRetriesOnlyItsOwnRowAndMovesFollowingRows() {
        List<LyricLine> lyrics = List.of(line(0, 100), line(100, 100), line(200, 100));
        int[] calls = new int[3];
        BlossomLayout layout = new BlossomLayout(lyrics, 100, line -> {
            int index = (int) (line.timestamp / 100);
            boolean pending = ++calls[index] == 1 && index == 1;
            return new BlossomLayout.Row(new float[]{6, 4, pending ? 0 : 8}, pending, 10, 20, 12);
        });
        assertTrue(layout.prepareList());
        assertEquals(20, layout.row(1).height);
        assertEquals(122, layout.top(2));
        assertTrue(layout.prepareList());
        assertEquals(134, layout.top(2));
        assertArrayEquals(new int[]{0, 2, 3}, layout.row(1).rowStart);
        assertArrayEquals(new double[]{10, 8}, layout.row(1).rowWidths);
        assertFalse(layout.prepareList());
        assertArrayEquals(new int[]{1, 2, 1}, calls);
    }

    @Test void singleLineModeOnlyShapesRequestedRowsAndKeepsOversizedWordsIntact() {
        List<LyricLine> lyrics = List.of(line(0, 100), line(100, 100));
        BlossomLayout layout = new BlossomLayout(lyrics, 100, line -> {
            assertSame(lyrics.get(1), line);
            return new BlossomLayout.Row(new float[]{30, 5, 5}, false, 10, 20, 12);
        });
        BlossomLayout.Row row = layout.singleRow(1);
        assertSame(row, layout.singleRow(1));
        assertArrayEquals(new int[]{0, 1, 3}, row.rowStart);
        assertArrayEquals(new double[]{30, 10}, row.rowWidths);
        assertEquals(16, row.mainCenter);
    }
}

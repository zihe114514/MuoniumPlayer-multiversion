package com.muoniumplayer.core.ncm.music.lyrics;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import java.util.List;
import java.util.ArrayList;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertEquals;

class LyricCursorTest {
    @Test
    void secondaryLanguagesAreRecomputedForEachTimeline() {
        var row = new LyricLine(0L, "row");
        row.translationText = "  ";
        row.romanizationText = "pinyin";
        var raw = new JsonObject();
        var translation = new JsonObject();
        translation.addProperty("lyric", "译文");
        raw.add("ytlrc", translation);
        var both = LyricTimelineSupport.prepare(raw, List.of(row));
        assertTrue(both.translated);
        assertTrue(both.romanized);
        assertFalse(LyricTimelineSupport.prepare(List.of(row)).translated);
        var empty = LyricTimelineSupport.prepare(null, null);
        assertFalse(empty.translated);
        assertFalse(empty.romanized);
        assertEquals(1, empty.lines.size());
    }

    @Test
    void adjacentUsesTheCurrentTimelineAndFallsForwardAtTheStart() {
        var first = new LyricLine(0L, "first");
        var last = new LyricLine(100L, "last");
        var timeline = LyricTimelineSupport.prepare(List.of(first, last));
        assertSame(last, timeline.adjacent(first, true));
        assertSame(first, timeline.adjacent(last, true));
        assertNull(timeline.adjacent(last, false));
        assertNull(timeline.adjacent(null, true));
        assertNull(timeline.adjacent(new LyricLine(99L, "stale"), true));
    }

    @Test
    void matchesLinearScanAcrossSeeksDuetsGapsAndUnsortedPlainLines() {
        Random random = new Random(1214);
        for (boolean timed : new boolean[]{false, true}) {
            List<LyricLine> raw = new ArrayList<>();
            for (long start : new long[]{0, 1000, 1000, 500, 2200, 8000, 9000}) {
                var line = new LyricLine(start, "row");
                line.duration = 500;
                if (timed) line.words.add(new LyricLine.Word("row", start, 500));
                raw.add(line);
            }
            var timeline = LyricTimelineSupport.prepare(raw);
            for (int i = 0; i < 24000; i++) {
                double position = i < 12000 ? i - 500 : random.nextDouble() * 12000 - 500;
                var lines = timeline.lines;
                int future = 0;
                while (future < lines.size() && lines.get(future).timestamp <= position) future++;
                int expected = Math.max(0, future - 1);
                if (timed && future > 0 && future < lines.size() && !lines.get(future).isBreakLine
                        && lines.get(future).timestamp - position <= 300
                        && !lines.get(expected).words.isEmpty() && lines.get(expected).duration >= 300) {
                    expected = future;
                }
                var actual = timeline.find(position);
                assertSame(lines.get(expected), actual);
                assertEquals(expected, timeline.indexOf(actual));
            }
        }
    }
}

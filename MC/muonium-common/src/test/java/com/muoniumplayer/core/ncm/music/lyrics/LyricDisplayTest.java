package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.lyrics.LyricViewState;
import com.muoniumplayer.core.lyrics.LyricLine;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LyricDisplayTest {
    private final LyricViewState<LyricViewState.Row> view = new LyricViewState<>(LyricViewState.Row::new);

    @Test
    void romanizationFallsBackOnlyWhenTranslationIsAvailable() {
        LyricLine line = new LyricLine(0, "main");
        line.translationText = "translated";
        line.romanizationText = "roman";
        assertEquals("roman", LyricDisplay.secondary(line, true, true, true));
        assertEquals("translated", LyricDisplay.secondary(line, true, true, false));
        assertEquals("", LyricDisplay.secondary(line, false, true, false));
        line.romanizationText = " ";
        assertEquals("translated", LyricDisplay.secondary(line, true, true, true));
        assertEquals(" ", LyricDisplay.secondary(line, false, true, true));
        line.romanizationText = null;
        assertEquals("", LyricDisplay.secondary(line, false, true, true));
    }

    @Test
    void twoViewsConsumeSeekIndependentlyAndKeepGeometry() {
        var hud = new LyricViewState<>(LyricViewState.Row::new);
        var line = new LyricLine(100, "歌");
        var word = new LyricLine.Word("歌", 100, 300);
        line.words.add(word);
        var first = view.row(line);
        var second = hud.row(line);
        assertNotSame(first, second);
        first.offsetY = 12;
        second.offsetY = 84;
        first.word(word).emphasizes[0] = 9;
        assertEquals(0, second.word(word).emphasizes[0]);
        long revision = line.layoutRevision();
        LyricDisplay.resetForSeek(List.of(line), true);
        assertEquals(12, first.offsetY);
        assertEquals(Double.MIN_VALUE, hud.row(line).offsetY);
        assertEquals(9, first.word(word).emphasizes[0]);
        assertEquals(0, view.row(line).word(word).emphasizes[0]);
        assertEquals(revision, line.layoutRevision());
        assertSame(first, view.row(line));
        view.clear();
        assertNotSame(first, view.row(line));
        assertSame(second, hud.row(line));
    }

    @Test
    void playbackSeekClearsMotionAndHighlightsTogether() {
        var line = new LyricLine(0, "abc");
        var word = new LyricLine.Word("abc", 0, 200);
        line.words.add(word);
        var row = view.row(line);
        var state = row.word(word);
        state.progress = state.emphasizes[0] = state.alpha = 1;
        row.shouldUpdatePosition = true;
        LyricDisplay.resetForSeek(List.of(line), true);
        assertFalse(view.row(line).shouldUpdatePosition);
        assertEquals(0, view.row(line).word(word).emphasizes[0]);
        assertEquals(0, view.row(line).word(word).progress);
        assertEquals(0, view.row(line).word(word).alpha);
    }

    @Test
    void seekAndLayoutResetRetainSeparateResponsibilities() {
        LyricLine line = new LyricLine(0, "abc");
        var word = new LyricLine.Word("abc", 0, 200);
        line.words.add(word);
        var row = view.row(line);
        var state = row.word(word);
        row.shouldUpdatePosition = true;
        row.offsetX = row.targetOffsetX = row.scrollWidth = row.offsetY = 42;
        row.lineAlpha = 1;
        state.alpha = 1;
        state.progress = state.emphasizes[0] = 1;
        var lines = List.of(line);
        LyricDisplay.resetForSeek(lines);
        assertEquals(0, view.row(line).scrollWidth);
        assertEquals(0, view.row(line).offsetX);
        assertEquals(0, view.row(line).targetOffsetX);
        assertEquals(Double.MIN_VALUE, view.row(line).offsetY);
        assertEquals(.4f, view.row(line).lineAlpha);
        assertEquals(0, view.row(line).word(word).alpha);
        assertEquals(0, view.row(line).word(word).progress);
        assertEquals(1, view.row(line).word(word).emphasizes[0]);
        assertTrue(view.row(line).shouldUpdatePosition);
        LyricDisplay.resetPositions(lines);
        assertFalse(view.row(line).shouldUpdatePosition);
        assertEquals(1, view.row(line).word(word).emphasizes[0]);
        LyricDisplay.resetStatus(lines);
        assertEquals(0, view.row(line).word(word).emphasizes[0]);
    }
}

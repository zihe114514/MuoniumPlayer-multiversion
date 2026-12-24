package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LyricDisplayTest {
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
    void playbackSeekClearsMotionAndHighlightsTogether() {
        var line = new LyricLine(0, "abc");
        var word = new LyricLine.Word("abc", 0, 200);
        line.words.add(word);
        word.progress = word.emphasizes[0] = word.alpha = 1;
        line.shouldUpdatePosition = true;
        LyricDisplay.resetForSeek(List.of(line), true);
        assertFalse(line.shouldUpdatePosition);
        assertEquals(0, word.emphasizes[0]);
        assertEquals(0, word.progress);
        assertEquals(0, word.alpha);
    }

    @Test
    void seekAndLayoutResetRetainSeparateResponsibilities() {
        LyricLine line = new LyricLine(0, "abc");
        var word = new LyricLine.Word("abc", 0, 200);
        line.words.add(word);
        line.shouldUpdatePosition = true;
        line.offsetX = line.targetOffsetX = line.scrollWidth = line.offsetY = 42;
        line.lineAlpha = 1;
        word.alpha = 1;
        word.progress = word.emphasizes[0] = 1;
        var lines = List.of(line);
        LyricDisplay.resetForSeek(lines);
        assertEquals(0, line.scrollWidth);
        assertEquals(0, line.offsetX);
        assertEquals(0, line.targetOffsetX);
        assertEquals(Double.MIN_VALUE, line.offsetY);
        assertEquals(.4f, line.lineAlpha);
        assertEquals(0, word.alpha);
        assertEquals(0, word.progress);
        assertEquals(1, word.emphasizes[0]);
        assertTrue(line.shouldUpdatePosition);
        LyricDisplay.resetPositions(lines);
        assertFalse(line.shouldUpdatePosition);
        assertEquals(1, word.emphasizes[0]);
        LyricDisplay.resetStatus(lines);
        assertEquals(0, word.emphasizes[0]);
    }
}

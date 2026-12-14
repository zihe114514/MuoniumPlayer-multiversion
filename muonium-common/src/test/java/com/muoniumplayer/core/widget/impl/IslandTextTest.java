package com.muoniumplayer.core.widget.impl;

import com.muoniumplayer.api.enums.EnumChatColor;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IslandTextTest {
    @Test
    void reusesOnlyUnchangedHighlightAndHandlesReverseSeek() {
        var text = new MusicLyricsWidget.IslandText();
        var line = new LyricLine(0, "abc");
        line.words.add(new LyricLine.Word("ab", 0, 1000));
        line.words.add(new LyricLine.Word("c", 1000, 1000));
        String first = text.format(line, 0, false);
        assertSame(first, text.format(line, 499, false));
        assertEquals(EnumChatColor.WHITE + "a" + EnumChatColor.GRAY + "bc", text.format(line, 500, false));
        assertEquals(EnumChatColor.WHITE + "abc" + EnumChatColor.GRAY, text.format(line, 1001, false));
        assertEquals(first, text.format(line, 0, false));
        assertEquals(EnumChatColor.WHITE + "abc", text.format(line, 0, true));
        assertEquals(EnumChatColor.WHITE + "new", text.format(new LyricLine(0, "new"), 0, true));
    }
}

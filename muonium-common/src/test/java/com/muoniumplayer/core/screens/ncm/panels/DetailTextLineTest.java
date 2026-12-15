package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DetailTextLineTest {
    @Test void multilineContentCannotOccupyStatsLine() {
        assertEquals("歌单 第一章 第二章 尾声", DetailTextLine.singleLine(" 歌单\r\n 第一章\t第二章\u2028尾声\n"));
        assertEquals("", DetailTextLine.singleLine(null));
    }

    @Test void scrollingWaitsForIntentAndStopsAtEnd() {
        assertEquals(0, DetailTextLine.offset(100, 550));
        assertEquals(0, DetailTextLine.offset(-1, 1000));
        double previous = 0;
        for (int ms = 550; ms <= 5000; ms += 10) {
            double next = DetailTextLine.offset(100, ms);
            assertTrue(next >= previous && next - previous <= .301);
            previous = next;
        }
        assertEquals(100, previous);
    }
}

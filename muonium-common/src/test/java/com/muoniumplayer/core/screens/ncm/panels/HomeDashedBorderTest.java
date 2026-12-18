package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HomeDashedBorderTest {
    @Test
    void preservesOppositePairsTruncatesLastDashAndReusesStorage() {
        HomeSections.DashedBorder border = new HomeSections.DashedBorder();
        float[] lines = border.geometry(5, 6, 10, 5, 1);
        assertEquals(24, lines.length);
        assertEquals(6f, lines[0]);
        assertEquals(6.3f, lines[1]);
        assertEquals(10.7f, lines[5]);
        assertEquals(14f, lines[10]);
        assertEquals(10f, lines[19]);
        assertSame(lines, border.geometry(5, 6, 10, 5, 1));
        assertSame(lines, border.geometry(5, 8, 10, 5, 1));
        assertEquals(8.3f, lines[1]);
        assertEquals(0, border.geometry(0, 0, 2, 2, 1).length);
    }
}

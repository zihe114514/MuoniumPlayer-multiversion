package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AnnouncementParagraphsTest {
    @Test
    void spacingDoesNotConsumeOneOfTheThreePreviewLines() {
        var body = AnnouncementParagraphs.layout("甲\r\n\r\n乙\n\n\n丙\n丁",
                (line, heading) -> new String[]{line});
        assertArrayEquals(new String[]{"甲", "乙", "丙", "丁"}, body.lines());
        assertEquals(0, body.height(0));
        assertEquals(95, body.height(3));
        assertEquals(120, body.height(4));
        assertEquals(0, body.firstLine(-10));
        assertEquals(0, body.firstLine(34.9));
        assertEquals(1, body.firstLine(35));
        assertEquals(3, body.firstLine(119.9));
    }

    @Test
    void onlyListHeadingsUseTheStrongFaceIncludingTheirContinuationLines() {
        var body = AnnouncementParagraphs.layout("简介\n\n章节\n\n- 第一项\n- 第二项\n\n结尾",
                (line, heading) -> heading ? new String[]{"章", "节"} : new String[]{line});
        assertArrayEquals(new String[]{"简介", "章", "节", "- 第一项", "- 第二项", "结尾"}, body.lines());
        assertFalse(body.heading(0));
        assertTrue(body.heading(1));
        assertTrue(body.heading(2));
        assertFalse(body.heading(3));
        assertEquals(43, body.top(1));
        assertEquals(103, body.top(3));
    }

    @Test
    void longArticleCanLocateAnyLineWithoutTruncation() {
        var body = AnnouncementParagraphs.layout("正文\n\n".repeat(2000), (line, heading) -> new String[]{line});
        assertEquals(2000, body.lines().length);
        for (int i = 0; i < 2000; i++) {
            assertEquals(i, body.firstLine(body.top(i) + 12.5));
        }
    }
}

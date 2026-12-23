package com.muoniumplayer.core.input;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TextInputCaretTest {
    @Test
    void transformsScrolledCaretAndRoundsOutwardAtFractionalScale() {
        TextInputFocus.beginFrame();
        float[] matrix = { 2.5f, 0, 31, 0, 2.5f, -7, 0, 0, 1 };
        TextInputFocus.reportCaret(matrix, 120 - 40, 20, 33);
        var caret = TextInputFocus.endFrame();
        assertEquals(new TextInputFocus.Caret(231, 43, 75.5), caret);
        assertEquals(new TextInputFocus.Caret(77, 14, 26), caret.toGui(3));
        assertEquals(new TextInputFocus.Caret(116, 21, 38), caret.toGui(2));
    }

    @Test
    void topmostFieldWinsAndClosedScreensLeaveNoPendingCaret() {
        float[] identity = { 1, 0, 0, 0, 1, 0, 0, 0, 1 };
        TextInputFocus.beginFrame();
        TextInputFocus.reportCaret(identity, 5, 10, 20);
        TextInputFocus.reportCaret(identity, 70, 15, 33);
        TextInputFocus.reportCaret(identity, 10, 20, 20);
        assertEquals(new TextInputFocus.Caret(70, 15, 33), TextInputFocus.endFrame());
        assertFalse(TextInputFocus.collectingCaret());
        TextInputFocus.beginFrame();
        assertNull(TextInputFocus.endFrame());
    }
}

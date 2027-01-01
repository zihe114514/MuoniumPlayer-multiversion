package com.muoniumplayer.core.rendering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TranscodeProgressTest {
    @Test
    void onlyCurrentChannelCanAdvanceOrComplete() {
        var state = TranscodeProgress.start("second", 10).advance("second", .5, 20);
        assertSame(state, state.advance("first", 1, 30));
        assertSame(state, state.end("first", true));
        assertSame(state, state.advance("second", Double.NaN, 40));
        assertEquals(0, state.progressFor("first"));
        assertEquals(20, state.advance("second", .25, 50).advancedAt());
        assertEquals(20, state.advance("second", .5, 60).advancedAt());
        var done = state.end("second", true);
        assertFalse(done.running());
        assertEquals(1, done.progressFor("second"));
        assertEquals(0, done.advancedAt());
        assertSame(done, done.advance("second", .1, 90));
    }

    @Test
    void progressIsClampedAndCancellationRemovesTheFill() {
        var start = TranscodeProgress.start("job", 10);
        assertEquals(0, start.advance("job", -1, 20).progress());
        var full = start.advance("job", 2, 30);
        assertEquals(1, full.progress());
        assertEquals(30, full.advancedAt());
        assertEquals(0, full.end("job", false).progressFor("job"));
    }
}

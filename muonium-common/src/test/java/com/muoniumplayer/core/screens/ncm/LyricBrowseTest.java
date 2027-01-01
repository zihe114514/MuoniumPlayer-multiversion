package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.lyrics.LyricLine;
import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LyricBrowseTest {
    @Test void prewarmCannotMoveAnotherPageAndReversalStartsFromVisiblePosition() {
        var visible = new LyricBrowse();
        var prewarm = new LyricBrowse();
        visible.wheel(120, 24, 300, 0);
        assertEquals(24, visible.target(1));
        assertFalse(prewarm.manual());
        visible.wheel(-120, 24, 300, 10);
        assertEquals(-24, visible.target(3_000_000_009L));
        assertEquals(0, visible.target(3_000_000_010L));
        visible.wheel(120, 24, 300, 4_000_000_000L);
        visible.reset();
        assertFalse(visible.manual());
        assertEquals(0, visible.offset());
    }

    @Test void directScrubCancelsAnInFlightClockSpringOnTheSameFrame() {
        var motion = new LyricScrollMotion();
        var lines = java.util.List.of(new LyricLine(0, "a"), new LyricLine(10000, "b"));
        double[] top = {0, 100};
        motion.apply(lines, top, 20, 0, 0, false, false);
        motion.apply(lines, top, -80, 1, 10000, false, false);
        motion.snapToPlayhead();
        motion.apply(lines, top, 45, 0, 0, false, true);
        assertEquals(45, motion.layout.row(lines.get(0)).posY);
        assertEquals(145, motion.layout.row(lines.get(1)).posY);
    }

    @Test void pausedClockAndDragPreviewUseSeparateInputs() {
        var paused = new PlaybackSnapshot(1, 1, 100, 2000, false, null, null);
        assertEquals(0, LyricTimeline.position(paused, false, false, .8));
        assertEquals(100, LyricTimeline.position(paused, true, false, .8));
        assertEquals(1600, LyricTimeline.position(paused, true, true, .8));
        assertEquals(550, LyricTimeline.fadeInStart(1000));
        assertEquals(0f, LyricTimeline.active(1000, 2000, 550));
        assertEquals(1f, LyricTimeline.active(1000, 2000, 1500));
        assertEquals(0f, LyricTimeline.active(1000, 2000, 2450));
    }
}

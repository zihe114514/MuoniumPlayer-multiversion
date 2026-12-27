package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import com.muoniumplayer.core.ncm.music.PlaybackPresentation;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlaybackBarFrameTest {
    private final Music song = new Music("song", "song", "", 2L, List.of(), List.of(),
            new Album(1L, "album", "", List.of()), 180_000L, 0L, 0L, List.of());
    private final PlaybackPresentation visible = new PlaybackPresentation(song, null, 0);
    private final PlaybackSnapshot clock = new PlaybackSnapshot(7, 2, 1000, 180000, false, null, song);

    @Test void preparingAndMismatchedTracksNeverDisplayTheOutgoingClock() {
        for (var selection : List.of(new PlaybackPresentation(song, song, 1),
                new PlaybackPresentation(null, null, 0))) {
            var frame = PlaybackBarFrame.from(selection, clock, true, false, false, true);
            assertEquals(0, frame.positionMs());
            assertEquals(0, frame.durationMs());
            assertFalse(frame.seekable());
        }
    }

    @Test void restoredProgressAndLiveTimeAreVisibleWithoutSeeking() {
        var restored = PlaybackBarFrame.from(visible, clock, false, false, false, false);
        assertEquals(1000, restored.positionMs());
        assertEquals(180000, restored.durationMs());
        assertFalse(restored.seekable());
        var live = PlaybackBarFrame.from(visible, clock, true, true, false, true);
        assertTrue(live.live());
        assertFalse(live.seekable());
    }

    @Test void releaseUsesLatestCoordinateAndStaysInsideTheTrack() {
        var frame = PlaybackBarFrame.from(visible, clock, true, false, false, true);
        assertEquals(.2, frame.fractionAt(20, 100));
        assertEquals(.9, frame.fractionAt(90, 100));
        assertEquals(0, frame.fractionAt(-3, 100));
        assertEquals(1, frame.fractionAt(102, 100));
        assertEquals(0, frame.fractionAt(50, 0));
    }

    @Test void sameTrackNewSessionAndMirrorChangesCancelTheDrag() {
        var press = PlaybackBarFrame.from(visible, clock, true, false, false, false);
        assertTrue(press.continues(press));
        assertSame(clock, press.expectedSession());
        var next = new PlaybackSnapshot(8, 2, 0, 180000, true, null, song);
        assertFalse(PlaybackBarFrame.from(visible, next, true, false, false, true).continues(press));
        var mirror = PlaybackBarFrame.from(visible, clock, true, false, true, true);
        assertFalse(mirror.continues(press));
        assertNull(mirror.expectedSession());
    }
}

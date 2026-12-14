package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackControlsTest {
    @Test void invalidValuesNeverReachTransport() {
        assertFalse(CloudMusic.seekByMillis(Float.NaN));
        assertFalse(CloudMusic.seekToMillis(Float.POSITIVE_INFINITY));
        assertEquals(.1f, PlaybackControls.clampVolume(Float.NaN));
        assertEquals(0, PlaybackControls.clampVolume(-1));
        assertEquals(1, PlaybackControls.clampVolume(7));
    }

    @Test void invalidatedSameIdSessionCannotAcceptUserCommands() {
        Music music = new Music("probe", "probe", "", 1L, List.of(), List.of(),
                new Album(1L, "album", "", List.of()), 125000L, 0L, 0L, List.of());
        PlaybackSession previous = CloudMusic.currentSession;
        Music current = CloudMusic.currentlyPlaying;
        try {
            PlaybackSession inactive = new PlaybackSession(CloudMusic.generation.get(), music.getStableKey(), music.getId());
            CloudMusic.currentlyPlaying = music;
            CloudMusic.currentSession = inactive;
            inactive.invalidate();
            var stale = new CloudMusic.PlaybackSnapshot(inactive.sessionId, music.getId(), 0, 125000, true, null, music);
            assertFalse(CloudMusic.seekToMillis(200, stale));
            assertEquals(CloudMusic.PlayPauseResult.UNAVAILABLE, CloudMusic.togglePlayPause(stale));
        } finally {
            CloudMusic.currentSession = previous;
            CloudMusic.currentlyPlaying = current;
        }
    }
}

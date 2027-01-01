package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.lyrics.LyricViewState;
import org.junit.jupiter.api.Test;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.lyrics.LyricLine;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackControlsTest {
    private final LyricViewState<LyricViewState.Row> view = new LyricViewState<>(LyricViewState.Row::new);

    @Test void seekAtRightEdgeAlwaysMapsToAPlayableFrame() {
        for (int rate : new int[]{44100, 48000, 96000, 192000}) {
            for (int frames : new int[]{rate - 1, rate, 1800 * rate, Integer.MAX_VALUE}) {
                float duration = Math.round((float) frames / rate * 1000);
                float seconds = AudioPlayer.seekSeconds(duration, duration, frames, rate);
                int frame = Math.round(seconds * rate);
                assertTrue(frame >= 0 && frame < frames);
                assertTrue(frames - frame < 512);
            }
        }
        assertEquals(.25f, AudioPlayer.seekSeconds(250, 1000, 48000, 48000));
        assertEquals(0f, AudioPlayer.seekSeconds(-1, 1000, 48000, 48000));
    }

    @Test void invalidValuesNeverReachTransport() {
        assertFalse(CloudMusic.seekByMillis(Float.NaN));
        assertFalse(CloudMusic.seekToMillis(Float.POSITIVE_INFINITY));
        assertEquals(.1f, PlaybackControls.clampVolume(Float.NaN));
        assertEquals(0, PlaybackControls.clampVolume(-1));
        assertEquals(1, PlaybackControls.clampVolume(7));
    }

    @Test void staleSeekCannotResetLyricsOfTheNextSession() {
        var previous = CloudMusic.currentSession;
        var current = new PlaybackSession(CloudMusic.generation.get(), "probe", 1);
        var replaced = new PlaybackSession(current.sessionId, "probe", 1);
        LyricLine line = new LyricLine(0, "test");
        view.row(line).scrollWidth = 32;
        view.row(line).shouldUpdatePosition = true;
        LyricLine previousLine = CloudMusic.currentLyric;
        CloudMusic.lyrics.add(line);
        try {
            CloudMusic.currentSession = current;
            PlaybackControls.LyricSeek oldSession, earlier, latest;
            synchronized (CloudMusic.PLAYER_STATE_LOCK) {
                oldSession = PlaybackControls.LyricSeek.capture(replaced, CloudMusic.player, 100);
            }
            oldSession.apply();
            assertEquals(32, view.row(line).scrollWidth);
            synchronized (CloudMusic.PLAYER_STATE_LOCK) {
                earlier = PlaybackControls.LyricSeek.capture(current, CloudMusic.player, 200);
                latest = PlaybackControls.LyricSeek.capture(current, CloudMusic.player, 300);
            }
            earlier.apply();
            assertTrue(view.row(line).shouldUpdatePosition);
            latest.apply();
            assertFalse(view.row(line).shouldUpdatePosition);
            assertEquals(0, view.row(line).scrollWidth);
            current.invalidate();
            view.row(line).scrollWidth = 32;
            latest.apply();
            assertEquals(32, view.row(line).scrollWidth);
        } finally {
            CloudMusic.currentSession = previous;
            CloudMusic.currentLyric = previousLine;
            CloudMusic.lyrics.remove(line);
        }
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

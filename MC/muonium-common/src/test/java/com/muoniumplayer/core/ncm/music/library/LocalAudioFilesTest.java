package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.music.TrackIds;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LocalAudioFilesTest {
    @Test void filenameRulesRemainIndependentOfTheIndexAndDecoder() {
        assertTrue(LocalAudioFiles.hasAudioExtension("第一首.live.FLAC"));
        assertEquals("第一首.live", LocalAudioFiles.stripExtension("第一首.live.FLAC"));
        assertTrue(LocalAudioFiles.hasAudioExtension("song.opus"));
        assertFalse(LocalAudioFiles.hasAudioExtension("song.mp3.part"));
        assertFalse(LocalAudioFiles.hasAudioExtension("song."));
        assertEquals(".hidden", LocalAudioFiles.stripExtension(".hidden"));
    }

    @Test void oldIdentitiesSurviveTheMoveToSharedTrackIds() {
        assertEquals(5472609002491880229L, TrackIds.stableLong(null));
        assertEquals(5262096077858894476L, TrackIds.stableLong("bilibili:BV1:2"));
        assertEquals(7892019362990431551L, TrackIds.stableLong("D:/测试/音轨.flac"));
    }
}

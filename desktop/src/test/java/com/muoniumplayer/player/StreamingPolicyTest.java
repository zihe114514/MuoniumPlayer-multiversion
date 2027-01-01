package com.muoniumplayer.player;

import org.junit.jupiter.api.Test;
import repackage.processing.sound.SoundFile;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class StreamingPolicyTest {
    @Test void sequentialContainersRemainBoundedToSupportedRecordingLengths() {
        for (String format : List.of("mp3", "wav", "flac", "ogg", "opus", "webm", "m4a", "mp4", "aac"))
            assertTrue(ProgressiveMusic.supports("http://127.0.0.1/fixture", format, 200_000), format);
        assertFalse(ProgressiveMusic.supports("file:///local", "mp3", 30_000));
        assertFalse(ProgressiveMusic.supports("https://example.invalid/live", "mp3", 0));
        assertFalse(ProgressiveMusic.supports("https://example.invalid/live", "mp3", 900_000));
        assertFalse(ProgressiveMusic.supports("https://example.invalid/live", null, 90_000));
        assertFalse(ProgressiveMusic.supports("https://example.invalid/live", "m3u8", 90_000));
    }

    @Test void fastStartNeedsVerifiedTimingAndSufficientHeadroom() {
        int frames = SoundFile.FAST_START_FRAMES;
        assertTrue(ProgressiveMusic.readyForStart(frames, 70_000_000L, 1f, true));
        assertFalse(ProgressiveMusic.readyForStart(frames, 70_000_000L, 1f, false));
        assertFalse(ProgressiveMusic.readyForStart(frames, 200_000_000L, 1f, true));
        assertFalse(ProgressiveMusic.readyForStart(frames, 70_000_000L, 1.5f, true));
        assertFalse(ProgressiveMusic.readyForStart(frames - 1, 70_000_000L, 1f, true));
        assertTrue(ProgressiveMusic.startupReserve(1_000_000_000L, 1f, 25_000) >= 48_000);
        assertTrue(ProgressiveMusic.startupReserve(1_000_000_000L, 2f, 25_000) >= 96_000);
    }

    @Test void inspectingMp4BoxesNeverConsumesThePrefixOrTrustsInvalidLengths() throws Exception {
        check(new byte[]{0, 0, 0, 1}, false);
        check(ByteBuffer.allocate(16).putInt(8).putInt(0x66747970).putInt(8).putInt(0x6d6f6f76).array(), true);
        check(ByteBuffer.allocate(16).putInt(8).putInt(0x6d646174).putInt(8).putInt(0x6d6f6f76).array(), false);
        check(ByteBuffer.allocate(24).putInt(1).putInt(0x66726565).putLong(16).putInt(8).putInt(0x6d6f6f76).array(), true);
        check(ByteBuffer.allocate(8).putInt(Integer.MAX_VALUE).putInt(0x66747970).array(), false);
        check(ByteBuffer.allocate(16).putInt(1).putInt(0x66747970).putLong(-1).array(), false);
        check(ByteBuffer.allocate(8).putInt(0).putInt(0x66726565).array(), false);
    }

    private static void check(byte[] bytes, boolean expected) throws Exception {
        var input = new BufferedInputStream(new ByteArrayInputStream(bytes), 8);
        assertEquals(expected, ProgressiveMusic.metadataFirst(input));
        assertArrayEquals(bytes, input.readAllBytes());
    }
}

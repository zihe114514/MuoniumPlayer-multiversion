package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class SmtcBinaryTest {
    @Test void unicodeAndTransportFlags() {
        var b = ByteBuffer.allocateDirect(2048).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(1);
        for (String s : new String[]{"播放器|Playing", "播放器", "曲名🎵", "artist", "album", "", ""}) put(b, s);
        b.putLong(7);
        put(b, "Playing");
        b.putLong(0).putLong(1234).putLong(30000).putFloat(1);
        put(b, "Track");
        b.putInt(0).putInt(33).putFloat(-1).putInt(0);
        ExternalSnapshot snapshot = ExternalMediaService.decode(b.flip());
        assertEquals("曲名🎵", snapshot.title());
        assertTrue(snapshot.canSeek());
        assertFalse(b.hasRemaining());
        assertFalse(ExternalMediaService.decode(b.clear().putInt(0).flip()).hasSession());
    }
    private static void put(ByteBuffer b, String value) {
        b.putInt(value.length()).put(value.getBytes(StandardCharsets.UTF_16LE));
    }
}

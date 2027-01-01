package com.muoniumplayer.core.music;

import java.nio.charset.StandardCharsets;

/** The existing 63-bit identifier for local paths and prefixed online metadata. */
public final class TrackIds {
    private TrackIds() {}

    public static long stableLong(String value) {
        byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
        long hash = 0xcbf29ce484222325L;
        for (byte b : bytes) {
            hash ^= b & 0xffL;
            hash *= 0x100000001b3L;
        }
        return hash & Long.MAX_VALUE;
    }
}

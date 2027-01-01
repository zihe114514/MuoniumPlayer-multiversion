package com.muoniumplayer.playback;

import java.util.function.LongSupplier;

/** 音频读数只在回调时变化。两次回调间有界外推，避免歌词逐帧跳动。 */
public final class PlaybackClock {
    private final LongSupplier nanos;
    private long sessionId, songId, anchorNanos;
    private long previousRaw = -1;
    private long output;
    private boolean wasPaused;

    public PlaybackClock(LongSupplier nanos) {
        this.nanos = nanos;
    }

    public synchronized long position(long session, long song, long raw, long duration, boolean paused, double windowMs) {
        long now = nanos.getAsLong();
        boolean reset = session != sessionId || song != songId || previousRaw < 0
                || raw < previousRaw - 200 || raw > previousRaw + 2000 || paused || wasPaused;
        if (reset || raw != previousRaw) anchorNanos = now;
        sessionId = session;
        songId = song;
        previousRaw = raw;
        wasPaused = paused;
        if (reset) {
            output = raw;
        } else {
            double elapsed = Math.max(0, now - anchorNanos) / 1_000_000.0;
            output = Math.max(output, Math.round(raw + Math.min(elapsed, windowMs)));
        }
        if (duration > 0) output = Math.min(output, duration);
        return output;
    }
}

package com.muoniumplayer.core.rendering;

/** One display slot. A seek can move the timestamp in either direction. */
final class MusicCardTimeLabel {
    private long second = -1;
    private String label;

    String at(long millis) {
        long next = Math.max(0L, millis) / 1000L;
        if (second != next) {
            second = next;
            label = MusicCapsuleCard.formatTime(millis);
        }
        return label;
    }
}

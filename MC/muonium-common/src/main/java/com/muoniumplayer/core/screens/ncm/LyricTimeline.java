package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.CloudMusic;

/** 选取本帧歌词时间，逐字时间戳与滚动弹簧仍分别推进。 */
final class LyricTimeline {
    private LyricTimeline() {}

    static double position(CloudMusic.PlaybackSnapshot snapshot, boolean hasClock, boolean dragging, double fraction) {
        if (!hasClock) return 0;
        return dragging ? fraction * snapshot.durationMs : snapshot.positionMs;
    }

    static long fadeInStart(long groupStartMs) {
        return groupStartMs - 600L + 150L;
    }

    static float active(long groupStartMs, long groupEndMs, double positionMs) {
        final long fadeInDuration = 600L;
        final long fadeOutDelay = 100L;
        final long fadeOutDuration = 350L;
        long fadeInStart = fadeInStart(groupStartMs);
        long fadeInEnd = fadeInStart + fadeInDuration;
        long fadeOutStart = groupEndMs + fadeOutDelay;
        long fadeOutEnd = fadeOutStart + fadeOutDuration;
        if (positionMs < fadeInStart || positionMs >= fadeOutEnd) return 0f;
        if (positionMs < fadeInEnd) {
            return smoothStep((positionMs - fadeInStart) / (double) fadeInDuration);
        }
        if (positionMs < fadeOutStart) return 1f;
        return 1f - smoothStep((positionMs - fadeOutStart) / (double) fadeOutDuration);
    }

    static float smoothStep(double value) {
        double progress = Math.max(0.0, Math.min(1.0, value));
        return (float) (progress * progress * (3.0 - 2.0 * progress));
    }
}

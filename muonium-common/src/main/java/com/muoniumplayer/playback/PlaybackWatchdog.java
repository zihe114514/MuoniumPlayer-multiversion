package com.muoniumplayer.playback;

import java.util.concurrent.Future;

/** The playback supervisor owns one probe interval per playback thread, never per device. */
public final class PlaybackWatchdog {
    private long lastProbeMillis;

    public boolean tryRecoveryProbe(long nowMillis) {
        if (nowMillis - lastProbeMillis < 500L) return false;
        lastProbeMillis = nowMillis;
        return true;
    }

    public static String preparationFailure(Future<?> task, long elapsedNanos) {
        if (task == null || task.isDone()) return "播放准备意外结束";
        return elapsedNanos >= 90_000_000_000L ? "播放准备超时" : null;
    }
}

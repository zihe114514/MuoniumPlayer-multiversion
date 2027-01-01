package com.muoniumplayer.core.audio.ffmpeg;

import java.nio.file.Path;

/** Native installation status facade for the isolated FFmpeg runtime. */
public final class FfmpegNativeAssets {
    public enum Phase { IDLE, DOWNLOADING, INSTALLING, READY, FAILED, UNSUPPORTED }
    public record Snapshot(Phase phase, int percent, String platform, String detail, Path directory) { }

    private FfmpegNativeAssets() { }

    public static Snapshot snapshot() {
        FfmpegService service = FfmpegBridge.peek();
        return service == null ? new Snapshot(Phase.IDLE, 0, null, null, null) : service.nativeSnapshot();
    }

    public static void retryAsync() {
        FfmpegService service = FfmpegBridge.peek();
        if (service != null) service.retryNativeAsync();
    }
}

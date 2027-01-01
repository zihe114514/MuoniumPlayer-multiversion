package com.muoniumplayer.desktop;

import com.muoniumplayer.core.audio.ffmpeg.FfmpegService;
import com.muoniumplayer.ffmpeg.bridge.FfmpegServiceProvider;
import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/** Native Image compiles the same isolated FFmpeg bridge ahead of time. Its normal worker guard,
 * initialization lock, binary checks and decoder stay in the shared project. */
@TargetClass(className = "com.muoniumplayer.core.audio.ffmpeg.FfmpegBridge")
final class NativeDecoder {
    @Substitute
    private static FfmpegService load() {
        return new FfmpegServiceProvider();
    }
}

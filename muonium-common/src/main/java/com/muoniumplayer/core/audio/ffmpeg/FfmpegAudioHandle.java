package com.muoniumplayer.core.audio.ffmpeg;

import java.io.IOException;
import java.time.Duration;

/** Decoder handle implemented by the isolated FFmpeg runtime. */
public interface FfmpegAudioHandle extends AutoCloseable {
    AudioInfo info();
    long outputChannelMask();
    int read(PcmBlock block) throws IOException;
    void seek(Duration position) throws IOException;
    void cancel();
    @Override void close();
}

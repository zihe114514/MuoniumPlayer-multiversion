package com.muoniumplayer.core.audio.ffmpeg;

import java.io.IOException;
import java.time.Duration;

/** Blocking demux/decode/resample facade backed by the isolated FFmpeg runtime. */
public final class FfmpegAudioDecoder implements AutoCloseable {
    private final FfmpegAudioHandle delegate;

    private FfmpegAudioDecoder(FfmpegAudioHandle delegate) {
        this.delegate = delegate;
    }

    public static FfmpegAudioDecoder open(AudioInput input, OutputSpec output, CancellationToken token) throws IOException {
        return new FfmpegAudioDecoder(FfmpegBridge.service().openAudio(input, output, token));
    }

    public AudioInfo info() { return delegate.info(); }
    public long outputChannelMask() { return delegate.outputChannelMask(); }
    public int read(PcmBlock block) throws IOException { return delegate.read(block); }
    public void seek(Duration position) throws IOException { delegate.seek(position); }
    public void cancel() { delegate.cancel(); }
    @Override public void close() { delegate.close(); }
}

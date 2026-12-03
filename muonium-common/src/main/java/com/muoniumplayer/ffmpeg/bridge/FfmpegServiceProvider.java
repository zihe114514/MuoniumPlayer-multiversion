package com.muoniumplayer.ffmpeg.bridge;

import com.muoniumplayer.core.audio.ffmpeg.AudioInput;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegAudioHandle;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegNativeAssets;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegService;
import com.muoniumplayer.core.audio.ffmpeg.NativeCapabilities;
import com.muoniumplayer.core.audio.ffmpeg.OutputSpec;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Entry point loaded by the mod through an isolated class loader. */
public final class FfmpegServiceProvider implements FfmpegService {
    public FfmpegServiceProvider() { }

    @Override public void ensureLoaded() throws IOException { FfmpegRuntimeImpl.ensureLoaded(); }
    @Override public void ensureVideoLoaded() throws IOException { FfmpegRuntimeImpl.ensureVideoLoaded(); }
    @Override public boolean isLoaded() { return FfmpegRuntimeImpl.isLoaded(); }
    @Override public Path nativeDirectory() { return FfmpegRuntimeImpl.nativeDirectory(); }
    @Override public IOException linkageFailure() { return FfmpegRuntimeImpl.linkageFailure(); }
    @Override public String platformOverride() { return FfmpegRuntimeImpl.platformOverride(); }

    @Override public FfmpegAudioHandle openAudio(AudioInput input, OutputSpec output, CancellationToken token) throws IOException {
        return FfmpegAudioDecoderImpl.open(input, output, token);
    }

    @Override public List<BufferedImage> decodeCover(File input) throws IOException {
        return FfmpegCoverDecoderImpl.decode(input);
    }

    @Override public NativeCapabilities queryCapabilities() throws IOException {
        return NativeCapabilitiesQuery.query();
    }

    @Override public FfmpegNativeAssets.Snapshot nativeSnapshot() {
        return FfmpegNativeAssetsImpl.snapshot();
    }

    @Override public void retryNativeAsync() {
        FfmpegNativeAssetsImpl.retryAsync();
    }
}

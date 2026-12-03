package com.muoniumplayer.core.audio.ffmpeg;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Internal contract between the mod and the isolated FFmpeg runtime. */
public interface FfmpegService {
    void ensureLoaded() throws IOException;
    void ensureVideoLoaded() throws IOException;
    boolean isLoaded();
    Path nativeDirectory();
    IOException linkageFailure();
    String platformOverride();
    FfmpegAudioHandle openAudio(AudioInput input, OutputSpec output, CancellationToken token) throws IOException;
    List<BufferedImage> decodeCover(File input) throws IOException;
    NativeCapabilities queryCapabilities() throws IOException;
    FfmpegNativeAssets.Snapshot nativeSnapshot();
    void retryNativeAsync();
}

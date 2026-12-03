package com.muoniumplayer.core.audio.ffmpeg;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;

/** Bounded local-video cover decoder facade backed by the isolated FFmpeg runtime. */
public final class FfmpegCoverDecoder {
    public static final int FRAME_SIZE = 256;
    public static final int FRAMES_PER_SECOND = 10;
    public static final int MAX_FRAMES = 50;

    private FfmpegCoverDecoder() { }

    public static List<BufferedImage> decode(File input) throws IOException {
        return FfmpegBridge.service().decodeCover(input);
    }
}

package com.muoniumplayer.core.audio.ffmpeg;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

/** Runtime enumeration of the libraries actually loaded, suitable for trim acceptance tests. */
public record NativeCapabilities(String version, Map<String, Integer> libraryVersions,
                                 Map<String, String> buildConfigurations,
                                 Set<String> audioDecoders, Set<String> demuxers,
                                 Set<String> inputProtocols) {
    public NativeCapabilities {
        libraryVersions = Map.copyOf(libraryVersions);
        buildConfigurations = Map.copyOf(buildConfigurations);
        audioDecoders = Set.copyOf(audioDecoders);
        demuxers = Set.copyOf(demuxers);
        inputProtocols = Set.copyOf(inputProtocols);
    }
    public static NativeCapabilities query() throws IOException {
        return FfmpegBridge.service().queryCapabilities();
    }
}

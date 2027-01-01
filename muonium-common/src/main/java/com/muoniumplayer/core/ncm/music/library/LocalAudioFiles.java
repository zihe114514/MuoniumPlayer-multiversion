package com.muoniumplayer.core.ncm.music.library;

import java.util.Locale;
import java.util.Set;

/** File name rules shared by the index, playlist import and direct local playback. */
final class LocalAudioFiles {
    private static final Set<String> AUDIO_EXTENSIONS = Set.of(
            "mp3", "mp2", "flac", "wav", "m4a", "aac", "mp4", "ogg", "opus",
            "ape", "wv", "wma", "aif", "aiff", "mka", "mkv", "ac3", "eac3", "caf");

    private LocalAudioFiles() {}

    static boolean hasAudioExtension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return false;
        return AUDIO_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}

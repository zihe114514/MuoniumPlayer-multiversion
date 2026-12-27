package com.muoniumplayer.core.ncm.music.library;

import java.io.File;
import java.nio.file.Path;
import java.util.*;

/** Published only after the matching index was committed. No disk I/O on lookup. */
public final class LibraryLocations {
    private static volatile Map<String, LibraryIndex.Track> index = Map.of();
    private LibraryLocations() {}

    static void publish(LibraryIndex.Snapshot data) {
        Map<String, LibraryIndex.Track> next = new HashMap<>();
        for (var track : data.tracks()) next.put(track.key(), track);
        index = next;
    }

    public static LibraryIndex.Track track(String identity) {
        return index.get(identity);
    }

    static File resolve(String identity) {
        var track = track(identity);
        return track == null ? new File(identity) : track.path().toFile();
    }

    static String key(Path file) {
        String path = file.toString().replace('\\', '/');
        return File.separatorChar == '\\' ? path.toLowerCase(Locale.ROOT) : path;
    }

    public static String artwork(String identity, String fallback) {
        var t = track(identity);
        return t == null ? fallback : fallback + "_" + Long.toUnsignedString(
                t.modified() * 31 + t.sidecars() + t.size() * 17 + t.path().hashCode()
                        + Objects.hashCode(LibraryAttachments.selected(identity, true)), 36);
    }
}

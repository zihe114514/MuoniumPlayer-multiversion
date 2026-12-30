package com.muoniumplayer.core.settings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Query the directory itself so mounted folders never inherit their parent's free space. */
public final class MediaCacheSpace {
    public static final long RESERVE = 256L << 20;

    private MediaCacheSpace() {}

    @FunctionalInterface
    interface Query {
        long bytes(Path directory) throws IOException;
    }

    public static long usable(Path directory) throws IOException {
        return usable(directory, path -> Files.getFileStore(path).getUsableSpace());
    }

    static long usable(Path directory, Query query) throws IOException {
        try {
            return query.bytes(directory);
        } catch (IOException | UnsupportedOperationException unavailable) {
            // Windows can reject volume-root resolution even when querying this folder works.
            long direct = Files.isDirectory(directory) ? directory.toFile().getUsableSpace() : 0;
            if (direct > 0) return direct;
            throw new IOException("无法查询音乐缓存可用空间", unavailable);
        }
    }

    public static void require(Path directory, long bytes) throws IOException {
        if (bytes > usable(directory) - RESERVE) throw new IOException("Insufficient free space for media cache");
    }
}

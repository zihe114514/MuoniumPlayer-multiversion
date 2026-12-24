package com.muoniumplayer.core.ncm.music;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

/** Recheck inventory under the same writer and usage leases used by playback. */
final class CacheManager {
    private CacheManager() {}
    static boolean orphan(Path file) {
        String name = file.getFileName().toString();
        String suffix = name.endsWith(".native-f32.decoded.wav") ? ".native-f32.decoded.wav" : ".decoded.wav";
        return name.endsWith(suffix) && Files.notExists(file.resolveSibling(
                name.substring(0, name.length() - suffix.length())), LinkOption.NOFOLLOW_LINKS);
    }

    static long decodedBudget(long limit) { return Math.min(limit / 4, 1L << 30); }

    record Candidate(Path path, long bytes, long timestamp, long modified, Object fileKey) {
        Candidate(Path path, BasicFileAttributes info, long timestamp) {
            this(path, info.size(), timestamp, info.lastModifiedTime().toMillis(), info.fileKey());
        }

        boolean retire(Path root) {
            Path base = root.toAbsolutePath().normalize();
            if (!path.toAbsolutePath().normalize().startsWith(base)) return false;
            return CacheGuard.exclusive(root, CacheGuard.key(path), () -> {
                try {
                    var info = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    return info.isRegularFile() && info.size() == bytes && modified == info.lastModifiedTime().toMillis()
                            && java.util.Objects.equals(fileKey, info.fileKey())
                            && path.toRealPath().equals(path.toAbsolutePath().normalize())
                            && !CloudMusic.audioCacheInUse(path) && Files.deleteIfExists(path);
                } catch (IOException | SecurityException busy) { return false; }
            });
        }
    }
}

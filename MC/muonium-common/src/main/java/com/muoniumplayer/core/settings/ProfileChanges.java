package com.muoniumplayer.core.settings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.ConcurrentHashMap;

/** Metadata only. Each process watches the files allowed by its own account and data scope. */
public final class ProfileChanges {
    private ProfileChanges() {}

    private record Stamp(FileTime time, long size, Object identity) {}
    private static final Stamp ABSENT = new Stamp(null, -1, null);
    private static final ConcurrentHashMap<Path, Stamp> watched = new ConcurrentHashMap<>();

    private static Stamp stamp(Path file) throws IOException {
        try {
            var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile()) throw new IOException("Unsafe shared file");
            return new Stamp(attrs.lastModifiedTime(), attrs.size(), attrs.fileKey());
        } catch (NoSuchFileException missing) {
            return ABSENT;
        }
    }

    public static void watch(Path path) {
        Path file = path.toAbsolutePath().normalize();
        try { watched.putIfAbsent(file, stamp(file)); }
        catch (IOException | SecurityException unavailable) { watched.putIfAbsent(file, ABSENT); }
    }

    /** A writer publishes by atomic replacement under the existing per-file lock. */
    static void published(Path path) {
        Path file = path.toAbsolutePath().normalize();
        if (!watched.containsKey(file)) return;
        try { watched.replace(file, stamp(file)); }
        catch (IOException | SecurityException ignored) { /* The next poll retries. */ }
    }

    /** A local write racing the poll wins the compare-and-set and cannot be echoed. */
    public static boolean changed(Path path) throws IOException {
        Path file = path.toAbsolutePath().normalize();
        Stamp before = watched.get(file);
        if (before == null) return false;
        Stamp current = stamp(file);
        if (before.equals(current)) return false;
        if (current != ABSENT && !file.equals(file.toRealPath())) throw new IOException("Linked profile file");
        return watched.replace(file, before, current);
    }

    /** A concurrent save merged changes this process has not applied yet. */
    public static void refreshLater(Path file) {
        watched.replace(file.toAbsolutePath().normalize(), new Stamp(null, -2, null));
    }

    public static void close() { watched.clear(); }
}

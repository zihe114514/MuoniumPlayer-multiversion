package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.settings.ConfigPaths;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.concurrent.TimeUnit;

/** Stable sidecar locks. Closing a process releases all leases, including interrupted transfers. */
public final class CacheGuard implements AutoCloseable {
    private static final Pattern SONG = Pattern.compile("^([a-z0-9_]+?_[0-9]+)_");
    private static final Map<Path, Held> HELD = new HashMap<>();
    private static final class Held {
        final FileLock lock;
        final boolean reading;
        int refs = 1;
        Held(FileLock lock, boolean reading) { this.lock = lock; this.reading = reading; }
    }

    private final Path path;
    private boolean closed;
    private CacheGuard(Path path) { this.path = path; }

    private static Path slot(Path root, String key, boolean usage) throws IOException {
        Path base = root.toAbsolutePath().normalize();
        Path dir = base.resolve(".locks");
        Files.createDirectories(dir);
        if (!dir.toRealPath().equals(dir)) throw new IOException("Unsafe cache lock directory");
        return dir.resolve((usage ? "use-" : "fetch-") + Integer.toHexString(key.hashCode() & 8191));
    }

    private static synchronized CacheGuard attempt(Path path, boolean read) throws IOException {
        Held current = HELD.get(path);
        if (current != null) {
            if (!read || !current.reading) return null;
            current.refs++;
            return new CacheGuard(path);
        }
        FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        boolean acquired = false;
        try {
            FileLock lock = channel.tryLock(0, 1, read);
            if (lock == null) return null;
            HELD.put(path, new Held(lock, read));
            acquired = true;
            return new CacheGuard(path);
        } finally { if (!acquired) channel.close(); }
    }

    private static CacheGuard await(Path file, boolean read, long timeoutMillis) throws IOException {
        long start = System.nanoTime();
        long budget = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        for (;;) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Cache wait cancelled");
            CacheGuard lease = attempt(file, read);
            if (lease != null) return lease;
            long remaining = budget - (System.nanoTime() - start);
            if (timeoutMillis > 0 && remaining <= 0) {
                String message = "Audio cache busy after " + timeoutMillis + " ms: " + file.getFileName();
                System.err.println("[Music] " + message);
                throw new Busy(message);
            }
            try { TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(60),
                    timeoutMillis > 0 ? remaining : Long.MAX_VALUE)); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("Cache wait cancelled");
            }
        }
    }

    /** Analysis jobs can decline contention instead of stalling a playback handover. */
    public static CacheGuard tryWriter(Path root, String key) throws IOException {
        return attempt(slot(root, key, false), false);
    }

    public static CacheGuard writer(Path root, String key) throws IOException {
        return await(slot(root, key, false), false, 0);
    }

    static CacheGuard song(String key) throws IOException {
        return audioWriter(ConfigPaths.CACHE_DIR.toPath(), key, 5000);
    }

    static final class Busy extends IOException {
        Busy(String message) { super(message); }
    }

    static CacheGuard audioWriter(Path root, String key, long timeoutMillis) throws IOException {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("Missing audio lock timeout");
        return await(slot(root, key, false), false, timeoutMillis);
    }

    static CacheGuard audioPin(Path root, String key) throws IOException {
        return await(slot(root, key, true), true, 5000);
    }

    static String key(Path file) {
        String name = file.getFileName().toString();
        var match = SONG.matcher(name);
        if (match.find()) return match.group(1);
        if (name.endsWith(".stream")) return "streams";
        return name;
    }

    public static CacheGuard pin(Path root, String key) throws IOException {
        return await(slot(root, key, true), true, 0);
    }

    static CacheGuard playing(File file) {
        if (file == null || !AudioCacheFiles.isManagedCacheFile(file)) return null;
        try { return audioPin(ConfigPaths.CACHE_DIR.toPath(), key(file.toPath())); }
        catch (IOException failure) { throw new IllegalStateException("Cannot protect playback cache", failure); }
    }

    /** Cleanup never waits for a transfer or a deck. */
    static boolean exclusive(Path root, String key, java.util.function.BooleanSupplier action) {
        try (CacheGuard writer = attempt(slot(root, key, false), false)) {
            if (writer == null) return false;
            return unused(root, key, action);
        } catch (IOException | SecurityException busy) { return false; }
    }

    public static boolean unused(Path root, String key, java.util.function.BooleanSupplier action) {
        try (CacheGuard usage = attempt(slot(root, key, true), false)) {
            return usage != null && action.getAsBoolean();
        } catch (IOException | SecurityException busy) { return false; }
    }

    public static boolean delete(Path root, Path file) {
        return exclusive(root, key(file), () -> {
            try {
                return file.toRealPath().equals(file.toAbsolutePath().normalize()) && Files.deleteIfExists(file);
            } catch (IOException busy) { return false; }
        });
    }

    @Override public void close() {
        synchronized (CacheGuard.class) {
            if (closed) return;
            closed = true;
            Held held = HELD.get(path);
            if (--held.refs > 0) return;
            HELD.remove(path);
            try { held.lock.channel().close(); }
            catch (IOException failure) { System.err.println("[Music] Cache lease close failed"); }
        }
    }
}

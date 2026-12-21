package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.MediaStorage;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.util.List;
import java.util.function.Consumer;

/** Copy recognized files only, compare bytes before publishing, never replace a conflicting destination. */
final class CacheMigration {
    private static final long RESERVE = 256L << 20;
    private final Consumer<String> update;
    private long copied, redundant, processed, size;
    private int skipped;

    CacheMigration(Consumer<String> update) { this.update = update; }

    static String run(boolean sessions, Consumer<String> update) throws IOException {
        var job = new CacheMigration(update);
        Path active = ConfigPaths.CACHE_DIR.toPath().toAbsolutePath().normalize();
        if (sessions) {
            try (var children = Files.newDirectoryStream(active, ".session-*")) {
                for (Path child : children) {
                    if (child.getFileName().toString().matches("[.]session-[1-9][0-9]?")
                            && Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS) && child.toRealPath().equals(child))
                        job.mergePartition(child, active);
                }
            }
        } else {
            var roots = MediaStorage.legacyRoots();
            roots.add(active);
            for (Path source : roots) {
                if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS) || !source.toRealPath().equals(source)) continue;
                if (!source.equals(active) && !source.startsWith(active) && !active.startsWith(source))
                    job.importOnce(source, active, false);
                try (var children = Files.newDirectoryStream(source, ".session-*")) {
                    for (Path part : children) {
                        if (!part.getFileName().toString().matches("[.]session-[1-9][0-9]?")
                                || !Files.isDirectory(part, LinkOption.NOFOLLOW_LINKS) || !part.toRealPath().equals(part)) continue;
                        job.importOnce(part, active, true);
                    }
                }
            }
            Path flat = Path.of("MusicCache").toAbsolutePath().normalize();
            if (Files.isDirectory(flat, LinkOption.NOFOLLOW_LINKS) && flat.toRealPath().equals(flat) && !active.startsWith(flat))
                job.importOnce(flat, active, false);
        }
        return "已复制 " + MediaCache.size(job.copied) + (sessions ? " · 回收 " + MediaCache.size(job.redundant)
                : " · 保留源文件") + (job.skipped > 0 ? " · 保留冲突或忙碌项 " + job.skipped : "");
    }

    /** A successful import must not resurrect intentionally cleared media on later launches. */
    private void importOnce(Path source, Path target, boolean partition) throws IOException {
        Path markers = target.resolve(".imports");
        Files.createDirectories(markers);
        if (!markers.toRealPath().equals(markers)) throw new IOException("Unsafe import directory");
        String id = java.util.UUID.nameUUIDFromBytes(source.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        Path marker = markers.resolve(id);
        if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
        try (var lock = CacheGuard.tryWriter(target, "migration-" + id)) {
            if (lock == null || Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
            int initial = skipped;
            if (partition) mergePartition(source, target, false);
            else transfer(source, target, false);
            if (skipped == initial) Files.createFile(marker);
        }
    }

    void mergePartition(Path source, Path target) throws IOException {
        mergePartition(source, target, true);
    }

    private void mergePartition(Path source, Path target, boolean reclaim) throws IOException {
        Path lease = source.resolve(".session.lock");
        if (!Files.isRegularFile(lease, LinkOption.NOFOLLOW_LINKS)) { skipped++; return; }
        try (var channel = FileChannel.open(lease, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
             var lock = channel.tryLock()) {
            if (lock == null) { skipped++; return; }
            transfer(source, target, reclaim);
        } catch (OverlappingFileLockException busy) { skipped++; }
    }

    static void requireSpace(Path dir, long bytes) throws IOException {
        long free = Files.getFileStore(dir).getUsableSpace();
        if (bytes > free - RESERVE) throw new IOException("Insufficient free space for media cache");
    }

    void transfer(Path source, Path target, boolean reclaim) throws IOException {
        if (!source.toRealPath().equals(source) || !target.toRealPath().equals(target) || target.startsWith(source))
            throw new IOException("Unsafe cache root");
        boolean flat = source.equals(Path.of("MusicCache").toAbsolutePath().normalize());
        List<MediaCache.Medium> items = MediaCache.inventory(source, flat);
        size = items.stream().mapToLong(MediaCache.Medium::bytes).sum();
        processed = 0;
        for (var item : items) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            Path file = item.file();
            Path dest = (flat ? target.resolve("music") : target).resolve(source.relativize(file));
            if (!dest.normalize().startsWith(target) || !file.toRealPath().equals(file)) { skipped++; continue; }
            // Nonblocking acquisition in both roots also handles simultaneous opposite migrations.
            boolean done = CacheGuard.exclusive(source, CacheGuard.key(file), () ->
                    CacheGuard.exclusive(target, CacheGuard.key(dest), () -> {
                        try {
                            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                                    || Files.size(file) != item.bytes() || Files.getLastModifiedTime(file).toMillis() != item.modified()) return false;
                            for (Path parent = dest.getParent(); !parent.equals(target); parent = parent.getParent()) {
                                if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS) && !parent.toRealPath().equals(parent)) return false;
                            }
                            Files.createDirectories(dest.getParent());
                            if (Files.notExists(dest, LinkOption.NOFOLLOW_LINKS)) copy(file, dest, item.bytes());
                            if (!Files.isRegularFile(dest, LinkOption.NOFOLLOW_LINKS) || !dest.toRealPath().equals(dest)
                                    || Files.isSameFile(file, dest) || Files.mismatch(file, dest) != -1) return false;
                            if (item.key() != null) copyTitle(source, target, item.key());
                            if (reclaim && Files.deleteIfExists(file)) redundant += item.bytes();
                            return true;
                        } catch (IOException error) { throw new java.io.UncheckedIOException(error); }
                    }));
            if (!done) skipped++;
            processed += item.bytes();
        }
    }

    private void copyTitle(Path source, Path target, String key) throws IOException {
        Path title = source.resolve("titles").resolve(key + ".txt");
        Path dest = target.resolve("titles").resolve(key + ".txt");
        if (!Files.isRegularFile(title, LinkOption.NOFOLLOW_LINKS) || !title.toRealPath().equals(title)
                || Files.size(title) > 8192 || Files.exists(dest)) return;
        Files.createDirectories(dest.getParent());
        if (dest.getParent().toRealPath().equals(dest.getParent())) {
            try { Files.copy(title, dest); } catch (FileAlreadyExistsException concurrent) { /* existing title wins */ }
        }
    }

    private void copy(Path file, Path dest, long bytes) throws IOException {
        requireSpace(dest.getParent(), bytes);
        Path part = Files.createTempFile(dest.getParent(), ".transfer-", ".tmp");
        try {
            try (FileChannel input = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
                 FileChannel out = FileChannel.open(part, StandardOpenOption.WRITE)) {
                long offset = 0;
                while (offset < bytes) {
                    long chunk = Math.min(bytes - offset, 8L << 20);
                    requireSpace(dest.getParent(), chunk);
                    long count = input.transferTo(offset, chunk, out);
                    if (count == 0L) throw new IOException("Source changed during migration");
                    offset += count;
                    long free = dest.getParent().toFile().getUsableSpace();
                    update.accept("迁移 " + Math.round(100.0 * (processed + offset) / Math.max(1, size))
                            + "% · 磁盘可用 " + MediaCache.size(free));
                }
                out.force(true);
            }
            if (Files.mismatch(file, part) != -1) throw new IOException("Source changed during migration");
            Files.move(part, dest);
            copied += bytes;
        } finally { Files.deleteIfExists(part); }
    }
}

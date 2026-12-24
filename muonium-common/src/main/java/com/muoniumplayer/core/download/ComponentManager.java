package com.muoniumplayer.core.download;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Catalog ownership and background inspection. Installation always rechecks bytes under its own lock. */
public final class ComponentManager {
    private ComponentManager() {}
    static final List<Consumer<List<DownloadCatalog.Item>>> REGISTRY = List.of(
            DownloadCatalog::addQishui, DownloadCatalog::addClosure, DownloadCatalog::addFonts,
            DownloadCatalog::addZstd, DownloadCatalog::addSkija, DownloadCatalog::addFfmpegNative,
            DownloadCatalog::addFolia, DownloadCatalog::addEmbedded);

    private record Inspection(String digest, Object key, java.nio.file.attribute.FileTime modified, boolean valid) {}
    private static final ConcurrentHashMap<Path, Inspection> inspected = new ConcurrentHashMap<>();

    /** Called only by the catalog worker. Avoid rehashing large models on every UI refresh. */
    public static boolean inspect(java.io.File file, long bytes, String sha) {
        Path path = file.toPath().toAbsolutePath().normalize();
        try {
            var info = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!info.isRegularFile() || info.size() != bytes) return false;
            Inspection previous = inspected.get(path);
            if (previous != null && previous.digest.equals(sha)
                    && java.util.Objects.equals(previous.key, info.fileKey())
                    && previous.modified.equals(info.lastModifiedTime())) return previous.valid;
            boolean ok = ComponentStorage.verified(path, bytes, sha);
            if (inspected.size() >= 128) inspected.clear();
            inspected.put(path, new Inspection(sha, info.fileKey(), info.lastModifiedTime(), ok));
            return ok;
        } catch (IOException inaccessible) {
            inspected.remove(path);
            return false;
        }
    }
}

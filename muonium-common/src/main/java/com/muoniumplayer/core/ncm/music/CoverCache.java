package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.rendering.texture.DynamicTexture;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.network.HttpUtils;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Static song artwork only. Do not persist signed URLs or publish an undecodable response. */
final class CoverCache {
    private static final int MAX_ITEM = 8 << 20;
    private static final long BUDGET = 128L << 20;
    private static final AtomicInteger writes = new AtomicInteger();
    private static final AtomicBoolean trimming = new AtomicBoolean();
    record Cover(byte[] encoded, BufferedImage image) {}

    private CoverCache() {}

    static Cover load(String url, Proxy proxy) throws IOException {
        if (url == null || url.isBlank()) return null;
        Path dir = ConfigPaths.CACHE_DIR.toPath().resolve("covers");
        Path file = dir.resolve(key(url) + ".img");
        try {
            if (!Files.isSymbolicLink(dir) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.size(file) <= MAX_ITEM) {
                    Cover cached = decode(Files.readAllBytes(file));
                    if (cached != null) return cached;
                }
                Files.deleteIfExists(file);
            }
        } catch (IOException | RuntimeException ignored) { /* fetch again */ }

        try (var stream = HttpUtils.downloadStream(url, 5, proxy)) {
            if (stream == null) return null;
            byte[] data = stream.readNBytes(MAX_ITEM + 1);
            if (data.length > MAX_ITEM) throw new IOException("Cover too large");
            Cover cover = decode(data);
            if (cover == null) return null;
            try {
                if (!Files.isSymbolicLink(dir)) {
                    Files.createDirectories(dir);
                    Path part = Files.createTempFile(dir, ".image-", ".part");
                    try {
                        Files.write(part, data);
                        Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
                    } finally { Files.deleteIfExists(part); }
                    if (writes.getAndIncrement() % 16 == 0 && trimming.compareAndSet(false, true)) {
                        BackgroundWork.submit(() -> {
                            try { trim(dir, BUDGET); }
                            catch (IOException ignored) { /* try again on the next batch */ }
                            finally { trimming.set(false); }
                        });
                    }
                }
            } catch (IOException | RuntimeException ignored) { /* read-only storage still allows display */ }
            return cover;
        }
    }

    static String key(String url) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static Cover decode(byte[] data) {
        BufferedImage image = DynamicTexture.readImage(new ByteArrayInputStream(data));
        return image == null ? null : new Cover(data, image);
    }

    static void trim(Path directory, long limit) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        java.io.File[] files = directory.toFile().listFiles(file -> file.getName().matches("[a-f0-9]{64}\\.img")
                && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS));
        if (files == null) return;
        long total = 0;
        for (var file : files) total += file.length();
        if (total <= limit) return;
        Arrays.sort(files, Comparator.comparingLong(java.io.File::lastModified));
        for (var file : files) {
            if (total <= limit) break;
            long length = file.length();
            if (Files.deleteIfExists(file.toPath())) total -= length;
        }
    }
}

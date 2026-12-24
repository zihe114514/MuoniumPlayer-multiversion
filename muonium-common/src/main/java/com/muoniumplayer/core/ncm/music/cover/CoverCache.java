package com.muoniumplayer.core.ncm.music.cover;

import com.muoniumplayer.core.rendering.texture.DynamicTexture;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.network.HttpUtils;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Static song artwork only. Do not persist signed URLs or publish an undecodable response. */
final class CoverCache {
    private static final int MAX_ITEM = 8 << 20;
    private static final long BUDGET = 128L << 20;
    private static final AtomicInteger writes = new AtomicInteger();
    private static final AtomicBoolean trimming = new AtomicBoolean();
    private record Source(String url, Proxy proxy) {}
    private static final ConcurrentHashMap<Source, CompletableFuture<Cover>> IN_FLIGHT = new ConcurrentHashMap<>();

    /** Shared only by overlapping requests. Images are read-only until their last upload. */
    static final class Cover {
        final byte[] encoded;
        final BufferedImage image;
        private CoverColors colors;
        private Textures.Pixels pixels;
        private CompletableFuture<BufferedImage> blurred;

        Cover(byte[] encoded, BufferedImage image) {
            this.encoded = encoded;
            this.image = image;
        }

        synchronized Textures.Pixels pixels() {
            if (pixels == null) pixels = Textures.Pixels.read(image);
            return pixels;
        }

        synchronized CoverColors colors() {
            if (colors == null) colors = CoverColors.extract(pixels().argb(), image.getWidth(), image.getHeight());
            return colors;
        }

        synchronized CompletableFuture<BufferedImage> background() {
            if (blurred == null) {
                var result = new CompletableFuture<BufferedImage>();
                blurred = result;
                BackgroundWork.submit(() -> result.complete(MusicCoverService.blurCover(image)))
                        .whenComplete((ignored, failure) -> {
                            if (failure != null) result.completeExceptionally(failure);
                        });
            }
            return blurred;
        }
    }

    private CoverCache() {}

    /** Called from an I/O worker. The leader reads directly, followers never block on another task. */
    static CompletableFuture<Cover> shared(String url, Proxy proxy, boolean reload) {
        if (url == null || url.isBlank()) return CompletableFuture.completedFuture(null);
        Source source = new Source(url, proxy);
        var result = new CompletableFuture<Cover>();
        if (!reload) {
            var pending = IN_FLIGHT.putIfAbsent(source, result);
            if (pending != null) return pending;
        }
        try {
            result.complete(load(url, proxy));
        } catch (Throwable error) {
            result.completeExceptionally(error);
        } finally {
            if (!reload) IN_FLIGHT.remove(source, result);
        }
        return result;
    }

    private static Cover load(String url, Proxy proxy) throws IOException {
        if (url == null || url.isBlank()) return null;
        Path dir = ConfigPaths.CACHE_DIR.toPath().resolve("covers");
        Path file = dir.resolve(key(url) + ".img");
        try (var guard = com.muoniumplayer.core.ncm.music.CacheGuard.writer(dir.getParent(), file.getFileName().toString())) {
            return loadLocked(url, proxy, dir, file);
        }
    }

    private static Cover loadLocked(String url, Proxy proxy, Path dir, Path file) throws IOException {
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

    private static Cover decode(byte[] data) throws IOException {
        BufferedImage image = DynamicTexture.decodeImageBytes(data);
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
            if (com.muoniumplayer.core.ncm.music.CacheGuard.delete(directory.toAbsolutePath().getParent(), file.toPath())) total -= length;
        }
    }
}

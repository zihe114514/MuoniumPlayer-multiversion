package com.muoniumplayer.core.audio.ffmpeg;

import com.muoniumplayer.core.settings.ConfigPaths;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Loads the embedded FFmpeg runtime in a private class loader.
 *
 * <p>The runtime JAR is stored as a resource of the mod JAR, never as a nested mod/library JAR:
 * FML resolves every nested JAR as a module of the same layer, and the bytedeco packages would
 * then collide with any other mod bundling them (for example WaterMedia). A plain resource is
 * invisible to the module layer, so the runtime can keep the official JavaCPP packages while
 * living in an unnamed module.
 */
final class FfmpegBridge {
    private static final String RESOURCE = "/META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar";
    private static final String PROVIDER = "com.muoniumplayer.ffmpeg.bridge.FfmpegServiceProvider";
    private static final Object LOCK = new Object();
    private static volatile FfmpegService service;
    private static volatile IOException bootstrapFailure;
    private FfmpegBridge() { }

    static FfmpegService service() throws IOException {
        FfmpegService current = service;
        if (current != null) return current;
        synchronized (LOCK) {
            if (service != null) return service;
            if (bootstrapFailure != null) {
                throw new IOException("FFmpeg runtime bootstrap failed; restart after repairing the audio dependency", bootstrapFailure);
            }
            String thread = Thread.currentThread().getName();
            if (thread.equals("Render thread") || thread.equals("Client thread") || thread.startsWith("JSyn")
                    || thread.equals("muonium-openal-output")) {
                throw new IOException("FFmpeg runtime loading requires a background worker");
            }
            try {
                service = load();
                return service;
            } catch (IOException failure) {
                bootstrapFailure = failure;
                throw failure;
            } catch (RuntimeException | LinkageError failure) {
                bootstrapFailure = new IOException("Cannot bootstrap the embedded FFmpeg runtime", failure);
                throw bootstrapFailure;
            }
        }
    }

    static FfmpegService peek() { return service; }
    static IOException bootstrapFailure() { return bootstrapFailure; }

    private static FfmpegService load() throws IOException {
        URL embedded = FfmpegBridge.class.getResource(RESOURCE);
        if (embedded == null) throw new IOException("Missing embedded FFmpeg runtime: " + RESOURCE);
        Path jar = extract(embedded);
        URLClassLoader loader = new URLClassLoader("muonium-ffmpeg",
                new URL[]{jar.toUri().toURL()}, FfmpegBridge.class.getClassLoader());
        try {
            Class<?> type = Class.forName(PROVIDER, true, loader);
            return (FfmpegService) type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | ClassCastException failure) {
            try { loader.close(); }
            catch (IOException ignored) { }
            throw new IOException("Cannot start the embedded FFmpeg runtime", failure);
        }
    }

    private static Path extract(URL embedded) throws IOException {
        byte[] bytes;
        try (InputStream input = embedded.openStream()) { bytes = input.readAllBytes(); }
        String hash = hash(bytes);
        Path root;
        try {
            root = ConfigPaths.FFMPEG_NATIVE_ROOT.toPath().resolve("bundle");
            Files.createDirectories(root);
        } catch (IOException unavailable) {
            root = Files.createTempDirectory("muonium-ffmpeg-bundle");
            root.toFile().deleteOnExit();
        }
        Path target = root.resolve(hash + ".jar");
        if (Files.isRegularFile(target) && Files.size(target) == bytes.length) {
            try {
                if (hash(Files.readAllBytes(target)).equals(hash)) return target;
            } catch (IOException ignored) {
                // Rewrite a partially written or tampered cache entry below.
            }
        }
        Path incoming = Files.createTempFile(root, hash, ".part");
        try {
            Files.write(incoming, bytes);
            try {
                Files.move(incoming, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException fallback) {
                Files.move(incoming, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(incoming);
        }
        return target;
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}

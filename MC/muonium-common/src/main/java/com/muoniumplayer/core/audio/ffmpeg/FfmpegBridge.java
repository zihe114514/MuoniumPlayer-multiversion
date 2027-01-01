package com.muoniumplayer.core.audio.ffmpeg;

import com.muoniumplayer.core.settings.ConfigPaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
 *
 * <p>The private loader is child-first for {@code org.bytedeco.*} and the bridge implementation:
 * FML's layer class loader can see the bytedeco classes of every mod in the pack, so a parent-first
 * loader would silently use another mod's JavaCPP/FFmpeg and then look for this runtime's native
 * resources in that other JAR.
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
        URLClassLoader loader = new IsolatedLoader("muonium-ffmpeg",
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
        Path root;
        try {
            root = ConfigPaths.FFMPEG_NATIVE_ROOT.toPath().resolve("bundle");
            Files.createDirectories(root);
        } catch (IOException unavailable) {
            root = Files.createTempDirectory("muonium-ffmpeg-bundle");
            root.toFile().deleteOnExit();
        }
        return extract(embedded, root);
    }

    static Path extract(URL embedded, Path root) throws IOException {
        // The embedded and cached JARs can be large. Share a bounded buffer across both checks.
        byte[] buffer = new byte[128 * 1024];
        String hash;
        try (InputStream input = embedded.openStream()) {
            hash = hash(input, buffer, OutputStream.nullOutputStream());
        }
        Path target = root.resolve(hash + ".jar");
        if (Files.isRegularFile(target)) {
            try (InputStream input = Files.newInputStream(target)) {
                if (hash(input, buffer, OutputStream.nullOutputStream()).equals(hash)) return target;
            } catch (IOException ignored) {
                // Rewrite a partially written or tampered cache entry below.
            }
        }
        Path incoming = Files.createTempFile(root, hash, ".part");
        try {
            try (InputStream input = embedded.openStream(); OutputStream out = Files.newOutputStream(incoming)) {
                if (!hash(input, buffer, out).equals(hash))
                    throw new IOException("Embedded FFmpeg runtime changed during extraction");
            }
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

    private static String hash(InputStream input, byte[] buffer, OutputStream copy) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (int n; (n = input.read(buffer)) >= 0;) {
                digest.update(buffer, 0, n);
                copy.write(buffer, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** Child-first for the bundled JavaCPP/FFmpeg, bridge classes and their own maven metadata; parent-first for the mod contracts. */
    private static final class IsolatedLoader extends URLClassLoader {
        private static final String BYTEDECO = "org.bytedeco.";
        private static final String BRIDGE = "com.muoniumplayer.ffmpeg.bridge.";
        private static final String BYTEDECO_RESOURCE = "org/bytedeco/";
        private static final String BYTEDECO_MAVEN_RESOURCE = "META-INF/maven/org.bytedeco/";
        private static final String RUNTIME_RESOURCE = "META-INF/muonium/ffmpeg/";

        IsolatedLoader(String name, URL[] urls, ClassLoader parent) {
            super(name, urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(BYTEDECO) && !name.startsWith(BRIDGE)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) loaded = findClass(name);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }

        @Override
        public URL getResource(String name) {
            String path = resourcePath(name);
            if (isolatedResource(path)) return findResource(path);
            return super.getResource(name);
        }

        @Override
        public InputStream getResourceAsStream(String name) {
            String path = resourcePath(name);
            if (isolatedResource(path)) {
                URL own = findResource(path);
                if (own == null) return null;
                try { return own.openStream(); }
                catch (IOException unreadable) { return null; }
            }
            return super.getResourceAsStream(name);
        }

        private static String resourcePath(String name) {
            return name.startsWith("/") ? name.substring(1) : name;
        }

        private static boolean isolatedResource(String path) {
            return path.startsWith(BYTEDECO_RESOURCE) || path.startsWith(BYTEDECO_MAVEN_RESOURCE)
                    || path.startsWith(RUNTIME_RESOURCE);
        }
    }
}

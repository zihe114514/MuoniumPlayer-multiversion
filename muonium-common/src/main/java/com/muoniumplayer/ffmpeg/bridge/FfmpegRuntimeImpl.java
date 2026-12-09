package com.muoniumplayer.ffmpeg.bridge;

import com.muoniumplayer.core.audio.ffmpeg.FfmpegRuntime;
import org.bytedeco.javacpp.Loader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Properties;

/** Installs this platform on first background use, then loads the JavaCPP audio and bounded video-cover bindings. */
public final class FfmpegRuntimeImpl {
    /**
     * Windows core libraries in dependency order, renamed to process-unique base names.
     *
     * <p>Windows resolves a DLL's imports by base name against modules already loaded in the
     * process. Another mod bundling stock bytedeco FFmpeg (for example thefool_video) loads
     * {@code avutil-60.dll}/{@code avcodec-62.dll}/... first; our JNI bindings would then bind
     * to that older copy, which lacks newer exports, and fail with "The specified procedure
     * could not be found". Keep in sync with {@code native/ffmpeg/windows_rename.py}.
     */
    static final String[] WINDOWS_PRELOAD = {
            "muoavutil.dll", "muoresampler.dll", "muocodec62.dll", "muoformat62.dll", "muoscale9.dll"
    };
    private static volatile boolean loaded;
    /* The runtime JAR is loaded through a child class loader; JavaCPP still verifies the embedded lane. */
    private static final boolean EMBEDDED_NATIVE = detectEmbeddedNative();
    private static volatile String platformOverride;
    private static volatile Path nativeDirectory;
    private static volatile IOException linkageFailure;
    private FfmpegRuntimeImpl() { }

    public static synchronized void ensureLoaded() throws IOException {
        if (loaded) return;
        if (linkageFailure != null) throw new IOException("FFmpeg native initialization failed; restart after repairing the audio dependency", linkageFailure);
        String name = Thread.currentThread().getName();
        if (name.equals("Render thread") || name.equals("Client thread") || name.startsWith("JSyn")
                || name.equals("muonium-openal-output")) {
            throw new IOException("FFmpeg native installation and loading require a background worker");
        }
        String platform = FfmpegRuntime.platform();
        // Installation must finish before any JavaCPP global class can poison its initializer.
        Path directory = requiresEmbeddedStaging(platform)
                ? FfmpegNativeStaging.stageEmbedded(
                        FfmpegNativeAssetsImpl.versionRoot().resolve("embedded").resolve(platform),
                        resource -> org.bytedeco.ffmpeg.global.avutil.class.getResourceAsStream(resource))
                : (EMBEDDED_NATIVE ? null : FfmpegNativeStaging.prepare(FfmpegNativeAssetsImpl.ensureInstalled(platform), platform));
        if (directory != null) {
            // Must be set before Loader's static initializer caches pathsFirst=false so recursive
            // Loader.load() calls resolve staged libraries on disk before non-file resource URLs.
            System.setProperty("org.bytedeco.javacpp.pathsFirst", "true");
        }
        Properties properties = null;
        String oldLink = null;
        String oldPreload = null;
        try {
            if (platform.startsWith("android-")) {
                // 1.5.14 caches PLATFORM in Loader's initializer; select Android first.
                if (!platform.equals(System.getProperty("org.bytedeco.javacpp.platform"))) {
                    System.setProperty("org.bytedeco.javacpp.platform", platform);
                    platformOverride = platform;
                }
                if (!platform.equals(Loader.getPlatform())) {
                    throw new IOException("JavaCPP Loader was initialized before Android platform selection; "
                            + "select org.bytedeco.javacpp.platform=" + platform + " before JavaCPP initialization");
                }
            }
            properties = Loader.loadProperties();
            oldLink = properties.getProperty("platform.linkpath");
            oldPreload = properties.getProperty("platform.preloadpath");
            if (directory != null) {
                // Global class initializers call Loader.load() recursively. The verified
                // 1.5.14 cached Properties object must also see this temporary search path.
                properties.setProperty("platform.linkpath", prepend(directory, oldLink));
                properties.setProperty("platform.preloadpath", prepend(directory, oldPreload));
            }
            if (directory != null && "windows-x86_64".equals(platform)) {
                // Load our uniquely named core libraries by absolute path first. JavaCPP would
                // otherwise still load whatever module the process already holds under a stock
                // name, and the JNI bindings would bind to that older copy.
                preloadWindowsCohort(directory);
            }
            Loader.load(org.bytedeco.ffmpeg.global.avutil.class, properties, true);
            org.bytedeco.ffmpeg.global.avutil.av_log_set_level(org.bytedeco.ffmpeg.global.avutil.AV_LOG_ERROR);
            Loader.load(org.bytedeco.ffmpeg.global.swresample.class, properties, true);
            Loader.load(org.bytedeco.ffmpeg.global.avcodec.class, properties, true);
            Loader.load(org.bytedeco.ffmpeg.global.avformat.class, properties, true);
            Loader.load(org.bytedeco.ffmpeg.global.swscale.class, properties, true);
            int result = org.bytedeco.ffmpeg.global.avformat.avformat_network_init();
            if (result < 0) throw NativeErrors.failure("avformat_network_init", result);
            nativeDirectory = directory;
            loaded = true;
        } catch (LinkageError | RuntimeException e) {
            linkageFailure = new IOException("Cannot load JavaCPP FFmpeg for " + platform, e);
            throw linkageFailure;
        } finally {
            if (properties != null) {
                restore(properties, "platform.linkpath", oldLink);
                restore(properties, "platform.preloadpath", oldPreload);
            }
        }
    }

    /** Cover preparation shares the verified native cohort and all installation/owner constraints. */
    public static void ensureVideoLoaded() throws IOException { ensureLoaded(); }

    /**
     * Loads the five uniquely named Windows core libraries by absolute path, in dependency order.
     *
     * <p>The module stays resident, so the JNI bindings loaded afterwards always resolve their
     * imports to this cohort instead of a stock-named copy another mod already loaded.
     */
    private static void preloadWindowsCohort(Path directory) throws IOException {
        for (String name : WINDOWS_PRELOAD) {
            Path library = directory.resolve(name);
            if (!java.nio.file.Files.isRegularFile(library)) {
                throw new IOException("Missing Windows FFmpeg native: " + library);
            }
            try {
                System.load(library.toAbsolutePath().toString());
            } catch (UnsatisfiedLinkError failure) {
                // A test classpath can expose the same runtime through two loaders; the module is
                // then already resident from this exact path, which is what the preload needs.
                String message = failure.getMessage() == null ? "" : failure.getMessage();
                if (message.contains("already loaded in another classloader")) continue;
                throw new IOException("Cannot load Windows FFmpeg native " + library
                        + "; another mod may have loaded an incompatible same-named library", failure);
            }
        }
    }

    private static String prepend(Path directory, String old) {
        return directory.toAbsolutePath() + (old == null || old.isBlank() ? "" : java.io.File.pathSeparator + old);
    }
    private static void restore(Properties properties, String key, String value) {
        if (value == null) properties.remove(key); else properties.setProperty(key, value);
    }
    private static boolean detectEmbeddedNative() {
        try {
            String platform = FfmpegRuntime.platform();
            if (platform.equals("windows-x86_64")) return true;
            String jni = platform.startsWith("windows") ? "jniavutil.dll"
                    : platform.startsWith("macosx") ? "libjniavutil.dylib" : "libjniavutil.so";
            return FfmpegRuntimeImpl.class.getResource("/org/bytedeco/ffmpeg/" + platform + "/" + jni) != null;
        } catch (IOException unsupported) { return false; }
    }
    static boolean requiresEmbeddedStaging(String platform) {
        // Always stage the embedded Windows runtime. JavaCPP's resource lookup through a private
        // URLClassLoader is not reliable in large modpacks (FML parent layer + non-ASCII game
        // paths); a real directory on platform.preloadpath/linkpath is.
        return "windows-x86_64".equals(platform);
    }
    public static boolean isLoaded() { return loaded; }
    public static Path nativeDirectory() { return nativeDirectory; }
    public static IOException linkageFailure() { return linkageFailure; }
    /** Persistent only for OpenJDK Android, whose JavaCPP default otherwise selects glibc. */
    public static String platformOverride() { return platformOverride; }
}

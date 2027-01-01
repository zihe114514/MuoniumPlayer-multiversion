package com.muoniumplayer.core.audio.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/** Status and platform facade for the isolated FFmpeg runtime. */
public final class FfmpegRuntime {
    private FfmpegRuntime() { }

    public static void ensureLoaded() throws IOException {
        FfmpegBridge.service().ensureLoaded();
    }

    public static void ensureVideoLoaded() throws IOException {
        FfmpegBridge.service().ensureVideoLoaded();
    }

    /** Windows ships its DLLs unpacked in the runtime; Android ships a pinned companion ZIP in the same JAR. */
    public static boolean hasEmbeddedNative() {
        try {
            String platform = platform();
            return "windows-x86_64".equals(platform) || "android-arm64".equals(platform);
        } catch (IOException unsupported) {
            return false;
        }
    }

    /**
     * True when the natives ship inside the MOD but still have to be extracted and staged on first use.
     * Android's linker refuses to load from external storage, so its embedded archive is not load-ready
     * until the installer has copied the cohort into a launcher-private directory.
     */
    public static boolean embeddedNativeNeedsInstall() {
        try {
            return "android-arm64".equals(platform());
        } catch (IOException unsupported) {
            return false;
        }
    }

    public static boolean isLoaded() {
        FfmpegService service = FfmpegBridge.peek();
        return service != null && service.isLoaded();
    }

    public static Path nativeDirectory() {
        FfmpegService service = FfmpegBridge.peek();
        return service == null ? null : service.nativeDirectory();
    }

    public static IOException linkageFailure() {
        IOException bootstrap = FfmpegBridge.bootstrapFailure();
        if (bootstrap != null) return bootstrap;
        FfmpegService service = FfmpegBridge.peek();
        return service == null ? null : service.linkageFailure();
    }

    public static String platform() throws IOException {
        return detectPlatform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""),
                System.getenv(), Files.isRegularFile(Path.of("/system/build.prop")));
    }

    /** Persistent only for OpenJDK Android, whose JavaCPP default otherwise selects glibc. */
    public static String platformOverride() {
        FfmpegService service = FfmpegBridge.peek();
        return service == null ? null : service.platformOverride();
    }

    static String detectPlatform(String osName, String arch, Map<String, String> env, boolean androidMarker) throws IOException {
        String os = osName.toLowerCase(Locale.ROOT);
        String cpu = switch (arch.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64", "x64" -> "x86_64";
            case "aarch64", "arm64" -> "arm64";
            default -> throw new IOException("Unsupported FFmpeg CPU architecture: " + arch);
        };
        if (os.contains("mac") || os.contains("darwin")) return "macosx-" + cpu;
        if (os.contains("win")) return "windows-" + cpu;
        if (!os.contains("linux") && !os.contains("android")) throw new IOException("Unsupported FFmpeg OS: " + osName);
        boolean android = androidMarker || os.contains("android")
                || nonBlank(env.get("ANDROID_ROOT")) || nonBlank(env.get("ANDROID_DATA"));
        return (android ? "android-" : "linux-") + cpu;
    }

    private static boolean nonBlank(String value) { return value != null && !value.isBlank(); }
}

package com.muoniumplayer.platform;

import java.io.File;
import java.util.Locale;
import java.util.Map;

public final class DesktopPlatform {
    private DesktopPlatform() {}

    public static boolean isAndroid() { return mappedPlatform().startsWith("android/"); }

    private static String mappedPlatform() {
        return mappedPlatform(System.getProperty("os.name", ""),
                System.getProperty("os.arch", ""),
                System.getenv(),
                new File("/system/build.prop").isFile());
    }

    private static String mappedPlatform(String osName, String osArch,
                                Map<String, String> env, boolean androidMarker) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        String arch = archOf(osArch);
        boolean windows = os.startsWith("win");
        boolean macos = os.contains("mac") || os.contains("darwin");
        if (windows) {
            return "windows/" + arch;
        }
        if (macos) {
            return "macos/" + arch;
        }
        // ANDROID_ROOT 是 Android 应用进程与 Termux 都有的环境变量；单独 build.prop 也够。
        boolean android = androidMarker
                || (env.get("ANDROID_ROOT") != null && !env.get("ANDROID_ROOT").isBlank())
                || (env.get("ANDROID_DATA") != null && !env.get("ANDROID_DATA").isBlank());
        return (android ? "android" : "linux") + "/" + arch;
    }

    private static String archOf(String osArch) {
        String arch = osArch == null ? "" : osArch.toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64") || arch.contains("armv8")) {
            return "arm64";
        }
        return "x64";
    }
}

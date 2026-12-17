package com.muoniumplayer.core.ncm.music;

import java.util.Locale;

/** DLL 必须匹配当前 JVM 的架构，包括 ARM64 Windows 上的 x64 JVM。 */
final class SmtcPlatform {
    private SmtcPlatform() {}

    static final boolean WINDOWS = isWindows(System.getProperty("os.name", ""));

    static boolean isWindows(String name) {
        String os = name.strip().toLowerCase(Locale.ROOT);
        return os.equals("windows") || os.startsWith("windows ");
    }

    static String dllArchitecture(String arch) {
        return switch (arch.strip().toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x86_64";
            case "arm64", "aarch64" -> "arm64";
            default -> throw new UnsupportedOperationException("SMTC 不支持当前 JVM 架构 " + arch);
        };
    }
}

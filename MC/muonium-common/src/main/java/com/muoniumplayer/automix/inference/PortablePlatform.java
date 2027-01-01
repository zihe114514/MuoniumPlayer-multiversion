package com.muoniumplayer.automix.inference;

import java.util.Locale;

/** 仅随身多音轨依赖此限制。与已发布的 win32-x64 推理运行包匹配。 */
public final class PortablePlatform {
    public static final boolean SUPPORTED = supports(System.getProperty("os.name", ""),
            System.getProperty("os.arch", ""), System.getProperty("java.runtime.name", ""));

    static boolean supports(String os, String arch, String runtime) {
        return os.toLowerCase(Locale.ROOT).startsWith("windows")
                && ("amd64".equalsIgnoreCase(arch) || "x86_64".equalsIgnoreCase(arch))
                && !runtime.toLowerCase(Locale.ROOT).contains("android");
    }

    private PortablePlatform() {}
}

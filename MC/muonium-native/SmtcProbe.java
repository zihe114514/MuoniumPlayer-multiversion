package com.muoniumplayer.core.ncm.music;

import java.nio.file.Path;

/** Standalone integration check in an isolated JVM. */
final class SmtcProbe {
    private static native int[] detect();

    public static void main(String[] args) {
        System.load(Path.of(args[0]).toAbsolutePath().toString());
        int[] status = detect();
        System.out.printf("WinRT=%08x publisherFactory=%08x managerFactory=%08x output=%08x%n",
                status[0], status[1], status[2], status[3]);
        if (status[0] < 0) throw new IllegalStateException("WinRT initialization failed");
    }
}

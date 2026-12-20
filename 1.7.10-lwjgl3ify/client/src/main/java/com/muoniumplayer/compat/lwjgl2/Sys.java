package com.muoniumplayer.compat.lwjgl2;

import java.awt.Desktop;
import java.net.URI;

/**
 * 1.7.10 GTNH 下的 URL 打开兼容层。
 */
public final class Sys {

    private Sys() {
    }

    public static boolean openURL(String url) {
        if (url == null || url.trim().isEmpty()) {
            return false;
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(url));
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
            ProcessBuilder pb;
            if (os.contains("win")) {
                pb = new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url);
            } else if (os.contains("mac")) {
                pb = new ProcessBuilder("open", url);
            } else {
                pb = new ProcessBuilder("xdg-open", url);
            }
            pb.start();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}

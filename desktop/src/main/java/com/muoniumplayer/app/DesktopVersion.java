package com.muoniumplayer.app;

/** Reading package identity must never initialize the window or audio engine. */
public final class DesktopVersion {
    private DesktopVersion() {}

    public static final String VERSION = readVersion();

    private static String readVersion() {
        try (var input = DesktopVersion.class.getResourceAsStream("/muonium/desktop.version")) {
            if (input == null) throw new IllegalStateException("Missing desktop version");
            String value = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
            if (!value.matches("[0-9]+[.][0-9]+[.][0-9]+")) throw new IllegalStateException("Invalid desktop version");
            return value;
        } catch (java.io.IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }
}

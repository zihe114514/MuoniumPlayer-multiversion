package com.muoniumplayer.settings;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;

/** Per-desktop UI state. Never read or write the shared music profile here. */
public final class DesktopLayout {
    private static final Path FILE = Path.of("config", "window.properties");
    private static boolean compact;
    private static boolean closeToTray = true, rememberSize = true;
    private final Properties saved = new Properties();

    public DesktopLayout() {
        if (Files.isRegularFile(FILE, LinkOption.NOFOLLOW_LINKS)) {
            try (var input = Files.newInputStream(FILE)) {
                saved.load(input);
            } catch (IOException | IllegalArgumentException problem) {
                saved.clear();
            }
        }
        compact = Boolean.parseBoolean(saved.getProperty("compact"));
        closeToTray = Boolean.parseBoolean(saved.getProperty("closeToTray", "true"));
        rememberSize = Boolean.parseBoolean(saved.getProperty("rememberSize", "true"));
    }

    public static boolean compact() { return compact; }
    public static void compact(boolean value) { compact = value; }
    public static boolean closeToTray() { return closeToTray; }
    public static void toggleCloseToTray() { closeToTray = !closeToTray; }
    public static boolean rememberSize() { return rememberSize; }
    public static void toggleRememberSize() { rememberSize = !rememberSize; }
    public boolean maximized() { return rememberSize && Boolean.parseBoolean(saved.getProperty("maximized")); }

    public int size(String name, int fallback, int minimum, int available) {
        int value = fallback;
        try { if (rememberSize) value = Integer.parseInt(saved.getProperty(name)); }
        catch (NumberFormatException ignored) { /* first launch */ }
        return Math.max(1, Math.min(available, Math.max(minimum, value)));
    }

    public void save(int width, int height, boolean maximized) {
        if (width <= 0 || height <= 0) return;
        saved.setProperty("width", Integer.toString(width));
        saved.setProperty("height", Integer.toString(height));
        saved.setProperty("maximized", Boolean.toString(maximized));
        saved.setProperty("compact", Boolean.toString(compact));
        saved.setProperty("closeToTray", Boolean.toString(closeToTray));
        saved.setProperty("rememberSize", Boolean.toString(rememberSize));
        try {
            Path parent = Files.createDirectories(FILE.getParent());
            if (!parent.toRealPath().equals(parent.toAbsolutePath().normalize())) throw new IOException("Redirected settings");
            Path tmp = Files.createTempFile(parent, ".window-", ".tmp");
            try {
                try (var out = Files.newOutputStream(tmp)) { saved.store(out, null); }
                try { Files.move(tmp, FILE, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException | SecurityException failure) {
            System.err.println("[Desktop] Window preferences could not be saved: " + failure.getClass().getSimpleName());
        }
    }
}

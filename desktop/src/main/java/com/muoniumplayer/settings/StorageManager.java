package com.muoniumplayer.settings;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/** Immutable process layout. Only launcher options may redirect executable components. */
final class StorageManager {
    enum Mode { SHARED, ISOLATED, PORTABLE }
    final Mode mode;
    final Path system, settings, runtime, models, vault, instance;
    final boolean sharedAccounts, androidAccounts;

    static StorageManager current(Path system) {
        var stored = StoragePreferences.load(system);
        String requested = System.getProperty("muonium.storage.mode", stored.mode());
        Mode mode;
        try { mode = Mode.valueOf(requested.strip().toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException invalid) {
            System.err.println("[Muonium] Unknown storage mode, using portable isolation");
            mode = Mode.PORTABLE;
        }
        return new StorageManager(system, Path.of(""), mode, Boolean.getBoolean("muonium.storage.instanceOnly"),
                System.getProperty("muonium.storage.runtimeParent", stored.runtimeParent()),
                System.getProperty("muonium.storage.modelsParent", stored.modelsParent()));
    }

    // Launchers can alias the game directory. Only resolve that alias, never a link inside the pack.
    static Path instanceStorage(Path game) throws IOException {
        Path dir = game.toRealPath();
        for (String name : new String[]{"config", "muonium", "storage"}) {
            dir = dir.resolve(name);
            if (!Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)
                    && (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || !dir.equals(dir.toRealPath())))
                throw new IOException("Unsafe instance storage directory");
        }
        return dir;
    }

    private static Path androidDirectory(Path instance) {
        try { return instance.toRealPath().resolve("MuoniumPlayer/auth/android-v1"); }
        catch (IOException | SecurityException unavailable) { return null; }
    }

    StorageManager(Path system, Path game, Mode mode, boolean local, String runtimeParent, String modelsParent) {
        this.mode = mode;
        this.system = system;
        instance = game.toAbsolutePath().normalize();
        settings = mode == Mode.SHARED && !local ? system : null;
        sharedAccounts = mode == Mode.SHARED && system != null;
        String id = UUID.nameUUIDFromBytes(instance.toString().getBytes(StandardCharsets.UTF_8)).toString();
        androidAccounts = system == null && AccountStorage.android(System.getProperty("os.name", ""),
                System.getenv(), AccountStorage.androidMarker());
        vault = androidAccounts ? androidDirectory(instance)
                : system == null ? null : sharedAccounts ? AccountStorage.sharedVault(system)
                : mode == Mode.PORTABLE ? instance.resolve("MuoniumPlayer/auth/portable/vault-v1")
                : system.resolve("auth/instances").resolve(id).resolve("vault-v1");
        // A desktop build owns all of its executable dependencies and model directories.
        runtime = null;
        models = null;
    }

    static boolean insideManagedFolder(Path parent) {
        for (Path item : parent) {
            String name = item.toString();
            if (name.equalsIgnoreCase("MuoniumPlayer-cache") || name.equalsIgnoreCase("MuoniumPlayer-runtime")
                    || name.equalsIgnoreCase("MuoniumPlayer-models")) return true;
        }
        return false;
    }

    boolean forbidden(Path parent) {
        return system != null && parent.startsWith(system)
                || parent.startsWith(instance.resolve("config/muonium"))
                || parent.startsWith(instance.resolve("MuoniumPlayer"));
    }

    Path component(String name) {
        Path relative = Path.of(name);
        if (relative.isAbsolute() || !relative.normalize().equals(relative) || relative.getNameCount() < 2)
            throw new IllegalArgumentException("Invalid component path");
        Path base;
        if (relative.startsWith("runtime")) {
            base = relative.getName(1).toString().startsWith("models-v1-") ? models : runtime;
        } else if (relative.startsWith("assets")) {
            base = mode == Mode.PORTABLE || runtime == null || system == null ? null : system.resolve("assets");
        } else throw new IllegalArgumentException("Unknown component group");
        if (base == null) return null;
        Path result = base.resolve(relative.subpath(1, relative.getNameCount()));
        for (Path p = result; p != null && p.startsWith(base); p = p.getParent())
            if (Files.isSymbolicLink(p)) throw new IllegalArgumentException("Linked component path");
        return result;
    }
}

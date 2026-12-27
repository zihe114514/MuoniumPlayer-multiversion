package com.muoniumplayer.core.settings;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;

/** Import original player preferences into the instance only. Never grant a pack shared write access. */
final class StorageMigration {
    static final int VERSION = 1;
    private StorageMigration() {}

    // Shared settings are imported only by the existing explicit import action.
    static void stageLegacy(String name, Path local) {
        String suffix = switch (name) {
            case "hud.json" -> "hud";
            case "player.json" -> "config";
            case "theme.json" -> "theme";
            default -> null;
        };
        if (suffix == null) return;
        preferences(Path.of("muonium_" + (suffix.equals("hud") ? "" : "player_") + suffix + ".json"), local);
        preferences(Path.of("muoniumplayer_" + suffix + ".json"), local);
    }

    static void preferences(Path source, Path target) {
        Path state = target.getParent().resolve("storage/migrations/v" + VERSION);
        Path backup = state.resolve(source.getFileName() + ".backup");
        Path done = state.resolve(source.getFileName() + ".done");
        if (!regular(source) && !regular(backup)) return;
        try {
            Files.createDirectories(state);
            if (!state.toRealPath().equals(state.toAbsolutePath().normalize())) throw new IOException("Linked storage");
            UserStorage.locked(target, () -> {
                if (Files.exists(done, LinkOption.NOFOLLOW_LINKS)) return;
                if (!regular(backup)) {
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) || !regular(source)) return;
                    if (!JsonParser.parseString(Files.readString(source)).isJsonObject())
                        throw new IOException("Invalid legacy preferences");
                    UserStorage.publish(backup, Files.readAllBytes(source));
                }
                byte[] bytes = Files.readAllBytes(backup);
                if (!JsonParser.parseString(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)).isJsonObject())
                    throw new IOException("Invalid backup");
                if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                    Path tmp = Files.createTempFile(target.getParent(), ".migration-", ".tmp");
                    try {
                        Files.write(tmp, bytes);
                        Files.move(tmp, target);
                    } finally { Files.deleteIfExists(tmp); }
                }
                if (regular(target) && Arrays.equals(bytes, Files.readAllBytes(target)))
                    UserStorage.publish(done, UserStorage.revision(target).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            });
        } catch (IOException | RuntimeException failure) {
            System.err.println("[Muonium] Preferences migration deferred: " + source.getFileName());
        }
    }

    private static boolean regular(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }
}

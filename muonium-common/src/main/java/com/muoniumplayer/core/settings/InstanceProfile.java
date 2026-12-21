package com.muoniumplayer.core.settings;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;

/** The grant lives outside the pack. Copying an instance never copies its permission. */
final class InstanceProfile {
    private final Path grant;
    final String id;
    final boolean sharedData;
    final boolean shared;

    InstanceProfile(Path home, Path instance) {
        id = UUID.nameUUIDFromBytes(instance.toAbsolutePath().normalize().toString()
                .getBytes(StandardCharsets.UTF_8)).toString();
        grant = home == null ? null : home.resolve("instances").resolve(id + ".profile");
        sharedData = home != null && (hasJson(home.resolve("config")) || hasJson(home.resolve("userdata")));
        shared = consent();
    }

    private static boolean hasJson(Path dir) {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return false;
        try (var entries = Files.newDirectoryStream(dir, "*.json")) {
            for (Path file : entries) {
                if (!file.getFileName().toString().startsWith(".")
                        && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return true;
            }
        } catch (IOException | SecurityException | java.nio.file.DirectoryIteratorException unavailable) {
            System.err.println("[Muonium] Cannot inspect shared preferences");
        }
        return false;
    }

    private boolean consent() {
        if (grant == null || Files.isSymbolicLink(grant.getParent())
                || !Files.isRegularFile(grant, LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            return Files.size(grant) == 6 && "shared".equals(Files.readString(grant));
        } catch (IOException unavailable) {
            return false;
        }
    }

    void choose(boolean local) throws IOException {
        if (grant == null) throw new IOException("No system storage");
        Files.createDirectories(grant.getParent());
        if (!grant.getParent().toRealPath().equals(grant.getParent()) || Files.isSymbolicLink(grant))
            throw new IOException("Unsafe instance profile path");
        UserStorage.publish(grant, (local ? "local" : "shared").getBytes(StandardCharsets.UTF_8));
    }
}

package com.muoniumplayer.core.settings;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;

/** The grant lives outside the pack. Copying an instance never copies its permission. */
final class InstanceProfile {
    public static final int GUIDE_VERSION = 4;
    private final Path grant;
    final String receipt;
    final String id;
    final boolean sharedData;
    final boolean shared;
    final boolean explicitLocal;

    InstanceProfile(Path home, Path instance) {
        this(home, instance, deviceKey(home));
    }

    InstanceProfile(Path home, Path instance, String device) {
        String key = device + "\n" + instance.toAbsolutePath().normalize();
        id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
        grant = home == null ? null : home.resolve("instances").resolve(id + ".profile");
        sharedData = home != null && (hasJson(home.resolve("config")) || hasJson(home.resolve("userdata")));
        String saved = readReceipt(instance.resolve("config/muonium/onboarding.json"));
        receipt = saved == null ? UUID.randomUUID().toString() : saved;
        shared = saved != null && consent("shared:" + receipt);
        explicitLocal = saved != null && consent("local");
    }

    // The random seed stays in the OS profile. Only a derived instance identifier goes in packs.
    private static String deviceKey(Path home) {
        String host = System.getenv("COMPUTERNAME");
        if (host == null || host.isBlank()) host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            try { host = Files.readString(Path.of("/etc/hostname")).strip(); }
            catch (IOException | SecurityException unavailable) { host = ""; }
        }
        if (home == null) return host.isBlank() ? UUID.randomUUID().toString() : host;
        Path seed = home.resolve("instances/device-v1");
        try {
            Files.createDirectories(seed.getParent());
            if (!seed.getParent().toRealPath().equals(seed.getParent())) throw new IOException("Unsafe directory");
            if (Files.notExists(seed, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Files.writeString(seed, UUID.randomUUID().toString(), java.nio.file.StandardOpenOption.CREATE_NEW);
                } catch (java.nio.file.FileAlreadyExistsException concurrentCreation) {
                    // Another instance initialized the same user profile.
                }
            }
            if (Files.isRegularFile(seed, LinkOption.NOFOLLOW_LINKS) && Files.size(seed) == 36) {
                return host + ":" + UUID.fromString(Files.readString(seed));
            }
        } catch (IOException | RuntimeException unavailable) {
            System.err.println("[Muonium] Device marker unavailable, keeping this session local.");
        }
        return UUID.randomUUID().toString();
    }

    private String readReceipt(Path file) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 4096) return null;
            var root = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (root.get("schemaVersion").getAsInt() != GUIDE_VERSION) return null;
            String scope = root.get("scope").getAsString();
            if (!scope.equals(id + "-local") && !scope.equals(id + "-shared")) return null;
            return UUID.fromString(root.get("receipt").getAsString()).toString();
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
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

    private boolean consent(String expected) {
        if (grant == null || Files.isSymbolicLink(grant.getParent())
                || !Files.isRegularFile(grant, LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            return Files.size(grant) == expected.length() && expected.equals(Files.readString(grant));
        } catch (IOException unavailable) {
            return false;
        }
    }

    void choose(boolean local) throws IOException {
        if (grant == null) throw new IOException("No system storage");
        Files.createDirectories(grant.getParent());
        if (!grant.getParent().toRealPath().equals(grant.getParent()) || Files.isSymbolicLink(grant))
            throw new IOException("Unsafe instance profile path");
        UserStorage.publish(grant, (local ? "local" : "shared:" + receipt).getBytes(StandardCharsets.UTF_8));
    }
}

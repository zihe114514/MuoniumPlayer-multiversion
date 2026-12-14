package com.muoniumplayer.core.settings;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Locale;
import java.util.Map;

/** Desktop accounts belong to the OS user. Media maintenance never traverses this tree. */
public final class AccountStorage {
    private AccountStorage() {}

    static File directory(File local) {
        if (Boolean.getBoolean("muonium.accounts.instanceOnly")) return local;
        try {
            Path target = resolve(System.getProperty("os.name", ""), System.getProperty("user.home"),
                    System.getenv(), new File("/system/build.prop").isFile());
            if (target == null) return local;
            privateDirectory(target);
            return target.toFile();
        } catch (IOException | RuntimeException unavailable) {
            System.err.println("[Music] User account directory unavailable, using instance storage.");
            return local;
        }
    }

    static Path resolve(String osName, String home, Map<String, String> env, boolean android) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.contains("android") || android || !env.getOrDefault("ANDROID_ROOT", "").isBlank()
                || !env.getOrDefault("ANDROID_DATA", "").isBlank()) return null;
        if (home == null || home.isBlank() || !Path.of(home).isAbsolute()) return null;
        Path user = Path.of(home);
        Path root;
        if (os.contains("mac") || os.contains("darwin")) root = user.resolve("Library/Caches");
        else if (os.startsWith("windows")) root = absolute(env.get("LOCALAPPDATA"), user.resolve("AppData/Local"));
        else root = absolute(env.get("XDG_CACHE_HOME"), user.resolve(".cache"));
        return root.resolve("MuoniumPlayer/auth").normalize();
    }

    private static Path absolute(String value, Path fallback) {
        if (value == null || value.isBlank()) return fallback;
        Path path = Path.of(value);
        return path.isAbsolute() ? path : fallback;
    }

    private static void privateDirectory(Path target) throws IOException {
        if (Files.isSymbolicLink(target.getParent()) || Files.isSymbolicLink(target)) {
            throw new IOException("Account directory cannot be a symlink");
        }
        if (target.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            var permissions = PosixFilePermissions.fromString("rwx------");
            Files.createDirectories(target, PosixFilePermissions.asFileAttribute(permissions));
            Files.setPosixFilePermissions(target, permissions);
        } else Files.createDirectories(target);
        if (!Files.isWritable(target)) throw new IOException("Account directory is read only");
    }

    /** A unique temporary file prevents concurrent instances from truncating each other's writes. */
    public static void save(Path target, String contents) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, ".account-", ".tmp");
        try {
            Files.writeString(temp, contents);
            publish(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // One JVM cannot hold two overlapping locks. Serialize just the final rename here,
    // and coordinate other game processes through a stable, per-file lock.
    private static synchronized void publish(Path temp, Path target) throws IOException {
        Path lock = target.resolveSibling("." + target.getFileName() + ".lock");
        try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var guard = channel.lock()) {
            try {
                Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            Path marker = target.resolveSibling("." + target.getFileName() + ".imported");
            if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
                try { Files.createFile(marker); }
                catch (java.nio.file.FileAlreadyExistsException concurrent) { /* marked */ }
            }
        }
    }

    /** Import a known file once. Deleting the active copy on sign-out must not revive a stale login. */
    static void importOnce(Path target, Path... candidates) {
        Path marker = target.resolveSibling("." + target.getFileName() + ".imported");
        if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                for (Path old : candidates) {
                    if (!Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(old.getParent())) continue;
                    privateDirectory(target.getParent());
                    Path temp = Files.createTempFile(target.getParent(), ".import-", ".tmp");
                    try {
                        try (var input = Files.newInputStream(old); var output = Files.newOutputStream(temp)) {
                            input.transferTo(output);
                        }
                        Files.move(temp, target);
                    } finally {
                        Files.deleteIfExists(temp);
                    }
                    break;
                }
            }
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) Files.createFile(marker);
        } catch (java.nio.file.FileAlreadyExistsException concurrentImport) {
            // The other instance installed its copy first.
        } catch (IOException | SecurityException failure) {
            System.err.println("[Music] Account import deferred, original retained: " + target.getFileName());
        }
    }
}

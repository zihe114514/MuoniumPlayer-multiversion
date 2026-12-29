package com.muoniumplayer.core.download;

import com.muoniumplayer.core.ncm.music.CacheGuard;
import com.muoniumplayer.core.settings.UserStorage;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Only immutable, version-pinned components are eligible for promotion from an instance. */
public final class ComponentStorage {
    private ComponentStorage() {}

    public static File library() {
        return UserStorage.component("runtime/libs", new File("config/muonium/libs"));
    }

    public static File backend() {
        return UserStorage.component("runtime/qishui/windows-x64/1.3.0/qishui-backend",
                new File("config/muonium/qishui-backend"));
    }

    private record Sample(String path, long at, long bytes) {}
    private static final java.util.Map<String, Sample> samples = new java.util.concurrent.ConcurrentHashMap<>();

    /** Only the catalog worker calls this. Count component files, never an arbitrary user-selected parent. */
    static long footprint(String id, String location) {
        if (location == null || location.isBlank()) return 0;
        long now = System.nanoTime();
        Sample last = samples.get(id);
        if (last != null && location.equals(last.path) && now - last.at < 60_000_000_000L) return last.bytes;
        try {
            Path file = Path.of(location);
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Files.size(file);
            if (!Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) return 0;
            long bytes = 0;
            if (id.equals("fonts")) {
                for (String font : new String[]{"notosanskr_regular.ttf", "notosanskr_bold.ttf"}) {
                    Path path = file.resolve(font);
                    if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) bytes += Files.size(path);
                }
            } else if (!UserStorage.componentScope(location).equals("自定义") || id.equals("folia-runtime")) {
                try (var stream = Files.walk(file, 12)) {
                    var iterator = stream.iterator();
                    while (iterator.hasNext()) {
                        Path path = iterator.next();
                        if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) bytes += Files.size(path);
                    }
                }
            }
            samples.put(id, new Sample(location, now, bytes));
            return bytes;
        } catch (IOException | RuntimeException unavailable) { return 0; }
    }

    public static File state(String name) {
        Path root = Path.of("config", "muonium");
        Path file = root.resolve(name).normalize();
        if (!file.startsWith(root) || file.equals(root)) throw new IllegalArgumentException("Invalid instance path");
        return file.toFile();
    }

    /** Only for manual discovery of downloaded model files. */
    public static File[] importFolders() {
        String home = System.getProperty("user.home", "");
        return new File[]{new File(home, "Downloads"), new File(home, "下载"), new File("."), new File(home, "Desktop")};
    }

    public static CacheGuard lock(File folder, String component) throws IOException {
        Path path = folder.toPath().toAbsolutePath().normalize();
        Files.createDirectories(path);
        if (!path.equals(path.toRealPath())) throw new IOException("Unsafe component directory");
        return CacheGuard.writer(path, component);
    }

    public static boolean verified(Path path, long bytes, String sha) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != bytes
                || !path.toAbsolutePath().normalize().equals(path.toRealPath())) return false;
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
            return HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(sha);
        } catch (java.security.NoSuchAlgorithmException missing) { throw new IOException(missing); }
    }

    /** Read-only import from the Windows launcher's content-addressed component cache.
     * Only pinned, public dependencies live here. The active installation and its locks stay in charge. */
    public static Path prepared(String sha) {
        if (sha == null || !sha.matches("[0-9a-f]{64}") || !System.getProperty("os.name", "").startsWith("Windows")) return null;
        String local = System.getenv("LOCALAPPDATA");
        if (local == null || local.isBlank()) return null;
        try {
            Path root = Path.of(local);
            return root.isAbsolute() ? root.resolve("MuoniumPlayer/runtime/prepared-v1").resolve(sha) : null;
        } catch (InvalidPathException unavailable) { return null; }
    }

    /** Must be called by a worker holding the component lock. Never move a user's local copy. */
    public static boolean reuse(File local, File destination, long bytes, String sha) throws IOException {
        Path target = destination.toPath().toAbsolutePath().normalize();
        if (verified(target, bytes, sha)) return true;
        var candidates = new java.util.LinkedHashSet<>(UserStorage.previousComponents(target));
        candidates.add(local.toPath().toAbsolutePath().normalize());
        Path ready = prepared(sha);
        if (ready != null) candidates.add(ready);
        candidates.remove(target);
        for (Path source : candidates) {
            if (verified(source, bytes, sha)) {
                promote(source, target, bytes, sha);
                return true;
            }
        }
        return false;
    }

    private static void promote(Path source, Path target, long bytes, String sha) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), ".import-", ".tmp");
        try {
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            if (!verified(temp, bytes, sha)) throw new IOException("Component changed while importing");
            try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
    }
}

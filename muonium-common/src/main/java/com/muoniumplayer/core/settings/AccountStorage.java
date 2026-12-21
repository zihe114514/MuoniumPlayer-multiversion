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
        if (UserStorage.localOnly()) return local;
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

    private static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Windows");
    private static Path protectedRoot;
    private static Path originalRoot;
    private static boolean providerUnavailable;
    private static final Map<Path, byte[]> versions = new java.util.HashMap<>();
    private static final byte[] ABSENT = new byte[0];
    private static final Map<Path, Path> oldCopies = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String cleanup;
    private static volatile boolean legacy;
    private static volatile boolean failed;

    static File vault(File old) {
        if (!WINDOWS && resolve(System.getProperty("os.name", ""), System.getProperty("user.home"),
                System.getenv(), Files.exists(Path.of("/system/build.prop"))) == null) return old;
        originalRoot = old.toPath().toAbsolutePath().normalize();
        File parent = !WINDOWS && UserStorage.ROOT != null && old.isAbsolute()
                ? UserStorage.ROOT.resolve("auth").toFile() : old;
        File vault = new File(parent, "vault-v1");
        protectedRoot = vault.toPath().toAbsolutePath().normalize();
        return vault;
    }

    public static String status() {
        if (failed) return "凭据保护异常或其他实例已更新，请重启后检查";
        if (cleanup != null) return cleanup;
        if (protectedRoot == null) return "当前平台沿用原凭据格式，未加密";
        String platform = WINDOWS ? "Windows 用户级加密" : System.getProperty("os.name").startsWith("Mac")
                ? "macOS 钥匙串" : "Linux Secret Service";
        return legacy ? platform + " · 旧明文仍保留，请勿分享" : platform;
    }

    /** Only remove a registered old file after comparing it to a verified, still readable vault entry. */
    public static void cleanVerifiedCopies() {
        if (protectedRoot == null) return;
        cleanup = "正在核对旧凭据…";
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            int removed = 0;
            for (var entry : oldCopies.entrySet()) {
                try {
                    if (cleanOne(entry.getKey(), entry.getValue())) removed++;
                } catch (IOException | RuntimeException unavailable) {
                    System.err.println("[Music] Retaining unverified legacy credentials.");
                }
            }
            cleanup = "已清理 " + removed + " 份旧凭据，不一致的副本保留";
        });
    }

    private static synchronized boolean cleanOne(Path old, Path target) throws IOException {
        if (!old.toAbsolutePath().normalize().equals(old.toRealPath()) || !target.toAbsolutePath().normalize().equals(target.toRealPath()))
            return false;
        boolean[] deleted = {false};
        UserStorage.locked(old, () -> UserStorage.locked(target, () -> {
            if (!Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return;
            if (java.util.Arrays.equals(Files.readAllBytes(old), crypt(Files.readAllBytes(target), false))) {
                Path marker = old.resolveSibling("." + old.getFileName() + ".imported");
                if (!Files.exists(marker)) Files.createFile(marker);
                deleted[0] = Files.deleteIfExists(old);
            }
        }));
        return deleted[0];
    }

    private static final ThreadLocal<Boolean> writeRejected = ThreadLocal.withInitial(() -> false);
    public static void beginLogout() { writeRejected.remove(); }
    public static boolean rejectedLogout() {
        boolean result = writeRejected.get();
        writeRejected.remove();
        return result;
    }
    private static final ThreadLocal<Boolean> remote = ThreadLocal.withInitial(() -> false);
    private static final java.util.Set<Path> damaged = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile String recovery;

    public static boolean remoteLogout() { return remote.get(); }

    public static void memoryOnlyLogout(Runnable action) {
        if (remoteLogout()) return;
        remote.set(true);
        try { action.run(); } finally { remote.remove(); }
    }

    static File privateSetting(File old) {
        if (protectedRoot == null) return old;
        // Do not share executable source scripts or proxy endpoints with unrelated instances.
        String id = java.util.UUID.nameUUIDFromBytes(old.toPath().toAbsolutePath().normalize().getParent().toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        Path path = protectedRoot.resolve("instances").resolve(id).resolve(old.getName());
        importProtected(path, new Path[]{old.toPath()});
        return path.toFile();
    }

    public static String recoveryStatus() {
        return recovery != null ? recovery : damaged.isEmpty() ? "凭据完整性检查" : "有 " + damaged.size() + " 份凭据无法解密";
    }

    public static void recover() {
        if (protectedRoot == null) { recovery = "当前环境未启用系统加密"; return; }
        recovery = "正在复核凭据…";
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            int isolated = 0;
            for (Path path : java.util.List.copyOf(damaged)) {
                try { if (quarantine(path)) isolated++; }
                catch (IOException | RuntimeException failure) { failed = true; }
            }
            recovery = isolated > 0 ? "已隔离 " + isolated + " 份密文，重启后请重新登录"
                    : damaged.isEmpty() ? "未发现损坏的凭据" : "系统密钥暂不可用，已保留原凭据";
        });
    }

    private static synchronized boolean quarantine(Path path) throws IOException {
        if (!WINDOWS || !protectedFile(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false;
        checkDirectory(path);
        boolean[] result = {false};
        UserStorage.locked(path, () -> {
            byte[] data = Files.readAllBytes(path);
            // Require working DPAPI before touching an unreadable entry.
            crypt(crypt(new byte[]{1}, true), false);
            try { crypt(data, false); damaged.remove(path); }
            catch (IOException invalid) {
                Path marker = path.resolveSibling("." + path.getFileName() + ".imported");
                if (Files.notExists(marker)) Files.createFile(marker);
                Files.move(path, path.resolveSibling(path.getFileName() + ".recovery-" + java.util.UUID.randomUUID()));
                versions.remove(path);
                damaged.remove(path);
                result[0] = true;
            }
        });
        return result[0];
    }

    static boolean protectedFile(Path path) {
        return protectedRoot != null && path.toAbsolutePath().normalize().startsWith(protectedRoot);
    }

    private static void checkDirectory(Path file) throws IOException {
        Path dir = file.toAbsolutePath().normalize().getParent();
        privateDirectory(dir);
        if (!dir.toRealPath().equals(dir)) throw new IOException("Unsafe vault directory");
    }

    private static byte[] crypt(byte[] bytes, boolean encrypt) throws IOException {
        try {
            if (!WINDOWS) {
                if (providerUnavailable) throw new IOException("System credentials unavailable");
                try { return DesktopSecrets.transform(protectedRoot, bytes, encrypt); }
                catch (IOException | RuntimeException failure) {
                    failed = providerUnavailable = true;
                    throw new IOException("System credential protection unavailable", failure);
                }
            }
            return encrypt ? com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(bytes, 1)
                    : com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(bytes, 1);
        } catch (RuntimeException | LinkageError unavailable) {
            failed = true;
            throw new IOException("Windows credential protection unavailable", unavailable);
        }
    }

    public static synchronized byte[] read(Path path) throws IOException {
        if (!protectedFile(path)) return Files.readAllBytes(path);
        checkDirectory(path);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing credential");
        byte[] cipher = Files.readAllBytes(path);
        byte[] plain;
        try { plain = crypt(cipher, false); }
        catch (IOException e) { damaged.add(path); throw e; }
        if (!remoteLogout()) versions.put(path, cipher);
        return plain;
    }

    public static String text(Path path) throws IOException {
        return new String(read(path), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static synchronized void change(Path path, byte[] plain) throws IOException {
        checkDirectory(path);
        UserStorage.locked(path, () -> {
            byte[] previous = versions.getOrDefault(path, ABSENT);
            if (Files.isSymbolicLink(path) || (Files.exists(path)
                    ? previous == ABSENT || !java.util.Arrays.equals(previous, Files.readAllBytes(path))
                    : previous != ABSENT)) {
                failed = true;
                throw new IOException("Credential changed in another instance");
            }
            if (plain != null && previous != ABSENT && java.util.Arrays.equals(plain, crypt(previous, false))) return;
            Path marker = path.resolveSibling("." + path.getFileName() + ".imported");
            if (!Files.exists(marker)) Files.createFile(marker);
            if (plain == null) {
                Files.deleteIfExists(path);
                versions.put(path, ABSENT);
            } else {
                byte[] cipher = crypt(plain, true);
                if (!java.util.Arrays.equals(plain, crypt(cipher, false))) throw new IOException("Credential verification failed");
                UserStorage.publish(path, cipher);
                versions.put(path, cipher);
            }
        });
    }

    public static void remove(Path path) throws IOException {
        if (remoteLogout()) return;
        try {
            if (protectedFile(path)) change(path, null);
            else Files.deleteIfExists(path);
        } catch (IOException failure) {
            writeRejected.set(true);
            throw failure;
        }
    }

    private static synchronized void importProtected(Path target, Path[] candidates) {
        try {
            checkDirectory(target);
            Path old = originalRoot.resolve(protectedRoot.relativize(target.toAbsolutePath().normalize()));
            Path oldMarker = old.resolveSibling("." + old.getFileName() + ".imported");
            Path marker = target.resolveSibling("." + target.getFileName() + ".imported");
            var sources = new java.util.ArrayList<Path>();
            sources.add(old);
            if (!Files.exists(oldMarker)) sources.addAll(java.util.Arrays.asList(candidates));
            for (Path source : sources) {
                if (!source.toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize())
                        && Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                    oldCopies.put(source.toAbsolutePath().normalize(), target);
                    legacy = true;
                }
            }
            UserStorage.locked(target, () -> {
                if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] cipher = Files.readAllBytes(target);
                    try { crypt(cipher, false); }
                    catch (IOException failure) { damaged.add(target); throw failure; }
                    versions.put(target, cipher);
                    legacy |= Files.isRegularFile(old);
                    return;
                }
                if (Files.exists(marker)) return;
                for (Path source : sources) {
                    if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(source.getParent())) continue;
                    legacy = true;
                    byte[] plain = Files.readAllBytes(source);
                    byte[] cipher = crypt(plain, true);
                    if (!java.util.Arrays.equals(plain, crypt(cipher, false))) throw new IOException("Credential verification failed");
                    UserStorage.publish(target, cipher);
                    versions.put(target, cipher);
                    break;
                }
                if (Files.exists(target) || Files.exists(oldMarker)) Files.createFile(marker);
            });
        } catch (IOException | RuntimeException problem) {
            failed = true;
            versions.remove(target);
            System.err.println("[Music] Credential import deferred: " + target.getFileName());
        }
    }

    /** A unique temporary file prevents concurrent instances from truncating each other's writes. */
    public static void save(Path target, String contents) throws IOException {
        if (remoteLogout()) return;
        if (protectedFile(target)) {
            try { change(target, contents.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
            catch (IOException failure) { writeRejected.set(true); throw failure; }
            return;
        }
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
        if (protectedFile(target)) { importProtected(target, candidates); return; }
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

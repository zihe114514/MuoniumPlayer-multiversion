package com.muoniumplayer.core.settings;

import java.io.File;
import java.io.IOException;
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
        Path target = processDirectory();
        // This legacy source is never a destination. Android has a separate instance directory.
        return target == null ? local : target.toFile();
    }

    /** A standalone installation can own a separate profile, including legacy import sources. */
    static Path processDirectory() {
        if (Boolean.getBoolean("muonium.storage.privateProfile")) {
            return Path.of("MuoniumPlayer", "auth").toAbsolutePath().normalize();
        }
        return resolve(System.getProperty("os.name", ""), System.getProperty("user.home"),
                System.getenv(), androidMarker());
    }

    static Path sharedVault(Path systemHome) {
        return systemHome.resolve("auth").resolve("vault-v1");
    }

    static boolean androidMarker() {
        return Files.exists(Path.of("/system/build.prop"))
                || System.getProperty("os.version", "").toLowerCase(Locale.ROOT).contains("android");
    }

    static boolean android(String os, Map<String, String> env, boolean marker) {
        return marker || os.toLowerCase(Locale.ROOT).contains("android")
                || !env.getOrDefault("ANDROID_ROOT", "").isBlank()
                || !env.getOrDefault("ANDROID_DATA", "").isBlank();
    }

    static Path resolve(String osName, String home, Map<String, String> env, boolean android) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (android(os, env, android)) return null;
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
    private static volatile boolean failed;
    private static volatile boolean cleanupFailed;
    private static volatile boolean reauthenticate;

    static File vault(File old) {
        originalRoot = old.toPath().toAbsolutePath().normalize();
        File vault = UserStorage.LAYOUT.vault == null
                ? new File(old, "unavailable") : UserStorage.LAYOUT.vault.toFile();
        protectedRoot = vault.toPath().toAbsolutePath().normalize();
        return vault;
    }

    public static String status() {
        if (UserStorage.LAYOUT.vault == null) return "系统用户目录不可用，已停止账号读写";
        if (failed) return "凭据保护异常或其他实例已更新，请重启后检查";
        if (protectedRoot == null) return "凭据保险库尚未初始化，禁止写入";
        if (UserStorage.LAYOUT.androidAccounts) return "安卓实例明文保存，请勿分享账号目录";
        String platform = WINDOWS ? "Windows 用户级加密" : System.getProperty("os.name").startsWith("Mac")
                ? "macOS 钥匙串" : "Linux Secret Service";
        return platform;
    }

    public static String cleanupStatus() {
        if (cleanupFailed) return "存在被占用或不安全的旧路径，关闭其他实例后重启重试";
        if (reauthenticate) return "旧凭据已失效，请重新登录";
        return "启动时自动清除旧凭据，不保留副本";
    }

    private static final ThreadLocal<Boolean> writeRejected = ThreadLocal.withInitial(() -> false);
    public static void beginLogout() { writeRejected.remove(); }
    public static boolean rejectedLogout() {
        boolean result = writeRejected.get();
        writeRejected.remove();
        return result;
    }
    private static final ThreadLocal<Boolean> remote = ThreadLocal.withInitial(() -> false);

    public static boolean remoteLogout() { return remote.get(); }

    public static void memoryOnlyLogout(Runnable action) {
        if (remoteLogout()) return;
        remote.set(true);
        try { action.run(); } finally { remote.remove(); }
    }

    static File privateSetting(File old) {
        if (protectedRoot == null) throw new IllegalStateException("Credential vault not initialized");
        // Do not share executable source scripts or proxy endpoints with unrelated instances.
        String id = java.util.UUID.nameUUIDFromBytes(old.toPath().toAbsolutePath().normalize().getParent().toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        Path path = protectedRoot.resolve("instances").resolve(id).resolve(old.getName());
        if (!UserStorage.LAYOUT.androidAccounts) importProtected(path, new Path[]{old.toPath()});
        return path.toFile();
    }

    static boolean protectedFile(Path path) {
        return protectedRoot != null && path.toAbsolutePath().normalize().startsWith(protectedRoot);
    }

    private static void checkDirectory(Path file) throws IOException {
        if (UserStorage.LAYOUT.vault == null) throw new IOException("System account directory unavailable");
        Path dir = file.toAbsolutePath().normalize().getParent();
        if (UserStorage.LAYOUT.androidAccounts) {
            // Emulated storage may advertise POSIX attributes but reject chmod.
            if (!androidFiles.contains(file.toAbsolutePath().normalize()))
                throw new IOException("Only registered Android login files may use plaintext");
            Path current = UserStorage.LAYOUT.instance.toRealPath();
            for (Path part : current.relativize(dir)) {
                current = current.resolve(part);
                if (Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(current);
                if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS) || !current.equals(current.toRealPath()))
                    throw new IOException("Unsafe instance account directory");
            }
        } else privateDirectory(dir);
        if (!dir.toRealPath().equals(dir)) throw new IOException("Unsafe vault directory");
    }

    private static final java.util.Set<Path> androidFiles = new java.util.HashSet<>();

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
        if (!protectedFile(path)) throw new IOException("Credential read outside the vault");
        checkDirectory(path);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing credential");
        byte[] cipher = Files.readAllBytes(path);
        byte[] plain;
        try { plain = UserStorage.LAYOUT.androidAccounts ? cipher.clone() : crypt(cipher, false); }
        catch (IOException e) { failed = true; throw e; }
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
            if (plain != null && previous != ABSENT && java.util.Arrays.equals(plain,
                    UserStorage.LAYOUT.androidAccounts ? previous : crypt(previous, false))) return;
            if (!UserStorage.LAYOUT.androidAccounts) {
                Path marker = path.resolveSibling("." + path.getFileName() + ".imported");
                if (!Files.exists(marker)) Files.createFile(marker);
            }
            if (plain == null) {
                Files.deleteIfExists(path);
                versions.put(path, ABSENT);
                ProfileChanges.published(path);
            } else {
                byte[] cipher = UserStorage.LAYOUT.androidAccounts ? plain : crypt(plain, true);
                if (!UserStorage.LAYOUT.androidAccounts && !java.util.Arrays.equals(plain, crypt(cipher, false))) throw new IOException("Credential verification failed");
                UserStorage.publish(path, cipher);
                versions.put(path, cipher);
            }
        });
    }

    /** A peer removed this entry. Drop the old revision so a later explicit login can be saved. */
    public static synchronized void acknowledgeRemoval(Path path) {
        if (protectedFile(path) && Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            versions.put(path, ABSENT);
        }
    }

    public static void remove(Path path) throws IOException {
        if (remoteLogout()) return;
        try {
            if (protectedFile(path)) change(path, null);
            else throw new IOException("Credential removal outside the vault");
        } catch (IOException failure) {
            writeRejected.set(true);
            throw failure;
        }
    }

    static void clearSidecars(Path config) {
        // Only the mod's dedicated browser databases. Never touch the system browser.
        Path profile = config.toAbsolutePath().normalize().getParent().getParent()
                .resolve("MuoniumPlayer/auth/youtube-browser-profile/Default");
        for (String name : new String[]{"Cookies", "Network/Cookies", "Login Data"}) {
            for (String suffix : new String[]{"", "-journal", "-wal", "-shm"}) erase(profile.resolve(name + suffix));
        }
        Path backend = config.resolve("qishui-backend");
        erase(backend.resolve("qishui-cookie.txt"));
        for (String name : new String[]{"config.json", "config.json.tmp"}) {
            Path file = backend.resolve(name);
            try {
                if (!regular(file)) continue;
                UserStorage.locked(file, () -> {
                    if (!regular(file)) return;
                    var data = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                    if (data.remove("cookie") != null)
                        UserStorage.publish(file, data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                });
            } catch (IOException | RuntimeException denied) { cleanupFailed = true; }
        }
        erase(config.resolve("qishui-bridge/state.json"));
    }

    private static boolean regular(Path path) throws IOException {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && path.toAbsolutePath().normalize().equals(path.toRealPath());
    }

    private static void erase(Path path) {
        try {
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return;
            if (!regular(path)) { cleanupFailed = true; return; }
            Files.deleteIfExists(path);
        } catch (IOException | SecurityException denied) { cleanupFailed = true; }
    }

    /** Exact registered names only. Never traverse a browser profile, external folder or unowned link. */
    private static void purgeCopies(Path source, boolean includeOriginal) {
        Path dir = source.toAbsolutePath().normalize().getParent();
        if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) return;
        String name = source.getFileName().toString();
        try {
            if (!dir.toRealPath().equals(dir)) { cleanupFailed = true; return; }
            if (includeOriginal) erase(source);
            for (String suffix : new String[]{".bak", ".backup", ".old", ".tmp", ".previous", ".pending"}) {
                erase(dir.resolve(name + suffix));
                erase(dir.resolve("." + name + suffix));
            }
            try (var files = Files.newDirectoryStream(dir, name + ".recovery-*")) {
                for (Path copy : files) {
                    String id = copy.getFileName().toString().substring(name.length() + 10);
                    if (id.matches("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")) erase(copy);
                }
            }
        } catch (IOException | SecurityException denied) { cleanupFailed = true; }
    }

    private static synchronized void importProtected(Path target, Path[] candidates) {
        if (UserStorage.LAYOUT.vault == null) return;
        // A new isolated scope must never consume or purge another scope’s credentials.
        if (!UserStorage.LAYOUT.sharedAccounts) {
            try {
                checkDirectory(target);
                UserStorage.locked(target, () -> {
                    if (regular(target)) versions.put(target, Files.readAllBytes(target));
                });
            } catch (IOException error) { failed = true; }
            return;
        }
        Path relative = protectedRoot.relativize(target.toAbsolutePath().normalize());
        Path old = originalRoot.resolve(relative);
        Path oldMarker = old.resolveSibling("." + old.getFileName() + ".imported");
        Path marker = target.resolveSibling("." + target.getFileName() + ".imported");
        var plainSources = new java.util.LinkedHashSet<Path>();
        plainSources.add(old);
        for (Path source : candidates) plainSources.add(source.toAbsolutePath().normalize());
        plainSources.remove(target.toAbsolutePath().normalize());
        Path oldVault = originalRoot.resolve("vault-v1").resolve(relative);
        if (candidates.length > 0 && (candidates[0].startsWith(Path.of("MuoniumPlayer", "auth")) || relative.startsWith("instances")))
            oldVault = Path.of("MuoniumPlayer", "auth", "vault-v1").toAbsolutePath().normalize().resolve(relative);
        final Path legacyVault = oldVault;
        Path isolated = protectedRoot.getParent().resolve("isolated").resolve(UserStorage.instanceScope())
                .resolve("vault-v1").resolve(relative);
        boolean previousVault = !oldVault.equals(target.toAbsolutePath().normalize());
        try {
            checkDirectory(target);
            UserStorage.locked(target, () -> {
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    if (!regular(target)) throw new IOException("Unsafe credential target");
                    byte[] cipher = Files.readAllBytes(target);
                    try { crypt(cipher, false); }
                    catch (IOException unreadable) {
                        reauthenticate = true;
                        if (!Files.exists(marker)) Files.createFile(marker);
                        Files.delete(target);
                        versions.put(target, ABSENT);
                        return;
                    }
                    versions.put(target, cipher);
                    if (!Files.exists(marker)) Files.createFile(marker);
                    return;
                }
                if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
                byte[] value = null;
                if (WINDOWS && regular(isolated)) value = crypt(Files.readAllBytes(isolated), false);
                if (value == null && previousVault && WINDOWS && regular(legacyVault)) value = crypt(Files.readAllBytes(legacyVault), false);
                if (value == null) for (Path source : plainSources) {
                    if (!source.equals(old) && Files.exists(oldMarker)) continue;
                    if (regular(source)) { value = Files.readAllBytes(source); break; }
                }
                if (value == null && !Files.exists(oldMarker)) return;
                Files.createFile(marker);
                if (value == null) return;
                try {
                    byte[] cipher = crypt(value, true);
                    if (!java.util.Arrays.equals(value, crypt(cipher, false))) throw new IOException("Verification failed");
                    UserStorage.publish(target, cipher);
                    versions.put(target, cipher);
                } finally { java.util.Arrays.fill(value, (byte) 0); }
            });
        } catch (IOException | RuntimeException problem) {
            failed = reauthenticate = true;
            versions.remove(target);
            System.err.println("[Music] Credential protection failed. Sign in again.");
        } finally {
            for (Path source : plainSources) purgeCopies(source, true);
            if (previousVault) purgeCopies(legacyVault, true);
            purgeCopies(target, false);
        }
    }

    /** Only registered Android accounts use plaintext. Desktop provider failures remain fatal. */
    public static void save(Path target, String contents) throws IOException {
        if (remoteLogout()) return;
        try {
            if (!protectedFile(target)) throw new IOException("Credential path outside the vault");
            change(target, contents.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException failure) {
            writeRejected.set(true);
            throw failure;
        }
    }

    static synchronized void importOnce(Path target, Path... candidates) {
        if (!protectedFile(target)) throw new IllegalArgumentException("Credential import outside the vault");
        if (UserStorage.LAYOUT.androidAccounts) androidFiles.add(target.toAbsolutePath().normalize());
        importProtected(target, candidates);
    }
}

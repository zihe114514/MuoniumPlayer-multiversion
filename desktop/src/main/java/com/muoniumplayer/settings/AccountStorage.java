package com.muoniumplayer.settings;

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
    private static boolean providerUnavailable;
    private static final Map<Path, byte[]> versions = new java.util.HashMap<>();
    private static final byte[] ABSENT = new byte[0];
    private static volatile boolean failed;
    private static volatile boolean cleanupFailed;
    private static volatile boolean reauthenticate;

    static File vault(File old) {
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
        return "首次升级只导入未注销的旧版加密账号";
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
        if (!UserStorage.LAYOUT.androidAccounts) importProtected(path);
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

    /**
     * The Windows app used a private encrypted vault through 3.3.0. Never overwrite the
     * shared account or undo an explicit logout when an old profile still exists.
     * Opening a vault from a different runtime must never delete its encrypted bytes.
     */
    private static synchronized void importProtected(Path target) {
        if (UserStorage.LAYOUT.vault == null) return;
        try {
            checkDirectory(target);
            UserStorage.locked(target, () -> {
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    if (!regular(target)) throw new IOException("Unsafe credential target");
                    byte[] existing = Files.readAllBytes(target);
                    if (!UserStorage.LAYOUT.androidAccounts) {
                        byte[] verified = crypt(existing, false);
                        java.util.Arrays.fill(verified, (byte) 0);
                    }
                    versions.put(target, existing);
                    return;
                }
                if (!UserStorage.LAYOUT.sharedAccounts || !WINDOWS) return;
                Path marker = target.resolveSibling("." + target.getFileName() + ".imported");
                if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;
                Path relative = protectedRoot.relativize(target.toAbsolutePath().normalize());
                Path legacy = UserStorage.LAYOUT.instance.resolve("MuoniumPlayer/auth/portable/vault-v1")
                        .resolve(relative);
                if (!regular(legacy) || legacy.equals(target)) return;
                // Old versions kept a compatibility cookie alongside the combined QQ/NetEase file.
            // Do not splice an old fallback into an already selected identity.
            String sibling = switch (relative.toString()) {
                case "netease_cookie.txt" -> "music_auth.json";
                case "music_auth.json" -> "netease_cookie.txt";
                default -> null;
            };
            if (sibling != null && (Files.exists(protectedRoot.resolve(sibling), LinkOption.NOFOLLOW_LINKS)
                    || Files.exists(protectedRoot.resolve("." + sibling + ".imported"), LinkOption.NOFOLLOW_LINKS))) {
                Files.createFile(marker);
                return;
            }

            for (String provider : owners(relative)) {
                    if (Files.exists(protectedRoot.resolve(".logout-" + provider), LinkOption.NOFOLLOW_LINKS)) {
                        Files.createFile(marker);
                        return;
                    }
                }
                byte[] encrypted = Files.readAllBytes(legacy);
                byte[] verified = crypt(encrypted, false);
                try {
                    if (verified.length == 0) return;
                    UserStorage.publish(target, encrypted);
                    versions.put(target, encrypted);
                    Files.createFile(marker);
                } finally {
                    java.util.Arrays.fill(verified, (byte) 0);
                }
            });
        } catch (IOException | RuntimeException problem) {
            failed = reauthenticate = true;
            versions.remove(target);
            System.err.println("[Music] Existing account could not be opened. Stored credentials were retained.");
        }
    }

    private static String[] owners(Path relative) {
        String name = relative.getName(0).toString();
        if (name.equals("music_auth.json")) return new String[]{"NETEASE", "QQ"};
        String platform = name.split("[_.-]", 2)[0].toUpperCase(Locale.ROOT);
        return new String[]{platform};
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

    static synchronized void importOnce(Path target) {
        if (!protectedFile(target)) throw new IllegalArgumentException("Credential import outside the vault");
        if (UserStorage.LAYOUT.androidAccounts) androidFiles.add(target.toAbsolutePath().normalize());
        importProtected(target);
    }
}

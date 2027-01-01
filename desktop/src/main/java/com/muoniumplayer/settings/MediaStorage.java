package com.muoniumplayer.settings;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import com.muoniumplayer.util.other.multithreading.MultiThreadingUtil;

/** A selected parent always contains a dedicated, marked cache. It is never itself a cleanup target. */
public final class MediaStorage {
    private static final Path SETTINGS = Path.of("config", "muonium", "storage");
    private static final Path LOCATION = locationRecord();

    private static Path locationRecord() {
        if (UserStorage.MEDIA_HOME == null) return SETTINGS.resolve("cache-location-v1.txt");
        Path root = UserStorage.MEDIA_HOME;
        Path state = root.resolve("state/storage");
        try {
            Files.createDirectories(state);
            if (!state.toRealPath().equals(state)) throw new IOException("Unsafe state directory");
            for (String name : new String[]{"cache-location-v1.txt", "cache-previous-shared-v1.txt"}) {
                Path old = root.resolve(name);
                if (Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS))
                    UserStorage.locked(old, () -> {
                        if (Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS) && Files.notExists(state.resolve(name)))
                            Files.move(old, state.resolve(name));
                    });
            }
            return state.resolve("cache-location-v1.txt");
        } catch (IOException | RuntimeException failure) {
            return root.resolve("cache-location-v1.txt");
        }
    }
    private static final Path LEGACY = SETTINGS.resolve("cache-parent.txt");
    private static final Path INSTANCE_CHOICE = SETTINGS.resolve("cache-location-v1.txt");
    private static final Path SHARED_PREVIOUS = LOCATION.resolveSibling("cache-previous-shared-v1.txt");
    private static volatile boolean prompt;
    private static boolean asked;


    public static boolean firstChoice() {
        if (!prompt || asked) return false;
        asked = true;
        return true;
    }

    private static File reserve(Path root) throws IOException {
        Path base = root.toAbsolutePath().normalize();
        checkDirectory(base);
        checkDirectory(base.resolve(".locks"));
        Path music = base.resolve("music");
        checkDirectory(music);
        MediaCacheSpace.require(music, 0);
        return root.toFile();
    }

    // Files.isWritable also resolves the volume root on Windows. Test real cache operations instead.
    private static void checkDirectory(Path dir) throws IOException {
        Files.createDirectories(dir);
        if (!dir.toRealPath().equals(dir) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unsafe cache path");
        Path probe = Files.createTempFile(dir, ".write-", ".tmp");
        try {
            Files.write(probe, new byte[]{1}, LinkOption.NOFOLLOW_LINKS);
        } finally {
            Files.deleteIfExists(probe);
        }
    }

    // A launcher may start the game through a junction. Resolve only the instance itself.
    private static Path instanceCache(Path game, Path local) throws IOException {
        Path instance = game.toAbsolutePath().normalize();
        Path real = instance.toRealPath();
        Path base = local.toAbsolutePath().normalize();
        if (!base.startsWith(instance)) throw new IOException("Cache outside game directory");
        Path target = real.resolve(instance.relativize(base));
        Path parent = Files.createDirectories(target.getParent());
        if (!parent.toRealPath().equals(parent)) throw new IOException("Unsafe instance cache parent");
        return real.equals(instance) ? local : target;
    }

    private static final Path MEMORY = SETTINGS.resolve("memory-audio");
    private static final String MARK = ".muonium-media-v1";
    private static final AtomicBoolean SAVING = new AtomicBoolean();
    private static volatile boolean memory = Files.isRegularFile(MEMORY);
    private static boolean fallbackActive;
    private static volatile String notice;
    private static volatile String next;
    private static final Path PREVIOUS = SETTINGS.resolve("previous-cache-v1.txt");
    private static volatile String loadedChoice;
    public static String choice() {
        if (picking()) return "选择中…";
        if (loadedChoice == null || loadedChoice.isEmpty()) return "请选择";
        return switch (loadedChoice) {
            case "MC" -> "播放器目录";
            case "USER" -> "默认共享目录";
            default -> "自定义";
        };
    }

    public static void selectChoice(String value) {
        if (PICKING.get() || SAVING.get()) return;
        switch (value) {
            case "播放器目录" -> select(null);
            case "自定义" -> browse();
            case "默认共享目录" -> selectUser();
            default -> throw new IllegalArgumentException("Unknown media location");
        }
    }

    public static boolean upgradeEnabled() { return !"MC".equals(loadedChoice) && !prompt && !fallbackActive && UserStorage.MEDIA_HOME != null; }

    private static Path resolveChoice(String value, Path local) throws IOException {
        if (value.equals("MC")) return local;
        if (value.equals("USER") && UserStorage.MEDIA_HOME != null) return UserStorage.MEDIA_HOME.resolve("cache");
        return child(Path.of(value), false);
    }

    private static String oldChoice() throws IOException {
        for (Path old : new Path[]{INSTANCE_CHOICE, LEGACY}) {
            if (old.equals(LOCATION) || !Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS)) continue;
            String value = Files.readString(old).strip();
            if (value.equals("MC") || value.equals("USER")) return value;
            return child(Path.of(value), false).getParent().toString();
        }
        return "";
    }

    /** Called on the migration worker. Never trust arbitrary paths from a copied instance. */
    public static Set<Path> legacyRoots() {
        Set<Path> roots = new LinkedHashSet<>();
        Path local = Path.of("MuoniumPlayer/cache").toAbsolutePath().normalize();
        roots.add(local);
        roots.add(Path.of("config/muonium/cache").toAbsolutePath().normalize());
        for (Path record : new Path[]{PREVIOUS, SHARED_PREVIOUS, LEGACY, INSTANCE_CHOICE}) {
            if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                String value = Files.readString(record).strip();
                if (record.equals(LEGACY) || record.equals(INSTANCE_CHOICE)) {
                    roots.add(resolveChoice(value, local).toAbsolutePath().normalize());
                } else {
                    Path path = Path.of(value);
                    if (path.equals(local) || UserStorage.MEDIA_HOME != null && path.equals(UserStorage.MEDIA_HOME.resolve("cache"))
                            || path.isAbsolute() && path.getParent() != null && path.equals(child(path.getParent(), false))) roots.add(path);
                }
            } catch (IOException | RuntimeException ignored) {
                // A disconnected old disk cannot invalidate the active selection.
            }
        }
        return roots;
    }

    private static String currentChoice() throws IOException {
        return Files.isRegularFile(LOCATION, LinkOption.NOFOLLOW_LINKS) ? Files.readString(LOCATION).strip() : "";
    }

    private MediaStorage() {}

    static File root(File fallback) {
        Path local = fallback.toPath();
        try {
            if (UserStorage.LAYOUT.mode == StorageManager.Mode.PORTABLE) {
                loadedChoice = "MC";
            } else {
                loadedChoice = loadChoice();
                // An unconfigured PC keeps the existing app cache. Don't change the game's choice.
                if (loadedChoice.isEmpty()) loadedChoice = "MC";
            }
            prompt = loadedChoice.isEmpty();
            if (!prompt && !loadedChoice.equals("MC")) return reserve(resolveChoice(loadedChoice, local));
        } catch (IOException | RuntimeException invalid) {
            fallbackActive = true;
            notice = "原缓存不可用，本次使用播放器目录，原设置已保留";
            System.err.println("[Music] Selected cache unavailable, trying instance: " + invalid.getClass().getSimpleName());
        }
        try {
            return reserve(instanceCache(UserStorage.LAYOUT.instance, local));
        } catch (IOException | RuntimeException failure) {
            fallbackActive = true;
            System.err.println("[Music] Instance cache unavailable, trying temporary storage: " + failure.getClass().getSimpleName());
        }
        Path session = null;
        try {
            session = Files.createTempDirectory("muonium-session-").toRealPath();
            notice = "播放器缓存不可用，本次使用独立临时目录";
            return reserve(session);
        } catch (IOException | RuntimeException unavailable) {
            // Never persist emergency playback mode or import the user's library into a temp folder.
            memory = true;
            notice = "磁盘缓存不可用，本次已开启仅内存播放";
            System.err.println("[Music] Temporary cache unavailable, using memory: " + unavailable.getClass().getSimpleName());
            // Non-audio caches still need an isolated path, even if no directory can be created.
            if (session == null) session = UserStorage.LAYOUT.instance.resolve(".muonium-session-" + java.util.UUID.randomUUID());
            return session.toFile();
        }
    }

    private static String loadChoice() throws IOException {
        String choice = currentChoice();
        if (!choice.isEmpty()) return choice;
        String legacy = oldChoice();
        if (legacy.isEmpty()) return "";
        Files.createDirectories(LOCATION.getParent());
        UserStorage.locked(LOCATION, () -> {
            if (currentChoice().isEmpty()) UserStorage.publish(LOCATION, legacy.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });
        return currentChoice();
    }

    static Path child(Path parent, boolean create) throws IOException {
        if (!parent.isAbsolute()) throw new IOException("请选择绝对路径");
        Path base = parent.toRealPath();
        if (!Files.isDirectory(base)) throw new IOException("请选择文件夹");
        Path userAuth = AccountStorage.resolve(System.getProperty("os.name", ""), System.getProperty("user.home"),
                System.getenv(), Files.exists(Path.of("/system/build.prop")));
        if (userAuth != null && base.startsWith(userAuth)) throw new IOException("不能在账号目录中创建缓存");
        if (UserStorage.LAYOUT.forbidden(base)
                || (UserStorage.LAYOUT.runtime != null && base.startsWith(UserStorage.LAYOUT.runtime))
                || (UserStorage.LAYOUT.models != null && base.startsWith(UserStorage.LAYOUT.models))
                || base.startsWith(Path.of("MuoniumPlayer", "auth").toAbsolutePath().normalize())
                || base.startsWith(Path.of("config", "muonium").toAbsolutePath().normalize()))
            throw new IOException("不能在凭据或配置目录中创建缓存");
        Path destination = base.resolve("MuoniumPlayer-cache");
        if ((Files.exists(destination) && !destination.equals(destination.toRealPath())) || Files.isSymbolicLink(destination) || Files.isDirectory(destination)
                && !Files.isRegularFile(destination.resolve(MARK), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("同名文件夹未由本播放器创建，请另选位置");
        }
        if (create && !Files.exists(destination)) {
            Files.createDirectory(destination);
            Files.createFile(destination.resolve(MARK));
        }
        // Both selection and startup call reserve() before accepting this destination.
        if (!Files.isRegularFile(destination.resolve(MARK), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("缓存目录已移动");
        return destination;
    }

    public static boolean memoryOnly() { return memory; }

    public static void toggleMemory() {
        if (!SAVING.compareAndSet(false, true)) return;
        MultiThreadingUtil.runAsync(() -> {
            try {
                Files.createDirectories(SETTINGS);
                if (memory) Files.deleteIfExists(MEMORY);
                else Files.writeString(MEMORY, "1");
                memory = !memory;
                notice = memory ? "内存播放已开启，从下次取流生效" : "已恢复缓存加速";
            } catch (IOException | RuntimeException error) {
                notice = "播放模式保存失败，请检查配置目录";
            } finally { SAVING.set(false); }
        });
    }

    private static final AtomicBoolean PICKING = new AtomicBoolean();

    public static boolean picking() { return PICKING.get(); }

    public static void browse() {
        browseFolder("选择 MuoniumPlayer 缓存所在文件夹", MediaStorage::select, text -> notice = text);
    }

    static void browseFolder(String title, java.util.function.Consumer<Path> accept,
                             java.util.function.Consumer<String> feedback) {
        if (SAVING.get() || !PICKING.compareAndSet(false, true)) return;
        Thread picker = new Thread(() -> {
            try {
                if (System.getProperty("os.name", "").startsWith("Windows")) {
                    Path path = WindowsFolderPicker.choose();
                    if (path != null) accept.accept(path);
                    else feedback.accept("已取消，位置未变");
                    return;
                }
                // LWJGL exposes the platform folder dialog even in headless game JVMs.
                var dialog = Class.forName("org.lwjgl.util.tinyfd.TinyFileDialogs")
                        .getMethod("tinyfd_selectFolderDialog", CharSequence.class, CharSequence.class);
                String selected = (String) dialog.invoke(null, title,
                        ConfigPaths.CACHE_DIR.getAbsoluteFile().getParent());
                if (selected == null || selected.isBlank()) {
                    feedback.accept("已取消，位置未变");
                    return;
                }
                accept.accept(Path.of(selected));
            } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError failure) {
                feedback.accept("系统文件夹选择器不可用，原位置已保留");
            } finally { PICKING.set(false); }
        }, "Muonium-FolderPicker");
        picker.setDaemon(true);
        picker.start();
    }

    public static void selectUser() { choose(null, true); }
    public static void select(Path parent) { choose(parent, false); }

    private static void choose(Path parent, boolean user) {
        if (UserStorage.LAYOUT.mode == StorageManager.Mode.PORTABLE) {
            notice = "便携模式使用播放器目录";
            return;
        }
        if (!SAVING.compareAndSet(false, true)) return;
        MultiThreadingUtil.runAsync(() -> {
            try {
                if (user && UserStorage.MEDIA_HOME == null) throw new IOException("System storage unavailable");
                Path destination = parent != null ? child(parent, true)
                        : user ? UserStorage.MEDIA_HOME.resolve("cache")
                        : instanceCache(UserStorage.LAYOUT.instance, Path.of("MuoniumPlayer/cache"));
                String value = parent != null ? destination.getParent().toString() : user ? "USER" : "MC";
                Files.createDirectories(LOCATION.getParent());
                Path original = ConfigPaths.CACHE_DIR.toPath().toAbsolutePath().normalize();
                Path proposed = destination.toAbsolutePath().normalize();
                if (!original.equals(proposed) && (original.startsWith(proposed) || proposed.startsWith(original)))
                    throw new IOException("Overlapping cache roots");
                reserve(proposed);
                Files.createDirectories(SETTINGS);
                UserStorage.locked(LOCATION, () -> {
                    if (!java.util.Objects.equals(currentChoice(), loadedChoice)) throw new IOException("Concurrent location change");
                    if (!original.equals(proposed)) {
                        byte[] previous = original.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        UserStorage.publish(PREVIOUS, previous);
                        if (!original.equals(Path.of("MuoniumPlayer/cache").toAbsolutePath().normalize()))
                            UserStorage.publish(SHARED_PREVIOUS, previous);
                        else Files.deleteIfExists(SHARED_PREVIOUS);
                    }
                    UserStorage.publish(LOCATION, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    loadedChoice = value;
                });
                next = original.equals(proposed) ? null : proposed.toString();
                notice = parent != null && UserStorage.MEDIA_HOME == null ? "系统用户目录不可用，本次选择只保存在此实例" : null;
            } catch (IOException | RuntimeException failure) {
                notice = "未更改 · 请检查目录权限或重启以加载其他实例的选择";
            } finally { SAVING.set(false); }
        });
    }

    public static String location() {
        return next == null ? "当前 · " + ConfigPaths.CACHE_DIR.getAbsolutePath() : "重启后 · " + next;
    }

    public static String selectedPath() { return next == null ? ConfigPaths.CACHE_DIR.getAbsolutePath() : next; }

    public static String notice() { return SAVING.get() ? "正在保存…" : notice; }
}

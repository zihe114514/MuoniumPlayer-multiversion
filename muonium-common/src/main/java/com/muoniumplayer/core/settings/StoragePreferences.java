package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only the storage mode may live in the instance. Component paths require a trusted user profile. */
public final class StoragePreferences {
    private StoragePreferences() {}
    record Selection(String mode, String runtimeParent, String modelsParent) {}
    record Profile(Path path, boolean local) {}
    private record LocalMode(String mode) {}
    static final Selection DEFAULT = new Selection("shared", "", "");
    private static final Gson JSON = new Gson();
    private static final AtomicBoolean saving = new AtomicBoolean();
    private static volatile Selection next;
    private static volatile String notice = "";

    static Profile file(Path system, Path game) throws IOException {
        if (system == null) return new Profile(StorageManager.instanceStorage(game).resolve("mode-v1.json"), true);
        var id = UUID.nameUUIDFromBytes(game.toAbsolutePath().normalize().toString().getBytes(StandardCharsets.UTF_8));
        return new Profile(system.resolve("instances").resolve(id + ".storage.json"), false);
    }

    static Selection read(Profile profile) throws IOException {
        Path path = profile.path;
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return DEFAULT;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !path.equals(path.toRealPath())
                || Files.size(path) > 32768) throw new IOException("Invalid preferences path");
        try {
            String data = Files.readString(path);
            Selection value;
            if (profile.local) {
                LocalMode saved = JSON.fromJson(data, LocalMode.class);
                if (saved == null) throw new IOException("Missing instance mode");
                value = new Selection(saved.mode, "", "");
            } else {
                value = JSON.fromJson(data, Selection.class);
            }
            if (value == null || value.runtimeParent == null || value.modelsParent == null
                    || !java.util.Set.of("shared", "isolated", "portable").contains(value.mode))
                throw new IOException("Invalid mode");
            return value;
        } catch (RuntimeException bad) { throw new IOException("Invalid storage settings", bad); }
    }

    static Selection load(Path system) {
        try {
            return next = read(file(system, Path.of("")));
        } catch (IOException | SecurityException unavailable) {
            notice = "存储偏好无法读取，本次使用便携模式";
            return next = new Selection("portable", "", "");
        }
    }

    static void write(Profile profile, Selection value) throws IOException {
        Path path = profile.path;
        Files.createDirectories(path.getParent());
        if (!path.getParent().equals(path.getParent().toRealPath()) || Files.isSymbolicLink(path))
            throw new IOException("Unsafe storage preferences");
        String data = JSON.toJson(profile.local ? new LocalMode(value.mode) : value);
        UserStorage.publish(path, data.getBytes(StandardCharsets.UTF_8));
    }

    public static String modeLabel() {
        var layout = UserStorage.LAYOUT;
        String value = System.getProperty("muonium.storage.mode", next.mode);
        return switch (value.toLowerCase(java.util.Locale.ROOT)) {
            case "shared" -> "标准共享";
            case "isolated" -> "独立实例";
            default -> "便携模式";
        };
    }

    public static String status() {
        if (saving.get()) return "正在保存…";
        if (!notice.isEmpty()) return notice;
        if (UserStorage.LAYOUT.vault == null) return "配置使用游戏目录 · 登录存储已停用";
        if (UserStorage.LAYOUT.androidAccounts) return "配置使用游戏目录 · 登录信息按实例明文保存";
        if (Boolean.getBoolean("muonium.storage.instanceOnly")) return "启动器已启用旧实例参数";
        return "当前 · " + ConfigPaths.accountLocation();
    }

    public static void selectMode(String label) {
        String mode = switch (label) {
            case "标准共享" -> "shared";
            case "独立实例" -> "isolated";
            case "便携模式" -> "portable";
            default -> throw new IllegalArgumentException(label);
        };
        save("mode", mode);
    }

    public static String folder(boolean model) {
        var layout = UserStorage.LAYOUT;
        String parent = System.getProperty("muonium.storage." + (model ? "modelsParent" : "runtimeParent"),
                model ? next.modelsParent : next.runtimeParent);
        boolean inGame = modeLabel().equals("便携模式") || layout.system == null && parent.isEmpty();
        return (model ? "默认模型位置" : "运行组件位置") + " · " +
                (inGame ? "游戏目录" : parent.isEmpty() ? "跟随默认" : parent);
    }

    public static void browse(boolean model) {
        if (UserStorage.SYSTEM_HOME == null) {
            notice = "无系统用户目录，无法自定义组件和模型位置";
            return;
        }
        MediaStorage.browseFolder(model ? "选择模型父目录" : "选择组件父目录", path ->
                save(model ? "modelsParent" : "runtimeParent", path.toString()), text -> notice = text);
    }
    public static void reset(boolean model) { save(model ? "modelsParent" : "runtimeParent", ""); }

    private static void save(String key, String value) {
        var layout = UserStorage.LAYOUT;
        if (System.getProperty("muonium.storage." + key) != null || Boolean.getBoolean("muonium.storage.instanceOnly")) {
            notice = "启动器参数优先，请先移除对应参数";
            return;
        }
        boolean local = layout.system == null;
        if (local && !key.equals("mode")) {
            notice = "组件和模型使用游戏目录";
            return;
        }
        if (!saving.compareAndSet(false, true)) return;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            try {
                if (!key.equals("mode") && !value.isEmpty()) {
                    Path parent = Path.of(value);
                    if (!parent.isAbsolute() || !parent.equals(parent.toRealPath()) || !Files.isDirectory(parent)
                            || !Files.isWritable(parent) || layout.forbidden(parent)
                            || StorageManager.insideManagedFolder(parent)) throw new IOException("Invalid parent");
                    Path child = parent.resolve(key.equals("modelsParent") ? "MuoniumPlayer-models" : "MuoniumPlayer-runtime");
                    if (Files.exists(child, LinkOption.NOFOLLOW_LINKS) && (!child.equals(child.toRealPath())
                            || !Files.isRegularFile(child.resolve(".managed-v1"), LinkOption.NOFOLLOW_LINKS)
                            || !Files.isWritable(child))) throw new IOException("Unmanaged directory");
                }
                Profile profile = file(layout.system, layout.instance);
                Path path = profile.path;
                Files.createDirectories(path.getParent());
                if (!path.getParent().equals(path.getParent().toRealPath())) throw new IOException("Linked profile");
                UserStorage.locked(path, () -> {
                    Selection old = read(profile);
                    Selection update = new Selection(key.equals("mode") ? value : old.mode,
                            key.equals("runtimeParent") ? value : old.runtimeParent,
                            key.equals("modelsParent") ? value : old.modelsParent);
                    write(profile, update);
                    next = update;
                });
                notice = local ? "已保存到游戏目录，重启生效" : "已保存，重启生效 · 原目录保留";
            } catch (IOException | RuntimeException invalid) {
                notice = "保存失败，请检查目录权限、同名文件夹和偏好文件";
            } finally { saving.set(false); }
        });
    }
}

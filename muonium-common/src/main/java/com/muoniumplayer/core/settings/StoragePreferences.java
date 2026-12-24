package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Per-instance launcher preferences outside the modpack. No login data or scripts. */
public final class StoragePreferences {
    private StoragePreferences() {}
    record Selection(String mode, String runtimeParent, String modelsParent) {}
    static final Selection DEFAULT = new Selection("shared", "", "");
    private static final Gson JSON = new Gson();
    private static final AtomicBoolean saving = new AtomicBoolean();
    private static volatile Selection next;
    private static volatile String notice = "";

    static Path file(Path system, Path game) {
        var id = UUID.nameUUIDFromBytes(game.toAbsolutePath().normalize().toString().getBytes(StandardCharsets.UTF_8));
        return system.resolve("instances").resolve(id + ".storage.json");
    }

    static Selection read(Path path) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return DEFAULT;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !path.equals(path.toRealPath())
                || Files.size(path) > 32768) throw new IOException("Invalid preferences path");
        try {
            Selection value = JSON.fromJson(Files.readString(path), Selection.class);
            if (value == null || value.runtimeParent == null || value.modelsParent == null
                    || !java.util.Set.of("shared", "isolated", "portable").contains(value.mode))
                throw new IOException("Invalid mode");
            return value;
        } catch (RuntimeException bad) { throw new IOException("Invalid storage settings", bad); }
    }

    static Selection load(Path system) {
        try {
            return next = system == null ? DEFAULT : read(file(system, Path.of("")));
        } catch (IOException unavailable) {
            notice = "存储偏好无法读取，本次使用便携模式";
            return next = new Selection("portable", "", "");
        }
    }

    static void write(Path path, Selection value) throws IOException {
        Files.createDirectories(path.getParent());
        if (!path.getParent().equals(path.getParent().toRealPath()) || Files.isSymbolicLink(path))
            throw new IOException("Unsafe storage preferences");
        UserStorage.publish(path, JSON.toJson(value).getBytes(StandardCharsets.UTF_8));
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
        if (UserStorage.SYSTEM_HOME == null) return "系统目录不可用，登录存储已停用";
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
        return (model ? "默认模型位置" : "运行组件位置") + " · " +
                (modeLabel().equals("便携模式") ? "游戏目录" : parent.isEmpty() ? "跟随默认" : parent);
    }

    public static void browse(boolean model) {
        MediaStorage.browseFolder(model ? "选择模型父目录" : "选择组件父目录", path ->
                save(model ? "modelsParent" : "runtimeParent", path.toString()), text -> notice = text);
    }
    public static void reset(boolean model) { save(model ? "modelsParent" : "runtimeParent", ""); }

    private static void save(String key, String value) {
        var layout = UserStorage.LAYOUT;
        if (layout.system == null) { notice = "系统目录不可用，偏好未保存"; return; }
        if (System.getProperty("muonium.storage." + key) != null || Boolean.getBoolean("muonium.storage.instanceOnly")) {
            notice = "启动器参数优先，请先移除对应参数";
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
                Path path = file(layout.system, layout.instance);
                Files.createDirectories(path.getParent());
                if (!path.getParent().equals(path.getParent().toRealPath())) throw new IOException("Linked profile");
                UserStorage.locked(path, () -> {
                    Selection old = read(path);
                    Selection update = new Selection(key.equals("mode") ? value : old.mode,
                            key.equals("runtimeParent") ? value : old.runtimeParent,
                            key.equals("modelsParent") ? value : old.modelsParent);
                    write(path, update);
                    next = update;
                });
                notice = "已保存，重启生效 · 原目录保留";
            } catch (IOException | RuntimeException invalid) {
                notice = "保存失败，请检查目录权限、同名文件夹和偏好文件";
            } finally { saving.set(false); }
        });
    }
}

package com.muoniumplayer.core.settings;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import com.muoniumplayer.core.utils.logging.PrivateData;

/** Only explicitly listed data files are eligible for migration. */
public final class UserStorage {
    // Resolve before registering paths. Legacy instanceOnly retains its media-only semantics.
    static final Path SYSTEM_HOME = root();
    static final StorageManager LAYOUT = StorageManager.current(SYSTEM_HOME);
    static final Path MEDIA_HOME = LAYOUT.settings;
    private static final InstanceProfile PROFILE = new InstanceProfile(MEDIA_HOME, Path.of(""));

    public static final int GUIDE_VERSION = InstanceProfile.GUIDE_VERSION;
    public static String receipt() { return PROFILE.receipt; }
    public static String instanceScope() { return PROFILE.id + (MEDIA_HOME == null ? "-local" : "-shared"); }
    public static boolean usingSharedSettings() { return ROOT != null; }
    public static boolean hasSharedSettings() { return PROFILE.sharedData; }
    public static boolean savingChoice() { return busy.get(); }

    private static final Path LOCAL = Path.of("config", "muonium");
    // The instance override applies only to preferences and media.
    static final Path ROOT = MEDIA_HOME;
    private static final Map<Path, JsonObject> snapshots = new HashMap<>();

    private static final Set<Path> registered = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile String message;
    private static final Set<Path> preferences = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static Path backupDirectory() {
        return ROOT == null ? LOCAL.resolve("storage/backups").toAbsolutePath() : ROOT.resolve("backups");
    }

    public static String managementStatus() {
        if (ROOT == null) return message == null ? "当前使用实例目录" : message;
        return busy.get() ? "正在处理…" : message == null ? "共享配置与用户数据" : message;
    }

    public enum Action { BACKUP, RESTORE, IMPORT, IMPORT_SETTINGS, RESET }

    private static volatile boolean legacySettings;

    static boolean legacySetting(Path root, Path target, Path source) {
        if (root == null || !target.startsWith(root.resolve("config"))
                || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(source.getParent())) return false;
        try (var reader = Files.newBufferedReader(source)) {
            JsonObject data = new Gson().fromJson(reader, JsonObject.class);
            return data != null && data.size() > 0;
        } catch (IOException | JsonParseException invalid) {
            return false;
        }
    }

    public static boolean hasInstanceSettings() { return legacySettings; }

    public static void manage(Action action) {
        if (ROOT == null && (action == Action.IMPORT || action == Action.IMPORT_SETTINGS)) {
            message = "实例模式已使用本地文件";
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            try {
                Path backups = backupDirectory();
                Files.createDirectories(backups);
                if (!backups.toRealPath().equals(backups)) throw new IOException("Unsafe backup path");
                Path manual = backups.resolve("manual.json");
                locked(manual, () -> {
                    Gson gson = new Gson();
                    if (Files.isSymbolicLink(manual)) throw new IOException("Linked backup");
                    JsonObject archive = action == Action.RESTORE
                            ? gson.fromJson(Files.readString(manual), JsonObject.class) : new JsonObject();
                    if (archive == null) throw new IOException("Invalid backup");
                    int count = 0;
                    for (Path target : registered) {
                        String name = target.getFileName().toString();
                        if (action == Action.IMPORT_SETTINGS && !legacySetting(ROOT, target, LOCAL.resolve(name))) continue;
                        JsonObject data;
                        if (action == Action.RESET) {
                            if (!preferences.contains(target)) continue;
                            data = new JsonObject();
                        } else if (action == Action.RESTORE) {
                            if (!archive.has(name)) continue;
                            data = archive.getAsJsonObject(name);
                        } else {
                            Path source = action == Action.BACKUP ? target : LOCAL.resolve(name);
                            if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) continue;
                            data = gson.fromJson(Files.readString(source), JsonObject.class);
                        }
                        if (data == null) throw new IOException("Invalid settings");
                        if (action == Action.BACKUP) archive.add(name, PrivateData.backup(data));
                        else {
                            Path pending = target.resolveSibling("." + name + ".pending");
                            locked(target, () -> {
                                if (Files.exists(pending, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Pending restore exists");
                                JsonObject request = new JsonObject();
                                request.addProperty("format", "restore-v1");
                                request.addProperty("expected", revision(target));
                                if (action == Action.IMPORT_SETTINGS && Files.exists(target)) {
                                    JsonObject existing = gson.fromJson(Files.readString(target), JsonObject.class);
                                    if (existing == null) throw new IOException("Invalid shared settings");
                                    for (var entry : data.entrySet()) existing.add(entry.getKey(), entry.getValue());
                                    request.add("data", existing);
                                } else request.add("data", data);
                                publish(pending, gson.toJson(request).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                            });
                        }
                        count++;
                    }
                    if (action == Action.BACKUP && count > 0)
                        publish(manual, gson.toJson(archive).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    message = count == 0 ? "没有匹配的数据" : action == Action.BACKUP
                            ? "已备份 " + count + " 份文件" : "已安排 " + count + " 份文件，关闭所有实例后重启";
                });
            } catch (IOException | RuntimeException error) {
                message = "未全部完成，请检查备份与目录权限";
            } finally { busy.set(false); }
        });
    }

    static String revision(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return "missing";
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unsafe target");
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (java.security.NoSuchAlgorithmException unavailable) { throw new IOException(unavailable); }
    }

    private static Path root() {
        try {
            Path auth = AccountStorage.processDirectory();
            if (auth == null) return null;
            Path root = auth.getParent();
            if (!Boolean.getBoolean("muonium.storage.privateProfile") && !System.getProperty("os.name").startsWith("Windows")) {
                String xdg = System.getenv("XDG_DATA_HOME");
                root = System.getProperty("os.name").startsWith("Mac")
                        ? Path.of(System.getProperty("user.home"), "Library/Application Support/MuoniumPlayer")
                        : (xdg != null && Path.of(xdg).isAbsolute() ? Path.of(xdg)
                        : Path.of(System.getProperty("user.home"), ".local/share")).resolve("MuoniumPlayer");
            }
            Files.createDirectories(root);
            if (Files.isSymbolicLink(root) || !Files.isWritable(root)) return null;
            return root.toRealPath();
        } catch (IOException | RuntimeException e) {
            System.err.println("[Music] Shared storage unavailable, using instance files.");
            return null;
        }
    }

    public static File file(String group, String name) {
        if (!(group.equals("config") || group.equals("userdata")) || !name.endsWith(".json")
                || name.contains("/") || name.contains("\\") || name.contains(":")) throw new IllegalArgumentException();
        Path old = LOCAL.resolve(name);
        if (ROOT != null && group.equals("config")) StorageMigration.stageLegacy(name, old);
        Path target = ROOT == null ? old : ROOT.resolve(group).resolve(name);
        try {
            Files.createDirectories(target.getParent());
            if (!target.getParent().toRealPath().equals(target.getParent().toAbsolutePath().normalize()) || Files.isSymbolicLink(target))
                throw new IOException("Unsafe data path");
            registered.add(target);
            if (group.equals("config")) preferences.add(target);
            if (legacySetting(ROOT, target, old)) legacySettings = true;
            Path pending = target.resolveSibling("." + name + ".pending");
            if (Files.isRegularFile(pending, LinkOption.NOFOLLOW_LINKS)) {
                locked(target, () -> {
                    if (!Files.isRegularFile(pending, LinkOption.NOFOLLOW_LINKS)) return;
                    Gson gson = new Gson();
                    JsonObject request = gson.fromJson(Files.readString(pending), JsonObject.class);
                    if (request == null || !request.has("format") || !"restore-v1".equals(request.get("format").getAsString())
                            || !request.has("expected") || !revision(target).equals(request.get("expected").getAsString())
                            || !(request.get("data") instanceof JsonObject data)) {
                        Files.move(pending, pending.resolveSibling(pending.getFileName() + ".conflict-" + UUID.randomUUID()));
                        message = "检测到新修改，保留了当前数据和冲突副本";
                        return;
                    }
                    if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS))
                        publish(target.resolveSibling("." + name + ".previous"), Files.readAllBytes(target));
                    publish(target, gson.toJson(data).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    Files.delete(pending);
                });
            }
            // Pack defaults stay local. Importing them requires the explicit storage action.
            return target.toFile();
        } catch (IOException e) {
            System.err.println("[Music] Using local copy: " + name);
            return old.toFile();
        }
    }

    public static String componentScope(String location) {
        try {
            Path p = Path.of(location).toAbsolutePath().normalize();
            if (SYSTEM_HOME != null && p.startsWith(SYSTEM_HOME)
                    || LAYOUT.runtime != null && p.startsWith(LAYOUT.runtime)
                    || LAYOUT.models != null && p.startsWith(LAYOUT.models)) return "共享";
            return p.startsWith(LOCAL.toAbsolutePath().normalize()) ? "本实例" : "自定义";
        } catch (InvalidPathException invalid) { return ""; }
    }

    /** Read candidates only. Callers must verify the pinned length and digest before promotion. */
    public static List<Path> previousComponents(Path target) {
        if (SYSTEM_HOME == null || LAYOUT.mode == StorageManager.Mode.PORTABLE) return List.of();
        Path path = target.toAbsolutePath().normalize();
        Path base = SYSTEM_HOME.resolve("runtime");
        if (LAYOUT.models != null && path.startsWith(LAYOUT.models)
                && LAYOUT.models.relativize(path).toString().startsWith("models-v1-"))
            return List.of(base.resolve(LAYOUT.models.relativize(path)));
        if (LAYOUT.runtime != null && path.startsWith(LAYOUT.runtime))
            return List.of(base.resolve(LAYOUT.runtime.relativize(path)));
        return List.of();
    }

    public static File component(String name, File fallback) {
        Path path = LAYOUT.component(name);
        return path == null ? fallback : path.toFile();
    }

    public static File runtime(String name, File fallback) {
        Path dir = LAYOUT.component("runtime/" + name);
        if (dir == null) return fallback;
        try {
            Files.createDirectories(dir);
            if (dir.equals(dir.toRealPath())) return dir.toFile();
        } catch (IOException ignored) {
            System.err.println("[Music] Runtime storage unavailable, using instance directory.");
        }
        return fallback;
    }

    static File directory(String group, String name) {
        Path old = LOCAL.resolve(name);
        if (ROOT == null) return old.toFile();
        Path destination = ROOT.resolve(group).resolve(name);
        try {
            Files.createDirectories(destination);
            if (!destination.toRealPath().equals(destination)) throw new IOException("Unsafe asset path");
            return destination.toFile();
        } catch (IOException | RuntimeException error) {
            System.err.println("[Music] Shared asset import deferred: " + name);
            return old.toFile();
        }
    }

    interface Operation { void run() throws IOException; }

    static synchronized void locked(Path file, Operation action) throws IOException {
        Path lock = file.resolveSibling("." + file.getFileName() + ".lock");
        try (var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
             var guard = channel.lock()) {
            action.run();
        }
    }

    static void publish(Path target, byte[] data) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), ".publish-", ".tmp");
        try {
            Files.write(temp, data);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
        ProfileChanges.published(target);
    }

    static boolean shared(Path path) {
        return ROOT != null && (path.startsWith(ROOT.resolve("config")) || path.startsWith(ROOT.resolve("userdata")));
    }

    static boolean managed(Path path) { return registered.contains(path) || shared(path); }

    static synchronized JsonObject remember(Path path, JsonObject value) {
        if (managed(path) && value != null) snapshots.put(path, value.deepCopy());
        return value;
    }

    public static void clearResume(Path path) throws IOException {
        if (!managed(path)) {
            Files.deleteIfExists(path);
            ResumeFiles.clearQueues(path);
            return;
        }
        locked(path, () -> {
            JsonObject known = snapshots.get(path);
            if (known != null && Files.exists(path) && known.equals(new Gson().fromJson(Files.readString(path), JsonObject.class))) {
                Files.deleteIfExists(path);
                snapshots.remove(path);
                ResumeFiles.clearQueues(path);
            }
        });
    }

    static void write(Path path, Gson gson, JsonObject local) throws IOException {
        locked(path, () -> {
            JsonObject disk = Files.exists(path) ? gson.fromJson(Files.readString(path), JsonObject.class) : new JsonObject();
            writeLocked(path, gson, local, disk);
        });
    }

    static void writeLocked(Path path, Gson gson, JsonObject local, JsonObject disk) throws IOException {
        if (disk == null) throw new IOException("Invalid settings");
        JsonObject base = snapshots.getOrDefault(path, new JsonObject());
        if (disk.has("version") && local.has("version") && disk.get("version").isJsonPrimitive()
                && disk.getAsJsonPrimitive("version").isNumber() && local.get("version").isJsonPrimitive()
                && local.getAsJsonPrimitive("version").isNumber() && disk.get("version").getAsInt() > local.get("version").getAsInt())
            throw new IOException("Newer settings format");
        boolean resume = path.endsWith("playback_resume.json");
        if (resume && disk.has("savedAt") && local.has("savedAt")
                && disk.get("savedAt").getAsLong() > local.get("savedAt").getAsLong()) return;
        // Only a new file needs the entire initial snapshot. Subsequent writers merge their edits.
        JsonObject result = resume || Files.notExists(path, LinkOption.NOFOLLOW_LINKS)
                ? local : mergeFile(path, base, local, disk);
        if (Files.isRegularFile(path) && managed(path)) {
            Path backups = shared(path) ? ROOT.resolve("backups") : LOCAL.resolve("storage/backups").toAbsolutePath();
            Files.createDirectories(backups);
            if (!backups.toRealPath().equals(backups)) throw new IOException("Unsafe backup path");
            Path previous = backups.resolve(path.getFileName());
            if (Files.notExists(previous) || System.currentTimeMillis() - Files.getLastModifiedTime(previous).toMillis() > 86400000L)
                publish(previous, gson.toJson(PrivateData.backup(disk)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        if (!disk.equals(result) || Files.notExists(path)) publish(path, gson.toJson(result).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        remember(path, local);
        if (!base.equals(disk) && !result.equals(local)) ProfileChanges.refreshLater(path);
    }

    // These files contain complete maps of user-owned records. Unlike a settings
    // patch, an omitted known key is a deletion unless another writer changed it.
    static JsonObject mergeFile(Path path, JsonObject base, JsonObject local, JsonObject disk) {
        JsonObject result = merge(base, local, disk, path.endsWith("listening_stats.json"), "");
        if (path.endsWith("player.json")) {
            // The default values of these two preferences are represented by an absent key.
            for (String key : List.of("kuGouPrivUrlFallback", "kuGouAuthStreamDisabled")) {
                if (base.has(key) && !local.has(key) && base.get(key).equals(disk.get(key))) result.remove(key);
            }
            return result;
        }

        boolean attachments = path.endsWith("library_attachments.json");
        if (!attachments && !path.endsWith("library_favorites.json") && !path.endsWith("library_rules.json")
                && !path.endsWith("library_metadata.json") && !path.endsWith("lyric_offsets.json")
                && !path.endsWith("lyric_manual.json")) return result;
        for (var entry : base.entrySet()) {
            String key = entry.getKey();
            if (!local.has(key)) {
                if (entry.getValue().equals(disk.get(key))) result.remove(key);
            } else if (attachments && entry.getValue() instanceof JsonObject before
                    && local.get(key) instanceof JsonObject now && result.get(key) instanceof JsonObject merged) {
                for (String field : List.of("lyrics", "cover")) {
                    if (!now.has(field) && before.has(field) && before.get(field).equals(merged.get(field)))
                        merged.remove(field);
                }
            }
        }
        return result;
    }

    static JsonObject merge(JsonObject base, JsonObject local, JsonObject disk, boolean stats, String field) {
        JsonObject out = disk.deepCopy();
        for (var item : local.entrySet()) {
            String key = item.getKey();
            JsonElement value = item.getValue(), before = base.get(key), current = disk.get(key);
            if (value.equals(before)) continue;
            if (value.isJsonObject() && current instanceof JsonObject target) {
                value = merge(before instanceof JsonObject obj ? obj : new JsonObject(), value.getAsJsonObject(), target, stats, key);
            } else if (stats && (field.equals("listen") || field.equals("likes")) && current != null) {
                value = new JsonPrimitive(current.getAsLong() + value.getAsLong() - (before == null ? 0 : before.getAsLong()));
            } else if (value instanceof JsonArray items && current instanceof JsonArray remote &&
                    (key.equals("playlists") || key.equals("tracks") || key.equals("items"))) {
                value = mergeList(before instanceof JsonArray a ? a : new JsonArray(), items, remote, stats, key);
            } else if (stats && key.equals("hours") && current instanceof JsonArray hours) {
                JsonArray sum = value.getAsJsonArray().deepCopy();
                for (int i = 0; i < Math.min(sum.size(), hours.size()); i++) {
                    long previous = before instanceof JsonArray a && i < a.size() ? a.get(i).getAsLong() : 0;
                    sum.set(i, new JsonPrimitive(hours.get(i).getAsLong() + sum.get(i).getAsLong() - previous));
                }
                value = sum;
            }
            out.add(key, value);
        }
        return out;
    }
    private static Map<String, JsonElement> index(JsonArray items) {
        Map<String, JsonElement> map = new LinkedHashMap<>();
        for (var item : items) {
            String id = item.toString();
            if (item instanceof JsonObject row) {
                JsonObject track = row.get("music") instanceof JsonObject music ? music : row;
                if (track.has("id")) {
                    JsonObject x = track.get("_x") instanceof JsonObject extra ? extra : new JsonObject();
                    id = x.get("source") + "/" + x.get("sourceId") + "/" + track.get("id");
                }
            }
            map.put(id, item);
        }
        return map;
    }

    static JsonArray mergeList(JsonArray base, JsonArray local, JsonArray disk, boolean stats, String field) {
        if (disk.equals(base)) return local;
        var old = index(base);
        var other = index(disk);
        JsonArray out = new JsonArray();
        for (var entry : index(local).entrySet()) {
            String id = entry.getKey();
            var before = old.get(id);
            var current = other.remove(id);
            var item = entry.getValue();
            if (item.equals(before)) {
                if (current != null) out.add(current);
            } else if (item instanceof JsonObject obj && current instanceof JsonObject target) {
                JsonObject original = before instanceof JsonObject b ? b : new JsonObject();
                JsonObject merged = merge(original, obj, target, stats, field);
                if (stats && obj.has("count") && target.has("count")) {
                    merged.addProperty("count", target.get("count").getAsLong() + obj.get("count").getAsLong()
                            - (original.has("count") ? original.get("count").getAsLong() : 0));
                    if (obj.has("last") && target.has("last"))
                        merged.addProperty("last", Math.max(obj.get("last").getAsLong(), target.get("last").getAsLong()));
                }
                out.add(merged);
            } else out.add(item);
        }
        other.forEach((key, item) -> { if (!old.containsKey(key)) out.add(item); });
        return out;
    }
}

package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.io.IOException;
import com.muoniumplayer.core.ncm.music.CacheManager.Candidate;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/** Only generated media inside known subdirectories. No account, download, model or source directories. */
public final class MediaCache {
    public enum Kind {
        AUDIO("歌曲与解码"), ART("封面"), LYRICS("歌词"), ANALYSIS("混音与响度"), TEMP("临时文件");
        public final String title;
        Kind(String title) { this.title = title; }
    }

    public record Track(String key, String title, long bytes, long used) {}
    record Medium(Path file, Kind kind, String key, long bytes, long modified) {}
    public record Usage(long bytes, int files) {}
    public record Snapshot(Map<Kind, Usage> usage, List<Track> tracks, long total, long freed, int skipped, long decodedBytes, Map<Kind, List<Track>> details, Map<Kind, List<Track>> recent) {
        public double fraction(Kind kind) {
            return total == 0 ? 0 : usage.get(kind).bytes / (double) total;
        }
    }

    private static final Pattern AUDIO = Pattern.compile("([a-z0-9_]+_[0-9]+)_[a-zA-Z0-9_-]+(?:\\.【[^.]+】)?\\.([a-zA-Z0-9]+)(?:\\.native-f32\\.decoded\\.wav|\\.decoded\\.wav)?");
    private static final Pattern HASH = Pattern.compile("[a-f0-9]{1,64}\\.(?:json|env|voc\\.f32)");
    private static final Pattern PART = Pattern.compile("(?:mp-(?:pcm|audio)-\\d+\\.stream|[a-zA-Z0-9_.-]+\\.(?:download|part|evicting|jaad-input|decrypted))");
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static volatile Snapshot latest;
    private static volatile long available;
    private static volatile long capacity;
    public static long capacity() { return capacity; }
    public static long available() { return available; }
    private static volatile String status = "正在统计缓存…";
    private static volatile boolean requested;
    private static volatile long refreshAt;

    private MediaCache() {}

    public static Snapshot snapshot() {
        if (!requested || System.nanoTime() - refreshAt >= 0 && !BUSY.get()) refresh();
        return latest;
    }

    public static void importLocal() { migrate(false); }

    public static void migrate(boolean sessions) {
        if (!BUSY.compareAndSet(false, true)) return;
        requested = true;
        status = "正在盘点旧缓存…";
        BackgroundWork.submit(() -> {
            try {
                String report = CacheMigration.run(sessions, text -> status = text);
                Path root = ConfigPaths.CACHE_DIR.toPath();
                latest = scan(root, null, null, path -> false, System.currentTimeMillis());
                capacity = ConfigPaths.CACHE_DIR.getTotalSpace();
                available = ConfigPaths.CACHE_DIR.getUsableSpace();
                status = report.startsWith("已复制 0 B") && !sessions && !report.contains("冲突")
                        ? "媒体缓存 · " + size(latest.total()) + " · " + latest.tracks().size() + " 首" : report;
            } catch (IOException | RuntimeException failure) {
                status = "迁移未完成 · 原文件保留，请检查空间和目录权限";
            } finally {
                refreshAt = System.nanoTime() + 30_000_000_000L;
                BUSY.set(false);
            }
        });
    }

    static List<Medium> inventory(Path root, boolean flat) throws IOException {
        Scan scan = new Scan(root, null, null, p -> false, System.currentTimeMillis());
        scan.inventory = new ArrayList<>();
        scan.flat = flat;
        scan.collect();
        return scan.inventory;
    }

    public static void clearOld(int days) {
        if (days != 7 && days != 30) throw new IllegalArgumentException();
        run(null, null, days);
    }

    public static void clearDecoded() { run(Kind.AUDIO, null, -1); }

    public static boolean busy() { return BUSY.get(); }
    public static String status() { return status; }
    public static void refresh() { run(null, null); }
    public static void clear(Kind kind, String track) { run(Objects.requireNonNull(kind), track); }

    private static void run(Kind kind, String track) { run(kind, track, 0); }

    private static void run(Kind kind, String track, int age) {
        if (!BUSY.compareAndSet(false, true)) return;
        requested = true;
        status = age > 0 ? "正在检查长期未用文件…" : kind == null ? "正在统计缓存…" : "正在清理" + kind.title + "…";
        BackgroundWork.submit(() -> {
            try {
                Snapshot result;
                Scan scan;
                synchronized (MusicAudioCache.class) {
                    scan = new Scan(ConfigPaths.CACHE_DIR.toPath(), kind, track, CloudMusic::audioCacheInUse, System.currentTimeMillis());
                    scan.decodedOnly = age == -1;
                    if (age > 0) scan.before = scan.now - age * 86400000L;
                    result = scan.collect();
                }
                capacity = ConfigPaths.CACHE_DIR.getTotalSpace();
                available = ConfigPaths.CACHE_DIR.getUsableSpace();
                latest = result;
                status = (kind == null && age == 0 ? "媒体缓存 · " + size(result.total) + " · " + result.tracks.size() + " 首"
                        : "已释放 " + size(result.freed) + " · 剩余 " + size(result.total))
                        + (scan.suspect > 0 ? " · 空文件或孤立解码 " + scan.suspect + " 项" : "")
                        + (result.skipped > 0 ? " · 跳过 " + result.skipped + " 项" : "");
                if (age > 0 || kind == Kind.AUDIO) MusicAudioCache.publishMeasuredBytes(MusicAudioCache.totalBytes());
            } catch (IOException | RuntimeException failure) {
                status = "统计未完成，请检查目录权限并刷新";
            } finally {
                refreshAt = System.nanoTime() + 60_000_000_000L;
                BUSY.set(false);
            }
        });
    }

    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        int unit = bytes < (1L << 20) ? 1 : bytes < (1L << 30) ? 2 : 3;
        return String.format(Locale.ROOT, "%.1f %s", bytes / (double) (1L << (unit * 10)),
                unit == 1 ? "KB" : unit == 2 ? "MB" : "GB");
    }

    static Snapshot scan(Path root, Kind clear, String selected, java.util.function.Predicate<Path> inUse,
                         long now) throws IOException {
        synchronized (MusicAudioCache.class) {
            return new Scan(root, clear, selected, inUse, now).collect();
        }
    }



    /** Count sidecars and media outside music/ against the same configured budget. */
    static long audioBudget(Path root, long limit, long now) throws IOException {
        if (limit <= 0) return 0;
        Scan scan = new Scan(root, null, null, CloudMusic::audioCacheInUse, now);
        scan.disposable = new ArrayList<>();
        scan.collect();
        // Rebuildable PCM gets at most a quarter of the media budget, up to one GiB.
        long pcmExcess = Math.max(scan.decodedBytes - CacheManager.decodedBudget(limit), scan.total - limit);
        scan.decoded.sort(Comparator.comparingLong(Candidate::timestamp));
        for (Candidate item : scan.decoded) {
            if (pcmExcess <= 0 || now - item.timestamp() < 60_000L) break;
            if (item.retire(root)) {
                pcmExcess -= item.bytes();
                scan.total -= item.bytes();
                if (!item.path().getParent().equals(root.resolve("music"))) scan.outsideMusic -= item.bytes();
            }
        }
        long excess = scan.total - limit;
        if (excess > 0) {
            scan.disposable.sort(Comparator.comparingLong(Candidate::timestamp));
            for (Candidate item : scan.disposable) {
                if (excess <= 0 || now - item.timestamp() < 60_000L) break;
                if (item.retire(root)) {
                    excess -= item.bytes();
                    scan.outsideMusic -= item.bytes();
                }
            }
        }
        return Math.max(1L, limit - scan.outsideMusic);
    }

    private static final class Scan {
        final Path root;
        final Kind clear;
        final String selected;
        final java.util.function.Predicate<Path> inUse;
        final long now;
        final EnumMap<Kind, Usage> usage = new EnumMap<>(Kind.class);
        final Map<String, Long> songs = new HashMap<>();
        final Set<String> busy = new HashSet<>();
        int skipped, suspect;
        long total, freed, outsideMusic;
        List<Candidate> disposable;
        final List<Candidate> decoded = new ArrayList<>();
        long decodedBytes;
        boolean decodedOnly;
        List<Medium> inventory;
        boolean flat;
        long before;
        final Map<String, Long> times = new HashMap<>();
        final EnumMap<Kind, List<Track>> details = new EnumMap<>(Kind.class);

        Scan(Path root, Kind clear, String selected, java.util.function.Predicate<Path> inUse, long now) {
            this.root = root;
            this.clear = clear;
            this.selected = selected;
            this.inUse = inUse;
            this.now = now;
            for (Kind kind : Kind.values()) { usage.put(kind, new Usage(0, 0)); details.put(kind, new ArrayList<>()); }
        }

        Snapshot collect() throws IOException {
            if (Files.isSymbolicLink(root)) throw new IOException("Linked cache");
            List<Path> audio = children(flat ? root : root.resolve("music"));
            for (Path file : audio) {
                String name = file.getFileName().toString();
                if (MusicAudioCache.isPartial(name)) busy.add(MusicAudioCache.groupOf(name));
            }
            for (Path file : audio) {
                String name = file.getFileName().toString();
                var match = AUDIO.matcher(name);
                if (match.matches() && AudioContainerSupport.isSupportedContainer(match.group(2))) {
                    account(file, Kind.AUDIO, match.group(1));
                } else if (PART.matcher(name).matches()) account(file, Kind.TEMP, null);
            }
            if (flat) return new Snapshot(Map.of(), List.of(), 0, 0, 0, 0, Map.of(), Map.of());
            for (Path dir : children(root.resolve("decoded_wav"))) {
                if (!dir.getFileName().toString().matches("[a-f0-9]{64}")) continue;
                for (Path file : children(dir)) {
                    if (file.getFileName().toString().endsWith(".native-f32.decoded.wav")) account(file, Kind.AUDIO, null);
                }
            }
            for (Path dir : children(root.resolve("local_art"))) {
                if (dir.getFileName().toString().matches("local_[0-9]+")) account(dir.resolve("cover.png"), Kind.ART, null);
            }
            for (Path file : children(root.resolve("covers"))) {
                if (file.getFileName().toString().matches("[a-f0-9]{64}\\.img")) account(file, Kind.ART, null);
            }
            for (String folder : List.of("lyrics", "automix-profiles", "automix-cues", "automix_plans", "track_loudness")) {
                for (Path file : children(root.resolve(folder))) {
                    if (HASH.matcher(file.getFileName().toString()).matches()) {
                        account(file, folder.equals("lyrics") ? Kind.LYRICS : Kind.ANALYSIS, null);
                    }
                }
            }
            if (clear == Kind.AUDIO && !decodedOnly) {
                for (Path path : children(root.resolve("titles"))) {
                    String name = path.getFileName().toString();
                    if (!name.matches("[a-z0-9_]+_[0-9]+[.]txt")) continue;
                    String key = name.substring(0, name.length() - 4);
                    if (!songs.containsKey(key) && (selected == null || selected.equals(key))
                            && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                        try { Files.deleteIfExists(path); } catch (IOException unavailable) { skipped++; }
                    }
                }
            }
            List<Track> tracks = new ArrayList<>();
            songs.forEach((key, bytes) -> tracks.add(new Track(key, title(root, key), bytes, times.getOrDefault(key, 0L))));
            tracks.sort(Comparator.comparingLong(Track::bytes).reversed().thenComparing(Track::key));
            details.get(Kind.AUDIO).addAll(tracks);
            details.replaceAll((kind, items) -> {
                items.sort(Comparator.comparingLong(Track::bytes).reversed().thenComparing(Track::key));
                return List.copyOf(items);
            });
            var recent = new EnumMap<Kind, List<Track>>(Kind.class);
            if (disposable == null && inventory == null) details.forEach((kind, files) ->
                    recent.put(kind, files.stream().sorted(Comparator.comparingLong(Track::used).reversed()).toList()));
            return new Snapshot(Map.copyOf(usage), List.copyOf(tracks), total, freed, skipped, decodedBytes, Map.copyOf(details), Map.copyOf(recent));
        }

        List<Path> children(Path dir) throws IOException {
            if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) return List.of();
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir) || !dir.toRealPath().equals(dir.toAbsolutePath().normalize())) {
                skipped++;
                return List.of();
            }
            try (var stream = Files.list(dir)) {
                return stream.filter(p -> !Files.isSymbolicLink(p)).toList();
            }
        }

        void account(Path file, Kind kind, String key) {
            try {
                var info = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!info.isRegularFile()) return;
                if (inventory != null) {
                    if (kind != Kind.TEMP && !busy.contains(MusicAudioCache.groupOf(file.getFileName().toString())))
                        inventory.add(new Medium(file, kind, key, info.size(), info.lastModifiedTime().toMillis()));
                    return;
                }
                String id = key == null ? root.relativize(file).toString() : key;
                long accessed = Math.max(info.lastModifiedTime().toMillis(), info.lastAccessTime().toMillis());
                if (key != null) {
                    Path last = root.resolve("usage").resolve(key);
                    if (Files.isRegularFile(last, LinkOption.NOFOLLOW_LINKS))
                        accessed = Math.max(accessed, Files.getLastModifiedTime(last, LinkOption.NOFOLLOW_LINKS).toMillis());
                    times.merge(key, accessed, Math::max);
                }
                boolean pcm = kind == Kind.AUDIO && file.getFileName().toString().endsWith(".decoded.wav");
                if (info.size() == 0 || pcm && key != null && CacheManager.orphan(file)) suspect++;
                if ((clear == kind && (!decodedOnly || pcm) && (selected == null || selected.equals(id))) || (before > 0 && accessed < before)) {
                    boolean protectedFile = kind == Kind.TEMP && (inUse.test(file)
                            || now - info.lastModifiedTime().toMillis() < MusicAudioCache.PARTIAL_MAX_AGE_MILLIS)
                            || kind == Kind.AUDIO && (busy.contains(MusicAudioCache.groupOf(file.getFileName().toString())) || inUse.test(file))
                            || kind == Kind.ANALYSIS && file.toString().endsWith(".voc.f32") && inUse.test(file);
                    if (!protectedFile && !Files.isSymbolicLink(file.getParent())) {
                        if (new Candidate(file, info, accessed).retire(root)) {
                            freed += info.size();
                            return;
                        }
                    }
                    skipped++;
                }
                if (pcm) {
                    decodedBytes += info.size();
                    if (disposable != null && !inUse.test(file) && !busy.contains(MusicAudioCache.groupOf(file.getFileName().toString())))
                        decoded.add(new Candidate(file, info, accessed));
                }
                if (disposable != null && !file.getParent().equals(root.resolve("music"))) {
                    outsideMusic += info.size();
                    if (!pcm && !inUse.test(file) && kind != Kind.TEMP)
                        disposable.add(new Candidate(file, info, accessed));
                }
                Usage old = usage.get(kind);
                usage.put(kind, new Usage(old.bytes + info.size(), old.files + 1));
                total += info.size();
                if (key != null) songs.merge(key, info.size(), Long::sum);
                else if (disposable == null) details.get(kind).add(new Track(id,
                        file.getParent().getFileName() + " · " + file.getFileName(), info.size(), accessed));
            } catch (java.nio.file.NoSuchFileException removed) {
                // Concurrent eviction.
            } catch (IOException unavailable) { skipped++; }
        }
    }

    static void touched(Path root, String key) {
        if (!key.matches("[a-z0-9_]+_[0-9]+")) return;
        try {
            Path dir = root.resolve("usage");
            Files.createDirectories(dir);
            if (!dir.toRealPath().equals(dir.toAbsolutePath().normalize())) return;
            Path stamp = dir.resolve(key);
            if (!Files.exists(stamp, LinkOption.NOFOLLOW_LINKS)) Files.createFile(stamp);
            else if (Files.isRegularFile(stamp, LinkOption.NOFOLLOW_LINKS))
                Files.setAttribute(stamp, "basic:lastModifiedTime", java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()), LinkOption.NOFOLLOW_LINKS);
        } catch (IOException ignored) { /* File timestamps remain available. */ }
    }

    static void remember(Path root, Music song) {
        String key = song.getStableKey();
        if (!key.matches("[a-z0-9_]+_[0-9]+") || song.getName() == null) return;
        try {
            Path dir = root.resolve("titles");
            if (Files.isSymbolicLink(dir)) return;
            Files.createDirectories(dir);
            Path target = dir.resolve(key + ".txt");
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                Files.writeString(target, song.getName().replaceAll("\\p{Cntrl}", " "), java.nio.file.StandardOpenOption.CREATE_NEW);
            }
        } catch (IOException ignored) { /* display the stable key on the next scan */ }
    }

    static String title(Path root, String key) {
        Path file = root.resolve("titles").resolve(key + ".txt");
        try {
            if (!Files.isSymbolicLink(file.getParent()) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    && Files.size(file) < 4096) return Files.readString(file);
        } catch (IOException ignored) { }
        return key;
    }
}

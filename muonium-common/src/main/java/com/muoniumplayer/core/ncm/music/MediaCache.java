package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.io.IOException;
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

    public record Track(String key, String title, long bytes) {}
    public record Usage(long bytes, int files) {}
    public record Snapshot(Map<Kind, Usage> usage, List<Track> tracks, long total, long freed, int skipped) {
        public double fraction(Kind kind) {
            return total == 0 ? 0 : usage.get(kind).bytes / (double) total;
        }
    }

    private static final Pattern AUDIO = Pattern.compile("([a-z0-9_]+_[0-9]+)_[a-zA-Z0-9_-]+(?:\\.【[^.]+】)?\\.([a-zA-Z0-9]+)(?:\\.native-f32\\.decoded\\.wav|\\.decoded\\.wav)?");
    private static final Pattern HASH = Pattern.compile("[a-f0-9]{1,64}\\.(?:json|env|voc\\.f32)");
    private static final Pattern PART = Pattern.compile("(?:mp-(?:pcm|audio)-\\d+\\.stream|[a-zA-Z0-9_.-]+\\.(?:download|part|evicting|jaad-input|decrypted))");
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static volatile Snapshot latest;
    private static volatile String status = "正在统计缓存…";
    private static volatile boolean requested;
    private static volatile long refreshAt;

    private MediaCache() {}

    public static Snapshot snapshot() {
        if (!requested || System.nanoTime() - refreshAt >= 0 && !BUSY.get()) refresh();
        return latest;
    }

    public static boolean busy() { return BUSY.get(); }
    public static String status() { return status; }
    public static void refresh() { run(null, null); }
    public static void clear(Kind kind, String track) { run(Objects.requireNonNull(kind), track); }

    private static void run(Kind kind, String track) {
        if (!BUSY.compareAndSet(false, true)) return;
        requested = true;
        status = kind == null ? "正在统计缓存…" : "正在清理" + kind.title + "…";
        BackgroundWork.submit(() -> {
            try {
                Snapshot result = scan(ConfigPaths.CACHE_DIR.toPath(), kind, track, CloudMusic::audioCacheInUse,
                        System.currentTimeMillis());
                latest = result;
                status = (kind == null ? "媒体缓存 · " + size(result.total) + " · " + result.tracks.size() + " 首"
                        : "已释放 " + size(result.freed) + " · 剩余 " + size(result.total))
                        + (result.skipped > 0 ? " · 跳过 " + result.skipped + " 项" : "");
                if (kind == Kind.AUDIO) MusicAudioCache.publishMeasuredBytes(MusicAudioCache.totalBytes());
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

    private static final class Scan {
        final Path root;
        final Kind clear;
        final String selected;
        final java.util.function.Predicate<Path> inUse;
        final long now;
        final EnumMap<Kind, Usage> usage = new EnumMap<>(Kind.class);
        final Map<String, Long> songs = new HashMap<>();
        final Set<String> busy = new HashSet<>();
        int skipped;
        long total, freed;

        Scan(Path root, Kind clear, String selected, java.util.function.Predicate<Path> inUse, long now) {
            this.root = root;
            this.clear = clear;
            this.selected = selected;
            this.inUse = inUse;
            this.now = now;
            for (Kind kind : Kind.values()) usage.put(kind, new Usage(0, 0));
        }

        Snapshot collect() throws IOException {
            if (Files.isSymbolicLink(root)) throw new IOException("Linked cache");
            List<Path> audio = children(root.resolve("music"));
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
            if (clear == Kind.AUDIO) {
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
            songs.forEach((key, bytes) -> tracks.add(new Track(key, title(root, key), bytes)));
            tracks.sort(Comparator.comparingLong(Track::bytes).reversed().thenComparing(Track::key));
            return new Snapshot(Map.copyOf(usage), List.copyOf(tracks), total, freed, skipped);
        }

        List<Path> children(Path dir) throws IOException {
            if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) return List.of();
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir)) {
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
                if (clear == kind && (selected == null || selected.equals(key))) {
                    boolean protectedFile = kind == Kind.TEMP && (inUse.test(file)
                            || now - info.lastModifiedTime().toMillis() < MusicAudioCache.PARTIAL_MAX_AGE_MILLIS)
                            || kind == Kind.AUDIO && (busy.contains(MusicAudioCache.groupOf(file.getFileName().toString())) || inUse.test(file))
                            || kind == Kind.ANALYSIS && file.toString().endsWith(".voc.f32") && inUse.test(file);
                    if (!protectedFile && !Files.isSymbolicLink(file.getParent())) {
                        try {
                            if (Files.deleteIfExists(file)) freed += info.size();
                            return;
                        } catch (IOException denied) { /* keep the file in the remaining total */ }
                    }
                    skipped++;
                }
                Usage old = usage.get(kind);
                usage.put(kind, new Usage(old.bytes + info.size(), old.files + 1));
                total += info.size();
                if (key != null) songs.merge(key, info.size(), Long::sum);
            } catch (java.nio.file.NoSuchFileException removed) {
                // Concurrent eviction.
            } catch (IOException unavailable) { skipped++; }
        }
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

package com.muoniumplayer.core.ncm.music.library;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;

/** Sampled identity is for relocation candidates only. Exact duplicate groups use full files. */
public final class LibraryFiles {
    private static final int PART = 16384;
    private LibraryFiles() {}

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    static String sample(Path file, long size) throws IOException {
        if (size == 0) return "";
        var hash = digest();
        try (var input = new RandomAccessFile(file.toFile(), "r")) {
            byte[] bytes = new byte[(int) Math.min(PART * 3, size)];
            if (size <= bytes.length) {
                input.readFully(bytes);
            } else {
                input.readFully(bytes, 0, PART);
                input.seek((size - PART) / 2);
                input.readFully(bytes, PART, PART);
                input.seek(size - PART);
                input.readFully(bytes, PART * 2, PART);
            }
            return size + "-" + HexFormat.of().formatHex(hash.digest(bytes));
        }
    }

    static List<Track> reconcile(List<Track> tracks, List<Track> missing, Set<Path> fresh) {
        Map<String, List<Track>> origins = new HashMap<>();
        Map<String, Integer> copies = new HashMap<>();
        Set<String> identities = new HashSet<>();
        for (Track old : missing) {
            origins.computeIfAbsent(old.sample(), key -> new ArrayList<>()).add(old);
            identities.add(old.key());
        }
        for (Track t : tracks) {
            copies.merge(t.sample(), 1, Integer::sum);
            if (!fresh.contains(t.path())) identities.add(t.key());
        }
        Set<String> resolved = new HashSet<>();
        List<Track> result = new ArrayList<>(tracks.size());
        for (Track t : tracks) {
            if (fresh.contains(t.path())) {
                var candidates = origins.get(t.sample());
                if (!t.sample().isEmpty() && candidates != null && candidates.size() == 1
                        && copies.get(t.sample()) == 1 && confident(candidates.get(0), t)) {
                    Track old = candidates.get(0);
                    resolved.add(old.key());
                    t = t.identify(old.key(), old.added());
                } else if (identities.contains(t.key())) {
                    // An unrelated recording can occupy a previously moved file's old path.
                    t = t.identify(t.key() + "#library-" + UUID.randomUUID(), t.added());
                }
                identities.add(t.key());
            }
            result.add(t);
        }
        for (Track old : missing) if (!resolved.contains(old.key())) result.add(old.online(false));
        return result;
    }

    private static boolean confident(Track old, Track candidate) {
        return old.size() <= PART * 3 || (!old.fileKey().isEmpty() && old.fileKey().equals(candidate.fileKey())
                && old.modified() == candidate.modified());
    }

    public record Duplicates(Map<String, String> exact, Map<String, String> similar, int errors) {
        public static final Duplicates EMPTY = new Duplicates(Map.of(), Map.of(), 0);
        public Duplicates {
            exact = Map.copyOf(exact);
            similar = Map.copyOf(similar);
        }
    }

    static Duplicates duplicates(Snapshot data, Runnable check, Consumer<String> status) {
        Map<Long, List<Track>> sizes = new HashMap<>();
        Map<String, List<Track>> titles = new HashMap<>();
        for (Track t : data.tracks()) {
            check.run();
            if (!t.available() || t.size() == 0) continue;
            sizes.computeIfAbsent(t.size(), k -> new ArrayList<>()).add(t);
            String title = (t.title().strip() + "\n" + t.artist().strip()).toLowerCase(Locale.ROOT);
            titles.computeIfAbsent(title, k -> new ArrayList<>()).add(t);
        }
        Map<String, List<Track>> hashes = new HashMap<>();
        int checked = 0, errors = 0;
        byte[] buffer = new byte[128 * 1024];
        for (var group : sizes.values()) {
            if (group.size() < 2) continue;
            for (Track t : group) {
                check.run();
                status.accept("正在核对文件内容 · " + ++checked + " 首");
                try (var in = Files.newInputStream(t.path(), LinkOption.NOFOLLOW_LINKS)) {
                    var digest = digest();
                    long size = 0;
                    for (int n; (n = in.read(buffer)) != -1; ) {
                        check.run();
                        digest.update(buffer, 0, n);
                        size += n;
                    }
                    if (size != t.size() || Files.getLastModifiedTime(t.path()).toMillis() != t.modified()) {
                        errors++;
                        continue;
                    }
                    String hash = HexFormat.of().formatHex(digest.digest());
                    hashes.computeIfAbsent(hash, k -> new ArrayList<>()).add(t);
                } catch (IOException | SecurityException unreadable) {
                    errors++;
                }
            }
        }
        Map<String, String> exact = new HashMap<>(), similar = new HashMap<>();
        hashes.forEach((id, group) -> {
            if (group.size() > 1) for (Track track : group) exact.put(track.key(), id);
        });
        titles.forEach((id, group) -> {
            if (group.size() > 1 && group.stream().map(t -> exact.getOrDefault(t.key(), t.key())).distinct().limit(2).count() > 1)
                for (Track track : group) similar.put(track.key(), id);
        });
        return new Duplicates(exact, similar, errors);
    }
}

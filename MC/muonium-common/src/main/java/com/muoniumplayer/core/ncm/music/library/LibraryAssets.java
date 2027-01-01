package com.muoniumplayer.core.ncm.music.library;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** All lookups are relative to the actual recording, including after relocation. */
public final class LibraryAssets {
    static final int ART = 1, WORDS = 2;
    private static final List<String> LYRICS = List.of(".ttml", ".yrc", ".qrc", ".awlrc", ".lrc", ".vtt");
    private static final List<String> IMAGES = List.of(".jpg", ".jpeg", ".png");
    private static final List<String> SHARED = List.of("cover", "folder", "front");
    private static final int MAX_IMAGE = 8 << 20;
    private static final int MAX_LYRIC = 2 << 20;

    private LibraryAssets() {}

    private static String base(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    static boolean relevant(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        String ext = name.substring(dot).toLowerCase(Locale.ROOT);
        return IMAGES.contains(ext) || LYRICS.contains(ext);
    }

    private static List<Path> images(Path audio) {
        List<Path> paths = new ArrayList<>();
        for (String ext : IMAGES) paths.add(audio.resolveSibling(base(audio) + ext));
        for (String stem : SHARED)
            for (String ext : IMAGES) paths.add(audio.resolveSibling(stem + ext));
        return paths;
    }

    public static List<Path> lyrics(Path audio) {
        String stem = base(audio);
        return LYRICS.stream().map(ext -> audio.resolveSibling(stem + ext)).toList();
    }

    static long stamp(Path audio, Map<Path, Long> nearby, boolean single) {
        if (!single && nearby.isEmpty()) return 0;
        long stamp = 0;
        int flags = 0;
        for (Path path : images(audio)) {
            long value = single ? version(path) : nearby.getOrDefault(path, 0L);
            if (value == 0) continue;
            stamp = 31 * stamp + value + path.hashCode();
            flags |= ART;
        }
        for (Path path : lyrics(audio)) {
            long value = single ? version(path) : nearby.getOrDefault(path, 0L);
            if (value == 0) continue;
            stamp = 31 * stamp + value + path.hashCode();
            flags |= WORDS;
        }
        return (stamp << 2) | flags;
    }

    private static long version(Path path) {
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return 0;
            return Files.getLastModifiedTime(path).toMillis() + 31 * Files.size(path) + 1;
        } catch (IOException | SecurityException missing) {
            return 0;
        }
    }

    public static String auxiliary(Path audio, String suffix) {
        return text(audio.resolveSibling(base(audio) + suffix));
    }

    public static String text(Path path) {
        byte[] bytes = read(path, MAX_LYRIC);
        if (bytes == null) return "";
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    static boolean usable(Path path, boolean cover) {
        if (cover) return validImage(read(path, MAX_IMAGE));
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return LYRICS.stream().anyMatch(name::endsWith) && !text(path).isBlank();
    }

    static byte[] chosenImage(String key) {
        String path = LibraryAttachments.selected(key, true);
        if (path == null) return null;
        byte[] bytes = read(Path.of(path), MAX_IMAGE);
        return validImage(bytes) ? bytes : null;
    }

    static byte[] artwork(Path audio) {
        for (Path path : images(audio)) {
            byte[] bytes = read(path, MAX_IMAGE);
            if (bytes != null && validImage(bytes)) return bytes;
        }
        return null;
    }

    static boolean validImage(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE) return false;
        try (var stream = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = javax.imageio.ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return false;
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                return (long) reader.getWidth(0) * reader.getHeight(0) <= 16_777_216L;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException malformed) {
            return false;
        }
    }

    private static byte[] read(Path path, int limit) {
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > limit) return null;
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = input.readNBytes(limit + 1);
                return bytes.length == 0 || bytes.length > limit ? null : bytes;
            }
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
    }
}

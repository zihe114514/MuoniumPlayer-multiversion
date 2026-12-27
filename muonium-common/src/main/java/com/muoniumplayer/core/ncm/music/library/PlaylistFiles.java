package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.dto.Music;

import java.io.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Desktop interchange contains local paths only. No nested playlists, network lookups or audio writes. */
public final class PlaylistFiles {
    public enum Format {
        M3U, M3U8, PLS;
        public String suffix() { return "." + name().toLowerCase(Locale.ROOT); }
    }

    static final int MAX_BYTES = 16 << 20;
    static final int MAX_ENTRIES = 100_000;
    private static final Pattern ITEM = Pattern.compile("(?i)^File(\\d{1,8})\\s*=\\s*(.+)$");
    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][\\w+.-]*:.*");
    private static final Pattern DRIVE = Pattern.compile("^[a-zA-Z]:[/\\\\].*");
    record Parsed(String name, List<Path> files, int skipped) {}
    record Export(int written, int skipped) {}

    private PlaylistFiles() {}

    public static Format format(Path file) {
        if (file.getFileName() == null) return null;
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        for (Format format : Format.values()) if (name.endsWith(format.suffix())) return format;
        return null;
    }

    static Parsed read(Path source, Runnable check) throws IOException {
        Format format = format(source);
        if (format == null) throw new IOException("请选择 M3U、M3U8 或 PLS 歌单");
        byte[] bytes;
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) throw new IOException("歌单文件超过 16 MiB");
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException malformed) {
            if (format == Format.M3U8) throw new IOException("M3U8 需要 UTF-8 编码", malformed);
            content = Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        }
        if (content.startsWith("\uFEFF")) content = content.substring(1);
        List<String> entries = new ArrayList<>();
        TreeMap<Integer, String> numbered = new TreeMap<>();
        int skipped = 0;
        try (var reader = new BufferedReader(new StringReader(content))) {
            for (String line; (line = reader.readLine()) != null;) {
                check.run();
                line = line.strip();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue;
                if (format == Format.PLS) {
                    var match = ITEM.matcher(line);
                    if (!match.matches()) continue;
                    int index = Integer.parseInt(match.group(1));
                    if (index == 0 || numbered.putIfAbsent(index, match.group(2).strip()) != null) skipped++;
                } else entries.add(line);
                if (entries.size() + numbered.size() > MAX_ENTRIES)
                    throw new IOException("单个歌单最多支持 100000 首");
            }
        }
        entries.addAll(numbered.values());
        Path parent = source.toAbsolutePath().normalize().getParent();
        Set<Path> files = new LinkedHashSet<>();
        for (String entry : entries) {
            check.run();
            Path path = localPath(parent, entry);
            if (path == null || !LocalMusicLibrary.hasAudioExtension(path.getFileName().toString())
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !files.add(path)) skipped++;
        }
        String name = source.getFileName().toString();
        name = name.substring(0, name.lastIndexOf('.')).strip();
        return new Parsed(name.isEmpty() ? "导入歌单" : name, List.copyOf(files), skipped);
    }

    private static Path localPath(Path parent, String entry) {
        try {
            if (entry.startsWith("\"") && entry.endsWith("\"") && entry.length() > 1)
                entry = entry.substring(1, entry.length() - 1);
            if (entry.isBlank() || entry.length() > 32767) return null;
            if (entry.regionMatches(true, 0, "file:", 0, 5)) {
                URI uri = URI.create(entry);
                if (uri.getAuthority() != null || uri.getPath() == null) return null;
                entry = uri.getPath();
                if (File.separatorChar == '\\' && entry.matches("^/[a-zA-Z]:/.*")) entry = entry.substring(1);
            }
            entry = entry.replace('\\', '/');
            if (entry.startsWith("//") || entry.indexOf('\n') >= 0 || entry.indexOf('\r') >= 0) return null;
            if (SCHEME.matcher(entry).matches() && !(File.separatorChar == '\\' && DRIVE.matcher(entry).matches()))
                return null;
            Path path = parent.resolve(entry).normalize();
            return path.getFileName() == null ? null : path;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static Export write(Path target, List<Music> songs, Runnable check) throws IOException {
        Format format = format(target);
        if (format == null) throw new IOException("请选择 M3U、M3U8 或 PLS 后缀");
        Path output = target.toAbsolutePath().normalize();
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) throw new IOException("目标文件已存在，请换一个名称");
        boolean pls = format == Format.PLS;
        int count = 0;
        Path temp = Files.createTempFile(output.getParent(), ".muonium-playlist-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                writer.write(pls ? "[playlist]\n" : "#EXTM3U\n");
                for (Music song : songs) {
                    check.run();
                    if (song == null || !song.isLocal()) continue;
                    File file = LocalMusicLibrary.fileOf(song);
                    if (file == null) continue;
                    Path path = file.toPath().toAbsolutePath().normalize();
                    String value = path.toString();
                    if (value.contains("\r") || value.contains("\n") || value.startsWith("\\\\")) continue;
                    if (path.getRoot().equals(output.getRoot())) value = "./" + output.getParent().relativize(path);
                    value = value.replace(File.separatorChar, '/');
                    String name = song.getName().replace('\n', ' ').replace('\r', ' ');
                    long seconds = song.getDuration() > 0 ? song.getDuration() / 1000 : -1;
                    if (++count > MAX_ENTRIES) throw new IOException("单个歌单最多支持 100000 首");
                    if (pls) writer.write("File" + count + "=" + value + "\nTitle" + count + "=" + name
                            + "\nLength" + count + "=" + seconds + "\n");
                    else writer.write("#EXTINF:" + seconds + "," + name + "\n" + value + "\n");
                }
                if (count == 0) throw new IOException("没有可导出的本地文件");
                if (pls) writer.write("NumberOfEntries=" + count + "\nVersion=2\n");
            }
            check.run();
            if (Files.size(temp) > MAX_BYTES) throw new IOException("导出结果超过 16 MiB，请拆分歌单");
            Files.move(temp, output);
            return new Export(count, songs.size() - count);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}

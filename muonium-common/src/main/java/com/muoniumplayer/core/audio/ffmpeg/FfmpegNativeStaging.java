package com.muoniumplayer.core.audio.ffmpeg;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Copies Android natives and non-file-URL embedded Windows natives to disk before JavaCPP initialization. */
final class FfmpegNativeStaging {
    static final String EMBEDDED_WINDOWS_MANIFEST = "/META-INF/muonium/ffmpeg/windows/build-manifest.json";
    private static final Pattern FILE_ENTRY = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\\{([^}]*)\\}");
    private static final Pattern BYTES_FIELD = Pattern.compile("\"bytes\"\\s*:\\s*([0-9]+)");
    private static final Pattern SHA256_FIELD = Pattern.compile("\"sha256\"\\s*:\\s*\"([0-9a-fA-F]{64})\"");
    private FfmpegNativeStaging() { }

    @FunctionalInterface
    interface ResourceOpener {
        InputStream open(String resourcePath) throws IOException;
    }

    record EmbeddedEntry(String relativePath, String fileName, long bytes, String sha256) { }

    static Path prepare(Path installed, String platform) throws IOException {
        if (!platform.startsWith("android-")) return installed;
        String jvm = "";
        try (var lines = Files.lines(Path.of("/proc/self/maps"))) {
            jvm = jvmDirectory(lines.filter(line -> line.endsWith("/libjvm.so")).findFirst().orElse(""));
        } catch (IOException ignored) { }
        return stage(installed, candidateRoots(System.getProperties().entrySet().stream()
                .filter(e -> e.getKey() instanceof String && e.getValue() instanceof String)
                .collect(java.util.stream.Collectors.toMap(e -> (String) e.getKey(), e -> (String) e.getValue())),
                System.getenv(), jvm), platform);
    }

    static List<Path> candidateRoots(Map<String, String> properties, Map<String, String> env, String jvm) {
        var paths = new LinkedHashSet<Path>();
        add(paths, jvm);
        split(paths, properties.get("sun.boot.library.path"), File.pathSeparator);
        split(paths, properties.get("java.library.path"), File.pathSeparator);
        split(paths, env.get("LD_LIBRARY_PATH"), ":");
        add(paths, env.get("FCL_NATIVEDIR"));
        add(paths, env.get("POJAV_NATIVEDIR"));
        add(paths, properties.get("java.io.tmpdir"));
        add(paths, properties.get("user.home"));
        return List.copyOf(paths);
    }
    private static void add(java.util.Set<Path> paths, String value) {
        if (value == null || value.isBlank() || value.startsWith("/storage/")
                || value.startsWith("/sdcard/") || value.startsWith("/mnt/media_rw/")) return;
        try {
            Path path = Path.of(value).toAbsolutePath().normalize();
            String text = path.toString();
            if (!text.startsWith("/storage/") && !text.startsWith("/sdcard/") && !text.startsWith("/mnt/media_rw/")) paths.add(path);
        } catch (RuntimeException ignored) { }
    }
    private static void split(java.util.Set<Path> paths, String value, String separator) {
        if (value != null) for (String entry : value.split(java.util.regex.Pattern.quote(separator))) add(paths, entry);
    }
    static String jvmDirectory(String line) {
        int start = line.indexOf(" /");
        if (start < 0) return "";
        String path = line.substring(start + 1).trim();
        return path.endsWith("/libjvm.so") ? path.substring(0, path.length() - "/libjvm.so".length()) : "";
    }

    static Path stage(Path installed, List<Path> roots, String platform) throws IOException {
        List<Path> sources;
        try (var files = Files.list(installed)) {
            sources = files.filter(p -> p.getFileName().toString().endsWith(".so")
                    && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
        }
        if (sources.isEmpty()) throw new IOException("No installed Android FFmpeg libraries");
        MessageDigest digest = digest();
        for (Path source : sources) {
            digest.update(source.getFileName().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            digest.update(hash(source));
        }
        String identity = HexFormat.of().formatHex(digest.digest());
        IOException failure = new IOException("No writable launcher-private directory for Android FFmpeg natives");
        for (Path root : roots) {
            Path target = root.resolve("muonium-ffmpeg").resolve(platform).resolve(identity);
            try {
                Files.createDirectories(target);
                for (Path source : sources) {
                    Path file = target.resolve(source.getFileName());
                    if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                            && MessageDigest.isEqual(hash(source), hash(file))) continue;
                    Path incoming = Files.createTempFile(target, ".incoming-", ".part");
                    try {
                        Files.copy(source, incoming, StandardCopyOption.REPLACE_EXISTING);
                        if (!MessageDigest.isEqual(hash(source), hash(incoming))) throw new IOException("Native staging verification failed");
                        try { Files.move(incoming, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                        catch (java.nio.file.AtomicMoveNotSupportedException ignored) { Files.move(incoming, file, StandardCopyOption.REPLACE_EXISTING); }
                    } finally { Files.deleteIfExists(incoming); }
                }
                return target;
            } catch (IOException problem) { failure.addSuppressed(problem); }
        }
        throw failure;
    }

    static Path stageEmbedded(Path target, ResourceOpener opener) throws IOException {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(target)) {
            throw new IOException("Symbolic link is not allowed in native staging path: " + target);
        }
        String json;
        try (InputStream stream = opener.open(EMBEDDED_WINDOWS_MANIFEST)) {
            if (stream == null) throw new IOException("Missing embedded FFmpeg native manifest: " + EMBEDDED_WINDOWS_MANIFEST);
            json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<EmbeddedEntry> entries = parseEmbeddedManifest(json);
        Files.createDirectories(target);
        Path lockPath = target.resolve(".lock");
        if (Files.isSymbolicLink(lockPath)) throw new IOException("Symbolic link is not allowed in native staging path: " + lockPath);
        try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
             FileLock ignored = channel.lock()) {
            for (EmbeddedEntry entry : entries) {
                stageEmbeddedEntry(target, entry, opener);
            }
        }
        return target;
    }

    static List<EmbeddedEntry> parseEmbeddedManifest(String json) throws IOException {
        String body = extractFilesBlock(json);
        Matcher entryMatcher = FILE_ENTRY.matcher(body);
        List<EmbeddedEntry> entries = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();
        while (entryMatcher.find()) {
            String relativePath = entryMatcher.group(1);
            String fields = entryMatcher.group(2);
            Matcher bytesMatcher = BYTES_FIELD.matcher(fields);
            Matcher hashMatcher = SHA256_FIELD.matcher(fields);
            if (!bytesMatcher.find() || !hashMatcher.find()) {
                throw new IOException("Malformed embedded FFmpeg native manifest entry: " + relativePath);
            }
            if (relativePath.isBlank() || relativePath.startsWith("/") || relativePath.contains("\\") || relativePath.contains("..")) {
                throw new IOException("Unsafe embedded FFmpeg native entry: " + relativePath);
            }
            int slash = relativePath.lastIndexOf('/');
            String fileName = slash >= 0 ? relativePath.substring(slash + 1) : relativePath;
            if (!fileName.toLowerCase(Locale.ROOT).endsWith(".dll") || !seenNames.add(fileName)) {
                throw new IOException("Invalid or duplicate embedded FFmpeg native filename: " + relativePath);
            }
            long bytes = Long.parseLong(bytesMatcher.group(1));
            if (bytes <= 0) throw new IOException("Invalid embedded FFmpeg native byte size: " + relativePath);
            entries.add(new EmbeddedEntry(relativePath, fileName, bytes, hashMatcher.group(1).toLowerCase(Locale.ROOT)));
        }
        if (entries.isEmpty()) throw new IOException("Empty embedded FFmpeg native manifest");
        return List.copyOf(entries);
    }

    private static String extractFilesBlock(String json) throws IOException {
        int key = json.indexOf("\"files\"");
        if (key < 0) throw new IOException("Invalid embedded FFmpeg native manifest: missing files block");
        int colon = json.indexOf(':', key + 7);
        int start = colon < 0 ? -1 : json.indexOf('{', colon + 1);
        if (start < 0) throw new IOException("Invalid embedded FFmpeg native manifest: missing files block");
        int depth = 1;
        boolean inString = false;
        for (int i = start + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') i++;
                else if (c == '"') inString = false;
            } else if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return json.substring(start + 1, i);
            }
        }
        throw new IOException("Invalid embedded FFmpeg native manifest: unterminated files block");
    }

    private static void stageEmbeddedEntry(Path target, EmbeddedEntry entry, ResourceOpener opener) throws IOException {
        Path file = target.resolve(entry.fileName());
        if (Files.isSymbolicLink(file)) throw new IOException("Symbolic link is not allowed in native staging path: " + file);
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                && Files.size(file) == entry.bytes()
                && HexFormat.of().formatHex(hash(file)).equals(entry.sha256())) {
            return;
        }
        String resourcePath = "/org/bytedeco/" + entry.relativePath();
        Path incoming = Files.createTempFile(target, ".incoming-", ".part");
        try (InputStream stream = opener.open(resourcePath)) {
            if (stream == null) throw new IOException("Missing embedded FFmpeg native resource: " + resourcePath);
            MessageDigest digest = digest();
            long written = 0;
            try (var out = Files.newOutputStream(incoming, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = stream.read(buffer)) != -1) {
                    written += read;
                    if (written > entry.bytes()) throw new IOException("Embedded FFmpeg native exceeds declared size: " + entry.fileName());
                    digest.update(buffer, 0, read);
                    out.write(buffer, 0, read);
                }
            }
            if (written != entry.bytes() || !HexFormat.of().formatHex(digest.digest()).equals(entry.sha256())) {
                throw new IOException("Embedded FFmpeg native verification failed: " + entry.fileName());
            }
            try { Files.move(incoming, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (java.nio.file.AtomicMoveNotSupportedException ignored) { Files.move(incoming, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally {
            Files.deleteIfExists(incoming);
        }
    }

    private static byte[] hash(Path file) throws IOException {
        MessageDigest digest = digest();
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return digest.digest();
    }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}

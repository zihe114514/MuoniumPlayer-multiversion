package com.muoniumplayer.automix.cache;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.player.MusicAudioCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Read compatible cached stems for AUTOMIX analysis; the desktop does not run a room mixer. */
public final class PortableStemCache {
    private static final java.util.regex.Pattern OWN = java.util.regex.Pattern.compile(
            "(?:" + Profile.FOUR.prefix + "|" + Profile.SIX.prefix + ")[0-9a-f]{64}-[0-9a-f]{64}\\.wav");
    private static final java.util.regex.Pattern BLOCK = java.util.regex.Pattern.compile(
            "(?:" + Profile.FOUR.prefix + "|" + Profile.SIX.prefix + ")[0-9a-f]{64}-[0-9]+-[0-9]+\\.stem");

    public static float[][] analysisWindow(Path source, Profile profile, long startMillis, int samples) {
        if (samples <= 0 || samples > 44100 * 60 || startMillis < 0) return null;
        try {
            Path dir = MusicAudioCache.directory().toPath().resolveSibling("portable-stems");
            if (!Files.isDirectory(dir)) return null;
            try (var candidates = Files.newDirectoryStream(dir, profile.prefix + "*.wav")) {
                if (!candidates.iterator().hasNext()) return null;
            }
            CancellationToken cancel = new CancellationToken();
            String prefix = identify(dir, source, profile, 0, cancel).prefix;
            try (var entries = Files.newDirectoryStream(dir, prefix + "*.wav")) {
                for (Path file : entries) {
                    if (!owned(file) || !file.getFileName().toString().equals(prefix + digest(file, cancel) + ".wav"))
                        continue;
                    try (var input = new java.io.RandomAccessFile(file.toFile(), "r")) {
                        float[][] window = readWindow(input, profile, startMillis, samples);
                        if (window != null) return window;
                    }
                }
            }
        } catch (Exception failure) {
            if (!Thread.currentThread().isInterrupted())
                System.err.println("[Muonium/Tracks] 分轨缓存不可用，回退到窗口分析 " + failure.getMessage());
        }
        return null;
    }

    static float[][] readWindow(java.io.RandomAccessFile input, Profile profile, long startMillis, int samples)
            throws IOException {
        int stride = profile.channels * 2;
        long first = Math.round(startMillis * 44.1);
        long bytes = input.length() - 68;
        if (bytes <= 0 || bytes % stride != 0 || first + samples > bytes / stride + 48 || first >= bytes / stride)
            return null;
        var buf = java.nio.ByteBuffer.allocate(stride * 4096).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        input.readFully(buf.array(), 0, 68);
        if (buf.getInt(0) != 0x46464952 || buf.getInt(8) != 0x45564157 || buf.getShort(22) != profile.channels
                || buf.getInt(24) != 44100 || buf.getShort(34) != 16 || buf.getInt(40) != profile.mask
                || buf.getInt(64) != bytes) return null;
        input.seek(68 + first * stride);
        float[][] out = new float[3][samples];
        int limit = (int) Math.min(samples, bytes / stride - first);
        for (int f = 0; f < limit;) {
            if (Thread.currentThread().isInterrupted()) return null;
            int take = Math.min(4096, limit - f);
            input.readFully(buf.array(), 0, take * stride);
            for (int k = 0; k < take; k++, f++) {
                out[0][f] = buf.getShort(k * stride + 6) / 16383f;
                out[1][f] = buf.getShort(k * stride) / 16383f;
                out[2][f] = buf.getShort(k * stride + 4) / 16383f;
            }
        }
        return out;
    }

    private record Identity(SourceStamp original, String prefix) {}

    // 渐进首播使用压缩源，重播使用带 mnat 的 WAV。只在已有对应结果时复用原输入，
    // 复核实际内容和时间轴；未命中仍沿用旧 WAV 键，不混合两个解码输入的断点。
    private static Identity identify(Path dir, Path source, Profile profile, int frames, CancellationToken cancel)
            throws Exception {
        cancel.throwIfCancelled();
        var origin = MusicAudioCache.stemOrigin(source.toFile());
        if (origin != null) {
            String prefix = profile.prefix + origin.sha256() + "-";
            try (var files = Files.newDirectoryStream(dir, prefix + "*")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    boolean cached = owned(file) && (frames == 0
                            || Files.size(file) == 68L + Math.round(frames * 147.0 / 160) * profile.channels * 2);
                    if (!cached && !(frames > 0 && name.startsWith(prefix + frames + "-")
                            && BLOCK.matcher(name).matches() && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)))
                        continue;
                    Path raw = origin.file().toPath();
                    var stamp = SourceStamp.capture(raw);
                    if (origin.sha256().equals(digest(raw, cancel)) && stamp.equals(SourceStamp.capture(raw)))
                        return new Identity(stamp, prefix);
                    break;
                }
            } catch (java.nio.file.NoSuchFileException removed) {
                // 缓存回收与命中检测并行，仍可用播放器持有的 WAV。
            }
        }
        var stamp = SourceStamp.capture(source);
        return new Identity(stamp, profile.prefix + digest(source, cancel) + "-");
    }

    record SourceStamp(Path path, long size, FileTime modified, Object key) {
        static SourceStamp capture(Path source) throws IOException {
            var attrs = Files.readAttributes(source, BasicFileAttributes.class);
            return new SourceStamp(source, attrs.size(), attrs.lastModifiedTime(), attrs.fileKey());
        }
    }
    private static boolean owned(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && OWN.matcher(path.getFileName().toString()).matches();
    }
    static String digest(Path file, CancellationToken cancel) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        byte[] block = new byte[65536];
        try (var input = Files.newInputStream(file)) {
            for (int n; (n = input.read(block)) >= 0;) {
                cancel.throwIfCancelled();
                hash.update(block, 0, n);
            }
        }
        return HexFormat.of().formatHex(hash.digest());
    }
}

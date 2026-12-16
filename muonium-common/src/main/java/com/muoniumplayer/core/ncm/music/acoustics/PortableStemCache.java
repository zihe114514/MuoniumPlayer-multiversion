package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.ncm.music.MusicAudioCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/** 仅本机、按内容和模型分区，不含歌名或账号。只回收本功能的整曲与断点。 */
public final class PortableStemCache {
    private static final long CAP = 768L << 20;
    private static final Semaphore RUNNING = new Semaphore(1, true);
    private static final java.util.regex.Pattern OWN = java.util.regex.Pattern.compile(
            "(?:" + Profile.FOUR.prefix + "|" + Profile.SIX.prefix + ")[0-9a-f]{64}-[0-9a-f]{64}\\.wav");

    private static final java.util.regex.Pattern BLOCK = java.util.regex.Pattern.compile(
            "(?:" + Profile.FOUR.prefix + "|" + Profile.SIX.prefix + ")[0-9a-f]{64}-[0-9]+-[0-9]+\\.stem");

    private static final java.util.regex.Pattern TEMP = java.util.regex.Pattern.compile(
            "(?:preparing|block)-[0-9]+\\.part");

    private static void expireInterruptedWrites(Path dir) {
        long cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1);
        try (var entries = Files.newDirectoryStream(dir, "*.part")) {
            for (Path path : entries) {
                if (TEMP.matcher(path.getFileName().toString()).matches()
                        && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                        && Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis() < cutoff)
                    Files.deleteIfExists(path);
            }
        } catch (IOException failure) {
            System.err.println("[Muonium/Tracks] 回收中断的临时文件失败 " + failure.getMessage());
        }
    }

    static void checkBudget(int frames, Profile profile) throws IOException {
        long bytes = frames * 2L * profile.channels;
        Runtime vm = Runtime.getRuntime();
        if (frames <= 0 || bytes > Math.min(256L << 20, vm.maxMemory() / 10)
                || bytes + (80L << 20) > vm.maxMemory() - vm.totalMemory() + vm.freeMemory())
            throw new IOException("本曲超过分轨内存预算，请选择较短歌曲");
    }

    /** 后台仅读取缓存所需的首尾窗口，保持 44.1 kHz 原时间轴，无需启动模型或加载完整 PCM。 */
    public static float[][] analysisWindow(Path source, Profile profile, long startMillis, int samples) {
        if (samples <= 0 || samples > 44100 * 60 || startMillis < 0) return null;
        try {
            Path dir = MusicAudioCache.directory().toPath().resolveSibling("portable-stems");
            if (!Files.isDirectory(dir)) return null;
            try (var candidates = Files.newDirectoryStream(dir, profile.prefix + "*.wav")) {
                if (!candidates.iterator().hasNext()) return null;
            }
            CancellationToken cancel = new CancellationToken();
            String prefix = profile.prefix + digest(source, cancel) + "-";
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

    static StageMaterial prepare(Profile profile, Path source, int frames, CancellationToken cancel, Consumer<String> status,
                                 IntSupplier cursor, Consumer<StageMaterial> publish)
            throws Exception {
        while (!RUNNING.tryAcquire(100, TimeUnit.MILLISECONDS)) {
            cancel.throwIfCancelled();
            status.accept("正在交接分轨任务");
        }
        try {
            cancel.throwIfCancelled();
            checkBudget(frames, profile);
            Path dir = MusicAudioCache.directory().toPath().resolveSibling("portable-stems");
            Files.createDirectories(dir);
            expireInterruptedWrites(dir);
            status.accept("检查本曲分轨缓存");
            var original = SourceStamp.capture(source);
            String prefix = profile.prefix + digest(source, cancel) + "-";
            try (var files = Files.newDirectoryStream(dir, prefix + "*.wav")) {
                for (Path file : files) {
                    if (!owned(file) || !file.getFileName().toString().equals(prefix + digest(file, cancel) + ".wav"))
                        continue;
                    StageMaterial hit = StageMaterial.ai(file, frames, cancel, profile);
                    try { Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis())); }
                    catch (IOException ignored) { /* 只读缓存仍可播放 */ }
                    return hit;
                }
            }
            long reserve = frames * 5L * profile.channels + (64L << 20);
            if (Files.getFileStore(dir).getUsableSpace() < reserve)
                throw new IOException("磁盘空间不足，无法暂存分轨");
            StageMaterial material = StageMaterial.streaming(frames, profile);
            Checkpoints blocks = new Checkpoints(dir, prefix + frames + "-", cancel, material, publish, original);
            Path part = Files.createTempFile(dir, "preparing-", ".part");
            try {
                status.accept("正在准备分轨 · 原曲继续播放");
                FoliaMusicSeparator.separate(profile, source, part, frames, cancel,
                        p -> status.accept("分离" + profile.label + " · " + p + "%" +
                                (blocks.reused == 0 ? "" : " · 复用 " + blocks.reused + " 块")), cursor, blocks);
                cancel.throwIfCancelled();
                status.accept("保存整曲分轨");
                String checksum = digest(part, cancel);
                if (!prefix.equals(profile.prefix + digest(source, cancel) + "-")) {
                    blocks.discard();
                    throw new IOException("歌曲已更换");
                }
                cancel.throwIfCancelled();
                Path target = dir.resolve(prefix + checksum + ".wav");
                Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                blocks.discard();
                prune(dir, target);
                return material;
            } finally {
                Files.deleteIfExists(part);
                if (!blocks.finished) prune(dir, null);
            }
        } finally {
            RUNNING.release();
        }
    }

    static boolean prefetch(Profile profile, Path source, int frames, CancellationToken cancel) throws Exception {
        if (!RUNNING.tryAcquire()) return false;
        try {
            cancel.throwIfCancelled();
            checkBudget(frames, profile);
            Path dir = MusicAudioCache.directory().toPath().resolveSibling("portable-stems");
            Files.createDirectories(dir);
            SourceStamp original = SourceStamp.capture(source);
            String prefix = profile.prefix + digest(source, cancel) + "-";
            try (var files = Files.newDirectoryStream(dir, prefix + "*.wav")) {
                for (Path file : files) {
                    if (owned(file) && file.getFileName().toString().equals(prefix + digest(file, cancel) + ".wav"))
                        return true;
                }
            }
            if (Files.getFileStore(dir).getUsableSpace() < (96L << 20)) return false;
            Checkpoints blocks = new Checkpoints(dir, prefix + frames + "-", cancel, null, null, original);
            try {
                FoliaMusicSeparator.intro(profile, source, frames, cancel, blocks);
                return blocks.reused + blocks.files.size() > 0;
            } finally {
                if (!blocks.files.isEmpty()) prune(dir, null);
            }
        } finally {
            RUNNING.release();
        }
    }

    record SourceStamp(Path path, long size, FileTime modified, Object key) {
        static SourceStamp capture(Path source) throws IOException {
            var attrs = Files.readAttributes(source, BasicFileAttributes.class);
            return new SourceStamp(source, attrs.size(), attrs.lastModifiedTime(), attrs.fileKey());
        }
    }

    static final class Checkpoints implements FoliaMusicSeparator.Blocks {
        private final Path dir;
        private final String prefix;
        private final CancellationToken cancel;
        private final StageMaterial material;
        private final SourceStamp original;
        private final Consumer<StageMaterial> publish;
        private final java.util.List<Path> files = new java.util.ArrayList<>();
        private int reused;
        private boolean finished;

        Checkpoints(Path dir, String prefix, CancellationToken cancel, StageMaterial material,
                    Consumer<StageMaterial> publish, SourceStamp original) {
            this.original = original;
            this.dir = dir;
            this.prefix = prefix;
            this.cancel = cancel;
            this.material = material;
            this.publish = publish;
        }

        private Path file(int i) { return dir.resolve(prefix + i + ".stem"); }

        private byte[] signature(int i, byte[] pcm, int bytes) throws Exception {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(file(i).getFileName().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            hash.update(pcm, 0, bytes);
            return hash.digest();
        }

        public boolean restore(int i, byte[] pcm, int bytes) throws Exception {
            Path path = file(i);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != bytes + 32L) return false;
            try (var in = Files.newInputStream(path)) {
                byte[] stored = in.readNBytes(32);
                boolean valid = in.readNBytes(pcm, 0, bytes) == bytes && MessageDigest.isEqual(stored, signature(i, pcm, bytes));
                if (valid) reused++;
                return valid;
            }
        }

        public void accept(int i, byte[] pcm, int bytes, boolean hit) throws Exception {
            cancel.throwIfCancelled();
            if (!original.equals(SourceStamp.capture(original.path()))) {
                discard();
                throw new IOException("分轨期间歌曲已更换");
            }
            Path path = file(i);
            if (!hit) {
                Path tmp = Files.createTempFile(dir, "block-", ".part");
                try {
                    try (var out = Files.newOutputStream(tmp)) {
                        out.write(signature(i, pcm, bytes));
                        out.write(pcm, 0, bytes);
                    }
                    Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(tmp);
                }
            } else {
                try { Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis())); }
                catch (IOException ignored) { /* 读取不依赖更新时间 */ }
            }
            files.add(path);
            if (material != null) {
                material.append(i, pcm, bytes, cancel);
                if (files.size() == 1) publish.accept(material);
            }
        }

        void discard() {
            finished = true;
            for (Path path : files) {
                try { Files.deleteIfExists(path); }
                catch (IOException failure) { System.err.println("[Muonium/Tracks] 清理断点失败 " + failure.getMessage()); }
            }
        }
    }

    private static boolean owned(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && OWN.matcher(path.getFileName().toString()).matches();
    }

    private static void prune(Path dir, Path keep) {
        try (var entries = Files.list(dir)) {
            long total = keep == null ? 0 : Files.size(keep);
            var ordered = entries.filter(p -> !p.equals(keep) && (owned(p)
                    || Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) && BLOCK.matcher(p.getFileName().toString()).matches()))
                    .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed()).toList();
            for (var p : ordered) {
                long size = Files.size(p);
                if (total + size > CAP) Files.deleteIfExists(p);
                else total += size;
            }
        } catch (IOException failure) {
            System.err.println("[Muonium/Tracks] 缓存回收失败 " + failure.getMessage());
        }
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

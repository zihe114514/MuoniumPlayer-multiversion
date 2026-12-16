package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.ncm.music.MusicAudioCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** 仅本机、按内容和模型分区，不含歌名或账号。只回收本功能写入的完整文件。 */
final class PortableStemCache {
    private static final long CAP = 768L << 20;
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final String VERSION = "demucs4-099b5be7-v1-";

    static void checkBudget(int frames) throws IOException {
        long bytes = frames * 8L;
        Runtime vm = Runtime.getRuntime();
        if (frames <= 0 || bytes > Math.min(256L << 20, vm.maxMemory() / 10)
                || bytes + (80L << 20) > vm.maxMemory() - vm.totalMemory() + vm.freeMemory())
            throw new IOException("本曲超过分轨内存预算，请选择较短歌曲");
    }

    static StageMaterial prepare(Path source, int frames, CancellationToken cancel, Consumer<String> status)
            throws Exception {
        if (!RUNNING.compareAndSet(false, true)) throw new IOException("上一项分轨正在结束，请稍后重试");
        try {
            checkBudget(frames);
            Path dir = MusicAudioCache.directory().toPath().resolveSibling("portable-stems");
            Files.createDirectories(dir);
            status.accept("检查本曲分轨缓存");
            String prefix = VERSION + digest(source, cancel) + "-";
            try (var files = Files.newDirectoryStream(dir, prefix + "*.wav")) {
                for (Path file : files) {
                    if (!owned(file) || !file.getFileName().toString().equals(prefix + digest(file, cancel) + ".wav"))
                        continue;
                    StageMaterial hit = StageMaterial.ai(file, frames, cancel);
                    Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
                    return hit;
                }
            }
            status.accept("校验模型与本地运行组件");
            if (Files.getFileStore(dir).getUsableSpace() < frames * 8L + (64L << 20))
                throw new IOException("磁盘空间不足，无法暂存分轨");
            Path part = Files.createTempFile(dir, "preparing-", ".part");
            try {
                FoliaMusicSeparator.separate(source, part, frames, cancel, p -> status.accept("本地分离四轨 · " + p + "%"));
                cancel.throwIfCancelled();
                status.accept("校验四轨与原曲时长");
                StageMaterial material = StageMaterial.ai(part, frames, cancel);
                String checksum = digest(part, cancel);
                if (!prefix.equals(VERSION + digest(source, cancel) + "-")) throw new IOException("歌曲已更换");
                cancel.throwIfCancelled();
                Path target = dir.resolve(prefix + checksum + ".wav");
                Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                prune(dir, target);
                return material;
            } finally {
                Files.deleteIfExists(part);
            }
        } finally {
            RUNNING.set(false);
        }
    }

    private static boolean owned(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && path.getFileName().toString().matches(VERSION + "[0-9a-f]{64}-[0-9a-f]{64}\\.wav");
    }

    private static void prune(Path dir, Path keep) {
        try (var entries = Files.list(dir)) {
            long total = Files.size(keep);
            var ordered = entries.filter(p -> !p.equals(keep) && owned(p))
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

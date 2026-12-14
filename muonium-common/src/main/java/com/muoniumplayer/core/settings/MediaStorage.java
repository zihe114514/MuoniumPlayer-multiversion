package com.muoniumplayer.core.settings;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

/** A selected parent always contains a dedicated, marked cache. It is never itself a cleanup target. */
public final class MediaStorage {
    private static final Path SETTINGS = Path.of("config", "muonium", "storage");
    private static final Path LOCATION = SETTINGS.resolve("cache-parent.txt");
    private static final Path MEMORY = SETTINGS.resolve("memory-audio");
    private static final String MARK = ".muonium-media-v1";
    private static final AtomicBoolean SAVING = new AtomicBoolean();
    private static volatile boolean memory = Files.isRegularFile(MEMORY);
    private static volatile String notice;
    private static volatile String next;

    private MediaStorage() {}

    static File root(File fallback) {
        if (!Files.isRegularFile(LOCATION)) return fallback;
        try {
            return child(Path.of(Files.readString(LOCATION)), false).toFile();
        } catch (IOException | RuntimeException invalid) {
            notice = "自选目录不可用，已使用默认目录";
            return fallback;
        }
    }

    static Path child(Path parent, boolean create) throws IOException {
        if (!parent.isAbsolute()) throw new IOException("请选择绝对路径");
        Path base = parent.toRealPath();
        if (!Files.isDirectory(base)) throw new IOException("请选择文件夹");
        Path destination = base.resolve("MuoniumPlayer-cache");
        if (Files.isSymbolicLink(destination) || Files.isDirectory(destination)
                && !Files.isRegularFile(destination.resolve(MARK), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("同名文件夹未由本模组创建，请另选位置");
        }
        if (create && !Files.exists(destination)) {
            Files.createDirectory(destination);
            Files.createFile(destination.resolve(MARK));
        }
        if (!Files.isRegularFile(destination.resolve(MARK), LinkOption.NOFOLLOW_LINKS)
                || !Files.isWritable(destination)) throw new IOException("目录不可写或已移动");
        return destination;
    }

    public static boolean memoryOnly() { return memory; }

    public static void toggleMemory() {
        if (!SAVING.compareAndSet(false, true)) return;
        MultiThreadingUtil.runAsync(() -> {
            try {
                Files.createDirectories(SETTINGS);
                if (memory) Files.deleteIfExists(MEMORY);
                else Files.writeString(MEMORY, "1");
                memory = !memory;
                notice = memory ? "内存播放已开启，从下次取流生效" : "已恢复缓存加速";
            } catch (IOException | RuntimeException error) {
                notice = "播放模式保存失败，请检查配置目录";
            } finally { SAVING.set(false); }
        });
    }

    public static void select(Path parent) {
        if (!SAVING.compareAndSet(false, true)) return;
        MultiThreadingUtil.runAsync(() -> {
            try {
                if (parent == null) {
                    Files.deleteIfExists(LOCATION);
                    next = "默认目录";
                } else {
                    Path destination = child(parent, true);
                    Files.createDirectories(SETTINGS);
                    Path temp = Files.createTempFile(SETTINGS, "parent-", ".tmp");
                    try {
                        Files.writeString(temp, destination.getParent().toString());
                        Files.move(temp, LOCATION, StandardCopyOption.REPLACE_EXISTING);
                    } finally { Files.deleteIfExists(temp); }
                    next = destination.toString();
                }
                notice = null;
            } catch (IOException | RuntimeException failure) {
                notice = "目录未更改，请选择可写且无同名冲突的位置";
            } finally { SAVING.set(false); }
        });
    }

    public static String location() {
        return next == null ? "缓存位置 · " + ConfigPaths.CACHE_DIR.getAbsolutePath() : "重启生效 · " + next;
    }

    public static String notice() { return SAVING.get() ? "正在保存…" : notice; }
}

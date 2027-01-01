package com.muoniumplayer.ui.settings;

import com.muoniumplayer.download.DownloadCatalog;
import com.muoniumplayer.player.MediaCache;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.settings.ConfigPaths;
import com.muoniumplayer.settings.MediaCacheSpace;
import com.muoniumplayer.settings.UserStorage;
import com.muoniumplayer.util.KeyboardUtils;
import com.muoniumplayer.util.other.multithreading.MultiThreadingUtil;
import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** The settings sheet only reads immutable results. Diagnostics never install or remove files. */
final class StoragePanel {
    private StoragePanel() {}
    private static final AtomicBoolean scanning = new AtomicBoolean();
    private static volatile String result = "检查组件、缓存目录与未完成下载";
    private static volatile String components = "运行组件与模型";
    private static volatile String message = "";
    private static volatile long until;

    static String diagnosis() {
        if (System.nanoTime() < until && !message.isEmpty()) return message;
        return scanning.get() ? "正在检查本地存储…" : result;
    }

    static String components() { return components; }

    static void inspect() {
        if (!scanning.compareAndSet(false, true)) return;
        until = 0;
        MediaCache.refresh();
        MultiThreadingUtil.runAsync(() -> {
            try {
                var items = DownloadCatalog.snapshot();
                long bytes = 0;
                int ready = 0, errors = 0, pending = 0;
                for (var item : items) {
                    bytes += item.footprint();
                    if (item.status() == DownloadCatalog.Status.INSTALLED) ready++;
                    if (item.status() == DownloadCatalog.Status.FAILED) errors++;
                    if (item.pendingRemoval()) pending++;
                }
                components = "已安装 " + ready + " 项 · 已统计 " + MediaCache.size(bytes);
                Path cache = ConfigPaths.CACHE_DIR.toPath();
                String warning = !cache.toFile().canWrite() ? "缓存不可写 · "
                        : MediaCacheSpace.usable(cache) < MediaCacheSpace.RESERVE ? "空间不足 · " : "";
                result = warning + "异常 " + errors + " · 待卸载 " + pending
                        + " · 传输 " + DownloadCatalog.activeTasks();
            } catch (IOException | RuntimeException problem) {
                result = "检查未完成，请检查存储路径和访问权限";
            } finally { scanning.set(false); }
        });
    }

    static void open(Path folder) {
        Path target = folder.toAbsolutePath().normalize();
        KeyboardUtils.setClipboardString(target.toString());
        MultiThreadingUtil.runAsync(() -> {
            String status = "已复制目录路径";
            try {
                if (Files.isDirectory(target) && java.awt.Desktop.isDesktopSupported()) {
                    java.awt.Desktop.getDesktop().open(target.toFile());
                    status = "已打开目录并复制路径";
                }
            } catch (IOException | RuntimeException | LinkageError unavailable) {
                status = "无法打开目录，已复制路径";
            }
            message = status;
            until = System.nanoTime() + 3_000_000_000L;
        });
    }

    static void show(boolean account) {
        PlayerScreen screen = PlayerScreen.getInstance();
        if (screen == null || !account && !DownloadCatalog.shouldShowEntry()) return;
        if (screen.settingsSheet != null) {
            screen.settingsSheet.flush();
            screen.settingsSheet.handleEscape();
        }
        if (account) screen.openAccountManager();
        else screen.openDownloadManager();
    }
}

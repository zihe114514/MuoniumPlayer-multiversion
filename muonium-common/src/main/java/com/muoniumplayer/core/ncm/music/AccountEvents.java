package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.settings.AccountStorage;
import com.muoniumplayer.core.settings.ConfigPaths;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Only random, platform-scoped logout revisions cross JVM boundaries. No credentials in notifications. */
final class AccountEvents {
    private static final List<MusicPlatform> PLATFORMS = List.of(MusicPlatform.NETEASE, MusicPlatform.QQ,
            MusicPlatform.YOUTUBE, MusicPlatform.BILIBILI, MusicPlatform.BODIAN, MusicPlatform.KUGOU,
            MusicPlatform.QISHUI, MusicPlatform.SPOTIFY, MusicPlatform.APPLE);
    private static final Map<MusicPlatform, String> seen = new EnumMap<>(MusicPlatform.class);
    private static volatile String status = "仅此实例";
    private static Path root;

    static String status() { return status; }

    static void start() {
        if (!ConfigPaths.sharedAccounts()) return;
        root = ConfigPaths.MUSIC_AUTH.getParent();
        for (var platform : PLATFORMS) seen.put(platform, revision(platform));
        ScheduledExecutorService watcher = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "Muonium-AccountEvents");
            thread.setDaemon(true);
            return thread;
        });
        watcher.scheduleWithFixedDelay(AccountEvents::poll, 3, 3, TimeUnit.SECONDS);
        status = "退出登录同步已开启";
    }

    private static Path file(MusicPlatform platform) { return root.resolve(".logout-" + platform.name()); }

    private static String revision(MusicPlatform platform) {
        try {
            Path path = file(platform);
            if (Files.notExists(path)) return "";
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != 36) return null;
            return UUID.fromString(Files.readString(path)).toString();
        } catch (IOException | RuntimeException failure) { return null; }
    }

    static void publish(MusicPlatform platform) {
        if (root == null || !PLATFORMS.contains(platform) || AccountStorage.remoteLogout()) return;
        try {
            Files.createDirectories(root);
            String value = UUID.randomUUID().toString();
            Path tmp = Files.createTempFile(root, ".event-", ".tmp");
            try {
                Files.writeString(tmp, value);
                try { Files.move(tmp, file(platform), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(tmp, file(platform), StandardCopyOption.REPLACE_EXISTING);
                }
                seen.put(platform, value);
                status = platform.getDisplayName() + " · 已通知其他实例";
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException | RuntimeException failed) { status = "同步失败，请检查账号目录"; }
    }

    private static void poll() {
        for (var platform : PLATFORMS) {
            try {
                String value = revision(platform);
                if (value == null || value.isEmpty()) continue;
                synchronized (MusicServices.class) {
                    if (value.equals(seen.get(platform)) || !value.equals(revision(platform))) continue;
                    AccountStorage.memoryOnlyLogout(() -> MusicServices.logout(platform));
                    seen.put(platform, value);
                    status = platform.getDisplayName() + " · 已同步其他实例的退出";
                }
            } catch (RuntimeException | LinkageError error) { status = "账号状态同步暂不可用"; }
        }
    }
}

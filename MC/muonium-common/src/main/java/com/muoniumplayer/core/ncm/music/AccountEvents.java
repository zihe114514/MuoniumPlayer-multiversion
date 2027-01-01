package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.settings.AccountStorage;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.ProfileChanges;
import com.muoniumplayer.core.settings.UserStorage;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import com.muoniumplayer.core.ncm.music.library.LocalPlaylistStore;
import com.muoniumplayer.core.ncm.music.library.ImportedPlaylistStore;
import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Observe shared files and platform logout revisions. Notifications never contain credentials. */
final class AccountEvents {
    private static final List<MusicPlatform> PLATFORMS = List.of(MusicPlatform.NETEASE, MusicPlatform.QQ,
            MusicPlatform.YOUTUBE, MusicPlatform.BILIBILI, MusicPlatform.BODIAN, MusicPlatform.KUGOU,
            MusicPlatform.QISHUI, MusicPlatform.SPOTIFY, MusicPlatform.APPLE);
    private static final Map<MusicPlatform, String> seen = new EnumMap<>(MusicPlatform.class);
    private static volatile String status = "仅此实例";
    private static volatile Path root;
    private static volatile ScheduledExecutorService watcher;
    private static final Map<MusicPlatform, Path> accounts = new EnumMap<>(MusicPlatform.class);
    private static final List<String> libraryFiles = List.of("library_v1.idx", "library_favorites.json",
            "library_metadata.json", "library_rules.json", "library_listens.json", "library_attachments.json");
    private static final com.google.gson.Gson JSON = new com.google.gson.Gson();
    private static final Path APPLE_COOKIES = com.muoniumplayer.core.ncm.apple.AppleCookieSupport.cookiesFile().toPath();
    private static Path library;

    static String status() { return status; }

    static synchronized void start() {
        if (watcher != null || !ConfigPaths.sharedAccounts()) return;
        root = ConfigPaths.MUSIC_AUTH.getParent();
        accounts.put(MusicPlatform.YOUTUBE, ConfigPaths.YOUTUBE_AUTH.toPath());
        accounts.put(MusicPlatform.BILIBILI, ConfigPaths.BILIBILI_AUTH.toPath());
        accounts.put(MusicPlatform.BODIAN, ConfigPaths.BODIAN_AUTH.toPath());
        accounts.put(MusicPlatform.KUGOU, ConfigPaths.KUGOU_AUTH.toPath());
        accounts.put(MusicPlatform.QISHUI, ConfigPaths.QISHUI_AUTH.toPath());
        accounts.put(MusicPlatform.SPOTIFY, ConfigPaths.SPOTIFY_AUTH.toPath());
        accounts.put(MusicPlatform.APPLE, ConfigPaths.APPLE_MUSIC_AUTH.toPath());
        for (var platform : PLATFORMS) seen.put(platform, revision(platform));
        accounts.values().forEach(ProfileChanges::watch);
        ProfileChanges.watch(APPLE_COOKIES);
        ProfileChanges.watch(ConfigPaths.MUSIC_AUTH);
        ProfileChanges.watch(ConfigPaths.NETEASE_COOKIE.toPath());
        ProfileChanges.watch(ConfigPaths.NETEASE_ACCOUNTS.toPath());
        ProfileChanges.watch(ConfigPaths.QISHUI_ACCOUNTS.toPath());
        if (UserStorage.usingSharedSettings()) {
            for (var file : List.of(ConfigPaths.PLAYER, ConfigPaths.HUD, ConfigPaths.THEME,
                    ConfigPaths.LOCAL_PLAYLISTS, ConfigPaths.IMPORTED_PLAYLISTS,
                    ConfigPaths.SEARCH_HISTORY, ConfigPaths.LISTENING_STATS, ConfigPaths.LYRIC_MANUAL,
                    ConfigPaths.LYRIC_OFFSETS, ConfigPaths.AUTOMIX, ConfigPaths.FOCUS_VOLUME_DUCKER,
                    ConfigPaths.SWITCH_SOURCE, ConfigPaths.NETEASE_UNBLOCK)) {
                ProfileChanges.watch(file.toPath());
            }
            library = ConfigPaths.LOCAL_PLAYLISTS.toPath().getParent();
            for (String name : libraryFiles) ProfileChanges.watch(library.resolve(name));
        }
        watcher = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "Muonium-AccountEvents");
            thread.setDaemon(true);
            return thread;
        });
        watcher.scheduleWithFixedDelay(AccountEvents::poll, 2, 2, TimeUnit.SECONDS);
        status = library == null ? "账号同步已开启" : "账号与播放偏好同步已开启";
    }

    static synchronized void stop() {
        if (watcher != null) watcher.shutdownNow();
        watcher = null;
        ProfileChanges.close();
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

    private static void pollLogouts() {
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

    private static boolean changedFile(Path path) {
        try {
            return ProfileChanges.changed(path);
        } catch (IOException | SecurityException inaccessible) {
            status = "部分同步文件暂不可用";
            return false;
        }
    }

    private static boolean accountChanged(Path path) {
        if (!changedFile(path)) return false;
        AccountStorage.acknowledgeRemoval(path);
        return true;
    }

    /** Poll only registered files. Provider I/O stays on this daemon, UI changes go to the window. */
    static void poll() {
        if (watcher == null) return;
        try {
            pollLogouts();
            boolean changed = false;
            boolean combined = accountChanged(ConfigPaths.MUSIC_AUTH);
            boolean legacy = accountChanged(ConfigPaths.NETEASE_COOKIE.toPath());
            if (combined || legacy) changed = MusicServices.reloadSharedMusic(combined, legacy);
            // Apple stores the profile and cookie separately. A later logout checks the revision of both.
            boolean appleCookies = accountChanged(APPLE_COOKIES);
            if (appleCookies && Files.isRegularFile(APPLE_COOKIES, LinkOption.NOFOLLOW_LINKS))
                Arrays.fill(AccountStorage.read(APPLE_COOKIES), (byte) 0);
            for (var account : accounts.entrySet()) {
                if (!accountChanged(account.getValue()) && !(appleCookies && account.getKey() == MusicPlatform.APPLE)) continue;
                MusicServices.reloadSharedAccount(account.getKey());
                changed = true;
            }
            if (accountChanged(ConfigPaths.NETEASE_ACCOUNTS.toPath())) changed = true;
            if (accountChanged(ConfigPaths.QISHUI_ACCOUNTS.toPath())) changed = true;
            boolean source = false;
            if (library != null) {
                if (changedFile(ConfigPaths.PLAYER.toPath())) {
                    source = MusicServices.reloadSharedPreferences();
                    changed = true;
                }
                if (changedFile(ConfigPaths.HUD.toPath()) && ConfigPaths.HUD.isFile()) {
                    var settings = JsonConfigStorage.readObject(ConfigPaths.HUD, JSON);
                    CloudMusic.postView(view -> view.sharedSettings(settings));
                }
                if (changedFile(ConfigPaths.THEME.toPath()) && ConfigPaths.THEME.isFile()) {
                    var theme = JsonConfigStorage.readObject(ConfigPaths.THEME, JSON);
                    CloudMusic.postView(view -> view.sharedTheme(theme));
                }
                if (changedFile(ConfigPaths.LOCAL_PLAYLISTS.toPath())) {
                    LocalPlaylistStore.reloadShared();
                    changed = true;
                }
                if (changedFile(ConfigPaths.IMPORTED_PLAYLISTS.toPath())) {
                    ImportedPlaylistStore.reloadShared();
                    changed = true;
                }
                if (changedFile(ConfigPaths.SEARCH_HISTORY.toPath())) MusicSearchHistoryStore.reloadShared();
                if (changedFile(ConfigPaths.LISTENING_STATS.toPath())) ListeningStats.reloadShared();
                if (changedFile(ConfigPaths.FOCUS_VOLUME_DUCKER.toPath())) FocusVolumeDucker.reloadShared();
                if (changedFile(ConfigPaths.AUTOMIX.toPath())) com.muoniumplayer.automix.config.AutomixSettings.reloadShared();
                if (changedFile(ConfigPaths.NETEASE_UNBLOCK.toPath()))
                    com.muoniumplayer.core.ncm.music.switching.NeteaseUnblockSettings.reloadShared();
                if (changedFile(ConfigPaths.SWITCH_SOURCE.toPath()))
                    com.muoniumplayer.core.ncm.music.switching.SwitchSourceSettings.reloadShared();
                if (changedFile(ConfigPaths.LYRIC_MANUAL.toPath()))
                    com.muoniumplayer.core.ncm.music.lyrics.LyricManualMemory.reloadShared();
                if (changedFile(ConfigPaths.LYRIC_OFFSETS.toPath())) {
                    com.muoniumplayer.core.ncm.music.lyrics.LyricOffsetMemory.reloadShared();
                    CloudMusic.refreshSharedOffset();
                }
                boolean libraryChanged = false;
                for (String name : libraryFiles) libraryChanged |= changedFile(library.resolve(name));
                if (libraryChanged) MusicLibrary.instance().reloadShared();
            }
            if (watcher == null) return;
            if (changed) {
                boolean sourceChanged = source;
                CloudMusic.postView(view -> view.sharedProfile(sourceChanged));
                status = "已同步其他播放器的更改";
            }
        } catch (IOException | RuntimeException | LinkageError error) {
            status = "同步失败，请检查账号和设置目录";
            System.err.println("[Music] Shared profile refresh failed: " + error.getClass().getSimpleName());
        }
    }
}

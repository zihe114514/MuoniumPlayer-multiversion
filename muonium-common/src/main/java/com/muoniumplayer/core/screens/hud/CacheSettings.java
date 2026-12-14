package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.ncm.music.MediaCache.Kind;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.KeyboardUtils;
import java.nio.file.Path;

/** Client-only selection and confirmation state. Render reads immutable summaries. */
final class CacheSettings {
    private static final int PAGE = 4;
    private static MediaCache.Snapshot shown;
    private static final String[] labels = new String[Kind.values().length];
    private static int offset;
    private static String pending, message;
    private static long expires;
    private static Path pasted;

    private CacheSettings() {}

    static String summary() {
        update();
        return MediaCache.status();
    }

    static void refresh() {
        pending = null;
        MediaCache.refresh();
    }

    static String category(Kind kind) {
        update();
        return shown == null ? kind.title + " · 统计中" : labels[kind.ordinal()];
    }

    static double fraction(Kind kind) {
        update();
        return shown == null ? 0 : shown.fraction(kind);
    }

    static String pages() {
        update();
        int size = shown == null ? 0 : shown.tracks().size();
        return size == 0 ? "暂无歌曲缓存" : "按占用排序 · " + (offset + 1) + "–" + Math.min(size, offset + PAGE) + " / " + size;
    }

    static void next() {
        update();
        pending = null;
        offset = shown == null || offset + PAGE >= shown.tracks().size() ? 0 : offset + PAGE;
    }

    private static void update() {
        MediaCache.Snapshot result = MediaCache.snapshot();
        if (result == null || shown == result) return;
        shown = result;
        if (offset >= shown.tracks().size()) offset = 0;
        pending = null;
        for (Kind kind : Kind.values()) {
            var usage = result.usage().get(kind);
            labels[kind.ordinal()] = kind.title + " · " + MediaCache.size(usage.bytes()) + " · " + usage.files() + " 个文件";
        }
    }

    private static MediaCache.Track track(int row) {
        update();
        if (shown == null || row < 0 || offset + row >= shown.tracks().size()) return null;
        return shown.tracks().get(offset + row);
    }

    static String song(int row) {
        var track = track(row);
        return track == null ? "—" : MediaCache.size(track.bytes()) + " · " + track.title();
    }

    static boolean empty(int row) { return track(row) == null; }

    static String button(Kind kind, int row) {
        if (MediaCache.busy()) return "处理中";
        var item = track(row);
        if (row >= 0 && item == null) return "—";
        if (row < 0 && (shown == null || shown.usage().get(kind).files() == 0)) return "已空";
        return confirmed(item == null ? kind.name() : item.key()) ? "确认清理" : "清理";
    }

    static void clear(Kind kind, int row) {
        if (MediaCache.busy()) return;
        var item = track(row);
        if (row >= 0 && item == null || shown == null || shown.usage().get(kind).files() == 0) return;
        String key = item == null ? kind.name() : item.key();
        if (!confirmed(key)) {
            pending = key;
            expires = System.nanoTime() + 5_000_000_000L;
            return;
        }
        pending = null;
        MediaCache.clear(kind, item == null ? null : key);
    }

    private static boolean confirmed(String key) {
        return key.equals(pending) && System.nanoTime() < expires;
    }

    static String location() {
        if (confirmed("path")) return "确认位置 · " + pasted;
        return MediaStorage.location();
    }

    static String pathButton() { return confirmed("path") ? "确认更改" : "粘贴路径"; }

    static void changeDirectory() {
        if (confirmed("path")) {
            pending = null;
            message = null;
            MediaStorage.select(pasted);
            return;
        }
        String text = KeyboardUtils.getClipboardString();
        try {
            if (text == null || text.length() > 1024) throw new IllegalArgumentException();
            text = text.strip();
            if (text.startsWith("\"") && text.endsWith("\"") && text.length() > 1) text = text.substring(1, text.length() - 1);
            Path path = Path.of(text);
            if (!path.isAbsolute() || text.contains("\n") || text.contains("\r")) throw new IllegalArgumentException();
            pasted = path.normalize();
            pending = "path";
            expires = System.nanoTime() + 15_000_000_000L;
            message = "再次点击确认使用该文件夹";
        } catch (IllegalArgumentException invalid) {
            message = "请先复制完整文件夹路径";
        }
    }

    static void restore() {
        message = pending = null;
        MediaStorage.select(null);
    }

    static void toggleMemory() {
        message = pending = null;
        MediaStorage.toggleMemory();
    }

    static void copy() {
        pending = null;
        KeyboardUtils.setClipboardString(ConfigPaths.CACHE_DIR.getAbsolutePath());
        message = "已复制当前缓存路径";
    }

    static String storageStatus() {
        if (message != null && (confirmed("path") || !"path".equals(pending))) return message;
        String notice = MediaStorage.notice();
        return notice != null ? notice : ConfigPaths.sharedAccounts() ? "账号 · 当前系统用户共享" : "账号 · 仅当前游戏实例";
    }
}

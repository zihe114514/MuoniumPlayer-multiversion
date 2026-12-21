package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.ncm.music.MediaCache.Kind;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.settings.UserStorage;

/** Client-only selection and confirmation state. Render reads immutable summaries. */
final class CacheSettings {
    private static final int PAGE = 4;
    private static MediaCache.Snapshot shown;
    private static final String[] labels = new String[Kind.values().length];
    private static Kind detail = Kind.AUDIO;
    private static boolean recent;
    private static int offset;
    private static final java.time.format.DateTimeFormatter DATE = java.time.format.DateTimeFormatter
            .ofPattern("MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault());

    static void select(int index) {
        detail = Kind.values()[index];
        pending = null;
        offset = 0;
    }

    static int selected() { return detail.ordinal(); }
    static String order() { return recent ? "最近使用" : "占用最大"; }
    static void sort() { recent = !recent; offset = 0; pending = null; }
    static void cycle() { select((detail.ordinal() + 1) % Kind.values().length); }
    private static java.util.List<MediaCache.Track> items() {
        return shown == null ? java.util.List.of() : (recent ? shown.recent() : shown.details()).get(detail);
    }
    private static String pending, message;
    private static long expires;


    private CacheSettings() {}

    static String summary() {
        update();
        long total = shown == null ? 0 : shown.total();
        long limit = NCMPlayerConfig.getMusicCacheLimitBytes();
        if (limit == 0) return "已用 " + MediaCache.size(total) + " · 不限容量";
        return "已用 " + MediaCache.size(total) + " / " + NCMPlayerConfig.getMusicCacheLimitLabel()
                + (total <= limit ? " · 剩余 " : " · 超出 ") + MediaCache.size(Math.abs(limit - total));
    }

    static String disk() {
        update();
        return MediaCache.status() + (MediaCache.capacity() <= 0 ? "" : " · 磁盘可用 " + MediaCache.size(MediaCache.available()));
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
        int size = shown == null ? 0 : items().size();
        return size == 0 ? detail.title + " · 暂无缓存" : detail.title + " · " + (offset + 1) + "–" + Math.min(size, offset + PAGE) + " / " + size;
    }

    static void next() {
        update();
        pending = null;
        offset = shown == null || offset + PAGE >= items().size() ? 0 : offset + PAGE;
    }

    private static void update() {
        MediaCache.Snapshot result = MediaCache.snapshot();
        if (result == null || shown == result) return;
        shown = result;
        if (offset >= items().size()) offset = 0;
        pending = null;
        for (Kind kind : Kind.values()) {
            var usage = result.usage().get(kind);
            labels[kind.ordinal()] = kind.title + " · " + MediaCache.size(usage.bytes()) + " · " + usage.files() + " 个文件";
        }
    }

    private static MediaCache.Track track(int row) {
        update();
        if (shown == null || row < 0 || offset + row >= items().size()) return null;
        return items().get(offset + row);
    }

    static String song(int row) {
        var track = track(row);
        return track == null ? "—" : MediaCache.size(track.bytes()) + " · " + DATE.format(java.time.Instant.ofEpochMilli(track.used())) + " · " + track.title();
    }

    static boolean empty(int row) { return track(row) == null; }

    static String button(Kind kind, int row) {
        if (row >= 0) kind = detail;
        if (MediaCache.busy()) return "处理中";
        var item = track(row);
        if (row >= 0 && item == null) return "—";
        if (row < 0 && (shown == null || shown.usage().get(kind).files() == 0)) return "已空";
        return confirmed(item == null ? kind.name() : item.key()) ? "确认清理" : "清理";
    }

    static void clear(Kind kind, int row) {
        if (row >= 0) kind = detail;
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

    static void locationChoice(String choice) {
        pending = message = null;
        MediaStorage.selectChoice(choice);
    }

    static String confirmLabel(UserStorage.Action action, String label) {
        return confirmed(action.name()) ? "再次确认" : label;
    }

    static void manage(UserStorage.Action action) {
        if (confirmed(action.name())) {
            pending = null;
            UserStorage.manage(action);
        } else {
            pending = action.name();
            expires = System.nanoTime() + 5_000_000_000L;
        }
    }

    static String cleanLabel() { return confirmed("credentials") ? "确认删除" : "清旧副本"; }

    static void cleanCopies() {
        if (confirmed("credentials")) {
            pending = null;
            com.muoniumplayer.core.settings.AccountStorage.cleanVerifiedCopies();
        } else {
            pending = "credentials";
            expires = System.nanoTime() + 5_000_000_000L;
        }
    }

    static String confirm(String key, String first) { return confirmed(key) ? "确认执行" : first; }

    static void confirmAction(String key, Runnable action) {
        if (!confirmed(key)) {
            pending = key;
            expires = System.nanoTime() + 5_000_000_000L;
            return;
        }
        pending = null;
        action.run();
    }

    static void toggleMemory() {
        message = pending = null;
        MediaStorage.toggleMemory();
    }

    static void copy() {
        pending = null;
        KeyboardUtils.setClipboardString(MediaStorage.selectedPath());
        message = "已复制路径";
        expires = System.nanoTime() + 2_000_000_000L;
    }

    static String storageStatus() {
        if (message != null && System.nanoTime() < expires) return message;
        String notice = MediaStorage.notice();
        return notice != null ? notice : MediaStorage.location();
    }
}

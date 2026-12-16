package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.rendering.DownloadDynamicIsland.IslandNoticeType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 在通知锁下合并相邻事件，格式化只访问已复制的快照。 */
final class IslandNoticeHistory {
    // 仅从发布入口记录。恢复被抢占的通知不重复计数，不修改实时队列的优先级。
    record RecentNotice(String title, String value, long time, int count) {}
    private final Deque<RecentNotice> recent = new ArrayDeque<>();

    void remember(IslandNoticeType type, String title, String value, long now) {
        if (!IslandNoticeBacklog.isHighPriorityNotice(type) && type != IslandNoticeType.PLAYLIST_TRACK_ADD_SUCCESS
                && type != IslandNoticeType.PLAYLIST_TRACK_ALREADY_EXISTS && type != IslandNoticeType.REFRESH_SUCCESS
                && type != IslandNoticeType.FONT_ASSET_ERROR && type != IslandNoticeType.LX_TRANSPILER_ERROR
                && type != IslandNoticeType.QISHUI_BACKEND_ERROR && type != IslandNoticeType.APPLE_GAMDL_ERROR
                && type != IslandNoticeType.ZSTD_NATIVE_ERROR) return;
        title = historyText(title, 48);
        value = historyText(value, 180);
        RecentNotice last = recent.peekFirst();
        int count = 1;
        if (last != null && now - last.time >= 0 && now - last.time <= 5000
                && last.title.equals(title) && last.value.equals(value)) {
            count = recent.removeFirst().count + 1;
        }
        if (recent.size() >= 12) recent.removeLast();
        recent.addFirst(new RecentNotice(title, value, now, count));
    }

    private static String historyText(String text, int limit) {
        String single = text.replace('\n', ' ').replace('\r', ' ');
        if (single.length() <= limit || single.codePointCount(0, single.length()) <= limit) return single;
        return single.substring(0, single.offsetByCodePoints(0, limit)) + "…";
    }

    List<RecentNotice> snapshot() {
        return List.copyOf(recent);
    }

    static List<String> format(List<RecentNotice> snapshot) {
        if (snapshot.isEmpty()) return List.of("暂无提醒。播放异常、歌单操作结果和组件错误会显示在这里。");
        List<String> lines = new ArrayList<>();
        for (RecentNotice n : snapshot) {
            String time = String.format(java.util.Locale.ROOT, "%1$tH:%1$tM", n.time);
            lines.add(time + "   " + n.title + (n.count > 1 ? "  ×" + n.count : "") + "\n" + n.value);
        }
        return lines;
    }
}

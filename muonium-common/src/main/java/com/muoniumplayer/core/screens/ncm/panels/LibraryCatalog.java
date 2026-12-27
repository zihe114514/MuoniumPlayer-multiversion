package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.library.*;
import com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;
import java.util.*;

import static com.muoniumplayer.core.screens.ncm.panels.LibraryQuery.*;

/** Counts and groups are built on the query worker, including maintenance results. */
final class LibraryCatalog {
    enum Action { RESCAN, REBUILD, CHECK }

    static void smart(List<Row> rows, Snapshot data, SmartPlaylist.Context context,
                      List<SmartPlaylist> custom, String text) {
        List<SmartPlaylist> lists = new ArrayList<>(custom);
        lists.addAll(SmartPlaylist.PRESETS);
        for (SmartPlaylist rule : lists) {
            if (!rule.name().toLowerCase(Locale.ROOT).contains(text)) continue;
            int count = 0;
            for (Track t : data.tracks()) {
                if (rule.matches(t, context)) count++;
                if (rule.limit() > 0 && count >= rule.limit()) break;
            }
            String detail = (rule.builtin() ? "自动更新" : "自定义规则") + " · " + rule.sort().label;
            rows.add(new Row(new Group(Tab.SMART, rule.name(), detail, rule, null, null), count, null));
        }
    }

    static Result maintenance(Snapshot data, LibraryFiles.Duplicates duplicates, String text) {
        List<Row> rows = new ArrayList<>();
        int missing = 0, art = 0, lyrics = 0;
        for (Track t : data.tracks()) {
            if (!t.available()) missing++;
            else {
                if (!t.hasCover()) art++;
                if (!t.hasLyrics()) lyrics++;
            }
        }
        rows.add(operation("扫描变化", "检查所有来源的新增、移动和失效文件", Action.RESCAN));
        rows.add(category("失效文件", "右键歌曲可重新定位", missing, Filter.MISSING));
        rows.add(category("缺少本地封面", "检查内嵌图片与同目录图片", art, Filter.NO_ART));
        rows.add(category("缺少本地歌词", "检查内嵌歌词与同名歌词", lyrics, Filter.NO_LYRICS));
        rows.add(operation("查找重复", "逐字节摘要校验 · 仅列出结果，不删除文件", Action.CHECK));
        rows.add(operation("重建索引", "重新读取标签和文件指纹，保留收藏与歌单", Action.REBUILD));
        appendDuplicates(rows, data, duplicates.exact(), true);
        appendDuplicates(rows, data, duplicates.similar(), false);
        rows.removeIf(row -> !row.group().title().toLowerCase(Locale.ROOT).contains(text)
                && !row.group().detail().toLowerCase(Locale.ROOT).contains(text));
        return new Result(rows, List.of(), rows.size(), 0, 0);
    }

    private static Row operation(String title, String detail, Action action) {
        return new Row(new Group(Tab.TOOLS, title, detail, null, action, null), -1, null);
    }

    private static Row category(String title, String detail, int count, Filter filter) {
        return new Row(new Group(Tab.TOOLS, title, detail, null, null, filter), count, null);
    }

    private static void appendDuplicates(List<Row> rows, Snapshot data, Map<String, String> ids, boolean exact) {
        if (ids.isEmpty()) return;
        Map<String, Set<String>> groups = new LinkedHashMap<>();
        Map<String, Track> first = new HashMap<>();
        for (Track t : data.tracks()) {
            String key = ids.get(t.key());
            if (key == null) continue;
            first.putIfAbsent(key, t);
            groups.computeIfAbsent(key, ignored -> new HashSet<>()).add(t.key());
        }
        for (var entry : groups.entrySet()) {
            Track sample = first.get(entry.getKey());
            String title = (exact ? "内容相同 · " : "疑似不同版本 · ") + sample.title();
            String hint = exact ? "完整文件摘要相同" : "标题与歌手相同，文件内容有差异或未确认";
            Group group = new Group(Tab.TOOLS, title, hint, null, null, null, null, null, Set.copyOf(entry.getValue()));
            rows.add(new Row(group, entry.getValue().size(), sample));
        }
    }
}

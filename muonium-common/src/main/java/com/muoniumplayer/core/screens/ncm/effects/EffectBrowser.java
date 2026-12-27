package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.viper.ViperPresetEditor;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog.Category;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 列表与详情以 schema 分组编号交接，筛选后的行号不参与编辑。 */
final class EffectBrowser {
    record Entry(int group, String key, String title, Category section, int enable, boolean on) {}

    static int enabledCount(ViperPresetEditor editor) {
        if (editor == null) return 0;
        int count = 0;
        for (int group = 0; group < editor.groupCount(); group++) {
            int toggle = editor.fieldIndex(group, "enable");
            if (toggle >= 0 && editor.getBoolean(group, toggle, false)) count++;
        }
        return count;
    }

    static List<Entry> rows(ViperPresetEditor editor, Category filter, String query) {
        String term = query.toLowerCase(Locale.ROOT).trim();
        List<Entry> result = new ArrayList<>();
        boolean grouped = filter == Category.COMMON || filter == Category.ENABLED;
        if (grouped) {
            for (String key : ViperWorkbenchCatalog.COMMON_GROUPS) {
                add(result, editor, editor.groupIndex(key), Category.COMMON, filter, term);
            }
        }
        for (int i = 0; i < editor.groupCount(); i++) {
            String key = editor.groupKey(i);
            Category section = ViperWorkbenchCatalog.category(key);
            if (grouped ? ViperWorkbenchCatalog.COMMON_GROUPS.contains(key) : filter != section) continue;
            add(result, editor, i, section, filter, term);
        }
        result.sort(java.util.Comparator.comparing(Entry::section));
        return result;
    }

    private static void add(List<Entry> result, ViperPresetEditor editor, int i, Category section,
                            Category filter, String term) {
        if (i < 0) return;
        int enable = editor.fieldIndex(i, "enable");
        boolean on = enable < 0 || editor.getBoolean(i, enable, false);
        if (filter == Category.ENABLED && (!on || enable < 0)) return;
        String key = editor.groupKey(i), title = editor.groupDisplayName(i);
        if (!term.isEmpty() && !(title + " " + key + " " + ViperWorkbenchCatalog.description(key))
                .toLowerCase(Locale.ROOT).contains(term)) return;
        result.add(new Entry(i, key, title, section, enable, on));
    }

    private EffectBrowser() {}
}

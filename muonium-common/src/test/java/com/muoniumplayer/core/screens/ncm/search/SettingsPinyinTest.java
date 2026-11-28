package com.muoniumplayer.core.screens.ncm.search;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 拼音键：中文标签要能按首字母与全拼搜到，英文数字照原样参与，认不出的字不许变成占位符。
 */
class SettingsPinyinTest {

    @Test
    void initialsAndFullSpellingOfCommonLabels() {
        assertEquals("ldd", SettingsPinyin.initials("灵动岛"));
        assertEquals("lingdongdao", SettingsPinyin.full("灵动岛"));
        assertEquals("zmgc", SettingsPinyin.initials("桌面歌词"));
        assertEquals("zhuomiangeci", SettingsPinyin.full("桌面歌词"));
        assertEquals("pttmd", SettingsPinyin.initials("普通透明度"));
        assertEquals("putongtoumingdu", SettingsPinyin.full("普通透明度"));
    }

    @Test
    void asciiAndDigitsStayInBothKeys() {
        // 「3D 歌词」：数字 3 与字母 d 原样保留，空格丢掉。
        assertEquals("3dgc", SettingsPinyin.initials("3D 歌词"));
        assertEquals("3dgeci", SettingsPinyin.full("3D 歌词"));
        assertEquals("tomlpz", SettingsPinyin.initials("TOML 配置"));
        assertEquals("tomlpeizhi", SettingsPinyin.full("TOML 配置"));
    }

    @Test
    void punctuationAndBlanksDisappear() {
        assertEquals("", SettingsPinyin.initials(null));
        assertEquals("", SettingsPinyin.full(""));
        assertEquals("", SettingsPinyin.full(" ·，。"));
        // 括号、顿号、间隔号都不该进键里。
        assertEquals("qq", SettingsPinyin.initials("（QQ）"));
    }

    @Test
    void everySettingsLabelHasACompleteKey() {
        // 这张表是按模型里出现过的字生成的：任何一个标签都不该出现「有字没拼音」的洞。
        List<String> holes = new ArrayList<>();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    String label = entry.getLabel();
                    String full = SettingsPinyin.full(label);
                    if (hasCjk(label) && full.isEmpty()) holes.add(label + " / " + category.title);
                    // 全拼里不该出现占位符或原样塞回去的汉字。
                    if (hasCjk(full)) holes.add(label + " → " + full);
                }
            }
        }
        assertTrue(holes.isEmpty(), "这些标签的拼音表有洞：" + holes);
    }

    @Test
    void pinyinKeysMakeChineseEntriesFindable() {
        // 端到端：给一个文档加上拼音键，用首字母与全拼都应当命中，且不产生标签高亮区间。
        List<SettingsSearch.Document> documents = new ArrayList<>();
        documents.add(new SettingsSearch.Document("灵动岛", "顶部胶囊的总开关", "外观与尺寸", "灵动岛",
                null, SettingsPinyin.initials("灵动岛"), SettingsPinyin.full("灵动岛")));
        documents.add(new SettingsSearch.Document("桌面歌词", "屏幕下方的逐字歌词", "样式与大小", "歌词设置",
                null, SettingsPinyin.initials("桌面歌词"), SettingsPinyin.full("桌面歌词")));
        for (String query : new String[] {"ldd", "lingdongdao", "zmgc", "zhuomiangeci"}) {
            List<SettingsSearch.Hit> hits = SettingsSearch.search(documents, query);
            assertEquals(1, hits.size(), "「" + query + "」应当只命中一条");
            assertFalse(hits.get(0).highlightsLabel(), "拼音命中不该在汉字标签上画高亮区间");
        }
        // 字面命中优先于拼音：同一个词在同一位置，标签命中比额外键命中高 1 分。
        List<SettingsSearch.Document> mixed = new ArrayList<>();
        mixed.add(new SettingsSearch.Document("geci", "", "", ""));
        mixed.add(new SettingsSearch.Document("别项", "", "", "", "geci"));
        List<SettingsSearch.Hit> hits = SettingsSearch.search(mixed, "geci");
        assertEquals(2, hits.size());
        assertEquals(0, hits.get(0).index, "标签字面命中应当排在拼音键命中之前");
    }

    private static boolean hasCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= 0x4E00 && text.charAt(i) <= 0x9FFF) return true;
        }
        return false;
    }
}

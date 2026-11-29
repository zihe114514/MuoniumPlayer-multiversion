package com.muoniumplayer.core.screens.ncm.search;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 拼音键：中文标签要能按首字母与全拼搜到，英文数字照原样参与，认不出的字不许变成占位符。
 * 说明（描述）同样带拼音：输说明里的词的拼音也能搜到，命中处还能点亮。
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
    void everyLabelAndDescriptionHasACompleteKey() {
        // 这张表是按模型里出现过的字生成的：任何一段文案都不该出现「有字没拼音」的洞。
        // 标签和说明都要查 —— 说明现在也参与拼音搜索，它的洞会让「输说明里的词的拼音」搜不到。
        List<String> holes = new ArrayList<>();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            check(holes, category.title, category.title);
            check(holes, category.subtitle, category.title);
            for (HudSettingsModel.Group group : category.groups) {
                check(holes, group.title, category.title);
                for (HudSettingsModel.Entry entry : group.entries) {
                    String where = category.title + " / " + entry.getLabel();
                    check(holes, entry.getLabel(), where);
                    check(holes, entry.description, where);
                    for (String choice : entry.getChoices()) check(holes, choice, where);
                    for (String hint : entry.getChoiceHints()) check(holes, hint, where);
                }
            }
        }
        assertTrue(holes.isEmpty(), "这些文案的拼音表有洞：" + holes);
    }

    /** 一段文案里有汉字却展开不出完整拼音，就记一笔。 */
    private static void check(List<String> holes, String text, String where) {
        if (text == null) return;
        String full = SettingsPinyin.full(text);
        if (hasCjk(text) && full.isEmpty()) holes.add(text + " / " + where);
        // 全拼里不该出现占位符或原样塞回去的汉字。
        if (hasCjk(full)) holes.add(text + " → " + full + " / " + where);
    }

    @Test
    void pinyinKeysMakeChineseEntriesFindable() {
        // 端到端：给一个文档加上拼音键，用首字母与全拼都应当命中。
        List<SettingsSearch.Document> documents = new ArrayList<>();
        documents.add(SettingsSearch.Document.withPinyin("灵动岛", "顶部胶囊的总开关", "外观与尺寸", "灵动岛"));
        documents.add(SettingsSearch.Document.withPinyin("桌面歌词", "屏幕下方的逐字歌词", "样式与大小", "歌词设置"));
        for (String query : new String[] {"ldd", "lingdongdao", "zmgc", "zhuomian geci"}) {
            assertEquals(1, SettingsSearch.search(documents, query).size(), "「" + query + "」应当只命中一条");
        }
        // 字面命中优先于拼音：同一个词在同一位置，标签命中比额外键命中高 1 分。
        List<SettingsSearch.Document> mixed = new ArrayList<>();
        mixed.add(new SettingsSearch.Document("geci", "", "", ""));
        mixed.add(new SettingsSearch.Document("别项", "", "", "", "geci"));
        List<SettingsSearch.Hit> hits = SettingsSearch.search(mixed, "geci");
        assertEquals(2, hits.size());
        assertEquals(0, hits.get(0).index, "标签字面命中应当排在拼音键命中之前");
    }

    @Test
    void pinyinHitHighlightsTheCharactersItCovers() {
        // 首字母命中：点亮的是整个标签（四个字各贡献了一个字母）。
        SettingsSearch.Document initials = SettingsSearch.Document.withPinyin("桌面歌词", "", "", "");
        SettingsSearch.Hit initialsHit = SettingsSearch.search(List.of(initials), "zmgc").get(0);
        assertTrue(initialsHit.highlightsLabel(), "首字母命中应点亮标签");
        assertArrayEquals(new int[] {0, 4}, initialsHit.span(0), "zmgc 覆盖「桌面歌词」四个字");

        // 全拼命中：点亮的是它「碰到」的字。`dongdao` 从「动」开始，到「岛」结束。
        SettingsSearch.Document full = SettingsSearch.Document.withPinyin("灵动岛", "", "", "");
        SettingsSearch.Hit fullHit = SettingsSearch.search(List.of(full), "dongdao").get(0);
        assertArrayEquals(new int[] {1, 3}, fullHit.span(0), "dongdao 覆盖「动岛」");

        // 全拼的一截落在单个字里：`ing` 只碰到「灵」，区间就是这一个字。
        SettingsSearch.Hit inside = SettingsSearch.search(List.of(full), "ing").get(0);
        assertArrayEquals(new int[] {0, 1}, inside.span(0), "ing 落在「灵」的拼音里");

        // 命中的字母跨过哪个字，哪个字就算：`gdao` 碰到「动」的尾和「岛」的头。
        SettingsSearch.Hit straddle = SettingsSearch.search(List.of(full), "gdao").get(0);
        assertArrayEquals(new int[] {1, 3}, straddle.span(0), "gdao 碰到「动岛」");
    }

    @Test
    void descriptionIsSearchableByPinyinAndLightsUp() {
        // 以前只有标签带拼音：说明里才有的词，打拼音搜不到。
        SettingsSearch.Document document = SettingsSearch.Document.withPinyin(
                "常驻 · 延迟", "状态页显示服务器延迟。", "常驻内容", "灵动岛");
        String query = "fuwuqi";                       // 「服务器」只出现在说明里
        List<SettingsSearch.Hit> hits = SettingsSearch.search(List.of(document), query);
        assertEquals(1, hits.size(), "说明的拼音应当能搜到");
        SettingsSearch.Hit hit = hits.get(0);
        assertFalse(hit.highlightsLabel(), "标签里没有命中，不该点亮标签");
        assertTrue(hit.highlightsDescription(), "说明命中应点亮说明");
        // 「服务器」在说明里的位置：状态页显示(5 个字)之后。
        int[] span = hit.descriptionSpan(0);
        assertEquals("服务器", "状态页显示服务器延迟。".substring(span[0], span[1]));
        assertTrue(hit.firstDescriptionHit() >= 0);
    }

    @Test
    void descriptionHitPointsAtTheOriginalText() {
        // 字面命中：位置直接对应原始说明的下标：缓存最多占多少(6 个字)之后是「硬盘」。
        SettingsSearch.Document document = SettingsSearch.Document.withPinyin(
                "缓存上限", "缓存最多占多少硬盘空间", "音频缓存", "模板与缓存");
        SettingsSearch.Hit hit = SettingsSearch.search(List.of(document), "硬盘").get(0);
        assertArrayEquals(new int[] {7, 9}, hit.descriptionSpan(0));
        assertEquals("硬盘", "缓存最多占多少硬盘空间".substring(7, 9));

        // 说明里没命中的词：区间是 {-1, -1}，不会误点亮。
        SettingsSearch.Hit none = SettingsSearch.search(List.of(document), "缓存上限").get(0);
        assertFalse(none.highlightsDescription());
        assertArrayEquals(new int[] {-1, -1}, none.descriptionSpan(0));
        assertEquals(-1, none.firstDescriptionHit());
    }

    @Test
    void shortPinyinDoesNotMatchDescriptions() {
        // 单字母几乎会落进每条说明的拼音里：说明的拼音只在词够长时才算，标签不受影响。
        SettingsSearch.Document document = SettingsSearch.Document.withPinyin(
                "灵动岛", "顶部那颗胶囊的总开关", "外观与尺寸", "灵动岛");
        assertTrue(SettingsSearch.search(List.of(document), "s").isEmpty(), "单字母不该靠说明的拼音命中");
        assertEquals(1, SettingsSearch.search(List.of(document), "ldd").size(), "标签的首字母照常命中");
    }

    private static boolean hasCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= 0x4E00 && text.charAt(i) <= 0x9FFF) return true;
        }
        return false;
    }
}

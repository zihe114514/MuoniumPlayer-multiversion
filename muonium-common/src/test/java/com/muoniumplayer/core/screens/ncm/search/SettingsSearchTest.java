package com.muoniumplayer.core.screens.ncm.search;

import com.muoniumplayer.core.screens.ncm.search.SettingsSearch.Document;
import com.muoniumplayer.core.screens.ncm.search.SettingsSearch.Hit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置搜索的匹配与排序规则。标签取自真实的设置项文案。
 */
class SettingsSearchTest {

    /** 一小份真实条目：覆盖「标签命中 / 说明命中 / 分组命中 / 分类命中」四种情况。 */
    private static List<Document> sample() {
        List<Document> docs = new ArrayList<>();
        docs.add(new Document("桌面歌词", "屏幕下方的逐字歌词。关掉后不再绘制，也不占采样。", "显示开关", "常用"));
        docs.add(new Document("当前歌词颜色", "当前唱到的字的颜色。", "当前行", "歌词样式"));
        docs.add(new Document("普通歌词颜色", "没唱到的字的颜色。", "其它行", "歌词样式"));
        docs.add(new Document("3D 歌词", "把歌词挂进游戏世界里，而不是画在屏幕上。", "位置与形态", "3D 歌词"));
        docs.add(new Document("歌词字号", "桌面歌词的基础字号。", "文字", "3D 歌词"));
        docs.add(new Document("灵动岛", "屏幕顶部的胶囊通知：切歌、音量、下载进度。", "显示开关", "常用"));
        docs.add(new Document("音乐频谱", "跟着音乐跳动的柱状频谱。", "显示开关", "常用"));
        docs.add(new Document("模板预设", "存下与分享整套外观和音效。", "模板管理", "模板预设"));
        return docs;
    }

    /** 按分数顺序返回命中的标签。 */
    private static List<String> labels(List<Document> docs, String query) {
        List<String> out = new ArrayList<>();
        for (Hit hit : SettingsSearch.search(docs, query)) out.add(docs.get(hit.index).label);
        return out;
    }

    private static Hit hitOf(List<Document> docs, String query, String label) {
        for (Hit hit : SettingsSearch.search(docs, query)) {
            if (docs.get(hit.index).label.equals(label)) return hit;
        }
        return null;
    }

    // ──────────────────────────── 切词 ────────────────────────────

    @Test
    @DisplayName("查询按空白切词：多个空格、首尾空格、Tab 都不算词")
    void termsSplitOnAnyWhitespace() {
        assertArrayEquals(new String[] {"歌词", "颜色"}, SettingsSearch.terms("  歌词   颜色 "));
        assertArrayEquals(new String[] {"歌词", "颜色"}, SettingsSearch.terms("歌词\t颜色"));
        assertArrayEquals(new String[0], SettingsSearch.terms("   "));
        assertArrayEquals(new String[0], SettingsSearch.terms(null));
        assertArrayEquals(new String[0], SettingsSearch.terms(""));
        assertArrayEquals(new String[] {"abc"}, SettingsSearch.terms("ABC"));      // 小写化
    }

    @Test
    @DisplayName("空查询不叫搜索：返回空，而不是「全部」")
    void emptyQueryReturnsNothing() {
        assertTrue(SettingsSearch.search(sample(), "").isEmpty());
        assertTrue(SettingsSearch.search(sample(), "  ").isEmpty());
        assertTrue(SettingsSearch.search(sample(), null).isEmpty());
    }

    // ──────────────────────────── 命中 ────────────────────────────

    @Test
    @DisplayName("单关键词：标签、说明、分组、分类里出现都算命中")
    void singleTermMatchesAnyField() {
        List<Document> docs = sample();
        // 「歌词」出现在多条里：标签（桌面歌词/歌词字号）、分类（歌词样式/3D 歌词）、说明（灵动岛没有，桌面歌词有）
        assertTrue(labels(docs, "歌词").contains("桌面歌词"));
        assertTrue(labels(docs, "歌词").contains("当前歌词颜色"));     // 分类「歌词样式」
        // 「模板预设」：标签/说明/分组/分类里都没有「歌词」，不该被牵连进来。
        assertFalse(labels(docs, "歌词").contains("模板预设"));
    }

    @Test
    @DisplayName("多关键词取交集：每个词都要命中，「歌词 颜色」只留下同时含两个词的")
    void multipleTermsAreAnded() {
        List<String> found = labels(sample(), "歌词 颜色");
        assertEquals(List.of("当前歌词颜色", "普通歌词颜色"), found);
    }

    @Test
    @DisplayName("关键词顺序无关：「颜色 歌词」与「歌词 颜色」结果相同")
    void termOrderDoesNotMatter() {
        assertEquals(labels(sample(), "歌词 颜色"), labels(sample(), "颜色 歌词"));
    }

    @Test
    @DisplayName("一个词没命中就整条不命中")
    void oneMissRejectsTheWholeEntry() {
        assertTrue(labels(sample(), "歌词 频谱颜色xyz").isEmpty());
        assertTrue(labels(sample(), "歌词 不存在的词").isEmpty());
    }

    @Test
    @DisplayName("单个词内部必须连续：拆开的字不算命中")
    void termMustBeContiguous() {
        // 「歌颜色」不是任何字段的连续子串。
        assertTrue(labels(sample(), "歌颜色").isEmpty());
        // 「词歌」也不是（虽然两个字都出现）。
        assertTrue(labels(sample(), "词歌").isEmpty());
    }

    @Test
    @DisplayName("大小写不敏感")
    void caseInsensitive() {
        List<Document> docs = List.of(new Document("OSD 逐字强调", "", "逐字效果", "歌词样式"));
        assertEquals(1, SettingsSearch.search(docs, "osd").size());
        assertEquals(1, SettingsSearch.search(docs, "OSD").size());
        assertEquals(1, SettingsSearch.search(docs, "OsD 逐字").size());
    }

    @Test
    @DisplayName("说明里的空白差异不影响命中：说明含多个空格时，查询一个空格也能找到")
    void whitespaceIsNormalisedOnTheDescriptionSide() {
        Document doc = new Document("缓存上限", "超过后   自动清理   最旧的文件", "音频缓存", "缓存与公告");
        assertEquals(1, SettingsSearch.search(List.of(doc), "自动清理 最旧").size());
    }

    // ──────────────────────────── 排序 ────────────────────────────

    @Test
    @DisplayName("标签命中排在分组/分类命中之前，分类命中排在纯说明命中之前")
    void labelBeatsGroupBeatsCategoryBeatsDescription() {
        List<Document> docs = new ArrayList<>();
        docs.add(new Document("别的甲", "说明里提到了频谱两个字", "某组", "某类"));           // 仅说明
        docs.add(new Document("别的乙", "", "某组", "频谱"));                           // 仅分类名
        docs.add(new Document("别的丙", "", "频谱设置", "某类"));                       // 仅分组名
        docs.add(new Document("音乐频谱", "", "某组", "某类"));                         // 标签
        assertEquals(List.of("音乐频谱", "别的丙", "别的乙", "别的甲"), labels(docs, "频谱"));
    }

    @Test
    @DisplayName("都是标签命中时：越靠前越靠前，整条相等排第一")
    void earlierLabelMatchRanksHigher() {
        List<Document> docs = new ArrayList<>();
        docs.add(new Document("桌面歌词宽度", "", "g", "c"));
        docs.add(new Document("歌词字号", "", "g", "c"));
        docs.add(new Document("歌词", "", "g", "c"));
        assertEquals(List.of("歌词", "歌词字号", "桌面歌词宽度"), labels(docs, "歌词"));
    }

    @Test
    @DisplayName("分数相同时保持声明顺序（排序稳定）")
    void tiesKeepDeclarationOrder() {
        List<Document> docs = new ArrayList<>();
        docs.add(new Document("音量加", "", "a", "x"));
        docs.add(new Document("音量减", "", "a", "x"));
        docs.add(new Document("音量静音", "", "a", "x"));
        assertEquals(List.of("音量加", "音量减", "音量静音"), labels(docs, "音量"));
    }

    @Test
    @DisplayName("多词都命中标签的，排在只有一个词命中标签的前面")
    void moreLabelTermsRankHigher() {
        List<Document> docs = new ArrayList<>();
        docs.add(new Document("歌词间距", "", "g", "c"));         // 「歌词」命中标签，「颜色」只在说明……说明为空 -> 不命中
        docs.add(new Document("歌词间距", "和颜色有关", "g", "c")); // 「歌词」标签 + 「颜色」说明
        docs.add(new Document("歌词颜色", "", "g", "c"));         // 两个词都命中标签
        assertEquals(List.of("歌词颜色", "歌词间距"), labels(docs, "歌词 颜色"));
    }

    // ──────────────────────────── 高亮位置 ────────────────────────────

    @Test
    @DisplayName("高亮位置直接对应原始标签的下标")
    void spansIndexTheOriginalLabel() {
        List<Document> docs = sample();
        // 两个词（用空格分开）：各自对应一段高亮。中文在 Java 里是 1 个 char，所以按字数数下标。
        Hit hit = hitOf(docs, "歌词 颜色", "当前歌词颜色");
        assertNotNull(hit);
        assertArrayEquals(new int[] {2, 4}, hit.span(0));
        assertArrayEquals(new int[] {4, 6}, hit.span(1));
        assertEquals("歌词", "当前歌词颜色".substring(hit.span(0)[0], hit.span(0)[1]));
        assertEquals("颜色", "当前歌词颜色".substring(hit.span(1)[0], hit.span(1)[1]));
    }

    @Test
    @DisplayName("不加空格是一个词：要求连续出现，整段作为一处高亮")
    void unspacedQueryIsOneContiguousTerm() {
        List<Document> docs = sample();
        Hit hit = hitOf(docs, "歌词颜色", "当前歌词颜色");
        assertNotNull(hit, "「歌词颜色」在标签里连续出现，应命中");
        assertEquals(1, hit.labelSpans.length, "不加空格 = 只有一个词");
        assertArrayEquals(new int[] {2, 6}, hit.span(0), "整段高亮");
        assertEquals("歌词颜色", "当前歌词颜色".substring(hit.span(0)[0], hit.span(0)[1]));

        // 同样四个字、但不连续的「普通歌词颜色」以外的条目：说明里是「没唱到的字的颜色」，
        // 「歌词」和「颜色」不相连 —— 不加空格找不到，加空格才找得到。
        Document split = new Document("普通行", "歌词的颜色", "g", "c");
        assertNull(hitOf(List.of(split), "歌词颜色", "普通行"), "不连续：不加空格不命中");
        assertNotNull(hitOf(List.of(split), "歌词 颜色", "普通行"), "加空格 = 且，命中");
    }

    @Test
    @DisplayName("标签带首尾空白时高亮位置仍然正确（标签不做 trim）")
    void spansSurviveLeadingWhitespace() {
        List<Document> docs = List.of(new Document("  分钟", "", "g", "c"));
        Hit hit = SettingsSearch.search(docs, "分钟").get(0);
        assertArrayEquals(new int[] {2, 4}, hit.span(0));
        assertEquals("分钟", "  分钟".substring(2, 4));
    }

    @Test
    @DisplayName("大小写不同的标签，高亮位置照样对得上")
    void spansWithMixedCase() {
        List<Document> docs = List.of(new Document("OSD 逐字强调", "", "g", "c"));
        Hit hit = SettingsSearch.search(docs, "osd").get(0);
        assertArrayEquals(new int[] {0, 3}, hit.span(0));
        assertEquals("OSD", "OSD 逐字强调".substring(0, 3));
    }

    @Test
    @DisplayName("词只命中说明/分类时不高亮标签")
    void noLabelSpanWhenMatchedElsewhere() {
        List<Document> docs = sample();
        Hit hit = hitOf(docs, "切歌", "灵动岛");                    // 只在说明里
        assertNotNull(hit);
        assertFalse(hit.highlightsLabel());
        assertArrayEquals(new int[] {-1, -1}, hit.span(0));
    }

    // ──────────────────────────── 额外键（拼音位） ────────────────────────────

    @Test
    @DisplayName("额外键与标签同档可搜：给条目配上拼音后，输拼音能找到")
    void extraKeysAreSearchable() {
        List<Document> docs = new ArrayList<>();
        docs.add(new Document("桌面歌词", "", "显示开关", "常用", "zhuomian geci", "zmgc"));
        assertEquals(1, SettingsSearch.search(docs, "geci").size());
        assertEquals(1, SettingsSearch.search(docs, "zmgc").size());
        assertEquals(1, SettingsSearch.search(docs, "zhuomian").size());
        // 没配拼音的条目，输拼音找不到 —— 这正是「拼音从哪来」要由调用方决定的原因。
        assertTrue(SettingsSearch.search(sample(), "geci").isEmpty());
    }

    @Test
    @DisplayName("字面命中优先于拼音命中：中文词同时是另一条的拼音时，标签字面命中的排前面")
    void literalLabelBeatsPinyinKey() {
        List<Document> docs = new ArrayList<>();
        docs.add(new Document("别的", "", "g", "c", "桌面歌词"));        // 只在额外键里命中
        docs.add(new Document("桌面歌词", "", "g", "c"));                // 字面命中标签
        assertEquals(List.of("桌面歌词", "别的"), labels(docs, "桌面歌词"));
    }

    @Test
    @DisplayName("拼音命中不高亮标签")
    void pinyinHitDoesNotHighlight() {
        List<Document> docs = List.of(new Document("桌面歌词", "", "g", "c", "zmgc"));
        Hit hit = SettingsSearch.search(docs, "zmgc").get(0);
        assertFalse(hit.highlightsLabel());
    }

    @Test
    @DisplayName("额外键里的 null 与空串被忽略，不会抛异常")
    void nullKeysAreIgnored() {
        List<Document> docs = List.of(new Document("桌面歌词", null, null, null, null, "", "zmgc"));
        assertEquals(1, SettingsSearch.search(docs, "桌面").size());
        assertEquals(1, SettingsSearch.search(docs, "zmgc").size());
    }

    @Test
    @DisplayName("同一个词在标签里出现多次时，高亮第一次出现")
    void firstOccurrenceIsHighlighted() {
        List<Document> docs = List.of(new Document("歌词行歌词", "", "g", "c"));
        assertArrayEquals(new int[] {0, 2}, SettingsSearch.search(docs, "歌词").get(0).span(0));
    }

    @Test
    @DisplayName("原标签为 null 的条目不会崩")
    void nullFieldsAreSafe() {
        List<Document> docs = List.of(new Document(null, null, null, null));
        assertTrue(SettingsSearch.search(docs, "歌词").isEmpty());
        assertNull(hitOf(docs, "歌词", ""));
    }

    // ──────────────────────────── 高亮分段 ────────────────────────────

    private static String segmentsText(String label, int[][] spans) {
        StringBuilder out = new StringBuilder();
        for (int[] seg : SettingsSearch.segments(spans, label.length())) {
            out.append(seg[2] == 1 ? "[" : "{").append(label, seg[0], seg[1]).append(seg[2] == 1 ? "]" : "}");
        }
        return out.toString();
    }

    private static int[][] spans(int[]... rows) {
        return rows;
    }

    @Test
    @DisplayName("没有命中：整条标签是一段普通段")
    void segmentsWithoutHit() {
        assertArrayEquals(new int[][] {{0, 6, 0}}, SettingsSearch.segments(spans(new int[] {-1, -1}), 6));
        assertArrayEquals(new int[][] {{0, 3, 0}}, SettingsSearch.segments(spans(), 3));
        assertEquals("{当前歌词颜色}", segmentsText("当前歌词颜色", spans(new int[] {-1, -1})));
    }

    @Test
    @DisplayName("两个词分别命中：普通/高亮/高亮/普通交替，首尾相接铺满")
    void segmentsTwoTerms() {
        // 两个词的高亮是相接的：画面上是连在一起的一块，所以并成一段（着色结果完全相同）。
        assertEquals("{当前}[歌词颜色]", segmentsText("当前歌词颜色", spans(new int[] {2, 4}, new int[] {4, 6})));
    }

    @Test
    @DisplayName("相接的高亮区间并成一段，中间不产生空段")
    void segmentsAdjacentDoNotEmitEmpty() {
        int[][] segs = SettingsSearch.segments(spans(new int[] {0, 2}, new int[] {2, 4}), 4);
        assertArrayEquals(new int[][] {{0, 4, 1}}, segs);
    }

    @Test
    @DisplayName("重叠的命中区间被合并，不会重复着色")
    void segmentsMergeOverlaps() {
        // 「歌词歌词」里查「歌词」只会给出第一处 [0,2)；这里人为构造重叠来验证合并。
        assertEquals("{当}[歌词歌]{词}", segmentsText("当歌词歌词", spans(new int[] {1, 3}, new int[] {2, 4})));
        // 一个区间完全包含另一个。
        assertEquals("{当}[歌词歌]{词}", segmentsText("当歌词歌词", spans(new int[] {1, 4}, new int[] {2, 3})));
        // 三个互相咬合的区间并成一段。
        assertEquals("[当前歌词颜色]", segmentsText("当前歌词颜色", spans(new int[] {0, 2}, new int[] {1, 5}, new int[] {4, 6})));
    }

    @Test
    @DisplayName("区间乱序给出也没关系：结果始终按位置排")
    void segmentsAreOrderedRegardlessOfInputOrder() {
        assertEquals("{当前}[歌词颜色]", segmentsText("当前歌词颜色", spans(new int[] {4, 6}, new int[] {2, 4})));
    }

    @Test
    @DisplayName("超出截断长度的高亮被裁掉：截断后只剩前 4 个字时，第 5 字起的高亮消失")
    void segmentsAreClippedToTruncatedLength() {
        // 完整标签「当前歌词颜色」，但界面只放得下前 4 个字。
        assertEquals("{当前}[歌词]", segmentsText("当前歌词颜色".substring(0, 4), spans(new int[] {2, 4}, new int[] {4, 6})));
        // 高亮区间跨过截断点：裁到截断处为止。
        // 「当前歌词颜色」截到 4 个字是「当前歌词」（当 前 歌 词），高亮落在第 3、4 个字。
        assertEquals("{当前}[歌词]", segmentsText("当前歌词颜色".substring(0, 4), spans(new int[] {2, 5})));
    }

    @Test
    @DisplayName("长度为 0 时不产生任何段（不会画出负宽度的东西）")
    void segmentsOfEmptyLabel() {
        assertArrayEquals(new int[0][], SettingsSearch.segments(spans(new int[] {0, 3}), 0));
        assertArrayEquals(new int[0][], SettingsSearch.segments(spans(), 0));
        assertArrayEquals(new int[0][], SettingsSearch.segments(spans(new int[] {0, 3}), -5));
    }

    @Test
    @DisplayName("空区间（start == end）与负长度区间被丢弃")
    void segmentsDropEmptyRanges() {
        assertEquals("{ abc}", segmentsText(" abc", spans(new int[] {1, 1}, new int[] {3, 2})));
    }

    @Test
    @DisplayName("每一段都落在 [0, length) 内、互不重叠、且首尾相接")
    void segmentsAlwaysTileTheRange() {
        int[][][] cases = {
            spans(new int[] {0, 1}), spans(new int[] {4, 6}), spans(new int[] {0, 6}),
            spans(new int[] {2, 4}, new int[] {4, 6}), spans(new int[] {-1, -1}, new int[] {3, 5}),
        };
        for (int[][] c : cases) for (int length = 0; length <= 7; length++) {
            int[][] segs = SettingsSearch.segments(c, length);
            if (length == 0) { assertEquals(0, segs.length); continue; }
            int cursor = 0;
            for (int[] seg : segs) {
                assertEquals(cursor, seg[0], "segments must be contiguous");
                assertTrue(seg[1] > seg[0], "no empty segment");
                assertTrue(seg[1] <= length, "within range");
                assertTrue(seg[2] == 0 || seg[2] == 1);
                cursor = seg[1];
            }
            assertEquals(length, cursor, "segments must cover the whole range");
        }
    }
}

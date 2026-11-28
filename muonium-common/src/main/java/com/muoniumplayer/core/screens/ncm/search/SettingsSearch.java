package com.muoniumplayer.core.screens.ncm.search;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 设置项搜索的匹配与排序：只做文本，不认识控件、不认识 {@code HudSettingsModel}。
 *
 * <p>为什么单独成类：原来弹层里的搜索是一句 {@code haystack.contains(q)}，只能按「连续子串」找。
 * 输入「歌词 颜色」找不到「当前歌词颜色」，输错一个字就全军覆没，而且结果按声明序排，
 * 命中标签的和只在说明里蹭到字的混在一起。这里把「怎么算命中、谁排前面」收成一份纯逻辑，
 * 可以在没有窗口的单测里逐条钉住。</p>
 *
 * <h2>规则</h2>
 * <ul>
 *   <li><b>多关键词取交集</b>：查询按空白切开，每个词都要命中才算命中。「歌词 颜色」= 同时含「歌词」
 *       和「颜色」的条目，顺序不限。</li>
 *   <li><b>每个词要连续</b>：单个词内部不做拆分，「歌颜色」不算命中「歌词颜色」。</li>
 *   <li><b>按命中位置分级</b>：标签（或拼音等额外键）命中 &gt; 分组名 &gt; 分类名 &gt; 只在说明里命中。
 *       同一级里，命中得越靠前越靠前；整条标签正好等于这个词的排最前。</li>
 *   <li><b>大小写不敏感</b>。</li>
 * </ul>
 *
 * <h2>高亮位置为什么能直接用</h2>
 * 标签只做<b>小写</b>、不 trim、不压空白（{@link #fold}），所以归一化后的标签与原标签<b>逐位等长</b>，
 * {@link Hit#labelSpans} 里的下标可以直接拿去切原始标签。这一点依赖「小写不改变长度」——
 * 对本界面用到的全部字符（汉字、ASCII、常用全角标点）成立。</p>
 *
 * <h2>拼音</h2>
 * {@link Document} 的额外键是「除标签外还能被搜到的文本」（拼音全拼、首字母、别名、英文键名），
 * 匹配逻辑对待它们和标签同档。拼音怎么来（查表、离线生成、暂不提供）不影响这一层。</p>
 */
public final class SettingsSearch {

    /** 一条可搜索的设置项：界面层把模型里的条目摊平成这个，匹配器只认它。 */
    public static final class Document {
        /** 标签：用户最可能输入的那几个字。命中它最加分。 */
        public final String label;
        /** 一句话说明。命中它也算，但排在标签命中之后。 */
        public final String description;
        /** 所属分组名，例如「位置与形态」。 */
        public final String group;
        /** 所属分类名，例如「3D 歌词」。 */
        public final String category;
        /** 额外可搜文本（拼音全拼、首字母、别名…），可以为空，但不能含 null。 */
        public final List<String> keys;

        public Document(String label, String description, String group, String category, String... keys) {
            this.label = label == null ? "" : label;
            this.description = description == null ? "" : description;
            this.group = group == null ? "" : group;
            this.category = category == null ? "" : category;
            List<String> safe = new ArrayList<>();
            if (keys != null) for (String key : keys) if (key != null && !key.isEmpty()) safe.add(key);
            this.keys = List.copyOf(safe);
        }
    }

    /** 一条命中：是哪个文档、总分多少、每个词在标签里的起止位置（给高亮用）。 */
    public static final class Hit {
        /** 在传入列表里的下标。 */
        public final int index;
        public final int score;
        /** 与查询词同序；{@code [start, end)} 是该词在<b>原始标签</b>里的位置，{-1, -1} 表示没命中标签。 */
        public final int[][] labelSpans;

        Hit(int index, int score, int[][] labelSpans) {
            this.index = index;
            this.score = score;
            this.labelSpans = labelSpans;
        }

        /** 某个查询词在标签里的起止；没命中标签时返回 {-1, -1}。 */
        public int[] span(int wordIndex) {
            return Arrays.copyOf(labelSpans[wordIndex], 2);
        }

        /**
         * 把 {@code [0, length)} 切成「普通段 / 高亮段」交替的区间，供逐段着色。
         *
         * <p>纯函数：重叠的命中区间会合并，越界的会被裁到 {@code length}，空段丢弃。返回的区间首尾相接、
         * 恰好铺满 {@code [0, length)}（没有任何命中时就是一整段普通段）。{@code length} 是<b>截断后</b>
         * 文本的长度，所以超出截断位置的高亮自然被裁掉。</p>
         *
         * @return 每个元素 {@code [start, end, highlighted]}，按出现顺序
         */
        public int[][] segments(int length) {
            return SettingsSearch.segments(labelSpans, length);
        }

        /** 有没有任何一个词命中了标签（决定这条结果要不要高亮）。 */
        public boolean highlightsLabel() {
            for (int[] span : labelSpans) if (span[0] >= 0) return true;
            return false;
        }
    }

    /** 各字段命中的基础分：标签最重，说明最轻。 */
    private static final int WEIGHT_LABEL = 100, WEIGHT_GROUP = 30, WEIGHT_CATEGORY = 20, WEIGHT_DESCRIPTION = 10;
    /** 标签正好就是这个词：额外加分，让它排第一。 */
    private static final int BONUS_EXACT = 200;
    /** 词在标签里越靠前越加分：每靠后一个字扣 4，扣完为止。 */
    private static final int PREFIX_BONUS = 40;

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private SettingsSearch() {
    }

    /** 查询侧归一化：小写、压空白、去首尾空白。只用于<b>查询词</b>和不需要位置的文本。 */
    public static String normalize(String text) {
        if (text == null) return "";
        return WHITESPACE.matcher(text).replaceAll(" ").trim().toLowerCase(Locale.ROOT);
    }

    /** 标签侧归一化：只小写。<b>不改变长度</b>，于是位置可以映射回原标签。 */
    static String fold(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }

    /** 查询切成关键词：按空白分开、逐个归一化、丢掉空串。 */
    public static String[] terms(String query) {
        String normalized = normalize(query);
        if (normalized.isEmpty()) return new String[0];
        List<String> out = new ArrayList<>();
        for (String part : normalized.split(" ")) if (!part.isEmpty()) out.add(part);
        return out.toArray(new String[0]);
    }

    /**
     * 搜索。返回按分数从高到低排好的命中；分数相同的保持传入顺序（稳定）。
     *
     * @param docs  全部候选
     * @param query 用户输入，可以为空
     * @return 空查询返回空列表（「显示全部」是界面层的默认页，不叫搜索）
     */
    public static List<Hit> search(List<Document> docs, String query) {
        String[] words = terms(query);
        List<Hit> hits = new ArrayList<>();
        if (words.length == 0) return hits;
        for (int i = 0; i < docs.size(); i++) {
            Hit hit = match(docs.get(i), i, words);
            if (hit != null) hits.add(hit);
        }
        // 稳定排序：分数相同保持原顺序。List.sort 是稳定的。
        hits.sort((a, b) -> Integer.compare(b.score, a.score));
        return hits;
    }

    /**
     * 见 {@link Hit#segments}。单独做成静态函数，是为了能在没有 {@link Hit} 的情况下单测。
     *
     * @param spans 各词的 {@code [start, end)}；{@code start < 0} 表示该词没命中标签
     */
    static int[][] segments(int[][] spans, int length) {
        int limit = Math.max(0, length);
        // 1) 收集有效区间并裁到 [0, limit)。
        List<int[]> valid = new ArrayList<>();
        for (int[] span : spans) {
            if (span == null || span[0] < 0) continue;
            int start = Math.max(0, span[0]);
            int end = Math.min(limit, span[1]);
            if (end > start) valid.add(new int[] {start, end});
        }
        // 2) 按起点排序，合并重叠/相接的区间。
        valid.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
        List<int[]> merged = new ArrayList<>();
        for (int[] span : valid) {
            if (!merged.isEmpty() && span[0] <= merged.get(merged.size() - 1)[1]) {
                int[] last = merged.get(merged.size() - 1);
                last[1] = Math.max(last[1], span[1]);
            } else {
                merged.add(span);
            }
        }
        // 3) 在合并后的区间之间填上普通段。
        List<int[]> out = new ArrayList<>();
        int cursor = 0;
        for (int[] span : merged) {
            if (span[0] > cursor) out.add(new int[] {cursor, span[0], 0});
            out.add(new int[] {span[0], span[1], 1});
            cursor = span[1];
        }
        if (cursor < limit) out.add(new int[] {cursor, limit, 0});
        return out.toArray(new int[0][]);
    }

    private static Hit match(Document doc, int index, String[] words) {
        String label = fold(doc.label);
        String description = normalize(doc.description);
        String group = normalize(doc.group);
        String category = normalize(doc.category);
        List<String> keys = new ArrayList<>(doc.keys.size());
        for (String key : doc.keys) keys.add(normalize(key));

        int score = 0;
        int[][] spans = new int[words.length][];
        for (int w = 0; w < words.length; w++) {
            String word = words[w];
            int best = Integer.MIN_VALUE;
            int start = -1;

            int at = label.indexOf(word);
            if (at >= 0) {
                best = WEIGHT_LABEL + Math.max(0, PREFIX_BONUS - at * 4);
                if (label.equals(word)) best += BONUS_EXACT;
                start = at;
            }
            for (String key : keys) {
                int k = key.indexOf(word);
                if (k < 0) continue;
                // 额外键（拼音/别名）与标签同档，但低 1 分：字面命中优先于拼音命中。
                int value = WEIGHT_LABEL + Math.max(0, PREFIX_BONUS - k * 4) - 1;
                if (key.equals(word)) value += BONUS_EXACT;
                if (value > best) {
                    best = value;
                    start = -1;       // 拼音命中的字不对应原标签里的哪几个字，不高亮
                }
            }
            if (group.contains(word)) best = Math.max(best, WEIGHT_GROUP);
            if (category.contains(word)) best = Math.max(best, WEIGHT_CATEGORY);
            if (description.contains(word)) best = Math.max(best, WEIGHT_DESCRIPTION);
            if (best == Integer.MIN_VALUE) return null;      // 这个词哪里都没有：整条不命中
            score += best;
            spans[w] = new int[] {start, start < 0 ? -1 : start + word.length()};
        }
        return new Hit(index, score, spans);
    }
}

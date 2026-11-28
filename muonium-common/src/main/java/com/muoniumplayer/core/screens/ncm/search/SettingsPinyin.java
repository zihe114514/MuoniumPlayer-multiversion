package com.muoniumplayer.core.screens.ncm.search;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 设置项的拼音键：给每个中文标签生成「全拼」与「首字母」两串，让「ldd」「lingdongdao」都能搜到「灵动岛」。
 *
 * <p>为什么自带一张表而不是引一个拼音库：搜索只需要<b>设置项里出现过的那些字</b>，一共几百个。
 * 表是从 <a href="https://github.com/mozillazg/pinyin-data">mozillazg/pinyin-data</a> 0.16.0 生成的
 * 无声调映射，只保留本模型用到的字，随 jar 一起发（约 8 KB），运行时零依赖、零网络。</p>
 *
 * <p>标签里的英文与数字原样保留（「3D 歌词」的首字母是 {@code 3dgc}，全拼是 {@code 3dgeci}），
 * 空白与标点直接丢掉。认不出的字按原字保留，不会让整串变成占位符。</p>
 */
public final class SettingsPinyin {

    private static final String RESOURCE = "/muonium/settings/pinyin.tsv";

    /** 懒加载：第一次搜设置时才读这张表；读不到就退化成「只认原文字」。 */
    private static Map<Character, String> table;
    private static boolean loaded;

    /** 标签不多（几百条），生成一次就缓存，搜索每敲一个字都要问它。 */
    private static final Map<String, String[]> CACHE = new HashMap<String, String[]>();

    private SettingsPinyin() {
    }

    /** 全拼：{@code 轻盈} → {@code qingying}，{@code 3D 歌词} → {@code 3dgeci}。 */
    public static String full(String text) {
        return keys(text)[1];
    }

    /** 首字母：{@code 灵动岛} → {@code ldd}，{@code 3D 歌词} → {@code 3dgc}。 */
    public static String initials(String text) {
        return keys(text)[0];
    }

    /** {@code [首字母, 全拼]}；没有中文时两者都只含原文字母数字。 */
    public static synchronized String[] keys(String text) {
        if (text == null || text.isEmpty()) return new String[] {"", ""};
        String[] cached = CACHE.get(text);
        if (cached != null) return cached;
        Map<Character, String> map = table();
        StringBuilder initials = new StringBuilder(text.length());
        StringBuilder full = new StringBuilder(text.length() * 2);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isAsciiWord(c)) {
                char lower = Character.toLowerCase(c);
                initials.append(lower);
                full.append(lower);
                continue;
            }
            String pinyin = map.get(c);
            if (pinyin == null || pinyin.isEmpty()) continue;   // 空白、标点、表里没有的字
            initials.append(pinyin.charAt(0));
            full.append(pinyin);
        }
        String[] keys = new String[] {initials.toString(), full.toString()};
        CACHE.put(text, keys);
        return keys;
    }

    private static boolean isAsciiWord(char c) {
        return c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    private static Map<Character, String> table() {
        if (loaded) return table;
        loaded = true;
        Map<Character, String> map = new HashMap<Character, String>();
        InputStream in = SettingsPinyin.class.getResourceAsStream(RESOURCE);
        if (in == null) {
            table = map;
            return map;
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                int tab = line.indexOf('\t');
                if (tab <= 0 || tab + 1 >= line.length()) continue;
                String pinyin = line.substring(tab + 1).trim();
                if (pinyin.isEmpty()) continue;
                map.put(line.charAt(0), pinyin);
            }
        } catch (java.io.IOException ignored) {
            // 表读坏了就当没有：搜索退化成只认原文字，不影响设置界面。
        }
        table = map;
        return map;
    }
}

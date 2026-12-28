package com.muoniumplayer.core.screens.ncm;

import com.google.gson.JsonObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;
import com.muoniumplayer.core.music.source.Lyric;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 歌词解析与跨平台时间轴适配。 */
public class LyricParser {

    /**
     * 普通 LRC 行/时间标签。小数秒段<b>可选</b>：外挂 .lrc 里 {@code [01:23]} 这种整秒时间戳
     * 很常见，以前必填导致整份歌词逐行匹配失败、被当成无歌词。缺省按 0 毫秒处理。
     */
    private static final Pattern LRC_LINE = Pattern.compile("((?:\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?])+)(.*)");
    private static final Pattern LRC_TIME = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern ENHANCED_LRC_WORD = Pattern.compile("<(\\d{1,3}):(\\d{1,2})[.:](\\d{1,3})>([^<]*)");
    private static final Pattern YRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    private static final Pattern YRC_WORD = Pattern.compile("\\((\\d+),(\\d+)(?:,(\\d+))?\\)([^()]*)");
    /** QRC 行头:{@code [行起始毫秒,行时长毫秒]}。歌词元数据行([ti:]/[ar:]/...)匹配不到,天然被跳过。 */
    private static final Pattern QRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    /** QRC 音节:文本在前,{@code (绝对起始毫秒,时长毫秒)} 在后。 */
    private static final Pattern QRC_WORD = Pattern.compile("([^()]*?)\\((\\d+),(\\d+)\\)");

    /**
     * WEBVTT 提示块的时间行:{@code 00:00.000 --> 00:02.500}；小时段与时间轴后的设置项都可选。
     */
    private static final Pattern VTT_TIMING = Pattern.compile(
            "^((?:\\d{1,3}:)?\\d{1,2}:\\d{1,2}\\.\\d{1,3})\\s*-->\\s*((?:\\d{1,3}:)?\\d{1,2}:\\d{1,2}\\.\\d{1,3})(?:\\s+.*)?$");

    /** VTT 提示文本里的行内音节时间标签 {@code <00:01.500>}。卡拉OK 字幕用它标每个字的起点。 */
    private static final Pattern VTT_INLINE_TIME = Pattern.compile(
            "<((?:\\d{1,3}:)?\\d{1,2}:\\d{1,2}\\.\\d{1,3})>");

    /** 提示文本里要丢掉的其它标签:{@code <v 说话人>}、{@code <c.class>}、{@code <b>} 等。 */
    private static final Pattern VTT_OTHER_TAG = Pattern.compile("<[^>]*>");

    /**
     * LX awlrc 行头:{@code [mm:ss.ms]}、{@code [ss.ms]}、{@code [hh:mm:ss.ms]}。
     *
     * <p>小数位是<b>原样毫秒数</b>而不是十进制小数：{@code [02:43.97]} 是 43 秒 97 毫秒，
     * 不是 43.970 秒。洛雪写这个值时对酷狗/咪咕源不做补零，只有 QQ 源补到三位。</p>
     */
    private static final Pattern AWLRC_LINE = Pattern.compile("^\\[(\\d{1,3}(?::\\d{1,3}){0,2})\\.(\\d{1,3})](.*)$");

    /** awlrc 音节:{@code <相对行首偏移毫秒,时长毫秒[,保留位]>文本}。 */
    private static final Pattern AWLRC_WORD = Pattern.compile("<(\\d+),(\\d+)(?:,\\d+)?>([^<]*)");

    /** LX awlrc 容器标记:{@code [awlrc:lrc:B64,tlrc:B64,...]}。 */
    private static final Pattern AWLRC_CONTAINER_TAG = Pattern.compile("\\[awlrc:");

    /** YRC 的三段式音节标记 {@code (start,duration,0)}——用它把 YRC 与 QRC 的括号形状区分开。 */
    private static final Pattern YRC_THREE_FIELD_WORD = Pattern.compile("\\(\\d+,\\d+,\\d+\\)");

    /**
     * 「同轴」侧车与主轨之间精度差的容差，毫秒。
     *
     * <p>QQ 的侧车与主轨来自同一条时间轴但精度更粗:翻译是厘秒 LRC({@code [00:04.20]} 对主轨
     * 426ms,差 6ms),罗马音 QRC 有 ±1ms 抖动。40ms 远小于一行歌词的时长(几百毫秒),不会把
     * 译文安到相邻行头上;又大于全部取整误差。真实缺失的行邻项在几秒外,容差外自然落空。</p>
     */
    private static final long SIDECAR_SKEW_TOLERANCE_MS = 40L;

    public static List<LyricLine> parse(JsonObject input) {
        if (input == null || input.has("uncollected")) return new ArrayList<>();

        String lrc = readLyric(input, "lrc");
        String translated = firstNonEmpty(readLyric(input, "ytlrc"), readLyric(input, "tlyric"));
        String yrc = readLyric(input, "yrc");
        if (lrc.trim().isEmpty() && yrc.trim().isEmpty()) return new ArrayList<>();

        // 真实逐字时间轴必须先于普通 LRC 解析，否则普通整句结果会吞掉 YRC/增强 LRC。
        List<LyricLine> timedLines = new ArrayList<>();
        if (!yrc.trim().isEmpty()) parseYrc(replace(yrc), timedLines);
        if (timedLines.isEmpty() && looksLikeYrc(lrc)) parseYrc(replace(lrc), timedLines);
        if (timedLines.isEmpty() && containsEnhancedTiming(lrc)) timedLines = parseEnhancedLrc(replace(lrc));
        if (!timedLines.isEmpty()) {
            applySecondary(parseSingleLine(translated), timedLines, true);
            applyRomanization(input, timedLines);
            return timedLines;
        }

        // 统一 API 模型仍负责普通 LRC 与平台翻译；这里只接受真实逐字数据，不再伪造字符时间轴。
        try {
            List<com.muoniumplayer.core.music.source.LyricLine> remote = com.muoniumplayer.core.music.source.LyricParser.INSTANCE
                    .parse(replace(lrc), replace(translated), "");
            Lyric muLyric = new Lyric(lrc, translated, "", remote);
            List<LyricLine> converted = fromMuSource(muLyric, 0L, false);
            if (!converted.isEmpty()) {
                applyRomanization(input, converted);
                return converted;
            }
        } catch (Throwable ignored) {
        }

        List<LyricLine> lyricLines = new ArrayList<>(parseSingleLine(replace(lrc)));
        processTranslationLyrics(input, lyricLines);
        processRomanizationLyrics(input, lyricLines);
        inferLineDurations(lyricLines, 0L);
        return lyricLines;
    }

    /** 把 内置音源层 的统一歌词模型转换为项目现有渲染模型。 */
    public static List<LyricLine> fromMuSource(Lyric lyric, long trackDurationMs, boolean estimateMissingWords) {
        List<LyricLine> result = new ArrayList<>();
        if (lyric == null || lyric.getLines() == null) return result;

        for (com.muoniumplayer.core.music.source.LyricLine source : lyric.getLines()) {
            if (source == null || source.isMetadata()) continue;
            String text = replace(source.getText()).trim();
            if (text.isEmpty()) continue;

            LyricLine line = new LyricLine(Math.max(0L, source.getStartMs()), text);
            line.duration = Math.max(0L, source.getDurationMs());
            if (source.getTranslation() != null && !source.getTranslation().trim().isEmpty()) {
                line.translationText = replace(source.getTranslation()).trim();
            }

            List<com.muoniumplayer.core.music.source.LyricWord> sourceWords = source.getWords();
            if (sourceWords != null && !sourceWords.isEmpty()) {
                List<TimedText> words = new ArrayList<>();
                String pendingPrefix = "";
                for (com.muoniumplayer.core.music.source.LyricWord sourceWord : sourceWords) {
                    if (sourceWord == null || sourceWord.getText() == null) continue;
                    String wordText = replace(sourceWord.getText());
                    if (wordText.isEmpty()) continue;
                    long duration = sourceWord.getDurationMs();
                    if (duration <= 0L) {
                        if (!words.isEmpty()) words.get(words.size() - 1).text += wordText;
                        else pendingPrefix += wordText;
                        continue;
                    }
                    long start = normalizeWordStart(line.timestamp, line.duration, sourceWord.getStartMs());
                    words.add(new TimedText(pendingPrefix + wordText, start, duration));
                    pendingPrefix = "";
                }
                if (!pendingPrefix.isEmpty() && !words.isEmpty()) words.get(words.size() - 1).text += pendingPrefix;
                addWords(line, words);
            }
            result.add(line);
        }

        result.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        inferLineDurations(result, trackDurationMs);
        normalizeWordDurations(result);

        // 参数仅为二进制兼容保留。普通 LRC 不再按字数平均切分，避免“假逐字歌词”。
        return result;
    }

    public static boolean hasRealWordTiming(List<LyricLine> lines) {
        if (lines == null) return false;
        for (LyricLine line : lines) {
            if (line != null && line.hasTimedWords()) return true;
        }
        return false;
    }

    private static String readLyric(JsonObject input, String key) {
        try {
            if (input.has(key) && input.get(key).isJsonObject()) {
                JsonObject obj = input.getAsJsonObject(key);
                if (obj.has("lyric") && !obj.get("lyric").isJsonNull()) return obj.get("lyric").getAsString();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String firstNonEmpty(String first, String second) {
        return first != null && !first.trim().isEmpty() ? first : (second == null ? "" : second);
    }

    private static String replace(String input) {
        if (input == null) return "";
        return input.replace('\u00a0', ' ').replaceAll("[\\u2000-\\u200A]", " ").replaceAll(" {2,}", " ");
    }

    private static void processTranslationLyrics(JsonObject input, List<LyricLine> lyricLines) {
        applySecondary(parseSingleLine(firstNonEmpty(readLyric(input, "ytlrc"), readLyric(input, "tlyric"))), lyricLines, true);
    }

    private static void processRomanizationLyrics(JsonObject input, List<LyricLine> lyricLines) {
        applyRomanization(input, lyricLines);
    }

    private static void applyRomanization(JsonObject input, List<LyricLine> lyricLines) {
        String roman = firstNonEmpty(readLyric(input, "yromalrc"), readLyric(input, "romalrc"));
        applySecondary(parseSingleLine(roman), lyricLines, false);
    }

    private static void applySecondary(List<LyricLine> secondary, List<LyricLine> lyricLines, boolean translation) {
        Map<Long, String> map = new HashMap<>();
        for (LyricLine line : secondary) map.put(line.timestamp, line.lyric);
        for (LyricLine line : lyricLines) {
            String value = map.get(line.timestamp);
            if (value == null) value = findNearbySecondary(map, line.timestamp, 80L);
            if (value == null || value.isEmpty()) continue;
            if (translation && line.translationText == null) line.translationText = value;
            if (!translation && line.romanizationText == null) line.romanizationText = value;
        }
    }

    private static String findNearbySecondary(Map<Long, String> values, long timestamp, long toleranceMs) {
        String nearest = null;
        long distance = toleranceMs + 1L;
        for (Map.Entry<Long, String> entry : values.entrySet()) {
            long candidateDistance = Math.abs(entry.getKey() - timestamp);
            if (candidateDistance < distance) {
                distance = candidateDistance;
                nearest = entry.getValue();
            }
        }
        return nearest;
    }

    private static List<LyricLine> parseSingleLine(String input) {
        List<LyricLine> result = new ArrayList<>();
        if (input == null || input.trim().isEmpty()) return result;
        String[] lines = input.split("\\r?\\n");
        if (lines.length == 1) lines = input.split("\\\\n");
        for (String line : lines) {
            List<LyricLine> parsed = parseLine(line);
            if (parsed != null) result.addAll(parsed);
        }
        result.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        return result;
    }

    private static List<LyricLine> parseLine(String input) {
        if (input == null || input.trim().isEmpty()) return null;
        Matcher lineMatcher = LRC_LINE.matcher(input.trim());
        if (!lineMatcher.matches()) return null;

        String times = lineMatcher.group(1);
        String text = replace(lineMatcher.group(2)).trim();
        if (text.isEmpty()) return null;

        List<LyricLine> entryList = new ArrayList<>();
        Matcher timeMatcher = LRC_TIME.matcher(times);
        while (timeMatcher.find()) entryList.add(new LyricLine(parseTimestamp(timeMatcher), text.replace("　", " ")));
        return entryList;
    }

    private static boolean containsEnhancedTiming(String lrc) {
        return lrc != null && ENHANCED_LRC_WORD.matcher(lrc).find();
    }

    private static boolean looksLikeYrc(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String[] lines = text.split("\\r?\\n", 2);
        return YRC_LINE.matcher(lines[0].trim()).matches() && YRC_WORD.matcher(lines[0]).find();
    }

    private static List<LyricLine> parseEnhancedLrc(String lrc) {
        List<LyricLine> result = new ArrayList<>();
        if (lrc == null || lrc.trim().isEmpty()) return result;
        String[] rawLines = lrc.split("\\r?\\n");
        if (rawLines.length == 1) rawLines = lrc.split("\\\\n");

        for (String rawLine : rawLines) {
            Matcher lineMatcher = LRC_LINE.matcher(rawLine.trim());
            if (!lineMatcher.matches()) continue;
            Matcher lineTime = LRC_TIME.matcher(lineMatcher.group(1));
            if (!lineTime.find()) continue;

            long lineStart = parseTimestamp(lineTime);
            Matcher wordMatcher = ENHANCED_LRC_WORD.matcher(lineMatcher.group(2));
            List<TimedText> tags = new ArrayList<>();
            while (wordMatcher.find()) {
                long wordStart = parseTimestamp(wordMatcher.group(1), wordMatcher.group(2), wordMatcher.group(3));
                tags.add(new TimedText(replace(wordMatcher.group(4)), Math.max(lineStart, wordStart), 0L));
            }
            if (tags.isEmpty()) continue;

            List<TimedText> words = new ArrayList<>();
            StringBuilder lyricText = new StringBuilder();
            for (int i = 0; i < tags.size(); i++) {
                TimedText tag = tags.get(i);
                if (tag.text.isEmpty()) continue;
                long nextStart = i + 1 < tags.size() ? tags.get(i + 1).start : tag.start;
                long wordDuration = Math.max(0L, nextStart - tag.start);
                words.add(new TimedText(tag.text, tag.start, wordDuration));
                lyricText.append(tag.text);
            }
            if (words.isEmpty()) continue;

            LyricLine line = new LyricLine(lineStart, lyricText.toString());
            TimedText lastTag = tags.get(tags.size() - 1);
            if (lastTag.text.isEmpty() && lastTag.start > lineStart) line.duration = lastTag.start - lineStart;
            addWords(line, words);
            result.add(line);
        }

        result.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        inferLineDurations(result, 0L);
        normalizeWordDurations(result);
        return result;
    }

    public static void parseYrc(String yrc, List<LyricLine> lyricLines) {
        lyricLines.clear();
        if (yrc == null || yrc.trim().isEmpty()) return;
        String[] lines = yrc.split("\\r?\\n");
        if (lines.length == 1) lines = yrc.split("\\\\n");

        for (String rawLine : lines) {
            Matcher lineMatcher = YRC_LINE.matcher(rawLine.trim());
            if (!lineMatcher.matches()) continue;
            long start = Long.parseLong(lineMatcher.group(1));
            long duration = Long.parseLong(lineMatcher.group(2));
            String content = lineMatcher.group(3);

            List<TimedText> words = new ArrayList<>();
            String pendingPrefix = "";
            Matcher wordMatcher = YRC_WORD.matcher(content);
            while (wordMatcher.find()) {
                String wordText = replace(wordMatcher.group(4));
                if (wordText.isEmpty()) continue;
                long wordStart = Long.parseLong(wordMatcher.group(1));
                long wordDuration = Long.parseLong(wordMatcher.group(2));

                // 网易云 YRC 中 (0,0,0) 常用于把空格/标点续接到前一个词，不能生成时间戳为 0 的假词。
                if (wordDuration <= 0L) {
                    if (!words.isEmpty()) words.get(words.size() - 1).text += wordText;
                    else pendingPrefix += wordText;
                    continue;
                }

                long absoluteStart = normalizeWordStart(start, duration, wordStart);
                words.add(new TimedText(pendingPrefix + wordText, absoluteStart, wordDuration));
                pendingPrefix = "";
            }
            if (!pendingPrefix.isEmpty() && !words.isEmpty()) words.get(words.size() - 1).text += pendingPrefix;
            if (words.isEmpty()) continue;

            StringBuilder text = new StringBuilder();
            for (TimedText word : words) text.append(word.text);
            LyricLine line = new LyricLine(start, text.toString());
            line.duration = Math.max(0L, duration);
            addWords(line, words);
            lyricLines.add(line);
        }
        lyricLines.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        inferLineDurations(lyricLines, 0L);
        normalizeWordDurations(lyricLines);
    }

    /**
     * QQ 音乐 QRC 逐字歌词解析,输出与 YRC/TTML 完全相同的渲染模型。
     *
     * <p>格式为 {@code [行起始,行时长]文本(绝对起始,时长)文本(绝对起始,时长)...}。<b>音节时间是绝对
     * 毫秒</b>(不是相对行首),但个别歌曲混用相对值,所以仍然走 {@link #normalizeWordStart} 兼容两者。
     * 文件头部的 {@code [ti:]/[ar:]/[al:]/[by:]/[offset:]} 元数据行匹配不到行头正则,会被跳过。</p>
     *
     * <p>{@code (0,0)} 这类零时长音节是标点/空格的续接标记,折进前一个音节而不是生成时间戳为 0 的
     * 假词——否则逐字扫词会在行首闪回。</p>
     */
    public static void parseQrc(String qrc, List<LyricLine> lyricLines) {
        lyricLines.clear();
        if (qrc == null || qrc.trim().isEmpty()) return;
        String[] lines = qrc.split("\\r?\\n");
        if (lines.length == 1) lines = qrc.split("\\\\n");

        for (String rawLine : lines) {
            Matcher lineMatcher = QRC_LINE.matcher(rawLine.trim());
            if (!lineMatcher.matches()) continue;

            long start;
            long duration;
            try {
                start = Long.parseLong(lineMatcher.group(1));
                duration = Long.parseLong(lineMatcher.group(2));
            } catch (NumberFormatException overflow) {
                continue;
            }
            String content = lineMatcher.group(3);

            List<TimedText> words = new ArrayList<>();
            String pendingPrefix = "";
            Matcher wordMatcher = QRC_WORD.matcher(content);
            while (wordMatcher.find()) {
                String wordText = replace(wordMatcher.group(1));
                if (wordText.isEmpty()) continue;

                long wordStart;
                long wordDuration;
                try {
                    wordStart = Long.parseLong(wordMatcher.group(2));
                    wordDuration = Long.parseLong(wordMatcher.group(3));
                } catch (NumberFormatException overflow) {
                    continue;
                }

                if (wordDuration <= 0L) {
                    if (!words.isEmpty()) words.get(words.size() - 1).text += wordText;
                    else pendingPrefix += wordText;
                    continue;
                }

                words.add(new TimedText(pendingPrefix + wordText,
                        normalizeWordStart(start, duration, wordStart), wordDuration));
                pendingPrefix = "";
            }
            if (!pendingPrefix.isEmpty() && !words.isEmpty()) words.get(words.size() - 1).text += pendingPrefix;
            if (words.isEmpty()) continue;

            StringBuilder text = new StringBuilder();
            for (TimedText word : words) text.append(word.text);
            if (text.toString().trim().isEmpty()) continue;

            LyricLine line = new LyricLine(start, text.toString());
            line.duration = Math.max(0L, duration);
            addWords(line, words);
            lyricLines.add(line);
        }
        lyricLines.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        inferLineDurations(lyricLines, 0L);
        normalizeWordDurations(lyricLines);
    }

    /**
     * 从一段<b>歌词文本</b>解析时间轴，自动识别格式。
     *
     * <p>这是给「文本来源」用的入口：嵌入音频标签里的歌词、音频同目录的同名歌词文件、洛雪导出的
     * {@code .lrc}。各平台接口拿到的是 JSON，走 {@link #parse(JsonObject)}，两条路互不干扰。</p>
     *
     * <p>识别顺序与理由：</p>
     * <ol>
     *   <li>LX {@code [awlrc:...]} 容器优先 —— 正文只是给不认识容器的播放器看的降级视图，
     *       容器里的逐字轨才是权威数据；</li>
     *   <li>WEBVTT（{@code -->} 时间行）；</li>
     *   <li>awlrc 逐字（行头 + {@code <偏移,时长>} 音节）；</li>
     *   <li>YRC（三段式音节）与 QRC（文本在前、括号在后）；</li>
     *   <li>增强型 LRC（{@code <mm:ss.fff>} 行内时间）；</li>
     *   <li>普通 LRC。</li>
     * </ol>
     *
     * @param translation  外部翻译文本（可为空）；为空时用容器自带的 {@code tlrc}
     * @param romanization 外部罗马音文本（可为空）；为空时用容器自带的 {@code rlrc}
     * @return 解析不到任何行时返回空列表，调用方按「这首歌没有歌词」处理
     */
    public static List<LyricLine> parseLyricText(String content, String translation, String romanization) {
        List<LyricLine> result = new ArrayList<>();
        if (content == null || content.trim().isEmpty()) return result;

        AwlrcContainer.Tracks container = AwlrcContainer.extract(content);
        if (container != null && !container.awlrc.isEmpty()) {
            parseAwlrc(container.awlrc, firstNonEmpty(translation, container.tlrc),
                    firstNonEmpty(romanization, container.rlrc), result);
            if (!result.isEmpty()) return result;
        }

        String body = container != null && !container.lrc.isEmpty() ? container.lrc : content;
        String sideTranslation = firstNonEmpty(translation, container == null ? "" : container.tlrc);
        String sideRomanization = firstNonEmpty(romanization, container == null ? "" : container.rlrc);

        if (looksLikeVtt(body)) {
            parseVtt(body, sideTranslation, sideRomanization, result);
            if (!result.isEmpty()) return result;
        }

        if (looksLikeAwlrc(body)) {
            parseAwlrc(body, sideTranslation, sideRomanization, result);
            if (!result.isEmpty()) return result;
        }

        if (looksLikeYrc(body)) {
            parseYrc(replace(body), result);
            if (!result.isEmpty()) {
                applySecondaryExactFirst(parseSingleLine(replace(sideTranslation)), result, true, 80L);
                applySecondaryExactFirst(parseSingleLine(replace(sideRomanization)), result, false, 80L);
                return result;
            }
        }

        if (looksLikeQrc(body)) {
            parseQrc(replace(body), result);
            if (!result.isEmpty()) {
                applyQrcSidecar(sideTranslation, result, true);
                applyQrcSidecar(sideRomanization, result, false);
                return result;
            }
        }

        if (containsEnhancedTiming(body)) {
            List<LyricLine> enhanced = parseEnhancedLrc(replace(body));
            if (!enhanced.isEmpty()) {
                applySecondaryExactFirst(parseSingleLine(replace(sideTranslation)), enhanced, true, 80L);
                applySecondaryExactFirst(parseSingleLine(replace(sideRomanization)), enhanced, false, 80L);
                return enhanced;
            }
        }

        List<LyricLine> plain = new ArrayList<>(parseSingleLine(replace(body)));
        applySecondaryExactFirst(parseSingleLine(replace(sideTranslation)), plain, true, 80L);
        applySecondaryExactFirst(parseSingleLine(replace(sideRomanization)), plain, false, 80L);
        inferLineDurations(plain, 0L);
        return plain;
    }

    /**
     * WEBVTT（外挂字幕最常见的格式）解析。
     *
     * <p>两种提示文本分别处理：</p>
     * <ul>
     *   <li><b>带行内时间标签</b>（{@code <00:01.500>}，卡拉OK 字幕）→ 按标签切出<b>真实</b>逐字
     *       时间轴，最后一个字唱到该提示块的结束时刻；</li>
     *   <li><b>不带标签</b> → 只给出行级的精确起止（VTT 自带 {@code end}，比普通 LRC 靠下一行推
     *       出来的时长准），<b>不</b>按字数伪造音节时间。本项目对「假逐字」的态度是明确的：
     *       宁可行级，也不给一个看起来像逐字、实际是均分的词表。</li>
     * </ul>
     *
     * @param vtt            WEBVTT 正文
     * @param translationVtt 翻译轨（同为 WEBVTT；空串表示没有）
     * @param romanizationVtt 罗马音轨（同为 WEBVTT；空串表示没有）
     */
    public static void parseVtt(String vtt, String translationVtt, String romanizationVtt, List<LyricLine> lyricLines) {
        lyricLines.clear();
        if (vtt == null || vtt.trim().isEmpty()) return;

        String normalized = vtt.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        List<VttCue> cues = new ArrayList<>();
        for (String block : normalized.split("\n{2,}")) {
            VttCue cue = parseVttCue(block);
            if (cue != null) cues.add(cue);
        }
        if (cues.isEmpty()) return;
        cues.sort(Comparator.comparingLong(cue -> cue.start));

        for (int index = 0; index < cues.size(); index++) {
            VttCue cue = cues.get(index);
            // 提示块自己的 end 缺失时退到下一块的开始；再兜一个 5 秒，免得整行是零长。
            long fallbackEnd = index + 1 < cues.size() ? cues.get(index + 1).start : cue.start + 5000L;
            long end = Math.max(cue.end > 0L ? cue.end : fallbackEnd, cue.start + 100L);

            LyricLine line = new LyricLine(cue.start, cue.text);
            if (cue.words.isEmpty()) {
                line.duration = end - cue.start;
            } else {
                for (int wordIndex = 0; wordIndex < cue.words.size(); wordIndex++) {
                    TimedText word = cue.words.get(wordIndex);
                    long wordEnd = wordIndex + 1 < cue.words.size()
                            ? cue.words.get(wordIndex + 1).start : end;
                    line.words.add(new LyricLine.Word(word.text, word.start,
                            Math.max(1L, wordEnd - word.start)));
                }
                long wordsEnd = line.words.get(line.words.size() - 1).timestamp
                        + line.words.get(line.words.size() - 1).duration;
                line.duration = Math.max(end, wordsEnd) - cue.start;
            }
            lyricLines.add(line);
        }

        lyricLines.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        inferLineDurations(lyricLines, 0L);
        normalizeWordDurations(lyricLines);
        applyVttSidecar(translationVtt, lyricLines, true);
        applyVttSidecar(romanizationVtt, lyricLines, false);
    }

    /**
     * LX awlrc（洛雪逐字轨，酷狗 KRC 的洛雪写法）解析。
     *
     * <p>与 KRC 的区别：行头<b>只有起始时间</b>，行尾由最后一个音节推出；音节偏移是<b>相对行首</b>
     * 的毫秒。上游偶尔会写出零时长或倒退的音节标记，所以用一个只前进的游标把它们修掉，
     * 而不是让迟到的时间戳把扫光拖回去。</p>
     *
     * @param translation    翻译轨（普通 LRC 或 awlrc 行头都行；空串表示没有）
     * @param romanization   罗马音轨（同上）
     */
    public static void parseAwlrc(String awlrc, String translation, String romanization, List<LyricLine> lyricLines) {
        lyricLines.clear();
        if (awlrc == null || awlrc.trim().isEmpty()) return;

        for (String rawLine : awlrc.replace("\uFEFF", "").split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            Matcher lineMatcher = AWLRC_LINE.matcher(line);
            if (!lineMatcher.matches()) continue;

            long lineStart = parseAwlrcTimestamp(lineMatcher.group(1), lineMatcher.group(2));
            List<TimedText> words = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            long cursor = 0L;

            Matcher wordMatcher = AWLRC_WORD.matcher(lineMatcher.group(3));
            while (wordMatcher.find()) {
                long offset;
                long duration;
                try {
                    offset = Long.parseLong(wordMatcher.group(1));
                    duration = Long.parseLong(wordMatcher.group(2));
                } catch (NumberFormatException overflow) {
                    continue;
                }
                String wordText = replace(wordMatcher.group(3));
                if (wordText.isEmpty()) continue;

                long safeOffset = Math.max(offset, cursor);
                long safeDuration = Math.max(duration, 1L);
                words.add(new TimedText(wordText, lineStart + safeOffset, safeDuration));
                cursor = safeOffset + safeDuration;
                text.append(wordText);
            }

            if (words.isEmpty() || text.toString().trim().isEmpty()) continue;

            LyricLine lyricLine = new LyricLine(lineStart, text.toString());
            lyricLine.duration = Math.max(0L, cursor);
            addWords(lyricLine, words);
            lyricLines.add(lyricLine);
        }

        lyricLines.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        inferLineDurations(lyricLines, 0L);
        normalizeWordDurations(lyricLines);

        // 容器里的翻译/罗马音与主轨是同一个写出器盖的时间戳，所以先按精确毫秒键对，零命中才退回最近邻。
        applyAwlrcAlternateTrack(translation, lyricLines, true);
        applyAwlrcAlternateTrack(romanization, lyricLines, false);
    }

    /**
     * 把 QQ 的翻译/罗马音贴到已解析的逐字行上。QQ 这两个字段有时是普通 LRC,有时也是 QRC(带音节
     * 时间),所以两种都试。
     *
     * <p>对齐策略是<b>精确毫秒键优先，小容差最近邻兜底</b>。QQ 的侧车与主轨来自同一条时间轴,
     * 但精度常比主轨粗:翻译是厘秒 LRC({@code [00:04.20]} 对主轨 426ms,差 6ms),罗马音虽是 QRC
     * 却有 ±1ms 的取整抖动。因此这里给的对齐是双容差的:存在非零精确命中时按
     * {@link #SIDECAR_SKEW_TOLERANCE_MS} 补精度差;整表零命中(整体错位的旧数据)时按 1 秒
     * 最近邻整表救援。真正缺失的行(标题、作曲者)侧车里根本没有对应条目,容差外自然落空。</p>
     */
    public static void applyQrcSidecar(String sidecar, List<LyricLine> lyricLines, boolean translation) {
        if (sidecar == null || sidecar.trim().isEmpty() || lyricLines == null || lyricLines.isEmpty()) return;

        List<LyricLine> side = new ArrayList<>();
        try {
            parseQrc(sidecar, side);
        } catch (Throwable ignored) {
            side.clear();
        }
        if (side.isEmpty()) side = parseSingleLine(sidecar);
        if (side.isEmpty()) return;

        applyExactFirst(sidecarValues(side), lyricLines, translation, 1000L);
    }

    /**
     * AMLL 风味 TTML(Apple Music 逐字歌词格式)解析,输出与 YRC 完全相同的渲染模型。
     *
     * <p>只读取每个 {@code <p>} 的直接子 {@code <span>},避免把翻译、罗马音、和声嵌套 span
     * 当成主歌词的音节。{@code ttm:role} 的处理:{@code x-translation} 进 translationText,
     * {@code x-roman} 进 romanizationText,{@code x-bg}(和声)追加到主行词表末尾——本项目的
     * LyricLine 没有独立的背景人声通道,新开一行会产生与主行时间重叠的行,滚动与高亮都会跳。
     * 追加时会给这些音节打上 {@link LyricLine.Word#background} 标记,想按 Apple Music 的排版把
     * 和声单独排成一条小字行的样式据此还原两路数据,不读标记的样式行为完全不变。</p>
     *
     * <p>span 之间的空白文本节点是英文歌词的词间距,折进前一个词而不是生成时间戳为 0 的假词;
     * 缺少 begin 的文本同样只做拼接。解析失败(网络截断、非 XML、实体攻击)时返回空列表,由调用方
     * 回退到普通歌词。</p>
     */
    public static void parseTtml(String ttml, List<LyricLine> lyricLines) {
        lyricLines.clear();
        if (ttml == null || ttml.trim().isEmpty()) return;

        Document document = readTtmlDocument(ttml);
        if (document == null) return;

        NodeList paragraphs = document.getElementsByTagName("p");
        for (int i = 0; i < paragraphs.getLength(); i++) {
            Node node = paragraphs.item(i);
            if (node.getNodeType() != Node.ELEMENT_NODE) continue;
            Element paragraph = (Element) node;

            long lineStart = Math.max(0L, parseTtmlClock(paragraph.getAttribute("begin")));
            long lineEnd = parseTtmlClock(paragraph.getAttribute("end"));

            TtmlCollector collector = new TtmlCollector();
            collectTtmlSpans(paragraph, collector, true);

            if (collector.words.isEmpty()) {
                // 行级 TTML:整段只有文本没有音节 span,按整行一个词处理。
                String text = collector.pendingPrefix.trim();
                if (text.isEmpty()) continue;
                long duration = lineEnd > lineStart ? lineEnd - lineStart : 0L;
                collector.words.add(new TimedText(text, lineStart, duration));
                collector.pendingPrefix = "";
            }

            StringBuilder text = new StringBuilder();
            for (TimedText word : collector.words) text.append(word.text);
            String lineText = text.toString().trim();
            if (lineText.isEmpty()) continue;

            LyricLine line = new LyricLine(lineStart, lineText);
            line.fromTtml = true;
            // 和声 span 常常越过 <p> 自己的 end(它一直唱到下一行开始),行窗口必须覆盖到
            // 最后一个词,否则 normalizeWordDurations 之后仍有词落在行外,逐字扫词会提前停住。
            long wordsEnd = lineEnd;
            for (TimedText word : collector.words) {
                wordsEnd = Math.max(wordsEnd, word.start + word.duration);
            }
            if (wordsEnd > lineStart) line.duration = wordsEnd - lineStart;
            if (collector.translation != null) line.translationText = collector.translation;
            if (collector.romanization != null) line.romanizationText = collector.romanization;
            addWords(line, collector.words);
            lyricLines.add(line);
        }

        lyricLines.sort(Comparator.comparingLong(LyricLine::getTimestamp));
        inferLineDurations(lyricLines, 0L);
        normalizeWordDurations(lyricLines);
    }

    /** 至少有一行拆出两个以上计时音节,才算真正的逐字歌词(行级 TTML 不算)。 */
    public static boolean hasWordByWordTiming(List<LyricLine> lines) {
        if (lines == null) return false;
        for (LyricLine line : lines) {
            if (line == null) continue;
            int timed = 0;
            for (LyricLine.Word word : line.words) {
                if (word != null && word.duration > 0L) timed++;
            }
            if (timed >= 2) return true;
        }
        return false;
    }

    private static void collectTtmlSpans(Element parent, TtmlCollector collector, boolean allowBackground) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            short type = child.getNodeType();

            if (type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE) {
                String raw = child.getNodeValue();
                if (raw == null || raw.isEmpty()) continue;
                if (raw.trim().isEmpty()) collector.appendSpace();
                else collector.appendText(replace(raw));
                continue;
            }
            if (type != Node.ELEMENT_NODE) continue;

            String name = child.getNodeName().toLowerCase(Locale.ROOT);
            if (!name.equals("span") && !name.endsWith(":span")) continue;
            Element span = (Element) child;

            String role = ttmlRole(span);
            if (role.startsWith("x-translation")) {
                if (collector.translation == null) {
                    String value = replace(span.getTextContent()).trim();
                    if (!value.isEmpty()) collector.translation = value;
                }
                continue;
            }
            if (role.startsWith("x-roman")) {
                if (collector.romanization == null) {
                    String value = replace(span.getTextContent()).trim();
                    if (!value.isEmpty()) collector.romanization = value;
                }
                continue;
            }
            if (role.equals("x-bg")) {
                if (allowBackground) appendTtmlBackground(span, collector);
                continue;
            }

            long start = parseTtmlClock(span.getAttribute("begin"));
            long end = parseTtmlClock(span.getAttribute("end"));
            String wordText = replace(span.getTextContent());
            if (start < 0L) {
                collector.appendText(wordText);
                continue;
            }
            collector.addWord(wordText, start, end < 0L ? 0L : Math.max(0L, end - start));
        }
    }

    /**
     * 把 {@code x-bg} 和声 span 追加到主行末尾。只有当和声排在主行最后一个词之后时才追加:
     * 时间戳倒退会让逐字扫词回跳,那比丢掉一句和声更糟。和声自带的翻译不覆盖主行翻译。
     */
    private static void appendTtmlBackground(Element backgroundSpan, TtmlCollector main) {
        TtmlCollector background = new TtmlCollector();
        collectTtmlSpans(backgroundSpan, background, false);
        if (background.words.isEmpty()) return;
        if (!main.words.isEmpty()) {
            TimedText last = main.words.get(main.words.size() - 1);
            if (background.words.get(0).start < last.start) return;
            if (!last.text.endsWith(" ")) last.text += " ";
        }
        // 追加进主行的同时留下和声标记：渲染模型上它们和主歌词的音节混在一条词表里，
        // 想按 Apple 的排版把和声单独排一行，就只能靠这个标记把两路分开。
        for (TimedText word : background.words) word.background = true;
        main.words.addAll(background.words);
        main.pendingPrefix = "";
    }

    private static String ttmlRole(Element span) {
        String role = span.getAttribute("ttm:role");
        if (role == null || role.isEmpty()) role = span.getAttribute("role");
        return role == null ? "" : role.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * TTML 时钟值:{@code 12.345}、{@code 02:43.590}、{@code 1:02:03.4},以及带单位的偏移
     * {@code 300ms}/{@code 12.5s}/{@code 2m}/{@code 1h}。无法识别时返回 -1,调用方据此判断
     * 这个 span 没有时间轴,而不是把它当成 0 毫秒。
     */
    static long parseTtmlClock(String value) {
        if (value == null) return -1L;
        String text = value.trim();
        if (text.isEmpty()) return -1L;
        try {
            if (text.endsWith("ms")) return Math.round(Double.parseDouble(text.substring(0, text.length() - 2)));
            if (text.endsWith("s")) return Math.round(Double.parseDouble(text.substring(0, text.length() - 1)) * 1000.0);
            if (text.endsWith("m")) return Math.round(Double.parseDouble(text.substring(0, text.length() - 1)) * 60_000.0);
            if (text.endsWith("h")) return Math.round(Double.parseDouble(text.substring(0, text.length() - 1)) * 3_600_000.0);
            String[] parts = text.split(":");
            long millis = Math.round(Double.parseDouble(parts[parts.length - 1].trim()) * 1000.0);
            if (parts.length >= 2) millis += Long.parseLong(parts[parts.length - 2].trim()) * 60_000L;
            if (parts.length >= 3) millis += Long.parseLong(parts[parts.length - 3].trim()) * 3_600_000L;
            return Math.max(0L, millis);
        } catch (RuntimeException failure) {
            return -1L;
        }
    }

    /** 命名空间无关的安全解析:歌词是远端内容,禁掉 DTD 与外部实体,失败一律返回 null。 */
    private static Document readTtmlDocument(String ttml) {
        try {
            String text = ttml;
            int bom = text.indexOf('\uFEFF');
            if (bom >= 0) text = text.replace("\uFEFF", "");
            text = text.trim();
            if (!text.startsWith("<")) {
                int begin = text.indexOf('<');
                if (begin < 0) return null;
                text = text.substring(begin);
            }

            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            factory.setValidating(false);
            factory.setExpandEntityReferences(false);
            setFeatureQuietly(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
            setFeatureQuietly(factory, "http://xml.org/sax/features/external-general-entities", false);
            setFeatureQuietly(factory, "http://xml.org/sax/features/external-parameter-entities", false);
            setFeatureQuietly(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);

            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver(new org.xml.sax.EntityResolver() {
                @Override
                public InputSource resolveEntity(String publicId, String systemId) {
                    return new InputSource(new ByteArrayInputStream(new byte[0]));
                }
            });
            builder.setErrorHandler(new org.xml.sax.ErrorHandler() {
                @Override
                public void warning(SAXParseException exception) {
                }

                @Override
                public void error(SAXParseException exception) {
                }

                @Override
                public void fatalError(SAXParseException exception) throws SAXParseException {
                    throw exception;
                }
            });
            return builder.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable failure) {
            return null;
        }
    }

    private static void setFeatureQuietly(DocumentBuilderFactory factory, String feature, boolean value) {
        try {
            factory.setFeature(feature, value);
        } catch (Throwable ignored) {
        }
    }

    // ── VTT / awlrc 的辅助实现 ───────────────────────────────────────────────

    /** 一个 WEBVTT 提示块。{@code words} 为空表示这一块没有行内时间标签，只有行级起止。 */
    private static final class VttCue {
        private final long start;
        private final long end;
        private final String text;
        private final List<TimedText> words;

        private VttCue(long start, long end, String text, List<TimedText> words) {
            this.start = start;
            this.end = end;
            this.text = text;
            this.words = words;
        }
    }

    private static boolean looksLikeVtt(String content) {
        if (content == null || content.trim().isEmpty()) return false;
        String trimmed = content.replace("\uFEFF", "").trim();
        if (trimmed.startsWith("WEBVTT")) return true;
        for (String line : trimmed.replace("\r\n", "\n").split("\n", 40)) {
            if (VTT_TIMING.matcher(line.trim()).matches()) return true;
        }
        return false;
    }

    private static boolean looksLikeAwlrc(String content) {
        if (content == null || content.trim().isEmpty()) return false;
        for (String rawLine : content.replace("\uFEFF", "").split("\\r?\\n", 60)) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            // 普通 LRC 的 [mm:ss.ff] 也能匹配行头正则,所以必须同一行里还带 <偏移,时长> 音节标记,
            // 才能认定这是 awlrc 而不是 LRC。
            if (AWLRC_LINE.matcher(line).matches() && AWLRC_WORD.matcher(line).find()) return true;
        }
        return false;
    }

    private static boolean looksLikeQrc(String content) {
        if (content == null || content.trim().isEmpty()) return false;
        for (String rawLine : content.replace("\uFEFF", "").split("\\r?\\n", 40)) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            // QRC 文件头部常见 [ti:…]/[ar:…]/[offset:…] 这类元数据行（QRC_LINE 匹配不到）。
            // 以前见到第一行不是 [start,dur] 就整体判 false，带头的 QRC 走不到解析。
            // 这里跳过 LRC 风格的元数据行，从第一条时间轴行做判定。
            if (line.charAt(0) == '[' && !QRC_LINE.matcher(line).matches()) continue;
            if (!QRC_LINE.matcher(line).matches()) return false;
            // YRC 的音节是 (start,dur,0),QRC 是 text(start,dur):有了第三个字段才是 YRC。
            return YRC_THREE_FIELD_WORD.matcher(line).find() || QRC_WORD.matcher(line).find();
        }
        return false;
    }

    /** 解析一个提示块。序号行、{@code WEBVTT}/{@code NOTE}/{@code STYLE}/{@code REGION} 块一律跳过。 */
    private static VttCue parseVttCue(String block) {
        if (block == null || block.trim().isEmpty()) return null;
        String[] rawLines = block.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        int first = 0;
        while (first < rawLines.length && rawLines[first].trim().isEmpty()) first++;
        if (first >= rawLines.length) return null;

        String header = rawLines[first].trim();
        if (header.equals("WEBVTT") || header.startsWith("WEBVTT ") || header.startsWith("NOTE")
                || header.equals("STYLE") || header.equals("REGION")) {
            return null;
        }

        int timingIndex = -1;
        Matcher timing = null;
        for (int index = first; index < rawLines.length; index++) {
            Matcher candidate = VTT_TIMING.matcher(rawLines[index].trim());
            if (candidate.matches()) {
                timingIndex = index;
                timing = candidate;
                break;
            }
        }
        if (timingIndex < 0 || timing == null) return null;

        StringBuilder raw = new StringBuilder();
        for (int index = timingIndex + 1; index < rawLines.length; index++) {
            if (raw.length() > 0) raw.append(' ');
            raw.append(rawLines[index].trim());
        }
        String rawText = raw.toString();
        if (cleanVttText(rawText).isEmpty()) return null;

        long start = parseVttTimestamp(timing.group(1));
        long end = parseVttTimestamp(timing.group(2));

        List<Long> times = new ArrayList<>();
        List<String> segments = new ArrayList<>();
        Matcher inline = VTT_INLINE_TIME.matcher(rawText);
        int last = 0;
        while (inline.find()) {
            segments.add(rawText.substring(last, inline.start()));
            times.add(parseVttTimestamp(inline.group(1)));
            last = inline.end();
        }
        segments.add(rawText.substring(last));

        if (times.isEmpty()) {
            return new VttCue(start, end, cleanVttText(rawText), Collections.<TimedText>emptyList());
        }

        List<TimedText> words = new ArrayList<>();
        String leading = cleanVttText(segments.get(0));
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < times.size(); index++) {
            String wordText = cleanVttText(segments.get(index + 1));
            if (wordText.isEmpty()) continue;
            // 第一个标签之前的文本是行首前缀(缩进、说话人残留),折进第一个音节而不是另起一个词。
            String merged = text.length() == 0 ? leading + wordText : wordText;
            words.add(new TimedText(merged, times.get(index), 0L));
            text.append(merged);
        }
        if (words.isEmpty()) {
            return new VttCue(start, end, cleanVttText(rawText), Collections.<TimedText>emptyList());
        }
        return new VttCue(start, end, text.toString(), words);
    }

    /** 去掉非时间标签、还原实体、折叠空白。{@code <v 歌手>}、{@code <c.class>} 这类样式标签在这里丢掉。 */
    private static String cleanVttText(String value) {
        if (value == null) return "";
        String text = VTT_OTHER_TAG.matcher(value).replaceAll("");
        text = text.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"");
        return replace(text).trim();
    }

    /** VTT 时间轴：{@code hh:mm:ss.mmm} / {@code mm:ss.mmm} / {@code ss.mmm}。无法识别时返回 -1。 */
    static long parseVttTimestamp(String value) {
        if (value == null) return -1L;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return -1L;
        try {
            String[] parts = trimmed.split(":");
            double seconds = Double.parseDouble(parts[parts.length - 1]);
            long millis = Math.round(seconds * 1000.0);
            if (parts.length >= 2) millis += Long.parseLong(parts[parts.length - 2]) * 60_000L;
            if (parts.length >= 3) millis += Long.parseLong(parts[parts.length - 3]) * 3_600_000L;
            return Math.max(0L, millis);
        } catch (RuntimeException failure) {
            return -1L;
        }
    }

    // ── 侧车（翻译 / 罗马音）对齐 ────────────────────────────────────────────

    /**
     * 精确毫秒键对齐，未命中的行按两种容差之一退回最近邻。
     *
     * <p>侧车与主轨的关系有两种，需要的容差完全不同：</p>
     * <ul>
     *   <li><b>同轴</b>——侧车与主轨来自同一条时间轴，但精度常比主轨粗（QQ 翻译是厘秒 LRC，
     *       {@code [00:04.20]} 对主轨 426ms 差 6ms；罗马音 QRC 有 ±1ms 取整抖动）。判定依据是
     *       存在<b>非零</b>的精确命中（时间戳 0 的行两边都有起始行，不构成证据）。此时未命中的
     *       行只可能是精度差或真的缺失：精度差用 {@link #SIDECAR_SKEW_TOLERANCE_MS} 接住，
     *       真缺失的行邻项都在几百毫秒外，容差外自然落空，不会被安上邻行的译文；</li>
     *   <li><b>整体错位</b>——侧车自己带了一套整体偏移的时间戳，一条精确键都命中不了。此时
     *       最近邻是唯一可行的对齐方式，用调用方给的容差（QQ/字幕轨给 1 秒）整表救援。</li>
     * </ul>
     */
    private static void applyExactFirst(Map<Long, String> values, List<LyricLine> lyricLines,
                                        boolean translation, long shiftToleranceMs) {
        if (values.isEmpty() || lyricLines == null || lyricLines.isEmpty()) return;

        boolean sameAxis = false;
        for (LyricLine line : lyricLines) {
            if (line.timestamp != 0L && values.containsKey(line.timestamp)) {
                sameAxis = true;
                break;
            }
        }
        long nearestTolerance = sameAxis
                ? Math.min(SIDECAR_SKEW_TOLERANCE_MS, shiftToleranceMs)
                : shiftToleranceMs;

        for (LyricLine line : lyricLines) {
            String value = values.get(line.timestamp);
            if (value == null) value = findNearbySecondary(values, line.timestamp, nearestTolerance);
            if (value == null || value.isEmpty()) continue;
            if (translation && line.translationText == null) line.translationText = value;
            if (!translation && line.romanizationText == null) line.romanizationText = value;
        }
    }

    /** 把一份普通 LRC 文本转成「时间戳 → 文本」的侧车表，跳过 QQ 的 {@code //} 空占位。 */
    private static Map<Long, String> sidecarValues(List<LyricLine> secondary) {
        Map<Long, String> values = new HashMap<>();
        for (LyricLine line : secondary) {
            String text = line.lyric == null ? "" : line.lyric.trim();
            if (text.isEmpty() || text.equals("//")) continue;
            if (!values.containsKey(line.timestamp)) values.put(line.timestamp, text);
        }
        return values;
    }

    private static void applySecondaryExactFirst(List<LyricLine> secondary, List<LyricLine> lyricLines,
                                                 boolean translation, long toleranceMs) {
        applyExactFirst(sidecarValues(secondary), lyricLines, translation, toleranceMs);
    }

    /** VTT 侧车：先按 VTT 解析出时间戳，再走精确键优先对齐。 */
    private static void applyVttSidecar(String vtt, List<LyricLine> lyricLines, boolean translation) {
        if (vtt == null || vtt.trim().isEmpty() || lyricLines == null || lyricLines.isEmpty()) return;
        List<LyricLine> side = new ArrayList<>();
        try {
            parseVtt(vtt, "", "", side);
        } catch (Throwable ignored) {
            side.clear();
        }
        if (side.isEmpty()) side = parseSingleLine(replace(vtt));
        applyExactFirst(sidecarValues(side), lyricLines, translation, 1000L);
    }

    /** awlrc 侧车：与主轨同一套时间轴语义（行头是 {@code [mm:ss.ms]}，小数位是原样毫秒）。 */
    private static void applyAwlrcAlternateTrack(String content, List<LyricLine> lyricLines, boolean translation) {
        if (content == null || content.trim().isEmpty() || lyricLines == null || lyricLines.isEmpty()) return;

        Map<Long, String> values = new HashMap<>();
        for (String rawLine : content.replace("\uFEFF", "").split("\\r?\\n")) {
            Matcher matcher = AWLRC_LINE.matcher(rawLine.trim());
            if (!matcher.matches()) continue;
            String text = replace(matcher.group(3)).trim();
            if (text.isEmpty()) continue;
            long timestamp = parseAwlrcTimestamp(matcher.group(1), matcher.group(2));
            if (!values.containsKey(timestamp)) values.put(timestamp, text);
        }
        applyExactFirst(values, lyricLines, translation, 1000L);
    }

    /**
     * awlrc 行头转毫秒。
     *
     * <p>字段段按 {@code :} 切分后左侧补零到三段；小数段是<b>原样毫秒</b>而不是十进制小数，
     * 所以直接除 1000 而<b>不</b>按位数补零——读成百分秒会把这类行整体前移最多 900 毫秒。</p>
     */
    static long parseAwlrcTimestamp(String fields, String fraction) {
        try {
            String[] parts = fields.split(":");
            long hours = 0L;
            long minutes = 0L;
            long seconds;
            if (parts.length == 1) {
                seconds = Long.parseLong(parts[0]);
            } else if (parts.length == 2) {
                minutes = Long.parseLong(parts[0]);
                seconds = Long.parseLong(parts[1]);
            } else {
                hours = Long.parseLong(parts[parts.length - 3]);
                minutes = Long.parseLong(parts[parts.length - 2]);
                seconds = Long.parseLong(parts[parts.length - 1]);
            }
            long millis = Long.parseLong(fraction);
            return Math.max(0L, (hours * 3600L + minutes * 60L + seconds) * 1000L + millis);
        } catch (RuntimeException failure) {
            return 0L;
        }
    }

    // ── VTT / awlrc 的辅助实现结束 ───────────────────────────────────────────

    /** TTML 解析中转:词表、待拼接前缀,以及行级的翻译/罗马音。 */
    private static final class TtmlCollector {
        private final List<TimedText> words = new ArrayList<>();
        private String pendingPrefix = "";
        private String translation;
        private String romanization;

        private void appendText(String text) {
            if (text == null || text.isEmpty()) return;
            if (words.isEmpty()) pendingPrefix += text;
            else words.get(words.size() - 1).text += text;
        }

        private void appendSpace() {
            if (words.isEmpty()) {
                if (!pendingPrefix.isEmpty() && !pendingPrefix.endsWith(" ")) pendingPrefix += " ";
                return;
            }
            TimedText last = words.get(words.size() - 1);
            if (!last.text.endsWith(" ")) last.text += " ";
        }

        private void addWord(String text, long start, long duration) {
            if (text == null || text.isEmpty()) return;
            if (duration <= 0L) {
                appendText(text);
                return;
            }
            words.add(new TimedText(pendingPrefix + text, start, duration));
            pendingPrefix = "";
        }
    }

    private static long normalizeWordStart(long lineStart, long lineDuration, long wordStart) {
        if (wordStart >= lineStart) return wordStart;
        // 一些增强歌词使用相对行首毫秒，网易云 YRC 通常使用绝对毫秒；兼容两者。
        if (wordStart >= 0L && (lineDuration <= 0L || wordStart <= lineDuration + 1000L)) return lineStart + wordStart;
        return lineStart;
    }

    private static void addWords(LyricLine line, List<TimedText> words) {
        for (TimedText word : words) {
            if (word.text != null && !word.text.isEmpty()) {
                LyricLine.Word added = new LyricLine.Word(word.text, Math.max(0L, word.start), Math.max(0L, word.duration));
                added.background = word.background;
                line.words.add(added);
            }
        }
    }

    private static void inferLineDurations(List<LyricLine> lines, long trackDurationMs) {
        for (int i = 0; i < lines.size(); i++) {
            LyricLine line = lines.get(i);
            long next = i + 1 < lines.size() ? lines.get(i + 1).timestamp : trackDurationMs;
            if (line.duration <= 0L && next > line.timestamp) line.duration = next - line.timestamp;
            if (line.duration <= 0L) line.duration = Math.max(1200L, line.lyric.codePointCount(0, line.lyric.length()) * 180L);
        }
    }

    private static void normalizeWordDurations(List<LyricLine> lines) {
        for (LyricLine line : lines) {
            if (line.words.isEmpty()) continue;
            List<LyricLine.Word> normalized = new ArrayList<>();
            long lineEnd = line.timestamp + Math.max(1L, line.duration);
            for (int i = 0; i < line.words.size(); i++) {
                LyricLine.Word word = line.words.get(i);
                long start = Math.max(line.timestamp, word.timestamp);
                long nextStart = i + 1 < line.words.size() ? Math.max(start + 1L, line.words.get(i + 1).timestamp) : lineEnd;
                long duration = word.duration > 0L ? word.duration : nextStart - start;
                if (lineEnd > start) duration = Math.min(duration, lineEnd - start);
                LyricLine.Word copy = new LyricLine.Word(word.word, start, Math.max(1L, duration));
                copy.background = word.background;
                normalized.add(copy);
            }
            line.words.clear();
            line.words.addAll(normalized);
        }
    }

    private static long parseTimestamp(Matcher matcher) {
        // 整秒形式 [mm:ss] 的小数组为 null，按 0 毫秒。
        return parseTimestamp(matcher.group(1), matcher.group(2), matcher.group(3));
    }

    private static long parseTimestamp(String minutes, String seconds, String fraction) {
        if (fraction == null) {
            return Long.parseLong(minutes) * 60000L + Long.parseLong(seconds) * 1000L;
        }
        long millis = Long.parseLong(fraction);
        if (fraction.length() == 1) millis *= 100L;
        else if (fraction.length() == 2) millis *= 10L;
        return Long.parseLong(minutes) * 60000L + Long.parseLong(seconds) * 1000L + millis;
    }

    private static final class TimedText {
        private String text;
        private final long start;
        private final long duration;
        /** 这一段来自 {@code ttm:role="x-bg"} 的和声 span。 */
        private boolean background;

        private TimedText(String text, long start, long duration) {
            this.text = text;
            this.start = start;
            this.duration = duration;
        }
    }
}

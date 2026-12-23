package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.screens.ncm.LyricLine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.List;

/** Align complete sequences, not bags of chorus lines; independently validate the clock. */
final class LyricContentCheck {
    static final double ACCEPT_THRESHOLD = 0.76;
    static final int MIN_LINES_FOR_VERDICT = 4;
    private static final int MAX_LINES = 240;  // cap quadratic work; never verify a truncated song
    private static final int MAX_LINE_CHARS = 240;
    private static final long MAX_TIMESTAMP_MS = 86_400_000;

    /** 商业声明行的行长上限：正常歌词行很少整行都是职务/平台声明。 */
    private static final int META_LINE_MAX_LENGTH = 30;

    /** 行首冒号锚定的制作人员表（作词：/作曲：/编曲：/Lyricist: …）。 */
    private static final java.util.regex.Pattern CREDIT_LINE = java.util.regex.Pattern.compile(
            "^\\s*(作词|作詞|作曲|编曲|編曲|填詞|填词|填曲|改编|改編|原曲|翻唱|原唱"
                    + "|制作人|製作人|混音|母带|母帶|監製|监制|和声|和聲|吉他|贝斯|貝斯"
                    + "|键盘|鍵盤|鼓|鼓手|弦乐|弦樂|配唱|录音|錄音|录混|錄混|录音棚|錄音棚"
                    + "|混音师|混音師|母带师|母帶師|企划|企劃|出品|发行|發行|版权|版權"
                    + "|独家|獨家|OP|SP|ED|Lyricist|Composer|Producer|Arranger"
                    + "|Mixing|Mastering|Vocal|Guitar|Bass|Piano|Drums)"
                    + "\\s*[:：]",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE
                    | java.util.regex.Pattern.UNICODE_CHARACTER_CLASS);

    /** 商业/平台声明关键词：短行命中即剔除。与歌词内容撞车的词（「独家记忆」这类歌名片段）靠行长上限挡。 */
    private static final String[] META_KEYWORDS = {
            "独家", "獨家", "版权", "版權", "未经许可", "未經許可", "禁止翻唱", "翻唱必究",
            "音乐平台", "音樂平台", "云音乐", "雲音樂", "官方渠道", "正版授权", "正版的音樂",
            "歌词组", "歌詞組", "歌词提供", "歌詞提供", "lyric provider", "lyrics by",
            "www.", "http://", "https://", " powered by",
    };


    private LyricContentCheck() {}

    enum Verdict { VERIFIED, INSUFFICIENT, TEXT_CONFLICT, TIMING_CONFLICT }

    static final class Result {
        final Verdict verdict;
        final boolean accepted;
        final double score;
        final int referenceLines;
        final int candidateLines;
        final long offsetMs;
        final long driftMs;
        final int timingAnchors;
        final String reason;

        private Result(Verdict verdict, double score, int referenceLines, int candidateLines,
                       long offsetMs, long driftMs, int timingAnchors, String reason) {
            this.verdict = verdict;
            this.accepted = verdict == Verdict.VERIFIED || verdict == Verdict.INSUFFICIENT;
            this.score = score;
            this.referenceLines = referenceLines;
            this.candidateLines = candidateLines;
            this.offsetMs = offsetMs;
            this.driftMs = driftMs;
            this.timingAnchors = timingAnchors;
            this.reason = reason;
        }

        static Result insufficient(int referenceLines, int candidateLines) {
            return new Result(Verdict.INSUFFICIENT, -1.0, referenceLines, candidateLines, 0, 0, 0,
                    "too few comparable lines");
        }

        String describe() {
            return String.format(java.util.Locale.ROOT,
                    "%s: %s (score %.3f, ref %d / cand %d lines, %d anchors, offset %+dms, drift %+dms)",
                    verdict, reason, score, referenceLines, candidateLines, timingAnchors, offsetMs, driftMs);
        }
    }

    private record Line(String text, long timestamp) {}
    private record Pair(int ref, int candidate) {}
    private record Alignment(double score, List<Pair> matches) {}

    static Result check(List<LyricLine> reference, List<LyricLine> candidate) {
        List<Line> ref = bodyLines(reference);
        List<Line> cand = bodyLines(candidate);
        int n = ref.size(), m = cand.size();
        if (n < MIN_LINES_FOR_VERDICT || m < MIN_LINES_FOR_VERDICT) return Result.insufficient(n, m);
        if (n > MAX_LINES || m > MAX_LINES) {
            return result(Verdict.INSUFFICIENT, -1, n, m, 0, 0, 0, "too many lines to verify");
        }
        if (disjointScripts(ref, cand)) {
            return result(Verdict.INSUFFICIENT, -1, n, m, 0, 0, 0, "incomparable writing systems");
        }

        Map<String, Integer> refCounts = counts(ref);
        Map<String, Integer> candCounts = counts(cand);
        Alignment ordered = align(ref, cand, refCounts, candCounts, false);
        if (ordered.score < ACCEPT_THRESHOLD) {
            ordered = align(ref, cand, refCounts, candCounts, true);
        }
        if (ordered.score < ACCEPT_THRESHOLD) {
            return result(Verdict.TEXT_CONFLICT, ordered.score, n, m, 0, 0, 0,
                    "low bidirectional coverage or changed section order/repeats");
        }

        // Repeated refrain occurrences participate in text matching, but only unique, substantial
        // exact lines serve as timing anchors. This prevents alignment to the wrong chorus.
        List<Pair> anchors = new ArrayList<>();
        Set<Long> refTimes = new HashSet<>();
        Set<Long> candTimes = new HashSet<>();
        for (Pair match : ordered.matches) {
            Line r = ref.get(match.ref), c = cand.get(match.candidate);
            if (!r.text.equals(c.text) || r.text.length() < 4 || r.timestamp < 0 || c.timestamp < 0
                    || r.timestamp > MAX_TIMESTAMP_MS || c.timestamp > MAX_TIMESTAMP_MS
                    || refCounts.get(r.text) != 1 || candCounts.get(c.text) != 1
                    || refTimes.contains(r.timestamp) || candTimes.contains(c.timestamp)) continue;
            refTimes.add(r.timestamp);
            candTimes.add(c.timestamp);
            anchors.add(match);
        }
        int count = anchors.size();
        if (count < 4) {
            return result(Verdict.INSUFFICIENT, ordered.score, n, m, 0, 0, count, "too few unique timing anchors");
        }
        if (!monotonic(ref)) {
            return result(Verdict.INSUFFICIENT, ordered.score, n, m, 0, 0, count, "unordered reference timestamps");
        }
        if (!monotonic(cand)) {
            return result(Verdict.TIMING_CONFLICT, ordered.score, n, m, 0, 0, count, "unordered candidate timestamps");
        }
        long[] offsets = new long[count];
        long first = ref.get(anchors.get(0).ref).timestamp;
        long last = ref.get(anchors.get(count - 1).ref).timestamp;
        for (int i = 0; i < count; i++) {
            Pair pair = anchors.get(i);
            offsets[i] = cand.get(pair.candidate).timestamp - ref.get(pair.ref).timestamp;
        }
        if (last - first < 12_000) {
            return result(Verdict.INSUFFICIENT, ordered.score, n, m, 0, 0, count, "anchors cover less than 12s");
        }

        long offset = median(offsets, 0, count);
        int portion = Math.max(2, count / 3);
        long drift = median(offsets, count - portion, count) - median(offsets, 0, portion);
        long[] errors = new long[count];
        for (int i = 0; i < count; i++) errors[i] = Math.abs(offsets[i] - offset);
        Arrays.sort(errors);
        long p80 = errors[(int) Math.ceil(count * 0.80) - 1];

        if (Math.abs(offset) > 1_600 || Math.abs(drift) > 1_800 || p80 > 1_500) {
            String reason = Math.abs(offset) > 1_600 ? "large constant offset"
                    : Math.abs(drift) > 1_800 ? "timebase drift" : "piecewise timing disagreement";
            return result(Verdict.TIMING_CONFLICT, ordered.score, n, m, offset, drift, count,
                    reason + "; residual p80 " + p80 + "ms");
        }
        return result(Verdict.VERIFIED, ordered.score, n, m, offset, drift, count,
                "ordered text and timing agree; residual p80 " + p80 + "ms");
    }

    private static boolean monotonic(List<Line> lines) {
        long previous = -1;
        for (Line line : lines) {
            if (line.timestamp < 0) continue;
            if (line.timestamp < previous) return false;
            previous = line.timestamp;
        }
        return true;
    }

    private static Result result(Verdict verdict, double score, int n, int m, long offset,
                                 long drift, int anchors, String reason) {
        return new Result(verdict, score, n, m, offset, drift, anchors, reason);
    }

    private static long median(long[] input, int from, int to) {
        long[] copy = Arrays.copyOfRange(input, from, to);
        Arrays.sort(copy);
        int midpoint = copy.length / 2;
        return copy.length % 2 == 1 ? copy[midpoint] : (copy[midpoint - 1] + copy[midpoint]) / 2;
    }

    private static Map<String, Integer> counts(List<Line> lines) {
        Map<String, Integer> counts = new HashMap<>();
        for (Line line : lines) counts.merge(line.text, 1, Integer::sum);
        return counts;
    }

    private static double lineWeight(Line line, Map<String, Integer> counts) {
        return Math.min(1, line.text.length() / 6.0) / Math.sqrt(counts.get(line.text));
    }

    private static Alignment align(List<Line> ref, List<Line> cand,
                                   Map<String, Integer> refCounts, Map<String, Integer> candCounts, boolean fuzzy) {
        int n = ref.size(), m = cand.size();
        double[] rw = new double[n + 1], cw = new double[m + 1];
        String[] refJoined = adjacentText(ref), candJoined = adjacentText(cand);
        for (int i = 1; i <= n; i++) rw[i] = lineWeight(ref.get(i - 1), refCounts);
        for (int j = 1; j <= m; j++) cw[j] = lineWeight(cand.get(j - 1), candCounts);
        double[][] dp = new double[n + 1][m + 1];
        byte[][] step = new byte[n + 1][m + 1];
        int[][] editScratch = fuzzy ? new int[2][MAX_LINE_CHARS + 1] : null;
        for (int i = 1; i <= n; i++) {
            String a = ref.get(i - 1).text;
            for (int j = 1; j <= m; j++) {
                String b = cand.get(j - 1).text;
                if (dp[i - 1][j] >= dp[i][j - 1]) { dp[i][j] = dp[i - 1][j]; step[i][j] = 1; }
                else { dp[i][j] = dp[i][j - 1]; step[i][j] = 2; }
                double quality = a.equals(b) ? 1 : fuzzy ? editQuality(a, b, editScratch) : 0;
                double pair = dp[i - 1][j - 1] + quality * (rw[i] + cw[j]);
                if (quality > 0 && pair >= dp[i][j]) { dp[i][j] = pair; step[i][j] = 3; }

                // Flexible but one-use alignment for provider differences in line wrapping.
                if (i > 1 && b.equals(refJoined[i])) {
                    double merged = dp[i - 2][j - 1] + 0.98 * (rw[i - 1] + rw[i] + cw[j]);
                    if (merged > dp[i][j]) { dp[i][j] = merged; step[i][j] = 4; }
                }
                if (j > 1 && a.equals(candJoined[j])) {
                    double merged = dp[i - 1][j - 2] + 0.98 * (rw[i] + cw[j - 1] + cw[j]);
                    if (merged > dp[i][j]) { dp[i][j] = merged; step[i][j] = 5; }
                }
            }
        }
        List<Pair> matches = new ArrayList<>();
        int i = n, j = m;
        while (i > 0 && j > 0) {
            switch (step[i][j]) {
                case 1 -> i--;
                case 2 -> j--;
                case 3 -> { matches.add(new Pair(i - 1, j - 1)); i--; j--; }
                case 4 -> { i -= 2; j--; }
                case 5 -> { i--; j -= 2; }
                default -> throw new IllegalStateException("invalid alignment trace");
            }
        }
        java.util.Collections.reverse(matches);
        return new Alignment(dp[n][m] / (Arrays.stream(rw).sum() + Arrays.stream(cw).sum()), matches);
    }

    private static String[] adjacentText(List<Line> lines) {
        String[] joined = new String[lines.size() + 1];
        for (int i = 2; i <= lines.size(); i++) {
            Line a = lines.get(i - 2), b = lines.get(i - 1);
            // Don't merge lyric sections separated by a long pause.
            if (b.timestamp - a.timestamp <= 12_000) joined[i] = a.text + b.text;
        }
        return joined;
    }

    private static double editQuality(String a, String b, int[][] scratch) {
        int max = Math.max(a.length(), b.length());
        if (max < 7) return 0;
        int limit = Math.min(4, max / 7);
        if (Math.abs(a.length() - b.length()) > limit
                || !a.regionMatches(0, b, 0, 2)
                   && !a.regionMatches(a.length() - 2, b, b.length() - 2, 2)) return 0;

        int[] previous = scratch[0], current = scratch[1];
        Arrays.fill(previous, 0, Math.min(limit + 2, b.length() + 1), limit + 1);
        for (int j = 0; j <= Math.min(limit, b.length()); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int low = Math.max(1, i - limit), high = Math.min(b.length(), i + limit);
            current[low - 1] = low == 1 ? i : limit + 1;
            int best = current[low - 1];
            for (int j = low; j <= high; j++) {
                current[j] = Math.min(Math.min(previous[j] + 1, current[j - 1] + 1),
                        previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                best = Math.min(best, current[j]);
            }
            if (high < b.length()) current[high + 1] = limit + 1;
            if (best > limit) return 0;
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        int distance = previous[b.length()];
        return distance <= limit ? 1 - distance / (double) max : 0;
    }

    private static java.util.EnumMap<Character.UnicodeScript, Integer> scriptCounts(List<Line> lines) {
        var counts = new java.util.EnumMap<Character.UnicodeScript, Integer>(Character.UnicodeScript.class);
        for (Line line : lines) line.text.codePoints().filter(Character::isLetter).forEach(point -> {
            var script = Character.UnicodeScript.of(point);
            if (script != Character.UnicodeScript.COMMON && script != Character.UnicodeScript.INHERITED) {
                counts.merge(script, 1, Integer::sum);
            }
        });
        return counts;
    }

    private static boolean disjointScripts(List<Line> left, List<Line> right) {
        var a = scriptCounts(left);
        var b = scriptCounts(right);
        if (a.isEmpty() || b.isEmpty()) return false;
        int leftLength = a.values().stream().mapToInt(Integer::intValue).sum();
        int rightLength = b.values().stream().mapToInt(Integer::intValue).sum();
        for (var entry : a.entrySet()) {
            if (entry.getValue() * 5 >= leftLength && b.getOrDefault(entry.getKey(), 0) * 5 >= rightLength)
                return false;
        }
        return true;
    }

    private static List<Line> bodyLines(List<LyricLine> lines) {
        List<Line> body = new ArrayList<>();
        if (lines == null) return body;
        for (LyricLine line : lines) {
            if (line == null || line.lyric == null || line.isBreakLine) continue;
            String text = line.lyric.trim();
            if (text.isEmpty() || isCreditLine(text) || isMetaLine(text) || isPlaceholderLine(text)) continue;
            // Never silently reduce very long input to a prefix, which could make unrelated lines tie.
            if (text.length() > MAX_LINE_CHARS) continue;
            String normalized = LyricMatchText.normalize(java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC));
            if (!normalized.isEmpty() && normalized.length() <= MAX_LINE_CHARS)
                body.add(new Line(normalized, line.timestamp));
            if (body.size() > MAX_LINES) break;
        }
        return body;
    }

    /** 行首冒号锚定的职务表。 */
    static boolean isCreditLine(String text) {
        if (text == null || text.isEmpty()) return false;
        return CREDIT_LINE.matcher(text).find();
    }

    /** 命中商业/平台声明关键词的短行。 */
    static boolean isMetaLine(String text) {
        if (text == null || text.isEmpty()) return false;
        if (text.length() > META_LINE_MAX_LENGTH) return false;
        String lowered = text.toLowerCase(java.util.Locale.ROOT);
        for (String keyword : META_KEYWORDS) {
            if (lowered.startsWith(keyword.trim()) || lowered.startsWith("本" + keyword) || lowered.startsWith("由" + keyword)) return true;
        }
        return false;
    }

    /** 「纯音乐，请欣赏」这类恒在占位行：去掉全部非字母数字后恰好等于固定口吻之一。 */
    static boolean isPlaceholderLine(String text) {
        if (text == null) return false;
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (Character.isLetterOrDigit(character)) builder.append(Character.toLowerCase(character));
        }
        String flat = builder.toString();
        if (flat.isEmpty()) return false;
        return flat.equals("纯音乐") || flat.equals("纯音乐请欣赏") || flat.equals("纯音乐请您欣赏")
                || flat.equals("没有填词的纯音乐") || flat.equals("instrumental");
    }
}

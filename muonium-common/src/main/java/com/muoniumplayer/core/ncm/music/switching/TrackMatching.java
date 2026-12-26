package com.muoniumplayer.core.ncm.music.switching;

import com.muoniumplayer.core.ncm.gdstudio.GdStudioMusicService;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 换源、解灰、封面和外部曲目识别共用的检索规则。搜索只在后台执行，不改播放状态。 */
public final class TrackMatching {
    private TrackMatching() {}

    /** UNM {@code find.js} 的艺人累计长度上限。 */
    private static final int ARTIST_KEYWORD_BUDGET = 15;
    private static final Pattern COVER_NOISE = Pattern.compile(
            "[（(]\\s*(?:cover|翻自)\\s*[:：]?[^）)]*[）)]", Pattern.CASE_INSENSITIVE);
    private static final long DURATION_CLOSE_ABS_MILLIS = 10_000L;
    /** 时长按比例放行的上限（15%），小于一律按绝对值。 */
    private static final double DURATION_CLOSE_RATIO = 0.15;
    /** 任何一侧时长未知时，相似度必须过这条线。 */
    private static final double MIN_SCORE_WITHOUT_DURATION = 0.85;
    /** 每源搜索取回的结果条数。 */
    private static final int SEARCH_LIMIT = 10;
    /** 一次 GD 尝试 = 一次搜索 + 一到多次取流，额度不够就整个跳过。 */
    private static final int GD_MIN_BUDGET = 12;

    // ── UNM find.js：关键词构造 ─────────────────────────────────────────────

    /** 清掉 {@code （cover:xxx）}/{@code （翻自xxx）} 这类会把检索带偏的后缀。 */
    public static String cleanTitle(String name) {
        return COVER_NOISE.matcher(safe(name)).replaceAll("").trim();
    }

    /**
     * 艺人列表按 UNM 的 {@code limit()} 截断：累计长度超过 15 就停，但至少留一个。
     *
     * <p>为什么要截：合唱曲的艺人可能有七八个，全拼进关键词之后没有任何平台搜得到。</p>
     */
    public static String keywordArtists(Music music) {
        if (music == null) return "";
        List<String> names = new ArrayList<String>();
        List<Artist> artists = music.getArtists();
        if (artists != null) {
            for (Artist artist : artists) {
                if (artist == null) continue;
                String name = safe(artist.getName()).trim();
                if (name.isEmpty() || "Unknown".equalsIgnoreCase(name)) continue;
                names.add(name);
            }
        }
        if (names.isEmpty()) return "";

        StringBuilder builder = new StringBuilder();
        int used = 0;
        for (String name : names) {
            if (used + name.length() > ARTIST_KEYWORD_BUDGET && builder.length() > 0) break;
            if (builder.length() > 0) builder.append(' ');
            builder.append(name);
            used += name.length();
        }
        return builder.toString();
    }

    /**
     * 检索关键词。
     *
     * <p>UNM 拼的是 {@code "曲名 - 艺人A / 艺人B"}；这里去掉了 {@code -} 与 {@code /} 两个分隔符，
     * 只保留同样的词。原因是本项目的三条搜索后端（酷狗 / QQ / GD）都是关键词匹配，
     * 分隔符只会成为额外的噪声 token，而词本身完全一致。</p>
     */
    public static String searchQuery(String title, String artist) {
        String name = safe(title).trim();
        String performer = safe(artist).trim();
        return performer.isEmpty() ? name : name + ' ' + performer;
    }

    // ── 各源搜索 ────────────────────────────────────────────────────────────

    /**
     * 在一个源上搜一条曲目：先带艺人搜，空了就退纯曲名再搜一次。
     *
     * <p>平台之间的艺人写法差异（罗马音 / 团名 / 合唱顺序）比曲名差异大得多，
     * 这条降级与 {@link NeteaseGreyUnblocker} 用的是同一个理由。</p>
     */
    public static List<Music> searchPlatform(MusicPlatform platform, String keyword, String title, String artist) {
        if (Thread.currentThread().isInterrupted()) return List.of();
        List<Music> primary = safeSearch(platform, keyword);
        if (Thread.currentThread().isInterrupted()) return List.of();
        if (!primary.isEmpty()) return primary;
        if (artist.isEmpty() || keyword.equals(title)) return primary;
        return safeSearch(platform, title);
    }

    private static List<Music> safeSearch(MusicPlatform platform, String keyword) {
        try {
            if (platform == MusicPlatform.GD) return searchGd(keyword);
            List<Music> found = MusicServices.search(platform, keyword, SEARCH_LIMIT);
            return found == null ? new ArrayList<Music>() : found;
        } catch (Throwable failure) {
            System.err.println("[Music/Switch] " + platform + " 搜索失败: " + failure);
            return new ArrayList<Music>();
        }
    }

    /** GD 走静默链：不弹搜索失败的灵动岛提示，额度与健康度不够就整个跳过。 */
    private static List<Music> searchGd(String keyword) {
        String platform = GdStudioSourceSettings.getPlatform();
        if (platform.isEmpty()) return new ArrayList<Music>();
        try {
            GdStudioMusicService.Health health = GdStudioMusicService.getHealth(platform);
            if (health == null || health.unsupported || health.cooling) return new ArrayList<Music>();
            if (GdStudioMusicService.remainingRequestBudget() < GD_MIN_BUDGET) return new ArrayList<Music>();
            GdStudioMusicService.SearchOutcome outcome = GdStudioMusicService.searchWithFallback(
                    platform, keyword, Math.min(20, SEARCH_LIMIT), 1);
            if (outcome == null || outcome.isEmpty()) return new ArrayList<Music>();
            String servedSource = outcome.source.isEmpty() ? platform : outcome.source;
            List<Music> result = new ArrayList<Music>();
            for (GdStudioMusicService.GdTrack track : outcome.tracks) {
                Music adapted = Music.fromGdTrack(track, servedSource);
                if (adapted != null) result.add(adapted);
            }
            return result;
        } catch (Throwable failure) {
            System.err.println("[Music/Switch] GD 换源搜索失败: " + failure);
            return new ArrayList<Music>();
        }
    }

    /**
     * 一条候选能不能收，以及排名分数（0 表示淘汰）。
     *
     * <p>这是整条流水线唯一需要单测的判据，保持纯函数。</p>
     */
    public static double acceptanceScore(String name, String artist, long durationMillis,
                                  String candName, String candArtist, long candDurationMillis) {
        double score = songSimilarity(name, artist, candName, candArtist);
        if (score <= 0.0) return 0.0;
        if (durationMillis > 0L && candDurationMillis > 0L) {
            if (!isDurationClose(durationMillis, candDurationMillis)) return 0.0;
        } else if (score < MIN_SCORE_WITHOUT_DURATION) {
            // 任何一侧没有时长信息（GD 搜索、解码失败的曲目）时，时长闸门形同虚设，抬线防错配。
            return 0.0;
        }
        return score;
    }

    /** 归一化：小写 + 只保留字母数字（汉字、假名都算字母），把 Live/括号/feat. 之类的符号噪音剃掉。 */
    static String normalizeText(String value) {
        if (value == null) return "";
        String lowered = value.toLowerCase(Locale.ROOT);
        StringBuilder builder = new StringBuilder(lowered.length());
        for (int index = 0; index < lowered.length(); index++) {
            char character = lowered.charAt(index);
            if (Character.isLetterOrDigit(character)) builder.append(character);
        }
        return builder.toString();
    }

    /** Levenshtein 相似度：1 - 编辑距离 / 较长串长度；距离不小于较长串时记 0。 */
    static double similarityScore(String left, String right) {
        String a = normalizeText(left);
        String b = normalizeText(right);
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        if (a.equals(b)) return 1.0;
        int maxLen = Math.max(a.length(), b.length());
        int distance = levenshtein(a, b);
        if (distance >= maxLen) return 0.0;
        return 1.0 - (double) distance / (double) maxLen;
    }

    /** 综合相似度：曲名 0.7 + 艺人 0.3；任一侧艺人缺失时只按曲名。 */
    static double songSimilarity(String name, String artist, String candName, String candArtist) {
        double nameScore = similarityScore(name, candName);
        if (nameScore <= 0.0) return 0.0;
        String normalizedArtist = normalizeText(artist);
        String normalizedCandArtist = normalizeText(candArtist);
        if (normalizedArtist.isEmpty() || normalizedCandArtist.isEmpty()) return nameScore;
        double artistScore = similarityScore(artist, candArtist);
        return nameScore * 0.7 + artistScore * 0.3;
    }

    static int levenshtein(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int deletion = previous[j] + 1;
                int insertion = current[j - 1] + 1;
                int substitution = previous[j - 1] + cost;
                current[j] = Math.min(Math.min(deletion, insertion), substitution);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    /** 时长闸门：差 ≤10 秒，或 ≤原时长的 15%（下限同样是 10 秒）。任何一侧未知都放行给打分线。 */
    static boolean isDurationClose(long originalMillis, long candidateMillis) {
        if (originalMillis <= 0L || candidateMillis <= 0L) return true;
        long diff = Math.abs(originalMillis - candidateMillis);
        if (diff <= DURATION_CLOSE_ABS_MILLIS) return true;
        long maxAllowed = Math.max(DURATION_CLOSE_ABS_MILLIS, (long) (originalMillis * DURATION_CLOSE_RATIO));
        return diff <= maxAllowed;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}

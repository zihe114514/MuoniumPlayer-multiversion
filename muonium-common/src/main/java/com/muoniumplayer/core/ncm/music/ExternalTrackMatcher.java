package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.lyrics.LyricMatchScore;
import com.muoniumplayer.core.ncm.music.lyrics.LyricMatchText;
import com.muoniumplayer.core.ncm.music.switching.TrackMatching;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.*;

/** Matches external playback metadata to a recording, not merely to a search title. */
final class ExternalTrackMatcher {
    private static final MusicPlatform[] MATCH_ORDER = {
            MusicPlatform.NETEASE, MusicPlatform.KUGOU, MusicPlatform.BILIBILI};
    private static final ThreadPoolExecutor SEARCH = new ThreadPoolExecutor(3, 3, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(6), runnable -> {
                Thread t = new Thread(runnable, "Muonium-external-track");
                t.setDaemon(true);
                return t;
            });
    private static final long SEARCH_BUDGET_MS = 2100;
    /** 没匹配上时的记性：同一首别反复去搜。 */
    private static final long NEGATIVE_TTL_MS = 15_000L;
    /** 命中项的存活时间。曲库里同一首歌不会变，但换版本、上下架要能跟得上。 */
    private static final long POSITIVE_TTL_MS = 6L * 60L * 60L * 1_000L;
    private static final int CACHE_LIMIT = 96;

    /** 一条曲目的解析结论。{@code music == null} 表示"搜过了，没有"。 */
    private static final class Entry {
        final Music music;
        final long resolvedAtMs;
        final MusicPlatform platform;

        Entry(Music music, long resolvedAtMs, MusicPlatform platform) {
            this.music = music;
            this.resolvedAtMs = resolvedAtMs;
            this.platform = platform;
        }
    }

    private static final Map<String, Entry> CACHE = new ConcurrentHashMap<String, Entry>();

    /** 最近一次匹配是哪个平台答上的；只进日志与状态文案。 */
    private static volatile MusicPlatform matchedPlatform;

    static MusicPlatform lastMatchedPlatform() {
        return matchedPlatform;
    }

    private ExternalTrackMatcher() {
    }

    /**
     * 解析一条外部曲目。会联网，因此<b>只能在后台线程调用</b>。
     *
     * @return 匹配到的真曲目；确实搜不到时返回 {@code null}（调用方按"无词无封面"处理）
     */
    static Music resolve(ExternalSnapshot snapshot) {
        if (snapshot == null || !snapshot.hasSession()) return null;
        String title = snapshot.title().trim();
        if (title.isEmpty()) return null;

        String key = cacheKey(snapshot);
        long now = System.currentTimeMillis();
        Entry cached = CACHE.get(key);
        if (cached != null && isStillValid(cached, now)) {
            matchedPlatform = cached.platform;
            return cached.music;
        }

        Match choice = search(snapshot, TrackMatching::searchPlatform);
        Music matched = choice == null ? null : choice.music;
        matchedPlatform = choice == null ? null : choice.platform;
        if (CACHE.size() > CACHE_LIMIT) CACHE.clear();   // 缓存只是加速，宁可全丢也别无界增长
        if (!Thread.currentThread().isInterrupted()) CACHE.put(key, new Entry(matched, now, choice == null ? null : choice.platform));
        if (matched == null) {
            System.out.println("[Music/SMTC] 曲库里没匹配到: " + title + " / " + snapshot.artist()
                    + "（外部时长 " + snapshot.durationMs() + "ms，问过 "
                    + MATCH_ORDER.length + " 个平台）");
        } else {
            System.out.println("[Music/SMTC] 匹配到真曲目: " + title + " -> " + matched.getStableKey()
                    + "（" + (matchedPlatform == null ? "?" : matchedPlatform.getDisplayName()) + "；" + choice.result.describe() + "）");
        }
        return matched;
    }

    /**
     * 拿去当检索关键词的「歌手」。
     *
     * <p>v2 起有两级后备：SMTC 的 Artist 常在浏览器源上空着（YouTube/B 站网页播放经常
     * 只填 Title，频道名塞在 Subtitle 里），这时用 Subtitle 顶上——它搜不准的概率远低于
     * 拿空关键词去搜。Artist 与 Subtitle 都空时再退到 AlbumArtist。</p>
     */
    static String artistHint(ExternalSnapshot snapshot) {
        String artist = primaryArtist(snapshot.normalizedArtist());
        if (!artist.isEmpty()) return artist;
        String subtitle = snapshot.subtitle() == null ? "" : snapshot.subtitle().trim();
        if (!subtitle.isEmpty()) return normalize(subtitle);
        return primaryArtist(normalize(snapshot.albumArtist()));
    }

    private static boolean isStillValid(Entry entry, long now) {
        long age = now - entry.resolvedAtMs;
        return entry.music == null ? age <= NEGATIVE_TTL_MS : age <= POSITIVE_TTL_MS;
    }

    record Match(Music music, MusicPlatform platform, LyricMatchScore.Result result) {}

    @FunctionalInterface
    interface TrackSearch {
        List<Music> load(MusicPlatform platform, String keyword, String title, String artist);
    }

    static Match search(ExternalSnapshot snapshot, TrackSearch lookup) {
        String title = snapshot.title().trim();
        String artist = snapshot.normalizedArtist().isEmpty() ? artistHint(snapshot) : snapshot.normalizedArtist();
        String queryArtist = primaryArtist(artist);
        String keyword = queryArtist.isEmpty() ? title : title + " " + queryArtist;
        var target = new LyricMatchScore.Target(title, artist, snapshot.album(), snapshot.durationMs());
        var completions = new ExecutorCompletionService<List<Match>>(SEARCH);
        var pending = new ArrayList<Future<List<Match>>>();
        var matches = new ArrayList<Match>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SEARCH_BUDGET_MS);
        try {
            for (MusicPlatform platform : MATCH_ORDER) {
                try {
                    pending.add(completions.submit(() -> rank(
                            lookup.load(platform, keyword, title, queryArtist), platform, target)));
                } catch (RejectedExecutionException busy) {
                    break;
                }
            }
            for (int i = 0; i < pending.size(); i++) {
                var ready = completions.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (ready == null) break;
                try { matches.addAll(ready.get()); }
                catch (ExecutionException e) {
                    System.err.println("[Music/SMTC] provider failed: " + e.getCause().getClass().getSimpleName());
                }
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            for (var item : pending) if (!item.isDone()) item.cancel(true);
            SEARCH.purge();
        }
        matches.sort(Comparator.<Match>comparingInt(m -> m.result.score).reversed()
                .thenComparingInt(m -> m.platform.ordinal()).thenComparing(m -> m.music.getStableKey()));
        if (matches.isEmpty()) return null;
        Match best = matches.get(0);
        for (int i = 1; i < matches.size() && best.result.score - matches.get(i).result.score < 6; i++) {
            Match other = matches.get(i);
            if (!compatibleEvidence(best, other)) {
                System.out.println("[Music/SMTC] ambiguous recording: " + best.result.describe());
                return null;
            }
        }
        return best;
    }

    private static List<Match> rank(List<Music> results, MusicPlatform platform, LyricMatchScore.Target target) {
        if (results == null || results.isEmpty()) return List.of();
        var found = new ArrayList<Match>();
        for (int i = 0; i < Math.min(results.size(), 10); i++) {
            Music candidate = results.get(i);
            if (candidate == null) continue;
            String artists = normalize(candidate.getArtistsName());
            if ("unknown".equals(artists)) artists = "";
            var result = LyricMatchScore.evaluate(target,
                    LyricMatchScore.Candidate.of(candidate.getName(), List.of(artists), album(candidate), candidate.getDuration()));
            boolean durationKnown = target.durationMillis > 0 && candidate.getDuration() > 0;
            boolean albumConfirmed = Boolean.TRUE.equals(result.albumMatched);
            if (result.accepted() && result.titleSimilarity >= .82
                    && ((result.artistMatched && !target.artist.isEmpty() && (durationKnown || albumConfirmed))
                        || (albumConfirmed && durationKnown && target.artist.isEmpty()))
                    && (!durationKnown || durationAgrees(candidate.getDuration(), target.durationMillis))) {
                found.add(new Match(candidate, platform, result));
            }
        }
        return found;
    }

    private static String album(Music music) {
        return music.getAlbum() == null ? "" : normalize(music.getAlbum().getName());
    }

    private static boolean compatibleEvidence(Match first, Match second) {
        Music a = first.music;
        Music b = second.music;
        if (a.getStableKey().equals(b.getStableKey())) return true;
        if (LyricMatchText.similarity(a.getName(), b.getName(), false) < .96
                || LyricMatchText.artistSimilarity(a.getArtistsName(), List.of(normalize(b.getArtistsName()))) < .92
                || a.getDuration() <= 0 || b.getDuration() <= 0
                || Math.abs(a.getDuration() - b.getDuration()) > 1200) return false;
        String leftAlbum = album(a);
        String rightAlbum = album(b);
        return !leftAlbum.isEmpty() && !rightAlbum.isEmpty()
                ? LyricMatchText.similarity(leftAlbum, rightAlbum, true) >= .75
                : first.platform != second.platform;
    }

    static boolean durationAgrees(long libraryDurationMs, long externalDurationMs) {
        if (externalDurationMs <= 0L) return true;
        if (libraryDurationMs <= 0L) return false;
        long tolerance = Math.min(4500L, Math.max(1250L, externalDurationMs / 65L));
        return Math.abs(libraryDurationMs - externalDurationMs) <= tolerance;
    }

    /**
     * 多艺人只取第一个。
     *
     * <p>SMTC 的艺人字段常是「A / B」或「A、B」，而曲库检索里带上第二个艺人反而会把
     * 正确的结果挤掉（搜索端的字段匹配比这严格得多）。这与外部那套 sidecar 的做法一致。</p>
     */
    static String primaryArtist(String normalizedArtist) {
        if (normalizedArtist == null || normalizedArtist.isEmpty()) return "";
        String[] separators = {" / ", "、", ",", "&", "/"};
        String value = normalizedArtist;
        for (String separator : separators) {
            int index = value.indexOf(separator);
            if (index > 0) value = value.substring(0, index);
        }
        return value.trim();
    }

    private static String cacheKey(ExternalSnapshot snapshot) {
        // 键与检索词同源（artistHint）：Artist 空而 Subtitle 有值的两首歌，必须各查各的。
        return snapshot.trackKey() + "|" + normalize(snapshot.album()) + "|" + artistHint(snapshot)
                + "|" + snapshot.trackNumber() + "|" + (snapshot.durationMs() / 250L);
    }

    static String normalize(String value) {
        if (value == null) return "";
        return value.trim().toLowerCase(Locale.ROOT).replace('　', ' ').replaceAll("\\s+", " ");
    }

    /** 只给测试与诊断用：清掉全部记性。 */
    static void clearCache() {
        CACHE.clear();
    }
}

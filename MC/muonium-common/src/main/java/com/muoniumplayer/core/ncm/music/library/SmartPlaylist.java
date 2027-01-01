package com.muoniumplayer.core.ncm.music.library;

import java.util.*;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.Track;

/** Stored as a rule, never as a copy of the current list of songs. */
public record SmartPlaylist(String id, String name, String keyword, Set<Condition> conditions,
                            boolean any, Sort sort, int limit) {
    public enum Condition {
        ONLINE("文件可用"), OFFLINE("文件失效"), STAR("已收藏"), NEVER("未播放"), PLAYED("播放过"),
        OFTEN("至少播放 5 次"), OLD("30 天没听"), RECENT("近 7 天添加"), LOSSLESS("FLAC / APE"),
        LONG("超过 4 分钟"), LYRICS("有本地歌词"), NO_LYRICS("缺本地歌词"), ART("有本地封面"), NO_ART("缺本地封面");
        public final String label;
        Condition(String label) { this.label = label; }
    }

    public enum Sort {
        ADDED("最近添加"), NAME("歌曲名称"), LAST("最近播放"), COUNT("播放次数"), DURATION("时长");
        public final String label;
        Sort(String label) { this.label = label; }
    }

    public record Listen(int count, long last) {
        static final Listen EMPTY = new Listen(0, 0);
    }

    public record Context(Set<String> stars, Map<String, Listen> plays, long now) {
        Listen history(Track track) { return plays.getOrDefault(track.key(), Listen.EMPTY); }
    }

    public SmartPlaylist {
        Objects.requireNonNull(id);
        Objects.requireNonNull(sort);
        name = name.strip();
        if (id.isBlank() || name.isEmpty() || name.length() > 40 || keyword.length() > 200 || limit < 0)
            throw new IllegalArgumentException("请填写 1 至 40 字的歌单名和有效条件");
        conditions = Set.copyOf(conditions);
        keyword = keyword.strip().toLowerCase(Locale.ROOT);
    }

    public boolean builtin() { return id.startsWith("preset:"); }

    public static final List<SmartPlaylist> PRESETS = List.of(
            preset("added", "最近添加", Sort.ADDED, Condition.ONLINE),
            preset("recent", "最近播放", Sort.LAST, Condition.PLAYED),
            preset("frequent", "最常播放", Sort.COUNT, Condition.PLAYED),
            preset("never", "从未播放", Sort.ADDED, Condition.NEVER),
            preset("old", "很久没听", Sort.LAST, Condition.OLD),
            preset("lossless", "FLAC 与 APE", Sort.NAME, Condition.LOSSLESS),
            preset("lyrics", "缺少本地歌词", Sort.NAME, Condition.NO_LYRICS),
            preset("art", "缺少本地封面", Sort.NAME, Condition.NO_ART));

    private static SmartPlaylist preset(String id, String name, Sort order, Condition condition) {
        return new SmartPlaylist("preset:" + id, name, "", EnumSet.of(Condition.ONLINE, condition), false,
                order, switch (id) { case "added", "recent", "frequent" -> 100; default -> 0; });
    }

    public boolean matches(Track track, Context context) {
        if (!keyword.isEmpty() && !(contains(track.title()) || contains(track.artist())
                || contains(track.album()) || contains(track.path().toString()))) return false;
        if (conditions.isEmpty()) return true;
        for (Condition condition : conditions) {
            if (accepts(condition, track, context) == any) return any;
        }
        return !any;
    }

    private boolean contains(String value) { return value.toLowerCase(Locale.ROOT).contains(keyword); }

    private static boolean accepts(Condition condition, Track t, Context context) {
        return switch (condition) {
            case ONLINE -> t.available();
            case OFFLINE -> !t.available();
            case STAR -> context.stars.contains(t.key());
            case PLAYED -> context.history(t).count > 0;
            case NEVER -> context.history(t).count == 0;
            case OFTEN -> context.history(t).count >= 5;
            case OLD -> context.history(t).last > 0 && context.now - context.history(t).last >= 30L * 86400000;
            case RECENT -> context.now - t.added() <= 7L * 86400000;
            case LOSSLESS -> {
                String path = t.path().toString().toLowerCase(Locale.ROOT);
                yield path.endsWith(".flac") || path.endsWith(".ape");
            }
            case LONG -> t.duration() > 240000;
            case LYRICS -> t.hasLyrics();
            case NO_LYRICS -> !t.hasLyrics();
            case ART -> t.hasCover();
            case NO_ART -> !t.hasCover();
        };
    }

    public Comparator<Track> comparator(Context context) {
        Comparator<Track> order = switch (sort) {
            case ADDED -> Comparator.comparingLong(Track::added).reversed();
            case NAME -> Comparator.comparing(Track::title, String.CASE_INSENSITIVE_ORDER);
            case LAST -> Comparator.<Track>comparingLong(t -> context.history(t).last).reversed();
            case COUNT -> Comparator.<Track>comparingInt(t -> context.history(t).count).reversed();
            case DURATION -> Comparator.comparingLong(Track::duration).reversed();
        };
        return order.thenComparing(Track::path);
    }
}

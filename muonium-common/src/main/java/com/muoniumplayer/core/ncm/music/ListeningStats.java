package com.muoniumplayer.core.ncm.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.io.File;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 本机收听统计：主页摘要、SPlayer 统计页和「反复聆听」的数据源。
 *
 * <p>计时挂在 {@link CloudMusic} 的播放会话上，口径与 {@link NeteasePlaybackHistoryReporter} 相同：
 * 会话从音频真正起播开始，每次采样只累计未暂停的那段，单步最多 1.5 秒（客户端卡住的一帧不能算成
 * 收听）。一首歌在一次会话里听满 30 秒或一半时长（取小者）才算播放了一次。</p>
 *
 * <p>只落在本机 {@link ConfigPaths#LISTENING_STATS}，不上传。写盘在后台线程，内容是锁内拍的快照；
 * 最多留 {@link #MAX_DAYS} 个有记录的日期键，曲目只留 {@link #MAX_TRACKS} 首（按次数、最近播放排序后截断）。</p>
 */
public final class ListeningStats {

    private static final long MAXIMUM_OBSERVED_STEP_NANOS = 1_500_000_000L;
    private static final long COUNT_THRESHOLD_MILLIS = 30_000L;
    /** 「连续收听」里一天至少要听这么多秒才算这一天听过。 */
    private static final long STREAK_DAY_SECONDS = 60L;
    private static final int MAX_DAYS = 120;
    private static final int MAX_TRACKS = 300;
    private static final int HOURS_PER_DAY = 24;

    private static final Object LOCK = new Object();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final File FILE = ConfigPaths.LISTENING_STATS;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(ListeningStats::flush, "MuoniumPlayer-ListeningStats-save"));
    }

    /** 磁盘上的记录已经读进内存。volatile：主页读数先在锁外看它，没读完就不进锁（不等磁盘）。 */
    private static volatile boolean loaded;
    private static volatile boolean loading;
    private static final List<Runnable> LOAD_CALLBACKS = new ArrayList<>();
    /** 日期（ISO）→ 当天实际收听秒数。 */
    private static final TreeMap<String, Long> LISTEN_SECONDS = new TreeMap<>();
    /** 日期（ISO）→ 当天新增收藏数。 */
    private static final TreeMap<String, Integer> NEW_LIKES = new TreeMap<>();
    /** 曲目稳定键 → 播放记录。 */
    private static final LinkedHashMap<String, TrackRecord> TRACKS = new LinkedHashMap<>();
    /** 合格播放会话开始时的本地小时；旧统计文件没有这组历史数据。 */
    private static final int[] PLAY_COUNTS_BY_HOUR = new int[HOURS_PER_DAY];
    private static Session session;

    private ListeningStats() {
    }

    /** 一首歌的播放次数与最后播放时间。 */
    public static final class TrackRecord {
        private final Music music;
        private int count;
        private long lastPlayed;

        private TrackRecord(Music music, int count, long lastPlayed) {
            this.music = music;
            this.count = count;
            this.lastPlayed = lastPlayed;
        }

        public Music getMusic() {
            return this.music;
        }

        public int getCount() {
            return this.count;
        }

        public long getLastPlayed() {
            return this.lastPlayed;
        }
    }

    /** 一天的实际收听秒数；日期使用本地时区的 ISO YYYY-MM-DD。 */
    public static final class DailyListen {
        public final String day;
        public final long listenedSeconds;

        private DailyListen(String day, long listenedSeconds) {
            this.day = day;
            this.listenedSeconds = listenedSeconds;
        }
    }

    /** 统计页榜单项。album/artist 行的 music 是用于封面与来源上下文的代表曲目。 */
    public static final class RankedItem {
        public final Music music;
        public final String title;
        public final String subtitle;
        public final long playCount;
        public final long lastPlayed;

        private RankedItem(Music music, String title, String subtitle, long playCount, long lastPlayed) {
            this.music = music;
            this.title = title;
            this.subtitle = subtitle;
            this.playCount = playCount;
            this.lastPlayed = lastPlayed;
        }
    }

    /** 单次绘制使用的内存快照；底层记录最多保留 300 首曲目。 */
    public static final class StatisticsSnapshot {
        public final int retainedTrackCount;
        public final int retainedAlbumCount;
        public final int retainedArtistCount;
        public final long retainedPlayCount;
        public final long retainedListenSeconds;
        public final List<DailyListen> daily;
        public final int[] hourlyPlayCounts;
        public final List<RankedItem> topSongs;
        public final List<RankedItem> topAlbums;
        public final List<RankedItem> topArtists;

        private StatisticsSnapshot(int retainedTrackCount, int retainedAlbumCount, int retainedArtistCount,
                                   long retainedPlayCount, long retainedListenSeconds,
                                   List<DailyListen> daily, int[] hourlyPlayCounts,
                                   List<RankedItem> topSongs, List<RankedItem> topAlbums,
                                   List<RankedItem> topArtists) {
            this.retainedTrackCount = retainedTrackCount;
            this.retainedAlbumCount = retainedAlbumCount;
            this.retainedArtistCount = retainedArtistCount;
            this.retainedPlayCount = retainedPlayCount;
            this.retainedListenSeconds = retainedListenSeconds;
            this.daily = Collections.unmodifiableList(new ArrayList<>(daily));
            this.hourlyPlayCounts = hourlyPlayCounts.clone();
            this.topSongs = Collections.unmodifiableList(new ArrayList<>(topSongs));
            this.topAlbums = Collections.unmodifiableList(new ArrayList<>(topAlbums));
            this.topArtists = Collections.unmodifiableList(new ArrayList<>(topArtists));
        }
    }

    private static final class Session {
        private final Music song;
        private final AudioPlayer player;
        private final int startedHour;
        private long lastObservedNanos;
        private long playedNanos;

        private Session(Music song, AudioPlayer player, long now, int startedHour) {
            this.song = song;
            this.player = player;
            this.lastObservedNanos = now;
            this.startedHour = startedHour;
        }
    }

    // ------------------------------------------------------------------
    // 播放会话（由 CloudMusic 调用）
    // ------------------------------------------------------------------

    /** 音频真正起播后开始一次会话；上一首若没有正常收尾，先按「被替换」结掉。 */
    public static void start(Music song, AudioPlayer player) {
        if (song == null || player == null) return;
        synchronized (LOCK) {
            finishLocked(null);
            session = new Session(song, player, System.nanoTime(), LocalTime.now().getHour());
        }
    }

    /** 采样正在播放的会话；暂停期间不累计。 */
    public static void observe(AudioPlayer player) {
        if (player == null) return;
        synchronized (LOCK) {
            if (session != null && session.player == player) sampleLocked(session, System.nanoTime());
        }
    }

    /** 结束会话：把这次的收听时长记到今天，够阈值就给这首歌记一次播放。 */
    public static void finish(AudioPlayer player) {
        synchronized (LOCK) {
            finishLocked(player);
        }
    }

    /** 收藏成功后记一次；只存本机统计，不上传。 */
    public static void noteLiked() {
        adjustLikes(1);
    }

    /** 收藏请求失败回滚本地的乐观统计，不影响已经成功过的历史收藏数。 */
    public static void rollbackLiked() {
        adjustLikes(-1);
    }

    private static void adjustLikes(int delta) {
        if (delta == 0) return;
        final String day = today();
        MultiThreadingUtil.runAsync(() -> {
            synchronized (LOCK) {
                loadLocked();
                int next = Math.max(0, NEW_LIKES.getOrDefault(day, 0) + delta);
                if (next == 0) NEW_LIKES.remove(day);
                else NEW_LIKES.put(day, next);
                scheduleSaveLocked();
            }
        });
    }

    /** Starts the first disk read off-thread; callbacks are published on the client thread. */
    public static void requestLoad(Runnable onReady) {
        if (loaded) {
            if (onReady != null) MultiThreadingUtil.runOnMainThread(onReady);
            return;
        }
        synchronized (LOCK) {
            if (loaded) {
                if (onReady != null) MultiThreadingUtil.runOnMainThread(onReady);
                return;
            }
            if (onReady != null) LOAD_CALLBACKS.add(onReady);
            if (loading) return;
            loading = true;
        }
        MultiThreadingUtil.runAsync(() -> {
            List<Runnable> callbacks;
            synchronized (LOCK) {
                loadLocked();
                loading = false;
                callbacks = new ArrayList<>(LOAD_CALLBACKS);
                LOAD_CALLBACKS.clear();
            }
            for (Runnable callback : callbacks) MultiThreadingUtil.runOnMainThread(callback);
        });
    }

    private static boolean readyForReading() {
        if (loaded) return true;
        requestLoad(null);
        return loaded;
    }

    private static void sampleLocked(Session active, long now) {
        long elapsed = Math.max(0L, now - active.lastObservedNanos);
        active.lastObservedNanos = now;
        if (!active.player.isPausing()) {
            active.playedNanos += Math.min(elapsed, MAXIMUM_OBSERVED_STEP_NANOS);
        }
    }

    private static void finishLocked(AudioPlayer player) {
        finishLocked(player, true);
    }

    private static void finishLocked(AudioPlayer player, boolean saveAsync) {
        Session active = session;
        if (active == null || (player != null && active.player != player)) return;
        sampleLocked(active, System.nanoTime());
        session = null;
        long playedMillis = active.playedNanos / 1_000_000L;
        if (playedMillis < 1_000L) return;
        loadLocked();
        LISTEN_SECONDS.merge(today(), playedMillis / 1_000L, Long::sum);
        long duration = active.song.getDuration();
        long threshold = duration > 0 ? Math.min(COUNT_THRESHOLD_MILLIS, duration / 2) : COUNT_THRESHOLD_MILLIS;
        if (playedMillis >= threshold) {
            PLAY_COUNTS_BY_HOUR[active.startedHour]++;
            String key = active.song.getStableKey();
            if (key != null && !key.isEmpty()) {
                TrackRecord record = TRACKS.remove(key);
                if (record == null) record = new TrackRecord(active.song, 0, 0L);
                record.count++;
                record.lastPlayed = System.currentTimeMillis();
                // 重新插到末尾：LinkedHashMap 的顺序就是「最近一次播放」的顺序，截断时用得上。
                TRACKS.put(key, record);
            }
        }
        if (saveAsync) scheduleSaveLocked();
    }

    /** A null result means the existing off-thread file read has not completed yet. */
    public static StatisticsSnapshot snapshot(int days) {
        if (!readyForReading()) return null;
        int dayCount = Math.max(1, Math.min(MAX_DAYS, days));
        synchronized (LOCK) {
            return snapshotLocked(dayCount);
        }
    }

    private static StatisticsSnapshot snapshotLocked(int days) {
        List<TrackRecord> records = new ArrayList<>(TRACKS.values());
        records.sort(Comparator.comparingInt((TrackRecord record) -> record.count).reversed()
                .thenComparing(Comparator.comparingLong((TrackRecord record) -> record.lastPlayed).reversed()));

        Map<String, RankAggregate> albums = new HashMap<>();
        Map<String, RankAggregate> artists = new HashMap<>();
        long retainedPlays = 0L;
        for (TrackRecord record : records) {
            Music music = record.music;
            retainedPlays += Math.max(0, record.count);
            if (music == null) continue;
            if (music.getAlbum() != null && music.getAlbum().getName() != null
                    && !music.getAlbum().getName().trim().isEmpty()) {
                String artistName = music.getArtistsName();
                String albumName = music.getAlbum().getName().trim();
                String key = sourceKey(music) + ":album:" + normalize(albumName) + ":" + normalize(artistName);
                addRank(albums, key, music, albumName, artistName, record);
            }
            if (music.getArtists() != null) {
                for (com.muoniumplayer.core.ncm.music.dto.Artist artist : music.getArtists()) {
                    if (artist == null || artist.getName() == null || artist.getName().trim().isEmpty()) continue;
                    String name = artist.getName().trim();
                    String key = sourceKey(music) + ":artist:" + normalize(name);
                    addRank(artists, key, music, name, "", record);
                }
            }
        }

        LocalDate today = LocalDate.now();
        LocalDate firstDay = today.minusDays(days - 1L);
        List<DailyListen> daily = new ArrayList<>(days);
        for (int index = 0; index < days; index++) {
            LocalDate day = firstDay.plusDays(index);
            daily.add(new DailyListen(day.toString(), secondsOn(day)));
        }

        long retainedSeconds = 0L;
        for (long seconds : LISTEN_SECONDS.values()) retainedSeconds += Math.max(0L, seconds);
        if (session != null) retainedSeconds += session.playedNanos / 1_000_000_000L;

        return new StatisticsSnapshot(records.size(), albums.size(), artists.size(), retainedPlays,
                retainedSeconds, daily, PLAY_COUNTS_BY_HOUR,
                trackRankings(records, 10), rankList(albums, 10), rankList(artists, 10));
    }

    private static String sourceKey(Music music) {
        return music.getSource() == null ? "unknown" : music.getSource().name();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static void addRank(Map<String, RankAggregate> target, String key, Music music,
                                String title, String subtitle, TrackRecord record) {
        RankAggregate aggregate = target.get(key);
        if (aggregate == null) {
            target.put(key, new RankAggregate(music, title, subtitle, record.count, record.lastPlayed));
            return;
        }
        aggregate.playCount += Math.max(0, record.count);
        if (record.lastPlayed >= aggregate.lastPlayed) {
            aggregate.music = music;
            aggregate.lastPlayed = record.lastPlayed;
        }
    }

    private static List<RankedItem> trackRankings(List<TrackRecord> records, int limit) {
        List<RankedItem> result = new ArrayList<>();
        for (TrackRecord record : records) {
            Music music = record.music;
            if (music == null) continue;
            result.add(new RankedItem(music, music.getName(), music.getArtistsName(),
                    Math.max(0, record.count), record.lastPlayed));
            if (result.size() >= limit) break;
        }
        return result;
    }

    private static List<RankedItem> rankList(Map<String, RankAggregate> source, int limit) {
        List<RankAggregate> sorted = new ArrayList<>(source.values());
        sorted.sort(Comparator.comparingLong((RankAggregate item) -> item.playCount).reversed()
                .thenComparing(Comparator.comparingLong((RankAggregate item) -> item.lastPlayed).reversed()));
        List<RankedItem> result = new ArrayList<>(Math.min(limit, sorted.size()));
        for (int index = 0; index < Math.min(limit, sorted.size()); index++) {
            RankAggregate item = sorted.get(index);
            result.add(new RankedItem(item.music, item.title, item.subtitle, item.playCount, item.lastPlayed));
        }
        return result;
    }

    private static final class RankAggregate {
        private Music music;
        private final String title;
        private final String subtitle;
        private long playCount;
        private long lastPlayed;

        private RankAggregate(Music music, String title, String subtitle, long playCount, long lastPlayed) {
            this.music = music;
            this.title = title;
            this.subtitle = subtitle;
            this.playCount = Math.max(0, playCount);
            this.lastPlayed = lastPlayed;
        }
    }

    // ------------------------------------------------------------------
    // 读数（主页）
    // ------------------------------------------------------------------

    /** 本周（周一起）实际收听小时数。 */
    public static double weekListenHours() {
        if (!readyForReading()) return 0.0;
        synchronized (LOCK) {
            String monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
            long seconds = 0L;
            for (Map.Entry<String, Long> day : LISTEN_SECONDS.tailMap(monday, true).entrySet()) {
                seconds += day.getValue();
            }
            Session active = session;
            if (active != null) seconds += active.playedNanos / 1_000_000_000L;
            return seconds / 3600.0;
        }
    }

    /** 本周（周一起）新增收藏数。 */
    public static int weekNewLikes() {
        if (!readyForReading()) return 0;
        synchronized (LOCK) {
            String monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
            int likes = 0;
            for (Map.Entry<String, Integer> day : NEW_LIKES.tailMap(monday, true).entrySet()) {
                likes += day.getValue();
            }
            return likes;
        }
    }

    /** 截至今天（今天还没听就从昨天算起）连续收听的天数。 */
    public static int streakDays() {
        if (!readyForReading()) return 0;
        synchronized (LOCK) {
            LocalDate day = LocalDate.now();
            if (secondsOn(day) < STREAK_DAY_SECONDS) day = day.minusDays(1);
            int streak = 0;
            while (secondsOn(day) >= STREAK_DAY_SECONDS && streak < MAX_DAYS) {
                streak++;
                day = day.minusDays(1);
            }
            return streak;
        }
    }

    /** 播放次数最多的几首（次数相同按最近播放）。 */
    public static List<TrackRecord> topTracks(int limit) {
        if (!readyForReading()) return new ArrayList<>();
        synchronized (LOCK) {
            List<TrackRecord> records = new ArrayList<>(TRACKS.values());
            records.sort(Comparator.comparingInt((TrackRecord record) -> record.count).reversed()
                    .thenComparing(Comparator.comparingLong((TrackRecord record) -> record.lastPlayed).reversed()));
            return limited(records, limit);
        }
    }

    /** 最近完成有效收听的曲目，按最后一次有效播放倒序；数据来自同一份本地落盘记录。 */
    public static List<TrackRecord> recentTracks(MusicPlatform platform, int limit) {
        if (!readyForReading()) return new ArrayList<>();
        synchronized (LOCK) {
            List<TrackRecord> records = new ArrayList<>();
            for (TrackRecord record : TRACKS.values()) {
                Music music = record.music;
                if (platform == null || (music != null && music.getSource() == platform)) records.add(record);
            }
            records.sort(Comparator.comparingLong((TrackRecord record) -> record.lastPlayed).reversed());
            return limited(records, limit);
        }
    }

    private static List<TrackRecord> limited(List<TrackRecord> records, int limit) {
        int size = Math.min(records.size(), Math.max(0, limit));
        return size == records.size() ? records : new ArrayList<>(records.subList(0, size));
    }

    private static long secondsOn(LocalDate day) {
        Long seconds = LISTEN_SECONDS.get(day.toString());
        long value = seconds == null ? 0L : seconds;
        if (day.equals(LocalDate.now()) && session != null) value += session.playedNanos / 1_000_000_000L;
        return value;
    }

    private static String today() {
        return LocalDate.now().toString();
    }

    // ------------------------------------------------------------------
    // 持久化
    // ------------------------------------------------------------------

    private static void loadLocked() {
        if (loaded) return;
        try {
            readFileLocked();
        } finally {
            // 读完（或读坏）之后才放行锁外的读数：它们看到 true 时内存里已经是完整记录。
            loaded = true;
        }
    }

    private static void readFileLocked() {
        if (!FILE.exists()) return;
        try {
            JsonObject root = JsonConfigStorage.readObject(FILE, GSON);
            if (root == null) return;
            if (root.has("listen") && root.get("listen").isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("listen").entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) LISTEN_SECONDS.put(entry.getKey(), entry.getValue().getAsLong());
                }
            }
            if (root.has("likes") && root.get("likes").isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("likes").entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) NEW_LIKES.put(entry.getKey(), entry.getValue().getAsInt());
                }
            }
            if (root.has("tracks") && root.get("tracks").isJsonArray()) {
                for (JsonElement element : root.getAsJsonArray("tracks")) {
                    if (!element.isJsonObject()) continue;
                    JsonObject item = element.getAsJsonObject();
                    Music music = LocalPlaylistStore.deserializeTrack(item.get("music"));
                    if (music == null || music.getStableKey() == null || music.getStableKey().isEmpty()) continue;
                    int count = item.has("count") ? item.get("count").getAsInt() : 0;
                    long last = item.has("last") ? item.get("last").getAsLong() : 0L;
                    TRACKS.put(music.getStableKey(), new TrackRecord(music, count, last));
                }
            }
            if (root.has("hours") && root.get("hours").isJsonArray()) {
                JsonArray hours = root.getAsJsonArray("hours");
                for (int index = 0; index < Math.min(HOURS_PER_DAY, hours.size()); index++) {
                    JsonElement value = hours.get(index);
                    if (value != null && value.isJsonPrimitive()) {
                        PLAY_COUNTS_BY_HOUR[index] = Math.max(0, value.getAsInt());
                    }
                }
            }
        } catch (Exception malformed) {
            // 统计文件坏了不影响播放：从空记录重新开始，并在日志里留下原因。旧文件下次保存时被覆盖。
            System.err.println("[MuoniumPlayer] 收听统计读取失败，将从空记录开始: " + malformed);
            LISTEN_SECONDS.clear();
            NEW_LIKES.clear();
            TRACKS.clear();
            Arrays.fill(PLAY_COUNTS_BY_HOUR, 0);
        }
    }

    private static void scheduleSaveLocked() {
        trimLocked();
        final JsonObject snapshot = snapshotLocked();
        MultiThreadingUtil.runAsync(() -> writeSnapshot(snapshot));
    }

    /** 退出钩子使用：把当前播放会话和最后一份快照同步写完，避免退出时丢最后一笔。 */
    public static void flush() {
        synchronized (LOCK) {
            if (!loaded) return;
            finishLocked(null, false);
            trimLocked();
            writeSnapshot(snapshotLocked());
        }
    }

    private static void writeSnapshot(JsonObject snapshot) {
        synchronized (FILE) {
            try {
                JsonConfigStorage.writeObject(FILE, GSON, snapshot);
            } catch (Exception failure) {
                System.err.println("[MuoniumPlayer] 收听统计保存失败: " + failure);
            }
        }
    }

    private static void trimLocked() {
        while (LISTEN_SECONDS.size() > MAX_DAYS) LISTEN_SECONDS.pollFirstEntry();
        while (NEW_LIKES.size() > MAX_DAYS) NEW_LIKES.pollFirstEntry();
        if (TRACKS.size() <= MAX_TRACKS) return;
        List<Map.Entry<String, TrackRecord>> entries = new ArrayList<>(TRACKS.entrySet());
        entries.sort(Comparator.comparingInt((Map.Entry<String, TrackRecord> entry) -> entry.getValue().count)
                .thenComparingLong(entry -> entry.getValue().lastPlayed));
        for (int index = 0; index < entries.size() - MAX_TRACKS; index++) {
            TRACKS.remove(entries.get(index).getKey());
        }
    }

    private static JsonObject snapshotLocked() {
        JsonObject root = new JsonObject();
        root.addProperty("version", 2);
        JsonObject listen = new JsonObject();
        for (Map.Entry<String, Long> entry : LISTEN_SECONDS.entrySet()) listen.addProperty(entry.getKey(), entry.getValue());
        root.add("listen", listen);
        JsonObject likes = new JsonObject();
        for (Map.Entry<String, Integer> entry : NEW_LIKES.entrySet()) likes.addProperty(entry.getKey(), entry.getValue());
        root.add("likes", likes);
        JsonArray tracks = new JsonArray();
        for (TrackRecord record : TRACKS.values()) {
            JsonObject item = new JsonObject();
            item.add("music", LocalPlaylistStore.serializeTrack(record.music));
            item.addProperty("count", record.count);
            item.addProperty("last", record.lastPlayed);
            tracks.add(item);
        }
        root.add("tracks", tracks);
        JsonArray hours = new JsonArray();
        for (int count : PLAY_COUNTS_BY_HOUR) hours.add(Math.max(0, count));
        root.add("hours", hours);
        return root;
    }

    /** 测试用：清空内存状态，下一次读数重新从磁盘加载。 */
    static void resetForTest() {
        synchronized (LOCK) {
            loaded = false;
            session = null;
            LISTEN_SECONDS.clear();
            NEW_LIKES.clear();
            TRACKS.clear();
            Arrays.fill(PLAY_COUNTS_BY_HOUR, 0);
        }
    }

    /** 测试用：不经过播放器直接记一次收听。 */
    static void recordForTest(Music song, long playedMillis, String day) {
        synchronized (LOCK) {
            loaded = true;
            LISTEN_SECONDS.merge(day, playedMillis / 1_000L, Long::sum);
            TrackRecord record = TRACKS.remove(song.getStableKey());
            if (record == null) record = new TrackRecord(song, 0, 0L);
            record.count++;
            record.lastPlayed = System.currentTimeMillis();
            TRACKS.put(song.getStableKey(), record);
            PLAY_COUNTS_BY_HOUR[LocalTime.now().getHour()]++;
        }
    }

    static List<String> trackKeysForTest() {
        synchronized (LOCK) {
            return Collections.unmodifiableList(new ArrayList<>(TRACKS.keySet()));
        }
    }
}

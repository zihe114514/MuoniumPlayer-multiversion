package com.muoniumplayer.core.ncm.music.library;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;

import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import java.util.function.Supplier;
import java.util.function.BiConsumer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 用户在本机自建的歌单，落在 {@link ConfigPaths#LOCAL_PLAYLISTS}。
 *
 * <p>和 {@link ImportedPlaylistStore} 最大的分别是<b>曲目要整个存下来</b>：导入的歌单存的是
 * {@code 平台:歌单ID}，点开时拿这个 ID 回上游拉；自建歌单没有任何上游歌单可以拉回去，所以每一首
 * 歌都得自己带着「该去哪个平台、用哪个键取流」的信息。</p>
 *
 * <p><b>一张本地单可以混着放各个音源的歌。</b>这不是妥协，而是本来就成立的事实：{@link Music} 自己
 * 带着 {@code source}/{@code sourceId}/{@code sourceMid}，取流走的是逐曲的平台分支，所以播放
 * 一首混合单不需要任何「先切平台」的动作 —— 每首歌按自己的来源解析即可。</p>
 *
 * <p>本地单的 {@code id} 一律是<b>负数</b>。上游各平台的歌单 ID 全是正数，而 {@code id} 会进封面
 * 缓存路径、进各种按 ID 索引的表；用一个不可能撞上的符号区间，比再发明一套「命名空间」字段便宜，
 * 也不会因为哪天上游 ID 变成字符串就失效。</p>
 */
public final class LocalPlaylistStore {

    private static final Object LOCK = new Object();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static volatile boolean loaded;
    private static volatile List<PlayList> published = List.of();
    // Only the writer accesses the draft map. Readers keep the last committed track lists.
    private static final java.util.Map<Long, List<Music>> changes = new java.util.HashMap<>();
    private static boolean inBatch;
    private static boolean dirty;
    private static final LibraryWriter writer = new LibraryWriter(LocalPlaylistStore::transaction);

    public static <T> void edit(Supplier<T> operation, BiConsumer<T, Throwable> done) {
        long start = System.nanoTime();
        submit(operation).whenComplete((result, failure) ->
                MultiThreadingUtil.runOnMainThread(() -> done.accept(result, failure)));
        PlaybackPerformance.elapsed(PlaybackPerformance.Metric.LIBRARY_EDIT, start);
    }

    static <T> java.util.concurrent.CompletableFuture<T> submit(Supplier<T> operation) {
        return writer.submit(operation);
    }

    private static void transaction(Runnable edits) {
        load();
        synchronized (LOCK) {
            inBatch = true;
            try {
                edits.run();
                if (dirty) commit();
            } catch (RuntimeException | Error failure) {
                rollback();
                throw failure;
            } finally {
                inBatch = false;
            }
        }
    }

    private static void rollback() {
        PLAYLISTS.clear();
        for (PlayList previous : published) PLAYLISTS.put(previous.getId(), previous);
        changes.clear();
        dirty = false;
    }

    private static List<Music> tracks(PlayList stored) {
        return changes.getOrDefault(stored.getId(), stored.musics);
    }

    private static List<Music> draft(PlayList stored) {
        return changes.computeIfAbsent(stored.getId(), ignored -> new ArrayList<>(stored.musics));
    }
    private static final LinkedHashMap<Long, PlayList> PLAYLISTS = new LinkedHashMap<>();

    private LocalPlaylistStore() {
    }

    public static PlayList create(String name) {
        return create(name, List.of());
    }

    /** 建单时按曲目身份去重，并保留原始顺序。 */
    static PlayList create(String name, List<Music> tracks) {
        String title = name == null ? "" : name.trim();
        if (title.isEmpty()) throw new IllegalArgumentException("歌单名不能为空");
        List<Music> unique = distinctTracks(tracks);
        load();
        synchronized (LOCK) {
            PlayList playlist = localPlaylist(nextId(), title, System.currentTimeMillis(), unique);
            PLAYLISTS.put(playlist.getId(), playlist);
            save();
            return playlist;
        }
    }

    static List<Music> distinctTracks(List<Music> tracks) {
        LinkedHashMap<String, Music> unique = new LinkedHashMap<>();
        for (Music music : tracks) {
            if (music != null) unique.putIfAbsent(identityOf(music), music);
        }
        return new ArrayList<>(unique.values());
    }

    private static PlayList localPlaylist(long id, String name, long created, List<Music> tracks) {
        PlayList playlist = new PlayList(id, name, "", tracks.size(), 0L, null, "", created);
        playlist.setPlatform(MusicPlatform.NETEASE);
        playlist.setPlatformPlaylistId("local:" + id);
        playlist.setLocalPlaylist(true);
        playlist.musics = new CopyOnWriteArrayList<>(tracks);
        playlist.musicsQueried = true;
        playlist.musicsLoaded = true;
        return playlist;
    }

    /**
     * 改名。{@code PlayList.name} 是 final（它同时是 {@code @Data} 生成的必填构造器参数），
     * 所以改名只能换对象，不能原地改。
     *
     * @return 换出来的新对象；调用方要拿它去顶掉侧栏行与当前面板里持有的旧引用
     */
    public static PlayList rename(PlayList playlist, String name) {
        String title = name == null ? "" : name.trim();
        if (title.isEmpty() || playlist == null) return playlist;
        long id = playlist.getId();
        PlayList renamed;
        synchronized (LOCK) {
            if (!PLAYLISTS.containsKey(id)) throw new IllegalStateException("本地歌单已删除");
            playlist = PLAYLISTS.get(id);
            renamed = new PlayList(id, title, playlist.getCoverUrl(), playlist.getCount(),
                    playlist.getPlayCount(), playlist.getCreator(), playlist.getDescription(),
                    playlist.getCreateTime());
            renamed.setPlatform(playlist.getPlatform());
            renamed.setPlatformPlaylistId(playlist.getPlatformPlaylistId());
            renamed.setLocalPlaylist(true);
            // 同一个曲目列表实例直接接过来：面板正在按引用渲染它，换列表会让这一帧空一下。
            renamed.musics = playlist.musics;
            renamed.musicsQueried = true;
            renamed.musicsLoaded = true;
            PLAYLISTS.put(id, renamed);
            save();
        }
        return renamed;
    }

    public static void remove(PlayList playlist) {
        if (playlist == null) return;
        load();
        synchronized (LOCK) {
            if (PLAYLISTS.remove(playlist.getId()) == null) return;
            save();
        }
    }

    /** 全部本地歌单的快照，按创建顺序。 */
    public static List<PlayList> list() {
        load();
        return new ArrayList<>(published);
    }

    public static boolean isLocal(PlayList playlist) {
        return playlist != null && playlist.isLocalPlaylist();
    }

    /**
     * 本机有没有任何自建歌单。
     *
     * <p>做成「只读不拷贝」而不是 {@code !list().isEmpty()}：它被歌曲行用来决定「加入歌单」那颗按钮
     * 画不画，一屏两百行、每帧一次。{@link #list()} 每次要 new 一个 ArrayList，那是不必要的垃圾。</p>
     */
    public static boolean hasAny() {
        load();
        return !published.isEmpty();
    }

    /**
     * 往本地歌单里加一首。同一首（同平台同键）已经在里面时不重复加。
     *
     * @return 真的加进去了返回 true；这一首本来就在、或目标不是本地单，返回 false
     */
    /** Call inside edit() so a whole selection is persisted in a single transaction. */
    public static int addTracks(PlayList playlist, List<Music> selected) {
        if (!isLocal(playlist) || selected.isEmpty()) return 0;
        load();
        synchronized (LOCK) {
            PlayList stored = PLAYLISTS.get(playlist.getId());
            if (stored == null) return 0;
            var identities = new java.util.HashSet<String>();
            for (Music song : tracks(stored)) identities.add(identityOf(song));
            List<Music> added = new ArrayList<>();
            for (Music song : selected) {
                if (song != null && identities.add(identityOf(song))) added.add(song);
            }
            if (!added.isEmpty()) {
                draft(stored).addAll(added);
                save();
            }
            return added.size();
        }
    }

    public static boolean addTrack(PlayList playlist, Music music) {
        if (!isLocal(playlist) || music == null) return false;
        load();
        synchronized (LOCK) {
            PlayList stored = PLAYLISTS.get(playlist.getId());
            if (stored == null || indexOf(tracks(stored), music) >= 0) return false;
            draft(stored).add(music);
            save();
            return true;
        }
    }

    public static boolean removeTrack(PlayList playlist, Music music) {
        return music != null && removeTracks(playlist, List.of(music)) > 0;
    }

    /** 批量删除沿用单曲身份判定。一次操作只复制一次列表并保存一次。 */
    public static int removeTracks(PlayList playlist, List<Music> selected) {
        if (!isLocal(playlist) || selected == null || selected.isEmpty()) return 0;
        load();
        synchronized (LOCK) {
            PlayList stored = PLAYLISTS.get(playlist.getId());
            if (stored == null) return 0;
            boolean existing = changes.containsKey(stored.getId());
            int removed = removeSelected(draft(stored), selected);
            if (!existing && removed == 0) changes.remove(stored.getId());
            if (removed > 0) save();
            return removed;
        }
    }

    static int removeSelected(List<Music> tracks, List<Music> selected) {
        var keys = new java.util.HashSet<String>();
        for (Music music : selected) {
            if (music != null) keys.add(identityOf(music));
        }
        int before = tracks.size();
        tracks.removeIf(track -> track != null && keys.remove(identityOf(track)));
        return before - tracks.size();
    }

    /**
     * 这首歌在这个平台上的稳定键。
     *
     * <p>不能只用 {@code Music.id}：网易云/QQ 那种十几个数字的 id 在别的平台上是另一个意思。
     * 也不能先问 {@code getSourceId()}：它在源没给 sourceId 时<b>退化成
     * {@code String.valueOf(id)}</b>（见 {@code Music#getSourceId}），对 id=0 的那几档源
     * （B 站走 mid、GD 有的响应不带数字 id）所有歌会一律算出 {@code 平台:0} —— 去重的时候
     * 第二首歌就永远加不进这张单了。所以顺序是数字 id → mid → 真给过的 sourceId → 歌名+时长。</p>
     */
    static String identityOf(Music music) {
        MusicPlatform source = music.getSource();
        String platform = source == null ? "unknown" : source.name().toLowerCase(Locale.ROOT);
        if (music.getId() != 0L) {
            return platform + ":" + music.getId();
        }
        String mid = music.getSourceMid();
        if (mid != null && !mid.trim().isEmpty()) {
            return platform + ":mid:" + mid.trim();
        }
        String sourceId = music.getSourceId();
        if (sourceId != null && !sourceId.trim().isEmpty() && !"0".equals(sourceId.trim())) {
            return platform + ":" + sourceId.trim();
        }
        return platform + ":name:" + (music.getName() == null ? "" : music.getName())
                + ':' + music.getDuration();
    }

    private static int indexOf(List<Music> musics, Music target) {
        String key = identityOf(target);
        for (int i = 0; i < musics.size(); i++) {
            Music candidate = musics.get(i);
            if (candidate == target) return i;
            if (candidate != null && identityOf(candidate).equals(key)) return i;
        }
        return -1;
    }

    /** 负数、单调、和上游 ID 永不重叠。 */
    private static long nextId() {
        long candidate = -System.currentTimeMillis();
        while (PLAYLISTS.containsKey(candidate)) candidate--;
        return candidate;
    }

    // ════════════════════════════ 持久化 ════════════════════════════

    private static void load() {
        if (loaded) return;
        synchronized (LOCK) {
            if (loaded) return;
            PLAYLISTS.clear();
            try {
                JsonObject root = JsonConfigStorage.readObject(ConfigPaths.LOCAL_PLAYLISTS, GSON);
                if (root == null) return;
                JsonArray items = root.getAsJsonArray("playlists");
                if (items == null) return;
                for (JsonElement element : items) {
                    if (!element.isJsonObject()) continue;
                    PlayList playlist = deserializePlaylist(element.getAsJsonObject());
                    if (playlist != null) PLAYLISTS.put(playlist.getId(), playlist);
                }
            } catch (Throwable ignored) {
                // 读坏了就当本地没有自建歌单，不能因此把播放器启动卡住。
                PLAYLISTS.clear();
            } finally {
                published = List.copyOf(PLAYLISTS.values());
                loaded = true;
            }
        }
    }

    private static void save() {
        dirty = true;
        if (!inBatch) commit();
    }

    private static void commit() {
        long start = System.nanoTime();
        try {
            writePlaylists();
            changes.forEach((id, tracks) -> {
                PlayList target = PLAYLISTS.get(id);
                if (target != null) target.musics = new CopyOnWriteArrayList<>(tracks);
            });
            published = List.copyOf(PLAYLISTS.values());
            changes.clear();
            dirty = false;
        } catch (java.io.IOException | RuntimeException failure) {
            rollback();
            throw new IllegalStateException("本地歌单保存失败", failure);
        } finally {
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.LIBRARY_SAVE, start);
        }
    }

    private static void writePlaylists() throws java.io.IOException {
        JsonArray items = new JsonArray();
        for (PlayList playlist : PLAYLISTS.values()) {
            items.add(serializePlaylist(playlist, tracks(playlist)));
        }
        JsonObject root = new JsonObject();
        root.add("playlists", items);
        JsonConfigStorage.writeObject(ConfigPaths.LOCAL_PLAYLISTS, GSON, root);
    }

    static JsonObject serializePlaylist(PlayList playlist) {
        return serializePlaylist(playlist, playlist.getMusics());
    }

    private static JsonObject serializePlaylist(PlayList playlist, List<Music> musics) {
        JsonObject item = new JsonObject();
        item.addProperty("id", playlist.getId());
        item.addProperty("name", playlist.getName());
        item.addProperty("createTime", playlist.getCreateTime());
        JsonArray tracks = new JsonArray();
        if (musics != null) {
            for (Music music : musics) {
                if (music != null) tracks.add(LibraryTrackJson.serializeTrack(music));
            }
        }
        item.add("tracks", tracks);
        return item;
    }

    static PlayList deserializePlaylist(JsonObject item) {
        if (!item.has("id") || item.get("id").isJsonNull()) return null;
        long id = item.get("id").getAsLong();
        // 只认负数：正数 id 属于上游歌单，混进来的话说明这份存档被别的文件污染了，跳过比猜安全。
        if (id >= 0L) return null;
        String name = string(item, "name");
        if (name.trim().isEmpty()) return null;
        long createTime = item.has("createTime") && !item.get("createTime").isJsonNull()
                ? item.get("createTime").getAsLong() : 0L;

        List<Music> musics = new ArrayList<>();
        JsonArray tracks = item.getAsJsonArray("tracks");
        if (tracks != null) {
            for (JsonElement element : tracks) {
                Music music = LibraryTrackJson.deserializeTrack(element);
                if (music != null) musics.add(music);
            }
        }

        return localPlaylist(id, name, createTime, musics);
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : "";
    }

    /** Refresh a committed playlist snapshot on the profile worker. */
    public static void reloadShared() {
        synchronized (LOCK) {
            if (dirty || inBatch) return;
            PLAYLISTS.clear();
            loaded = false;
            load();
        }
    }
}

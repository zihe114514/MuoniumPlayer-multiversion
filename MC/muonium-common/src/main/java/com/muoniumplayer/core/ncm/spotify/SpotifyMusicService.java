package com.muoniumplayer.core.ncm.spotify;

import com.muoniumplayer.core.ncm.music.library.PlaylistPages;
import com.muoniumplayer.core.ncm.music.library.FavoriteIndex;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Spotify 的宿主适配层：Web API 的原始 JSON ↔ 播放器的 {@code Music}/{@code PlayList}。
 *
 * <h3>这个平台的边界要先说清楚</h3>
 * <p>Spotify 官方 Web API <b>没有任何音频出口</b>——2024-11 起 {@code preview_url} 从响应里
 * 彻底下线，连 30 秒试听都不再提供。所以这里产出的每一行都是<b>元数据行</b>：
 * 点播时 {@code Music#getPlayUrl()} 返回空，由跨平台换源流水线（{@code CrossSourceSwitcher}）
 * 也是官方条款下唯一做得成的形态。</p>
 *
 * <h3>「喜欢的歌曲」是一张虚拟歌单</h3>
 * {@code spotify-liked} 同一招：编一个 {@value #LIKED_PLAYLIST_ID} 当
 * {@code platformPlaylistId}，取曲目时翻译成 {@code /me/tracks}。歌单 id 都是 base62、
 * 不会撞上这个词。</p>
 */
public final class SpotifyMusicService {

    /** 虚拟歌单：用户喜欢的歌曲（{@code /me/tracks}）。见类注释。 */
    public static final String LIKED_PLAYLIST_ID = "liked";
    /** 专辑当歌单卡片时的前缀（与酷狗的 {@code album:} 约定一致）。 */
    public static final String ALBUM_PREFIX = "album:";
    private static final Pattern SPOTIFY_ID = Pattern.compile("[A-Za-z0-9]{1,128}");

    /** 搜索结果的总量上限（UI 一次搜索期望拿到的行数）。 */
    public static final int SEARCH_LIMIT_MAX = 50;
    /**
     * 搜索单次请求的页大小。2026-02 迁移指南把开发模式应用的 {@code /search} limit 上限
     * 从 50 压到 10（默认 20→5）——再按 50 发一次请求会直接 400，搜索表现为「什么都搜不到」。
     * 这里固定按 10 一页、用 offset 循环补齐调用方要的总量；扩展配额应用（上限仍是 50）
     * 按 10 要也一样合法，只是多翻几页。
     */
    public static final int SEARCH_PAGE_LIMIT = 10;

    private SpotifyMusicService() {
    }

    // ── 模型 ────────────────────────────────────────────────────────────────

    /** 一条 Spotify 曲目的元数据。{@code artist} 用 " / " 分隔，方便映射时拆回多歌手。 */
    public static final class Track {
        public String id = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public String albumId = "";
        public long durationMillis;
        public String coverUrl = "";
        /** 本地文件（用户上传）行：没有可跨平台匹配的规范化元数据，直接跳过。 */
        public boolean local;
    }

    /** 一张 Spotify 歌单 / 专辑的卡片元数据。 */
    public static final class Playlist {
        public String id = "";
        public String name = "";
        public String coverUrl = "";
        public int trackCount;
        public String owner = "";
        public boolean editable;
    }

    public static final class SpotifyWritePermissionException extends IOException {
        SpotifyWritePermissionException(String message) {
            super(message);
        }
    }

    // ── 搜索 / 内容 ─────────────────────────────────────────────────────────

    /** 搜曲目。失败（含未登录）返回空列表，让 UI 与换源流水线按「没有结果」处理。 */
    public static List<Track> search(String keyword, int limit) {
        return search(keyword, limit, 0);
    }

    public static List<Track> search(String keyword, int limit, int offset) {
        if (keyword == null || keyword.trim().isEmpty()) return Collections.emptyList();
        int total = Math.max(1, Math.min(limit, SEARCH_LIMIT_MAX));
        List<Track> out = new ArrayList<>();
        int cursor = Math.max(0, offset);
        try {
            while (out.size() < total) {
                int requested = Math.min(SEARCH_PAGE_LIMIT, total - out.size());
                Map<String, String> query = baseSearchQuery(keyword, requested);
                if (cursor > 0) query.put("offset", String.valueOf(cursor));
                query.put("type", "track");
                JsonObject payload = SpotifyWebApiClient.getJson("/search", query);
                List<Track> page = readTracks(payload, "tracks");
                out.addAll(page);
                // 短页就是末页：返回数少于要的数，后面没有了。不判这条，每个歌单结尾
                // 都要多打一次空请求。
                if (page.size() < requested) break;
                cursor += page.size();
                if (cursor >= 200) break; // 安全阀：分页异常时别无限翻。
            }
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            logFailure("搜索", throwable);
            // 已拿到的页照常返回：翻页翻一半断了，好过把前几页也一起丢掉。
        }
        return out;
    }

    /** 搜公开歌单（关键词）。换源流水线不用它；它是歌单搜索框的 SP 结果。 */
    public static List<Playlist> searchPlaylists(String keyword, int limit) {
        if (keyword == null || keyword.trim().isEmpty()) return Collections.emptyList();
        int total = Math.max(1, Math.min(limit, SEARCH_LIMIT_MAX));
        List<Playlist> out = new ArrayList<>();
        int cursor = 0;
        try {
            while (out.size() < total) {
                int requested = Math.min(SEARCH_PAGE_LIMIT, total - out.size());
                Map<String, String> query = baseSearchQuery(keyword, requested);
                if (cursor > 0) query.put("offset", String.valueOf(cursor));
                query.put("type", "playlist");
                JsonObject payload = SpotifyWebApiClient.getJson("/search", query);
                List<Playlist> page = readPlaylists(payload, "playlists");
                out.addAll(page);
                if (page.size() < requested) break; // 短页即末页。
                cursor += page.size();
                if (cursor >= 200) break;
            }
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            logFailure("搜歌单", throwable);
        }
        return out;
    }

    /**
     * 本人歌单 + 「喜欢的歌曲」虚拟单。liked 排最前，账号资料缺失时跳过它但绝不挡住真实歌单。
     */
    public static List<Playlist> userPlaylists(int limit) {
        var owner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        List<Playlist> out = new ArrayList<>();
        try {
            JsonObject me = SpotifyWebApiClient.getJson("/me", null);
            SpotifyAuthStore.ifCurrent(owner, () -> SpotifyAuthStore.updateProfile(text(me, "display_name"), text(me, "id"),
                    firstImageUrl(me.getAsJsonArray("images"))));
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            logFailure("账号资料", throwable);
        }
        Playlist liked = likedPlaylistCard();
        if (owner.invalidated()) return List.of();
        if (liked != null) out.add(liked);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("limit", String.valueOf(Math.max(1, Math.min(limit, 50))));
        try {
            JsonObject payload = SpotifyWebApiClient.getJson("/me/playlists", query);
            if (owner.invalidated()) return List.of();
            out.addAll(readPlaylists(payload, "items"));
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            logFailure("本人歌单", throwable);
        }
        return out;
    }

    /**
     * 取一串曲目。{@code platformPlaylistId} 三种形状：
     * {@value #LIKED_PLAYLIST_ID}（虚拟单）、{@code album:<id>}（专辑）、裸 base62（普通歌单）。
     */
    public static List<Track> playlistTracks(String platformPlaylistId, int max) {
        String id = platformPlaylistId == null ? "" : platformPlaylistId.trim();
        try {
            if (id.equals(LIKED_PLAYLIST_ID)) return likedTracks(Math.max(1, max));
            if (id.startsWith(ALBUM_PREFIX)) return albumTracks(id.substring(ALBUM_PREFIX.length()),
                    Math.max(1, max));
            return playlistTracksInternal(id, Math.max(1, max));
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            PlaylistPages.interrupted();
            logFailure("取歌单曲目", throwable);
            return Collections.emptyList();
        }
    }

    /** 专辑当卡片：封面与曲目数来自专辑本体，曲目由 {@link #playlistTracks} 的前缀分支拉。 */
    public static Playlist albumCard(String albumId) {
        if (albumId == null || albumId.trim().isEmpty()) return null;
        try {
            JsonObject payload = SpotifyWebApiClient.getJson("/albums/" + albumId.trim(), null);
            Playlist card = new Playlist();
            card.id = ALBUM_PREFIX + albumId.trim();
            card.name = text(payload, "name");
            card.coverUrl = firstImageUrl(payload.getAsJsonArray("images"));
            card.trackCount = payload.has("total_tracks") && payload.get("total_tracks").isJsonPrimitive()
                    ? payload.get("total_tracks").getAsInt() : 0;
            card.owner = "Spotify 专辑";
            return card;
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            logFailure("专辑详情", throwable);
            return null;
        }
    }

    // ── 账号 ────────────────────────────────────────────────────────────────

    /** 本人歌单的侧栏快照（含「喜欢的歌曲」虚拟单）。语义与酷狗那份一致：异步加载 + 失败冷却。 */
    private static final Object PLAYLIST_LOCK = new Object();
    private static final long PLAYLIST_RETRY_DELAY_MS = 15_000L;
    private static volatile java.util.List<PlayList> userPlaylistsSnapshot = Collections.emptyList();
    private static volatile Set<String> writablePlaylistIds = Collections.emptySet();
    private static final FavoriteIndex LIKES = new FavoriteIndex(MusicPlatform.SPOTIFY);
    private static final int TRACK_LIMIT = 50_000;
    private static volatile MusicSourceIdentity playlistOwner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
    private static long playlistRequest;
    private static volatile boolean userPlaylistsLoaded;
    private static volatile boolean userPlaylistsLoading;
    private static volatile long userPlaylistsLastAttempt;

    public static java.util.List<PlayList> getUserPlaylistsSnapshot() {
        return playlistOwner.invalidated() ? List.of() : new ArrayList<>(userPlaylistsSnapshot);
    }

    /** Only the liked-songs virtual collection and playlists this account may edit. */
    public static java.util.List<PlayList> getWritableUserPlaylistsSnapshot() {
        List<PlayList> out = new ArrayList<>();
        if (playlistOwner.invalidated()) return List.of();
        Set<String> writable = writablePlaylistIds;
        for (PlayList playlist : userPlaylistsSnapshot) {
            if (playlist == null || playlist.getPlatform() != com.muoniumplayer.core.ncm.music.MusicPlatform.SPOTIFY) continue;
            String id = playlist.getPlatformPlaylistId();
            if (LIKED_PLAYLIST_ID.equals(id) || writable.contains(id)) out.add(playlist);
        }
        return out;
    }

    public static boolean areUserPlaylistsLoaded() {
        return !playlistOwner.invalidated() && userPlaylistsLoaded;
    }

    public static boolean areUserPlaylistsLoading() {
        return !playlistOwner.invalidated() && userPlaylistsLoading;
    }

    /** 回调运行在后台线程；UI 调用方要自己切回主线程。 */
    public static void ensureUserPlaylistsAsync(final Runnable callback) {
        if (!isLoggedIn()) {
            clearPlaylistCache();
            if (callback != null) callback.run();
            return;
        }
        long now = System.currentTimeMillis();
        final long request;
        final MusicSourceIdentity owner;
        synchronized (PLAYLIST_LOCK) {
            if (playlistOwner.invalidated()) clearPlaylistCache();
            if (userPlaylistsLoading) return;
            if (userPlaylistsLoaded) {
                if (callback != null) callback.run();
                return;
            }
            // 失败后短时间内不重试：登录态失效时每次开面板都重打一次请求毫无意义。
            if (now - userPlaylistsLastAttempt < PLAYLIST_RETRY_DELAY_MS) return;
            request = ++playlistRequest;
            owner = playlistOwner;
            userPlaylistsLoading = true;
            userPlaylistsLastAttempt = now;
        }
        Thread thread = new Thread(() -> {
            try {
                refreshUserPlaylists(owner, request);
            } catch (Throwable throwable) {
                System.err.println("[Music/Spotify] 本人歌单加载失败: " + throwable.getMessage());
            } finally {
                boolean current;
                synchronized (PLAYLIST_LOCK) {
                    current = request == playlistRequest && !owner.invalidated();
                    if (current) userPlaylistsLoading = false;
                }
                if (current && callback != null) {
                    try {
                        callback.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "Spotify Account");
        thread.setDaemon(true);
        thread.start();
    }

    /** 强制重拉账号歌单（侧栏刷新按钮用）。结果在后台线程落快照。 */
    public static void refreshUserPlaylists() {
        long request;
        MusicSourceIdentity owner;
        synchronized (PLAYLIST_LOCK) {
            if (playlistOwner.invalidated()) clearPlaylistCache();
            owner = playlistOwner;
            request = ++playlistRequest;
            userPlaylistsLoading = true;
        }
        try {
            refreshUserPlaylists(owner, request);
        } finally {
            synchronized (PLAYLIST_LOCK) {
                if (request == playlistRequest) userPlaylistsLoading = false;
            }
        }
    }

    private static void refreshUserPlaylists(MusicSourceIdentity owner, long request) {
        if (owner.invalidated() || !isLoggedIn()) return;
        List<PlayList> cards = new ArrayList<>();
        Set<String> writable = new HashSet<>();
        try {
            JsonObject me = SpotifyWebApiClient.getJson("/me", null);
            SpotifyAuthStore.ifCurrent(owner, () -> SpotifyAuthStore.updateProfile(text(me, "display_name"), text(me, "id"),
                    firstImageUrl(me.getAsJsonArray("images"))));
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            logFailure("账号资料", throwable);
        }
        Playlist liked = likedPlaylistCard();
        if (liked != null) {
            PlayList card = toPlayListCard(liked);
            if (card != null) {
                cards.add(card);
                writable.add(LIKED_PLAYLIST_ID);
            }
        }
        int offset = 0;
        while (offset < 500) {
            if (owner.invalidated() || Thread.currentThread().isInterrupted()) return;
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", "50");
            query.put("offset", String.valueOf(offset));
            JsonObject payload;
            try {
                payload = SpotifyWebApiClient.getJson("/me/playlists", query);
            } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
                logFailure("本人歌单", throwable);
                return; // 失败保留旧快照：上次的结果还在，别把侧栏刷空。
            }
            List<Playlist> page = readPlaylists(payload, "items");
            if (page.isEmpty()) break;
            for (Playlist playlist : page) {
                PlayList card = toPlayListCard(playlist);
                if (card != null) cards.add(card);
                if (playlist.editable) writable.add(playlist.id);
            }
            offset += page.size();
        }
        synchronized (PLAYLIST_LOCK) {
            if (request != playlistRequest || owner.invalidated()) return;
            userPlaylistsSnapshot = List.copyOf(cards);
            writablePlaylistIds = Collections.unmodifiableSet(writable);
            userPlaylistsLoaded = true;
        }
        refreshLikedTrackIds();
    }

    private static void clearPlaylistCache() {
        synchronized (PLAYLIST_LOCK) {
            playlistRequest++;
            userPlaylistsSnapshot = Collections.emptyList();
            writablePlaylistIds = Collections.emptySet();
            userPlaylistsLoaded = userPlaylistsLoading = false;
            userPlaylistsLastAttempt = 0L;
            LIKES.clear();
            playlistOwner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        }
    }

    public static void refreshLikedTrackIds() {
        LIKES.request(true, SpotifyMusicService::loadLikedIds);
    }

    private static boolean lastPage(JsonObject response, int offset, int size, int requested) throws IOException {
        if (!response.has("total") || !response.get("total").isJsonPrimitive()) return size < requested;
        if (offset + size >= response.get("total").getAsInt()) return true;
        if (size == 0) throw new IOException("Incomplete Spotify playlist page");
        return false;
    }

    private static boolean loadLikedIds(FavoriteIndex.Load load) throws IOException {
        if (!SpotifyAuthStore.snapshot().loggedIn) return false;
        Set<String> seenPages = new HashSet<>();
        for (int offset = 0; offset < TRACK_LIMIT && load.current();) {
            Map<String, String> query = Map.of("limit", "50", "offset", Integer.toString(offset));
            JsonObject response = SpotifyWebApiClient.getJson("/me/tracks", query);
            JsonArray items = response.getAsJsonArray("items");
            if (items == null) return false;
            List<String> page = new ArrayList<>(items.size());
            for (JsonElement item : items) {
                if (!item.isJsonObject()) continue;
                String id = text(trackObject(item.getAsJsonObject()), "id");
                if (!id.isEmpty()) page.add(id);
            }
            if (!page.isEmpty() && !seenPages.add(page.get(0))) return false;
            if (!load.page(page)) return false;
            if (lastPage(response, offset, items.size(), 50)) return true;
            offset += items.size();
        }
        return load.reachedLimit();
    }

    public static boolean canChangeFavorites() {
        var session = SpotifyAuthStore.currentSession();
        if (session == null) LIKES.ensure(SpotifyMusicService::loadLikedIds);
        return session != null && session.loggedIn && session.hasLibraryModifyScope();
    }

    public static boolean isTrackLiked(String trackId) {
        if (trackId == null || trackId.isBlank()) return false;
        var session = SpotifyAuthStore.currentSession();
        if (session != null && !session.loggedIn) return false;
        LIKES.ensure(SpotifyMusicService::loadLikedIds);
        return LIKES.contains(trackId.trim());
    }

    public static void noteTrackLikedLocal(String trackId, boolean liked) {
        if (trackId != null) LIKES.change(MusicSourceIdentity.capture(MusicPlatform.SPOTIFY), trackId.trim(), liked);
    }

    public static boolean setTrackLiked(String trackId, boolean liked) {
        String id = trackId == null ? "" : trackId.trim();
        if (!SPOTIFY_ID.matcher(id).matches()) return false;
        var owner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        if (!SpotifyAuthStore.snapshot().hasLibraryModifyScope()) return false;
        try {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("ids", id);
            if (liked) SpotifyWebApiClient.putMutation("/me/tracks", query);
            else SpotifyWebApiClient.deleteMutation("/me/tracks", query);
            LIKES.change(owner, id, liked);
            return !owner.invalidated();
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException failure) {
            logFailure(liked ? "收藏 Spotify 曲目" : "取消收藏 Spotify 曲目", failure);
            return false;
        }
    }

    /** Account shelves for the home page: liked songs, top tracks and recent plays. */
    public static List<PlayList> accountHomeShelves() {
        if (!isLoggedIn()) return Collections.emptyList();
        LinkedHashMap<String, Track> feed = new LinkedHashMap<>();
        List<Track> liked = Collections.emptyList();
        try {
            liked = likedTracks(50);
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException failure) {
            logFailure("Spotify 喜欢的歌曲", failure);
        }
        try {
            Map<String, String> topQuery = mapOf("limit", "50");
            topQuery.put("time_range", "medium_term");
            JsonObject topTracks = SpotifyWebApiClient.getJson("/me/top/tracks", topQuery);
            List<Track> top = new ArrayList<>();
            readTracksInto(top, topTracks == null ? null : topTracks.getAsJsonArray("items"));
            mergeTracks(feed, top);
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException failure) {
            logFailure("Spotify 热门歌曲", failure);
        }
        mergeTracks(feed, liked);
        try {
            JsonObject recentlyPlayed = SpotifyWebApiClient.getJson(
                    "/me/player/recently-played", mapOf("limit", "50"));
            List<Track> recentTracks = new ArrayList<>();
            readTracksInto(recentTracks, recentlyPlayed == null ? null : recentlyPlayed.getAsJsonArray("items"));
            mergeTracks(feed, recentTracks);
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException failure) {
            logFailure("Spotify 最近播放", failure);
        }
        List<PlayList> shelves = new ArrayList<>();
        addTrackShelf(shelves, "spotify-for-you", "为你精选歌曲", new ArrayList<>(feed.values()));
        return shelves;
    }

    private static void mergeTracks(Map<String, Track> destination, List<Track> tracks) {
        if (tracks == null) return;
        for (Track track : tracks) {
            if (track != null && !track.id.isEmpty()) destination.putIfAbsent(track.id, track);
            if (destination.size() >= 100) return;
        }
    }

    private static void addTrackShelf(List<PlayList> shelves, String id, String title, List<Track> tracks) {
        if (tracks == null || tracks.isEmpty()) return;
        List<Music> songs = new ArrayList<>();
        for (Track track : tracks) {
            Music song = Music.fromSpotifyTrack(track);
            if (song != null) songs.add(song);
        }
        if (songs.isEmpty()) return;
        PlayList shelf = new PlayList(stableId(id), title, songs.get(0).getCoverUrl(256), songs.size(),
                0L, null, "Spotify", 0L);
        shelf.setPlatform(com.muoniumplayer.core.ncm.music.MusicPlatform.SPOTIFY);
        shelf.setPlatformPlaylistId(id);
        shelf.setSearchMode(true);
        shelf.setMusics(new java.util.concurrent.CopyOnWriteArrayList<>(songs));
        shelf.setMusicsQueried(true);
        shelf.setMusicsLoaded(true);
        shelves.add(shelf);
    }

    private static Map<String, String> mapOf(String key, String value) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }

    /** Adds one Spotify track to the liked collection or an account-editable playlist. */
    public static void addTrackToPlaylist(String playlistId, String trackId) throws IOException {
        var owner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        String target = playlistId == null ? "" : playlistId.trim();
        String track = trackId == null ? "" : trackId.trim();
        if (!SPOTIFY_ID.matcher(track).matches()) {
            throw new IllegalArgumentException("Invalid Spotify track id");
        }
        if (LIKED_PLAYLIST_ID.equals(target)) {
            if (!SpotifyAuthStore.snapshot().hasLibraryModifyScope()) {
                throw new SpotifyWritePermissionException("missing user-library-modify scope");
            }
            Map<String, String> query = new LinkedHashMap<>();
            query.put("uris", "spotify:track:" + track);
            SpotifyWebApiClient.putMutation("/me/library", query);
            LIKES.change(owner, track, true);
            return;
        }
        if (playlistOwner.invalidated() || !SPOTIFY_ID.matcher(target).matches() || !writablePlaylistIds.contains(target)) {
            throw new IllegalArgumentException("Spotify playlist is not an editable account playlist");
        }
        if (!SpotifyAuthStore.snapshot().hasPlaylistModifyScopes()) {
            throw new SpotifyWritePermissionException("missing playlist-modify scope");
        }
        JsonArray uris = new JsonArray();
        uris.add("spotify:track:" + track);
        JsonObject body = new JsonObject();
        body.add("uris", uris);
        SpotifyWebApiClient.postJson("/playlists/" + target + "/items", null, body);
    }

    static void setWritablePlaylistIdsForTest(String... ids) {
        playlistOwner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        Set<String> writable = new HashSet<>();
        if (ids != null) Collections.addAll(writable, ids);
        writablePlaylistIds = Collections.unmodifiableSet(writable);
    }

    static void clearForTest() {
        clearPlaylistCache();
        userPlaylistsLoading = false;
        userPlaylistsLastAttempt = 0L;
    }

    public static boolean isLoggedIn() {
        return SpotifyAuthStore.isLoggedIn();
    }

    public static String getAccountName() {
        SpotifyAuthStore.Session session = SpotifyAuthStore.snapshot();
        if (session.isReauthRequired() && !session.tokenReady()) return "授权已过期，请重新登录";
        if (!session.loggedIn) return "未登录";
        return session.accountName.isEmpty() ? "Spotify 账号" : session.accountName;
    }

    public static String getAvatarUrl() {
        return SpotifyAuthStore.snapshot().avatarUrl;
    }

    /** 登录状态一句话描述；登录页与账号卡共用。 */
    public static String describeStatus() {
        SpotifyAuthStore.Session session = SpotifyAuthStore.snapshot();
        if (session.isReauthRequired() && !session.canRefresh()) return "凭据已失效，请重新授权";
        if (session.isReauthRequired()) return "凭据疑似过期，稍后会自动重试；失败请重新授权";
        if (!session.loggedIn) return "未登录：粘贴 Client ID 并完成浏览器授权后，可浏览本人歌单与喜欢的歌";
        String status = "已登录：" + (session.accountName.isEmpty() ? "Spotify 账号" : session.accountName)
                + " · 播放始终由跨平台换源匹配";
        if (!session.hasPlaylistModifyScopes() || !session.hasLibraryModifyScope()) {
            status += " · 添加到歌单需重新授权";
        } else if (!session.hasRecentPlaybackScope()) {
            status += " · 主页最近播放需重新授权";
        }
        return status;
    }

    /** 退出登录：清凭据与账号歌单快照；Connect 镜像（若在接管）一并断开。 */
    public static void logout() {
        SpotifyConnectMirror.stop("已退出 Spotify 登录");
        SpotifyAuthStore.clear();
        clearPlaylistCache();
    }

    /** Client ID 是否已配置好（登录页据此决定先让用户粘贴还是直接开授权）。 */
    public static boolean isConfigured() {
        return SpotifyConfigStore.snapshot().configured();
    }

    /** 配置的一句话诊断；形状不对的 Client ID 在这里被拦下并说清原因。 */
    public static String describeConfig() {
        SpotifyConfigStore.Config config = SpotifyConfigStore.snapshot();
        if (config.clientId.isEmpty()) {
            return "未配置：先到 developer.spotify.com/dashboard 自建应用（勾选 Web API，"
                    + "Redirect URI 填 " + SpotifyConfigStore.REDIRECT_URI + "），再把 Client ID 粘进来";
        }
        if (!config.clientIdLooksValid()) return "Client ID 形状不对：应是一串约 32 位的字母数字";
        return "已配置 Client ID（market " + config.market + "）";
    }

    // ── 内部：端点与解析 ─────────────────────────────────────────────────────

    private static Map<String, String> baseSearchQuery(String keyword, int limit) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("q", keyword.trim());
        query.put("limit", String.valueOf(limit));
        // market 决定「该发行区域可见」的曲目是否出现；跟随配置，缺省 US。
        query.put("market", SpotifyConfigStore.snapshot().market);
        return query;
    }

    private static List<Track> likedTracks(int max) throws IOException {
        List<Track> out = new ArrayList<>();
        var owner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        int offset = 0;
        while (out.size() < max && offset < TRACK_LIMIT) {
            if (owner.invalidated() || Thread.currentThread().isInterrupted()) throw new IOException("Spotify session changed");
            int requested = Math.min(50, max - out.size());
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", String.valueOf(requested));
            query.put("offset", String.valueOf(offset));
            JsonObject payload = SpotifyWebApiClient.getJson("/me/tracks", query);
            JsonArray items = payload.getAsJsonArray("items");
            if (items == null) throw new IOException("Missing Spotify tracks");
            int page = items.size();
            readTracksInto(out, items);
            if (lastPage(payload, offset, page, requested)) break;
            offset += page;
            if (out.size() < max) PlaylistPages.preview(out, com.muoniumplayer.core.ncm.music.dto.Music::fromSpotifyTrack);
        }
        return out;
    }

    private static List<Track> playlistTracksInternal(String playlistId, int max) throws IOException {
        List<Track> out = new ArrayList<>();
        var owner = MusicSourceIdentity.capture(MusicPlatform.SPOTIFY);
        int offset = 0;
        while (out.size() < max && offset < TRACK_LIMIT) {
            if (owner.invalidated() || Thread.currentThread().isInterrupted()) throw new IOException("Spotify session changed");
            int requested = Math.min(100, max - out.size());
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", String.valueOf(requested));
            query.put("offset", String.valueOf(offset));
            // 2026-02 迁移：开发模式应用的端点从 /tracks 改名 /items；旧端点只对扩展配额应用还在。
            // 新端点 404（扩展配额应用没拿到新端点）时回落一次旧端点，两种应用都能读。
            JsonObject payload;
            try {
                payload = SpotifyWebApiClient.getJson("/playlists/" + playlistId + "/items", query);
            } catch (SpotifyWebApiClient.SpotifyApiException notFound) {
                if (notFound.statusCode != 404) throw notFound;
                payload = SpotifyWebApiClient.getJson("/playlists/" + playlistId + "/tracks", query);
            }
            // 迁移还规定：开发模式下只有本人（或协作）歌单会带条目，别人的歌单只有元数据 ——
            // items 缺席时 readTracksInto 拿到 null、本页记 0，循环按空单收场。
            JsonArray items = payload.getAsJsonArray("items");
            if (items == null) throw new IOException("Missing Spotify tracks");
            int page = items.size();
            readTracksInto(out, items);
            if (lastPage(payload, offset, page, requested)) break;
            offset += page;
            if (out.size() < max) PlaylistPages.preview(out, com.muoniumplayer.core.ncm.music.dto.Music::fromSpotifyTrack);
        }
        return out;
    }

    private static List<Track> albumTracks(String albumId, int max) throws IOException {
        List<Track> out = new ArrayList<>();
        int offset = 0;
        while (out.size() < max) {
            int requested = Math.min(50, max - out.size());
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", String.valueOf(requested));
            query.put("offset", String.valueOf(offset));
            JsonObject payload = SpotifyWebApiClient.getJson("/albums/" + albumId + "/tracks", query);
            int page = readAlbumTracksInto(out, payload, albumId, max - out.size());
            if (page < requested) break; // 短页即末页。
            offset += page;
            if (out.size() < max) PlaylistPages.preview(out, com.muoniumplayer.core.ncm.music.dto.Music::fromSpotifyTrack);
            if (offset >= 2000) break;
        }
        return out;
    }

    private static Playlist likedPlaylistCard() {
        try {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("limit", "1");
            JsonObject payload = SpotifyWebApiClient.getJson("/me/tracks", query);
            Playlist card = new Playlist();
            card.id = LIKED_PLAYLIST_ID;
            card.name = "喜欢的歌曲";
            card.trackCount = payload.has("total") && payload.get("total").isJsonPrimitive()
                    ? payload.get("total").getAsInt() : 0;
            card.owner = "我";
            return card;
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            logFailure("喜欢的歌曲", throwable);
            return null;
        }
    }

    /** {@code /search} 的响应：{@code tracks.items} / {@code playlists.items}。 */
    private static List<Track> readTracks(JsonObject payload, String member) {
        if (payload == null || !payload.has(member)) return Collections.emptyList();
        JsonObject section = payload.getAsJsonObject(member);
        if (section == null || !section.has("items")) return Collections.emptyList();
        List<Track> out = new ArrayList<>();
        readTracksInto(out, section.getAsJsonArray("items"));
        return out;
    }

    /**
     * 常规曲目分页条目：{@code item.track}。返回本页读到的条数（含被跳过的本地行）。
     *
     * <p>2026-02 迁移把包装键从 {@code track} 改名 {@code item}（{@code tracks.tracks.track →
     * items.items.item}），两个名字都认。</p>
     */
    private static JsonObject trackObject(JsonObject wrapper) {
        return wrapper.has("track") && wrapper.get("track").isJsonObject()
                    ? wrapper.getAsJsonObject("track")
                    : wrapper.has("item") && wrapper.get("item").isJsonObject()
                            ? wrapper.getAsJsonObject("item") : wrapper;
    }

    private static int readTracksInto(List<Track> out, JsonArray items) {
        if (items == null) return 0;
        int count = 0;
        for (JsonElement element : items) {
            if (element == null || !element.isJsonObject()) continue;
            count++;
            JsonObject wrapper = element.getAsJsonObject();
            JsonObject track = trackObject(wrapper);
            Track parsed = readTrack(track);
            if (parsed != null) out.add(parsed);
        }
        return count;
    }

    /** 专辑曲目端点不含 album/cover 对象，封面与专辑名从专辑本体补。 */
    private static int readAlbumTracksInto(List<Track> out, JsonObject payload, String albumId, int limit) {
        JsonArray items = payload == null ? null : payload.getAsJsonArray("items");
        if (items == null) return 0;
        JsonObject album = albumId == null || albumId.isEmpty() ? null : fetchAlbumForTracks(albumId);
        String albumName = album == null ? "" : text(album, "name");
        String cover = album == null ? "" : firstImageUrl(album.getAsJsonArray("images"));
        int count = 0;
        for (JsonElement element : items) {
            if (element == null || !element.isJsonObject()) continue;
            count++;
            if (out.size() >= limit && limit > 0) continue;
            Track parsed = readTrack(element.getAsJsonObject());
            if (parsed == null) continue;
            parsed.album = albumName;
            parsed.albumId = albumId == null ? "" : albumId;
            parsed.coverUrl = cover;
            out.add(parsed);
        }
        return count;
    }

    private static JsonObject fetchAlbumForTracks(String albumId) {
        try {
            return SpotifyWebApiClient.getJson("/albums/" + albumId, null);
        } catch (IOException | SpotifyWebApiClient.SpotifyApiException throwable) {
            return null;
        }
    }

    /**
     * 单条曲目对象 → 模型。本地文件与无 id 的行返回 null（没法跨平台匹配，留着只会添乱）。
     * 包内可见：{@link SpotifyConnectService} 解析 {@code /me/player} 的 {@code item} 复用同一条路。
     */
    static Track readTrack(JsonObject track) {
        if (track == null) return null;
        Track out = new Track();
        out.local = track.has("is_local") && track.get("is_local").isJsonPrimitive()
                && track.get("is_local").getAsBoolean();
        out.id = text(track, "id");
        if (out.local || out.id.isEmpty()) return null;
        out.name = text(track, "name");
        out.durationMillis = track.has("duration_ms") && track.get("duration_ms").isJsonPrimitive()
                ? track.get("duration_ms").getAsLong() : 0L;
        if (track.has("artists") && track.get("artists").isJsonArray()) {
            out.artist = joinArtistNames(track.getAsJsonArray("artists"));
        }
        if (track.has("album") && track.get("album").isJsonObject()) {
            JsonObject album = track.getAsJsonObject("album");
            out.album = text(album, "name");
            out.albumId = text(album, "id");
            out.coverUrl = firstImageUrl(album.getAsJsonArray("images"));
        }
        return out;
    }

    private static List<Playlist> readPlaylists(JsonObject payload, String member) {
        List<Playlist> out = new ArrayList<>();
        JsonArray items = null;
        if (payload != null && payload.has(member)) {
            JsonObject section = payload.getAsJsonObject(member);
            if (section != null && section.has("items")) items = section.getAsJsonArray("items");
        } else if (payload != null && payload.has("items")) {
            // /me/playlists 直接就是 {items: [...]}。
            items = payload.getAsJsonArray("items");
        }
        if (items == null) return out;
        for (JsonElement element : items) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            String id = text(object, "id");
            if (id.isEmpty()) continue;
            Playlist card = new Playlist();
            card.id = id;
            card.name = text(object, "name");
            card.trackCount = playlistTrackCount(object);
            card.coverUrl = firstImageUrl(object.getAsJsonArray("images"));
            if (object.has("owner") && object.get("owner").isJsonObject()) {
                JsonObject owner = object.getAsJsonObject("owner");
                card.owner = text(owner, "display_name");
                String accountId = SpotifyAuthStore.snapshot().accountId;
                card.editable = !accountId.isEmpty() && accountId.equals(text(owner, "id"));
            }
            out.add(card);
        }
        return out;
    }

    /** 歌单卡片上的曲目数。2026-02 迁移把字段从 {@code tracks.total} 改名 {@code items.total}，两个都认。 */
    private static int playlistTrackCount(JsonObject object) {
        for (String key : new String[]{"tracks", "items"}) {
            if (!object.has(key) || !object.get(key).isJsonObject()) continue;
            JsonObject box = object.getAsJsonObject(key);
            if (box.has("total") && box.get("total").isJsonPrimitive()) {
                try {
                    return Math.max(0, box.get("total").getAsInt());
                } catch (Throwable ignored) {
                }
            }
        }
        return 0;
    }

    private static String joinArtistNames(JsonArray artists) {
        StringBuilder out = new StringBuilder();
        for (JsonElement element : artists) {
            if (element == null || !element.isJsonObject()) continue;
            String name = text(element.getAsJsonObject(), "name");
            if (name.isEmpty()) continue;
            if (out.length() > 0) out.append(" / ");
            out.append(name);
        }
        return out.toString();
    }

    private static String firstImageUrl(JsonArray images) {
        if (images == null || images.size() == 0) return "";
        JsonElement first = images.get(0);
        if (first == null || !first.isJsonObject()) return "";
        return text(first.getAsJsonObject(), "url");
    }

    private static String text(JsonObject object, String member) {
        try {
            if (object == null || !object.has(member) || object.get(member).isJsonNull()) return "";
            return object.get(member).getAsString().trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * 失败记账。未登录与需重新授权是「预期内」的状态（UI 有引导位），其余如实进日志 ——
     * 搜索静默失败只会表现为「SP 什么都搜不到」，没有日志就是无头案。
     */
    private static void logFailure(String what, Throwable throwable) {
        if (throwable instanceof SpotifyWebApiClient.SpotifyApiException) {
            SpotifyWebApiClient.SpotifyApiException api = (SpotifyWebApiClient.SpotifyApiException) throwable;
            if (api.reauthRequired) {
                SpotifyAuthStore.markReauthRequired();
            }
        }
        System.err.println("[Music/Spotify] " + what + "失败: " + throwable.getMessage());
    }

    // ── PlayList 卡片适配 ────────────────────────────────────────────────────

    /** 把一张 Spotify 歌单 / 专辑映射成播放器的歌单卡片；曲目点开时再拉。 */
    public static PlayList toPlayListCard(Playlist playlist) {
        if (playlist == null || playlist.id == null || playlist.id.trim().isEmpty()) return null;
        String platformId = playlist.id.trim();
        PlayList card = new PlayList(stableId(platformId), nonBlank(playlist.name, "Spotify 歌单"),
                playlist.coverUrl, Math.max(0, playlist.trackCount), 0L, null, "", 0L);
        card.setPlatform(com.muoniumplayer.core.ncm.music.MusicPlatform.SPOTIFY);
        card.setPlatformPlaylistId(platformId);
        return card;
    }

    /** 由平台主键推稳定 long id（FNV-1a，与 {@code KuGouMusicService#stableId} 同式）。 */
    private static long stableId(String platformId) {
        long hash = 0xcbf29ce484222325L;
        for (byte b : platformId.getBytes(StandardCharsets.UTF_8)) {
            hash ^= (b & 0xff);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private static String nonBlank(String value, String fallback) {
        String text = value == null ? "" : value.trim();
        return text.isEmpty() ? fallback : text;
    }

    public static void reloadSharedAccount() {
        SpotifyAuthStore.reloadSharedAccount();
        clearPlaylistCache();
    }
}

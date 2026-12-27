package com.muoniumplayer.core.ncm.qq;

import com.muoniumplayer.core.ncm.music.library.PlaylistPages;
import com.muoniumplayer.core.music.source.AudioQuality;
import com.muoniumplayer.core.music.source.JsonExt;
import com.muoniumplayer.core.music.source.Lyric;
import com.muoniumplayer.core.music.source.LyricParser;
import com.muoniumplayer.core.music.source.MuHttp;
import com.muoniumplayer.core.music.source.MuLog;
import com.muoniumplayer.core.music.source.MusicApiException;
import com.muoniumplayer.core.music.source.MusicPlaylist;
import com.muoniumplayer.core.music.source.MusicSource;
import com.muoniumplayer.core.music.source.QrCode;
import com.muoniumplayer.core.music.source.QrLoginState;
import com.muoniumplayer.core.music.source.SongUrl;
import com.muoniumplayer.core.music.source.Track;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;

/**
 * QQ 音乐业务接口。自 Cadence（原 music-api-0.1.1.jar，原 music-api jar 包）手翻，
 * 2026-11 吸收进仓。端点、参数、cookie 语义与原实现逐一对照。
 *
 * <p>登录态：{@code musicid + musicKey} 由宿主注入（{@link #setMusicid}/{@link #setMusicKey}），
 * QQ 扫码走 {@code ptlogin2 → graph.qq.com OAuth → QQConnectLogin.QQLogin} 换取；
 * 凭证以 cookie（uin/qm_keyst）与 comm（qq/authst）双通道随请求发送。</p>
 */
public final class MuQQApi {
    private static final Gson GSON = new Gson();

    /**
     * QQ 音乐 Android 客户端 UA（SPlayer {@code qqmusic/core/config.ts} 的 {@code QM_HEADERS}）。
     * 必须与默认 comm 的 {@code cv=14090008} 配套：上游靠两者一起识别客户端。
     */
    static final String QQ_CLIENT_USER_AGENT = "QQMusic 14090008(android 15)";

    private static final Pattern PTUI_CB = Pattern.compile("ptuiCB\\((.*?)\\)");
    private static final Pattern PTUI_ARG = Pattern.compile("'((?:\\\\.|[^'])*)'");
    private static final Pattern SIGX_RE = Pattern.compile("[?&]ptsigx=([^&]+)");
    private static final Pattern UIN_RE = Pattern.compile("[?&]uin=([^&]+)");
    private static final Pattern CODE_RE = Pattern.compile("[?&]code=([^&]+)");

    private final MuHttp http = new MuHttp();
    /**
     * 设备 guid。必须是 32 位十六进制（无连字符）——2026-12 实测：老实现的 10 位纯数字
     * guid 在 UrlGetVkey/CgiGetVkey 上会被上游判 {@code 104009 invalidq}，即使登录态正确；
     * 32 位十六进制与官方客户端一致，取流正常。
     */
    private final String guid = UUID.randomUUID().toString().replace("-", "");
    private final LinkedHashMap<String, String> loginJar = new LinkedHashMap<>();
    private final AtomicLong nonceCounter = new AtomicLong();

    private String musicid = "";
    private String musicKey = "";

    public String getMusicid() { return musicid; }

    public void setMusicid(String value) { musicid = value == null ? "" : value; }

    public String getMusicKey() { return musicKey; }

    public void setMusicKey(String value) { musicKey = value == null ? "" : value; }

    public boolean getLoggedIn() { return !musicid.isEmpty() && !musicKey.isEmpty(); }

    /** Search result from QQ Music's singer category. The MID is the provider's real singer key. */
    public static final class ArtistSearchItem {
        public final String mid;
        public final String name;
        public final String coverUrl;
        public final int songCount;
        public final int albumCount;

        private ArtistSearchItem(String mid, String name, String coverUrl, int songCount, int albumCount) {
            this.mid = mid;
            this.name = name;
            this.coverUrl = coverUrl;
            this.songCount = songCount;
            this.albumCount = albumCount;
        }
    }

    public static final class SearchCatalogItem {
        public final String id;
        public final String name;
        public final String coverUrl;
        public final String creator;
        public final String artist;
        public final int itemCount;
        public final long playCount;

        private SearchCatalogItem(String id, String name, String coverUrl, String creator,
                                  String artist, int itemCount, long playCount) {
            this.id = id;
            this.name = name;
            this.coverUrl = coverUrl;
            this.creator = creator;
            this.artist = artist;
            this.itemCount = itemCount;
            this.playCount = playCount;
        }
    }

    public static final class SearchCatalogPage {
        public final List<SearchCatalogItem> items;
        public final int total;

        public SearchCatalogPage(List<SearchCatalogItem> items, int total) {
            this.items = items;
            this.total = total;
        }
    }

    /** 一页搜索结果连同上游给的总数。{@code total} 在上游没给时等于 {@code items.size()}。 */
    public static final class SearchPage<T> {
        public final List<T> items;
        public final int total;

        public SearchPage(List<T> items, int total) {
            this.items = items;
            this.total = Math.max(0, total);
        }
    }

    public static final class ArtistAlbum {
        public final String mid;
        public final String name;
        public final String artist;
        public final int trackCount;

        private ArtistAlbum(String mid, String name, String artist, int trackCount) {
            this.mid = mid;
            this.name = name;
            this.artist = artist;
            this.trackCount = trackCount;
        }
    }

    public static final class ArtistPage {
        public final String mid;
        public final String name;
        public final int songCount;
        public final int albumCount;
        public final List<Track> songs;
        public final List<ArtistAlbum> albums;

        private ArtistPage(String mid, String name, int songCount, int albumCount,
                           List<Track> songs, List<ArtistAlbum> albums) {
            this.mid = mid;
            this.name = name;
            this.songCount = songCount;
            this.albumCount = albumCount;
            this.songs = songs;
            this.albums = albums;
        }
    }

    /**
     * 桌面端 comm（与 {@link #search} 的单曲搜索同一套）。目录搜索必须用它：
     * 实测 {@code DoSearchForQQMusicLite} 配精简 comm（ct=24/qqmusiclight）时上游返回
     * {@code code=0} 但 singer/item_album/item_songlist 全空，不报错也不出数据。
     */
    /**
     * 搜索专用的 comm 覆盖（SPlayer {@code modules/search.ts} 的 {@code options.comm}），叠加在
     * {@link #buildComm} 的 Android 身份之上。
     *
     * <p>注意要和基础 comm 一起用：只发这三个字段、不带设备字段和配套 UA 时，上游会返回
     * {@code code=0} 但歌手/专辑/歌单数组全空——这是「QQ 搜索不可用且不报错」的直接原因。</p>
     */
    private static Map<String, Object> searchComm() {
        return linked("tmeAppID", "qqmusiclight", "cv", "1003006", "v", "1003006");
    }

    /** 目录搜索单页上限。实测 {@code num_per_page} 超过 50 时上游同样静默返回空。 */
    private static final int CATALOG_SEARCH_MAX_PAGE_SIZE = 50;

    /** QQ 歌手搜索单页上限；超过会直接返回空（SPlayer 同样按 30 换算分页）。 */
    private static final int ARTIST_SEARCH_MAX_PAGE_SIZE = 30;

    /** 签名请求的请求键。SPlayer 用 {@code request}，与签名基准和响应读取保持一致。 */
    private static final String SIGNED_REQ_KEY = "request";

    private static final java.util.Random SEARCH_ID_RANDOM = new java.util.Random();

    /**
     * 移动端搜索请求的会话 ID（SPlayer {@code createSearchId} 同算法）：高 5 位是 1..20 的组号，
     * 中间是随机数，低 32 位是当天已过毫秒数。不是随便的随机串。
     */
    private static String createSearchId() {
        long group = SEARCH_ID_RANDOM.nextInt(20) + 1L;
        long random = SEARCH_ID_RANDOM.nextInt(4194305);
        long todayMs = System.currentTimeMillis() % 86_400_000L;
        // group * 2^54 + random * 2^32 + todayMs
        return Long.toString((group << 54) | (random << 32) | todayMs);
    }

    private static Map<String, Object> searchParam(String query, int page, int limit, int searchType) {
        return linked(
                "search_id", createSearchId(),
                "remoteplace", "search.android.keyboard",
                "query", query,
                "page_num", page,
                "num_per_page", limit,
                "search_type", searchType,
                "highlight", 0,
                "nqc_flag", 0,
                "page_id", 1,
                "grp", 1);
    }

    /** Search singer entities with QQ Music's search RPC (search_type=1). */
    public List<ArtistSearchItem> searchArtists(String keyword, int page, int limit) {
        String query = keyword == null ? "" : keyword.trim();
        if (query.isEmpty()) return new ArrayList<>();
        JsonObject data = musicu("music.search.SearchCgiService", "DoSearchForQQMusicLite",
                searchParam(query, Math.max(1, page), Math.max(1, Math.min(ARTIST_SEARCH_MAX_PAGE_SIZE, limit)), 1),
                true, searchComm(), SIGNED_REQ_KEY, null);
        JsonObject body = JsonExt.objOrNull(data, "body");
        JsonArray singers = body == null ? null : JsonExt.arrOrNull(body, "singer");
        List<ArtistSearchItem> result = new ArrayList<>();
        if (singers == null) return result;
        for (JsonElement element : singers) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject singer = element.getAsJsonObject();
            String mid = textOrEmpty(singer, "singerMID");
            String name = textOrEmpty(singer, "singerName");
            if (mid.isEmpty() || name.isEmpty()) continue;
            String cover = textOrEmpty(singer, "singerPic");
            if (cover.isEmpty()) cover = textOrEmpty(singer, "iconurl");
            result.add(new ArtistSearchItem(mid, name, secureCover(cover),
                    intOr(singer, "songNum", 0), intOr(singer, "albumNum", 0)));
        }
        return result;
    }

    public SearchCatalogPage searchAlbums(String keyword, int page, int limit) {
        return searchCatalog(keyword, page, limit, 2);
    }

    public SearchCatalogPage searchPlaylists(String keyword, int page, int limit) {
        return searchCatalog(keyword, page, limit, 3);
    }

    private SearchCatalogPage searchCatalog(String keyword, int page, int limit, int type) {
        String query = keyword == null ? "" : keyword.trim();
        if (query.isEmpty()) return new SearchCatalogPage(new ArrayList<>(), 0);
        JsonObject data = musicu("music.search.SearchCgiService", "DoSearchForQQMusicLite",
                searchParam(query, Math.max(1, page),
                        Math.max(1, Math.min(CATALOG_SEARCH_MAX_PAGE_SIZE, limit)), type),
                true, searchComm(), SIGNED_REQ_KEY, null);
        return parseSearchCatalog(data, type);
    }

    static SearchCatalogPage parseSearchCatalog(JsonObject data, int type) {
        JsonObject body = JsonExt.objOrNull(data, "body");
        JsonObject meta = JsonExt.objOrNull(data, "meta");
        String key = type == 2 ? "item_album" : "item_songlist";
        JsonArray rows = body == null ? null : JsonExt.arrOrNull(body, key);
        List<SearchCatalogItem> items = new ArrayList<>();
        if (rows != null) {
            for (JsonElement element : rows) {
                if (element == null || !element.isJsonObject()) continue;
                JsonObject row = element.getAsJsonObject();
                if (type == 2) {
                    String id = searchText(row, "albummid", "id");
                    String name = searchText(row, "name", "albumname");
                    if (id.isEmpty() || name.isEmpty()) continue;
                    items.add(new SearchCatalogItem(id, name, secureCover(searchText(row, "pic")), "",
                            searchText(row, "singer"), intOr(row, "song_num", 0), 0L));
                } else {
                    String id = searchText(row, "dissid");
                    String name = stripHighlight(searchText(row, "dissname"));
                    if (id.isEmpty() || name.isEmpty()) continue;
                    items.add(new SearchCatalogItem(id, name,
                            secureCover(searchText(row, "logo", "layer_url")), searchText(row, "nickname"), "",
                            intOr(row, "songnum", 0), longOr(row, "listennum", 0L)));
                }
            }
        }
        // meta.sum 在实测响应里存在（专辑/歌单都带）；它缺失时退化为本页条数，由上层按「满页即可能还有」处理。
        return new SearchCatalogPage(items, meta == null ? items.size()
                : Math.max(items.size(), intOr(meta, "sum", items.size())));
    }

    private static String searchText(JsonObject object, String... keys) {
        for (String key : keys) {
            String value = textOrEmpty(object, key).trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static String secureCover(String url) {
        return url.startsWith("//") ? "https:" + url : url;
    }

    private static String stripHighlight(String text) {
        return text.replaceAll("(?i)</?em>", "").trim();
    }

    /** Read QQ singer songs and albums using the verified musicu artist RPCs. */
    public ArtistPage artistPage(String mid, int offset, int limit, int albumLimit) {
        String singerMid = mid == null ? "" : mid.trim();
        if (singerMid.isEmpty()) throw new IllegalArgumentException("QQ singer MID required");
        int start = Math.max(0, offset);
        int pageSize = Math.max(1, Math.min(50, limit));
        // 页大小参数必须是 num，不是 number。2026-11 实测：num=10 回 10 条；number=10 被忽略、固定回 30 条。
        Map<String, Object> songParam = linked("singerMid", singerMid, "order", 1, "begin", start, "num", pageSize);
        JsonObject songsData = musicu("musichall.song_list_server", "GetSingerSongList",
                songParam, false, null, "req", null);
        JsonArray songRows = JsonExt.arrOrNull(songsData, "songList");
        List<Track> songs = new ArrayList<>();
        if (songRows != null) {
            for (JsonElement element : songRows) {
                JsonObject row = element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
                JsonObject info = row == null ? null : JsonExt.objOrNull(row, "songInfo");
                if (info == null) continue;
                try {
                    Track track = parseTrack(info);
                    if (track != null && track.getMid() != null && !track.getMid().isEmpty()) songs.add(track);
                } catch (RuntimeException ignored) {
                }
            }
        }

        int safeAlbumLimit = Math.max(1, Math.min(200, albumLimit));
        JsonObject albumData = musicu("music.web_singer_info_svr", "get_singer_album",
                linked("singermid", singerMid, "order", "time", "begin", 0,
                        "num", safeAlbumLimit, "exstatus", 1),
                false, null, "req", null);
        JsonArray albumRows = JsonExt.arrOrNull(albumData, "list");
        List<ArtistAlbum> albums = new ArrayList<>();
        if (albumRows != null) {
            for (JsonElement element : albumRows) {
                if (element == null || !element.isJsonObject()) continue;
                JsonObject album = element.getAsJsonObject();
                String albumMid = textOrEmpty(album, "album_mid");
                String albumName = textOrEmpty(album, "album_name");
                if (albumMid.isEmpty() || albumName.isEmpty()) continue;
                JsonObject latest = JsonExt.objOrNull(album, "latest_song");
                albums.add(new ArtistAlbum(albumMid, albumName, textOrEmpty(album, "singer_name"),
                        latest == null ? 0 : intOr(latest, "song_count", 0)));
            }
        }
        JsonObject singerInfo = JsonExt.objOrNull(songsData, "singer");
        String name = singerInfo == null ? "" : textOrEmpty(singerInfo, "name");
        // GetSingerSongList 的响应里实测没有 singer.name；歌手名只在专辑列表里带（SPlayer 同样取 albums[0]）。
        if (name.isEmpty() && !albums.isEmpty()) name = albums.get(0).artist;
        int songCount = intOr(songsData, "totalNum", start + songs.size());
        int albumCount = intOr(albumData, "total", albums.size());
        return new ArtistPage(singerMid, name, songCount, albumCount, songs, albums);
    }

    public void clearLogin() {
        musicid = "";
        musicKey = "";
        loginJar.clear();
    }

    // ── 凭证续期（music.login.LoginServer/Login，与登录同端点） ─────────────

    /**
     * 刷新结果。成功时携带新 musickey 与全套续期材料；失败带 reason。
     */
    public static final class RefreshResult {
        public final boolean ok;
        public final String musicid;
        public final String musicKey;
        public final String refreshKey;
        public final String refreshToken;
        public final String openid;
        public final String unionid;
        public final long expiredAt;
        public final String reason;

        private RefreshResult(boolean ok, JsonObject data, String reason) {
            this.ok = ok;
            this.musicid = ok ? textOrEmpty(data, "musicid") : "";
            this.musicKey = ok ? textOrEmpty(data, "musickey") : "";
            this.refreshKey = ok ? textOrEmpty(data, "refresh_key") : "";
            this.refreshToken = ok ? textOrEmpty(data, "refresh_token") : "";
            this.openid = ok ? textOrEmpty(data, "openid") : "";
            this.unionid = ok ? textOrEmpty(data, "unionid") : "";
            this.expiredAt = ok ? longOr(data, "expired_at", 0L) : 0L;
            this.reason = reason;
        }

        static RefreshResult success(JsonObject data) {
            return new RefreshResult(true, data, null);
        }

        static RefreshResult failure(String reason) {
            return new RefreshResult(false, null, reason);
        }
    }

    /**
     * 用续期材料换新凭证。param 形状按 login_type 分支（规格对齐 QQMusicApi
     * modules/login.py refresh_credential）：
     * <ul>
     *   <li>type 1（QQ 扫码）：openid/refresh_token/str_musicid/musickey/unionid/refresh_key/loginMode=2</li>
     *   <li>type 2（微信）：openid/access_token/refresh_token/expired_in/musicid/musickey/refresh_key/loginMode=2</li>
     * </ul>
     * 过期码 1000/104401/104400 走业务错误（refresh 本身拒绝），不重试。
     */
    public RefreshResult refreshCredential(String musicidValue, String musicKeyValue,
                                           String refreshKey, String refreshToken,
                                           String openid, String unionid, int loginType,
                                           long expiredAt) {
        if (musicidValue == null || musicidValue.isEmpty() || musicKeyValue == null || musicKeyValue.isEmpty()) {
            return RefreshResult.failure("缺少 musicid/musickey");
        }
        Map<String, Object> param = new LinkedHashMap<>();
        if (loginType == 1) {
            param.put("openid", openid == null ? "" : openid);
            param.put("refresh_token", refreshToken == null ? "" : refreshToken);
            param.put("str_musicid", musicidValue);
            param.put("musickey", musicKeyValue);
            param.put("unionid", unionid == null ? "" : unionid);
            param.put("refresh_key", refreshKey == null ? "" : refreshKey);
        } else if (loginType == 2) {
            param.put("openid", openid == null ? "" : openid);
            param.put("access_token", "");
            param.put("refresh_token", refreshToken == null ? "" : refreshToken);
            param.put("expired_in", expiredAt);
            param.put("musicid", musicidValue);
            param.put("musickey", musicKeyValue);
            param.put("refresh_key", refreshKey == null ? "" : refreshKey);
        } else {
            // loginType 未知（旧档案只有 id/key）：按 QQ 通道形状试一把，str_musicid 兜底。
            param.put("openid", openid == null ? "" : openid);
            param.put("refresh_token", refreshToken == null ? "" : refreshToken);
            param.put("str_musicid", musicidValue);
            param.put("musicid", musicidValue);
            param.put("musickey", musicKeyValue);
            param.put("unionid", unionid == null ? "" : unionid);
            param.put("refresh_key", refreshKey == null ? "" : refreshKey);
        }
        param.put("loginMode", 2);

        Map<String, Object> comm = buildComm(new LinkedHashMap<>());
        comm.put("tmeLoginType", loginType == 0 ? 1 : loginType);

        JsonObject body = new JsonObject();
        body.add("comm", GSON.toJsonTree(comm));
        JsonObject request = new JsonObject();
        request.addProperty("module", "music.login.LoginServer");
        request.addProperty("method", "Login");
        request.add("param", GSON.toJsonTree(param));
        body.add("req", request);
        String payload = GSON.toJson(body);

        Map<String, String> query = new LinkedHashMap<>();
        query.put("_", loginNonce());
        query.put("sign", MuSign.sign(payload));
        MuHttp.Response resp = http.postJson("https://u.y.qq.com/cgi-bin/musics.fcg", payload,
                query, linkedStr("Referer", "https://y.qq.com/"), credentialCookies());
        try {
            JsonObject json = JsonParser.parseString(resp.getBody()).getAsJsonObject();
            JsonObject req = json.getAsJsonObject("req");
            if (req == null) return RefreshResult.failure("响应缺少 req");
            int code = req.get("code") != null ? req.get("code").getAsInt() : -1;
            if (code != 0) {
                return RefreshResult.failure("刷新被拒 code=" + code);
            }
            JsonObject data = JsonExt.objOrNull(req, "data");
            if (data == null || textOrEmpty(data, "musickey").isEmpty()) {
                return RefreshResult.failure("刷新响应缺少新凭证");
            }
            return RefreshResult.success(data);
        } catch (Exception e) {
            return RefreshResult.failure("刷新响应解析失败: " + e.getMessage());
        }
    }

    /** Load one QQ album using the official album-song-list RPC. */
    public List<Track> albumTracks(String albumMid, int offset, int limit) {
        String mid = albumMid == null ? "" : albumMid.trim();
        if (mid.isEmpty()) throw new IllegalArgumentException("QQ album MID required");
        JsonObject data = musicu("music.musichallAlbum.AlbumSongList", "GetAlbumSongList",
                linked("albumMid", mid, "albumID", 0, "begin", Math.max(0, offset),
                        "num", Math.max(1, Math.min(999, limit)), "order", 2),
                false, null, "req", null);
        JsonArray rows = JsonExt.arrOrNull(data, "songList");
        List<Track> result = new ArrayList<>();
        if (rows == null) return result;
        for (JsonElement element : rows) {
            JsonObject row = element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
            JsonObject info = row == null ? null : JsonExt.objOrNull(row, "songInfo");
            if (info == null) continue;
            try {
                Track track = parseTrack(info);
                if (track != null && track.getMid() != null && !track.getMid().isEmpty()) result.add(track);
            } catch (RuntimeException ignored) {
            }
        }
        return result;
    }

    /** QQ 登录态的搜索/歌单/榜单 */

    /**
     * 单曲搜索。与专辑/歌手/歌单走同一个签名接口（{@code DoSearchForQQMusicLite}，{@code search_type=0}），
     * 读 {@code body.item_song}。
     *
     * <p>原先走的是 {@code DoSearchForQQMusicDesktop} + 桌面 comm + 浏览器 UA：那条路会间歇性
     * 返回 {@code code=2001}，且在被风控后持续失败，表现为 QQ 单曲搜不出任何结果。</p>
     *
     * <p>{@code search_type} 保持 0。2026-11 实测（游客态 + 本客户端身份）：0 与 7 都能返回结果，
     * 0 的总数更全（同一关键词 1085 对 996）。有资料称「不登录发 0 一律回 2001」，那是另一套
     * 匿名身份下的现象，不适用于这里。</p>
     */
    public List<Track> search(String keyword, int limit, int page) {
        return searchPage(keyword, page, limit).items;
    }

    /**
     * 单曲搜索，连同上游给的总数一起返回。
     *
     * <p>总数取 {@code data.meta.sum}（2026-11 实测单曲搜索带这个字段）。{@code meta} 缺失时
     * 退化为本页条数，由上层按「满页即可能还有」处理——与专辑/歌单的 {@link #searchAlbums} 一致。</p>
     */
    public SearchPage<Track> searchPage(String keyword, int page, int limit) {
        String query = keyword == null ? "" : keyword.trim();
        if (query.isEmpty()) return new SearchPage<Track>(new ArrayList<Track>(), 0);
        JsonObject data = musicu("music.search.SearchCgiService", "DoSearchForQQMusicLite",
                searchParam(query, Math.max(1, page), Math.max(1, Math.min(CATALOG_SEARCH_MAX_PAGE_SIZE, limit)), 0),
                true, searchComm(), SIGNED_REQ_KEY, null);
        JsonObject body = JsonExt.objOrNull(data, "body");
        JsonArray list = body == null ? null : JsonExt.arrOrNull(body, "item_song");
        List<Track> out = new ArrayList<>();
        if (list == null) {
            MuLog.warn("QQ search '" + query + "': 响应里没有 body.item_song");
            return new SearchPage<Track>(out, 0);
        }
        MuLog.info("QQ search '" + query + "': got " + list.size() + " 首");
        for (JsonElement element : list) {
            try {
                Track track = parseTrack(element.getAsJsonObject());
                if (track != null) out.add(track);
            } catch (Exception ignored) {
                // 单行解析失败跳过，不拖垮整个结果
            }
        }
        JsonObject meta = JsonExt.objOrNull(data, "meta");
        int total = meta == null ? out.size() : Math.max(out.size(), intOr(meta, "sum", out.size()));
        return new SearchPage<Track>(out, total);
    }

    public List<MusicPlaylist> getRecommendPlaylists(int size) {
        Map<String, Object> param = linked("From", 0, "Size", size);
        Map<String, Object> overrideComm = linked("ct", "24", "cv", "0");
        JsonObject data = musicu("music.playlist.PlaylistSquare", "GetRecommendFeed",
                param, false, null, "req", overrideComm);
        JsonArray list = JsonExt.arrOrNull(data, "List");
        List<MusicPlaylist> out = new ArrayList<>();
        if (list == null) return out;
        for (JsonElement element : list) {
            try {
                JsonObject item = element.getAsJsonObject();
                JsonObject playlist = JsonExt.objOrNull(item, "Playlist");
                JsonObject basic = playlist == null ? null : JsonExt.objOrNull(playlist, "basic");
                if (basic == null) continue;
                JsonObject cover = JsonExt.objOrNull(basic, "cover");
                JsonElement tid = basic.get("tid");
                if (tid == null || tid.isJsonNull()) continue;
                String id = tid.getAsString();
                String title = textOrEmpty(basic, "title");
                JsonElement coverEl = cover != null && cover.get("medium_url") != null && !cover.get("medium_url").isJsonNull()
                        ? cover.get("medium_url")
                        : cover != null ? cover.get("small_url") : null;
                String coverUrl = coverEl != null && !coverEl.isJsonNull() ? coverEl.getAsString() : null;
                int songCnt = intOr(basic, "song_cnt", 0);
                out.add(new MusicPlaylist(MusicSource.QQ, id, title, coverUrl, songCnt, ""));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** QQ 登录态的「猜你喜欢」电台批次；上游当前最多返回 5 首。 */
    public List<Track> getGuessYouLike() {
        JsonObject data = musicu("music.radioProxy.MbTrackRadioSvr", "get_radio_track",
                linked("id", 99, "firstplay", 1, "num", 15), false, null, "req", null);
        return parseTrackArray(JsonExt.arrOrNull(data, "tracks"), false);
    }

    /** 登录态的每日 30 首。 */
    public List<Track> getDailySongs() {
        JsonObject data = musicu("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo",
                linked("dirid", 202, "optype", 3, "tag", 1, "userinfo", 0, "pic_dpi", 300),
                false, null, "req", null);
        return parseTrackArray(JsonExt.arrOrNull(data, "songlist"), false);
    }

    /**
     * QQ 私人 FM（刷歌雷达）的一批歌曲。上游一页约 10 首；不自动重发，避免超时后重复推进推荐序列。
     */
    public List<Track> getPersonalFm(int page) {
        int safePage = Math.max(1, Math.min(100, page));
        JsonObject data = musicu("music.recommend.TrackRelationServer", "GetRadarSong",
                linked("Page", safePage, "ReqType", 0, "FavSongs", new ArrayList<>(),
                        "EntranceSongs", new ArrayList<>()), false, null, "req", null);
        JsonArray entries = JsonExt.arrOrNull(data, "VecSongs");
        List<Track> out = new ArrayList<>();
        if (entries == null) return out;
        for (JsonElement entry : entries) {
            JsonObject row = entry != null && entry.isJsonObject() ? entry.getAsJsonObject() : null;
            JsonObject song = row == null ? null : JsonExt.objOrNull(row, "Track");
            if (song == null) continue;
            try {
                Track track = parseTrack(song);
                if (track != null && track.getMid() != null && !track.getMid().isEmpty()) out.add(track);
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    /**
     * 登录用户电台分组。字段按当前官方 musicu 响应解析；目录为空时返回空列表。
     */
    public List<QQRadioGroup> getRadioGroups() {
        JsonObject data = musicu("pf.radiosvr", "GetRadiolist",
                linked("uin", musicid), false, null, "req", null);
        JsonArray groups = JsonExt.arrOrNull(data, "radio_list");
        List<QQRadioGroup> out = new ArrayList<>();
        if (groups == null) return out;
        for (JsonElement element : groups) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject group = element.getAsJsonObject();
            int groupId = intOr(group, "id", 0);
            String groupName = textOrEmpty(group, "title");
            JsonArray radios = JsonExt.arrOrNull(group, "list");
            List<QQRadioGroup.Radio> radioList = new ArrayList<>();
            if (radios != null) {
                for (JsonElement radioElement : radios) {
                    if (radioElement == null || !radioElement.isJsonObject()) continue;
                    JsonObject radio = radioElement.getAsJsonObject();
                    int id = intOr(radio, "id", 0);
                    String title = textOrEmpty(radio, "title");
                    if (id <= 0 || title.isEmpty()) continue;
                    radioList.add(new QQRadioGroup.Radio(id, title,
                            textOrEmpty(radio, "pic_url"), longOr(radio, "listenNum", 0L)));
                }
            }
            if (groupId > 0 && !groupName.isEmpty()) out.add(new QQRadioGroup(groupId, groupName, radioList));
        }
        return out;
    }

    /** QQ 官方推荐雷达的选项（手机端 GetRecRadioList 首屏）。 */
    public List<QQRadioGroup.Radio> getRecommendedRadioModes() {
        JsonObject data = musicu("music.radio.PfRadioSvr", "GetRecRadioList",
                linked("Offset", 0, "PageSize", Integer.MAX_VALUE), false, null, "req", null);
        JsonArray radios = JsonExt.arrOrNull(data, "Radios");
        List<QQRadioGroup.Radio> out = new ArrayList<>();
        if (radios == null) return out;
        for (JsonElement element : radios) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject radio = element.getAsJsonObject();
            int id = intOr(radio, "ID", 0);
            String title = textOrEmpty(radio, "Title");
            if (id > 0 && id != 99 && !title.isEmpty()) {
                out.add(new QQRadioGroup.Radio(id, title, textOrEmpty(radio, "BgPicUrl"), 0L));
            }
        }
        return out;
    }

    /** 读取一个 QQ 电台批次；id 99 使用与「猜你喜欢」相同的官方推荐接口。 */
    public List<Track> getRadioTracks(int radioId) {
        if (radioId <= 0) return new ArrayList<>();
        if (radioId == 99) return getGuessYouLike();
        JsonObject data = musicu("pf.radiosvr", "GetRadiosonglist",
                linked("id", radioId, "firstplay", 0, "num", 9), false, null, "req", null);
        return parseTrackArray(JsonExt.arrOrNull(data, "track_list"), false);
    }

    /** QQ 官方雷达模式歌曲批次；当前官方客户端请求一次返回 5 首。 */
    public List<Track> getRecommendedRadioTracks(int radioId) {
        if (radioId <= 0 || radioId == 99) return new ArrayList<>();
        JsonObject data = musicu("music.radioProxy.MbTrackRadioSvr", "get_radio_track",
                linked("id", radioId, "num", 5), false, null, "req", null);
        return parseTrackArray(JsonExt.arrOrNull(data, "tracks"), false);
    }

    /** 按一首或多首种子获取 QQ 官方自动接歌结果。 */
    public List<Track> getAutoplayTracks(List<Long> seedIds) {
        if (seedIds == null || seedIds.isEmpty()) return new ArrayList<>();
        List<Long> seeds = new ArrayList<>();
        for (Long id : seedIds) {
            if (id != null && id > 0L && !seeds.contains(id) && seeds.size() < 5) seeds.add(id);
        }
        if (seeds.isEmpty()) return new ArrayList<>();
        JsonObject data = musicu("music.recommend.AutoPlayServer", "GetAutoPlayList",
                linked("vecSong", seeds, "amount", seeds.size(), "from", 8),
                false, null, "req", null);
        return parseNestedTrackArray(JsonExt.arrOrNull(data, "vecSong"));
    }

    /** 按一首种子获取 QQ 官方相似接歌结果。 */
    public List<Track> getSimilarAutoplayTracks(long seedId) {
        if (seedId <= 0L) return new ArrayList<>();
        JsonObject data = musicu("music.recommend.AutoPlayServer", "GetRadioSimilarSongs",
                linked("vecSong", java.util.Collections.singletonList(seedId), "amount", 3, "from", 4),
                false, null, "req", null);
        return parseNestedTrackArray(JsonExt.arrOrNull(data, "vecSong"));
    }

    /**
     * 读取 QQ 音乐云盘中能关联回曲库的歌曲。原文件上传项若没有曲库 mid 不作为可播放曲目暴露。
     */
    public List<Track> getCloudSongs(int limit) {
        if (!getLoggedIn()) return new ArrayList<>();
        int max = Math.max(1, Math.min(1000, limit));
        List<Track> out = new ArrayList<>();
        for (int page = 1; page <= 10 && out.size() < max; page++) {
            JsonObject data = musicu("music.WeiyunMusic.WeiyunMusicRead", "GetMatchAudio",
                    linked("uin", musicid, "file_id", "", "page_no", page, "page_size", 2000),
                    false, null, "req", null);
            JsonArray entries = JsonExt.arrOrNull(data, "info_list");
            if (entries == null || entries.size() == 0) break;
            for (JsonElement entry : entries) {
                if (entry == null || !entry.isJsonObject()) continue;
                JsonObject item = entry.getAsJsonObject();
                if (intOr(item, "matched", 0) == 2) continue;
                JsonObject song = JsonExt.objOrNull(item, "song_info");
                if (song == null) continue;
                try {
                    Track track = parseTrack(song);
                    if (track != null && track.getMid() != null && !track.getMid().isEmpty()) {
                        out.add(track);
                        if (out.size() >= max) break;
                    }
                } catch (RuntimeException ignored) {
                }
            }
            if (intOr(data, "has_more", 0) != 1) break;
        }
        return out;
    }

    public List<Track> getPlaylistTracks(String dissid, int num) {
        long disstid;
        try {
            disstid = Long.parseLong(dissid);
        } catch (NumberFormatException e) {
            disstid = 0L;
        }
        Map<String, Object> param = linked("disstid", disstid, "onlysong", 0,
                "song_begin", 0, "song_num", num);
        Map<String, Object> overrideComm = linked("ct", "24", "cv", "0");
        JsonObject data = musicu("music.srfDissInfo.DissInfo", "CgiGetDiss",
                param, false, null, "req", overrideComm);
        JsonArray list = JsonExt.arrOrNull(data, "songlist");
        List<Track> out = new ArrayList<>();
        if (list == null) return out;
        for (JsonElement element : list) {
            try {
                out.add(parseTrack(element.getAsJsonObject()));
            } catch (Exception ignored) {
            }
            if (out.size() == 50 && list.size() > 100)
                PlaylistPages.preview(out, com.muoniumplayer.core.ncm.music.dto.Music::fromMuSourceTrack);
        }
        return out;
    }

    public List<Track> getToplist(int topId, int num) {
        Map<String, Object> param = linked("topId", topId, "offset", 0, "num", num);
        JsonObject data = musicu("music.musicToplist.Toplist", "GetDetail",
                param, false, null, null, null);
        JsonArray list = JsonExt.arrOrNull(data, "songInfoList");
        List<Track> out = new ArrayList<>();
        if (list == null) return out;
        MuLog.info("QQ toplist " + topId + ": " + list.size() + " 首");
        for (JsonElement element : list) {
            try {
                out.add(parseTrack(element.getAsJsonObject()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    // ── 取流 ───────────────────────────────────────────────────────────────

    /** 文件档位候选（与原实现一致的顺序即降级顺序）。 */
    private static final class QCand {
        final String sizeKey;
        final String prefix;
        final String ext;
        final AudioQuality q;

        QCand(String sizeKey, String prefix, String ext, AudioQuality q) {
            this.sizeKey = sizeKey;
            this.prefix = prefix;
            this.ext = ext;
            this.q = q;
        }
    }

    /**
     * 取流候选表。2026-11 补齐 OGG 三档（O801=SQ 640 / O800=HQ 320 / O600=HQ 192）——
     * QQ 已大量停发 MP3 320，缺 OGG 时 HIGH 档会直接掉 128。OGG 走普通 UrlGetVkey
     * 明文通道（规格对齐 QQMusicApi SongFileType 表），不碰加密 GetEVkey/mflac 链。
     */
    private static final QCand[] ALL_CANDS = {
            new QCand("size_flac", "F000", "flac", AudioQuality.LOSSLESS),
            new QCand("size_new_5", "O801", "ogg", AudioQuality.LOSSLESS),
            new QCand("size_new_3", "O800", "ogg", AudioQuality.HIGH),
            new QCand("size_192ogg", "O600", "ogg", AudioQuality.HIGH),
            new QCand("size_320mp3", "M800", "mp3", AudioQuality.HIGH),
            new QCand("size_128mp3", "M500", "mp3", AudioQuality.STANDARD),
            new QCand("size_96aac", "C400", "m4a", AudioQuality.STANDARD),
    };

    public SongUrl getSongUrl(Track track, AudioQuality quality) {
        String mid = track.getMid();
        if (mid == null || mid.isEmpty()) {
            throw new MusicApiException("QQ：缺少 songmid", null);
        }

        // 单曲详情：拿 file 表（media_mid / 各档 size）
        Map<String, String> dquery = linkedStr("songmid", mid, "platform", "yqq", "format", "json");
        MuHttp.Response detail = http.get("https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg",
                dquery, linkedStr("Referer", "https://y.qq.com/"), credentialCookies());
        JsonObject song = null;
        try {
            JsonObject root = JsonParser.parseString(detail.getBody()).getAsJsonObject();
            JsonArray data = JsonExt.arrOrNull(root, "data");
            if (data != null && data.size() > 0 && data.get(0).isJsonObject()) {
                song = data.get(0).getAsJsonObject();
            }
        } catch (Exception ignored) {
        }
        if (song == null) {
            return SongUrl.unavailable(quality, "获取歌曲信息失败", -1);
        }

        JsonObject file = JsonExt.objOrNull(song, "file");
        String mediaMid = mid;
        if (file != null && file.get("media_mid") != null && !file.get("media_mid").isJsonNull()) {
            String value = file.get("media_mid").getAsString();
            if (value != null && !value.isEmpty()) mediaMid = value;
        }
        int songType = intOr(song, "type", 0);

        // 「从请求档位开始向后」的语义对齐原 jar 的 subList：起点是表中**第一个与请求档
        // 同级**的候选（原 jar switch 映射 LOSSLESS→0 / HIGH→1 / STANDARD→2，即同档首条），
        // 之后**全部**参与（含更低档的兜底）。
        // 2026-11-02 探针实证：非 VIP 曲 file 表只有 M500/192ogg/M800，请求 LOSSLESS
        // 时若把低于 LOSSLESS 的候选全部 continue 掉，会误报「无可用音频」——
        // 正确行为是 F000/O801 落空后继续试 M800/M500/C400，取到第一个 purl 非空的档。
        // 注意不能用「第一个 ordinal >= 请求档」当起点：那会让 STANDARD 请求从 F000
        // 开始（标准档用户被偷偷升档，非 VIP 直接 104003）。同档首条才是对齐语义。
        int startIdx = ALL_CANDS.length;
        for (int i = 0; i < ALL_CANDS.length; i++) {
            if (ALL_CANDS[i].q == quality) {
                startIdx = i;
                break;
            }
        }
        if (startIdx == ALL_CANDS.length) {
            // 请求档在表中无同档候选（防御）：按 >= 档位首条兜底。
            for (int i = 0; i < ALL_CANDS.length; i++) {
                if (ALL_CANDS[i].q.ordinal() >= quality.ordinal()) {
                    startIdx = i;
                    break;
                }
            }
        }
        JsonArray sizeNew = file != null ? JsonExt.arrOrNull(file, "size_new") : null;
        List<QCand> cands = new ArrayList<>();
        for (int i = startIdx; i < ALL_CANDS.length; i++) {
            QCand cand = ALL_CANDS[i];
            if (file == null) continue;
            long size;
            if (cand.sizeKey.startsWith("size_new_")) {
                int idx = Integer.parseInt(cand.sizeKey.substring("size_new_".length()));
                JsonElement el = sizeNew != null && idx < sizeNew.size() ? sizeNew.get(idx) : null;
                size = el != null && !el.isJsonNull() ? el.getAsLong() : 0L;
            } else {
                JsonElement sizeEl = file.get(cand.sizeKey);
                size = sizeEl != null && !sizeEl.isJsonNull() ? sizeEl.getAsLong() : 0L;
            }
            if (size > 0L) cands.add(cand);
        }
        // file 表整表为空的兜底：无信息可用时按请求档位给一个纯降级序列（vkey 层自己会拒）。
        if (cands.isEmpty() && file != null) {
            for (int i = Math.max(startIdx, ALL_CANDS.length - 2); i < ALL_CANDS.length; i++) {
                cands.add(ALL_CANDS[i]);
            }
        }
        if (cands.isEmpty()) {
            return SongUrl.unavailable(quality, "无可用音频", -1);
        }

        List<String> songmids = new ArrayList<>();
        List<String> filenames = new ArrayList<>();
        List<Integer> songtypes = new ArrayList<>();
        for (QCand cand : cands) {
            songmids.add(mid);
            filenames.add(cand.prefix + mediaMid + '.' + cand.ext);
            songtypes.add(songType);
        }
        Map<String, Object> param = new LinkedHashMap<>();
        param.put("guid", guid);
        param.put("songmid", songmids);
        param.put("filename", filenames);
        param.put("songtype", songtypes);
        param.put("uin", musicid.isEmpty() ? "0" : musicid);
        param.put("loginflag", 1);
        param.put("platform", "20");

        JsonObject data = vkeyRequest(param);
        JsonArray infos = JsonExt.arrOrNull(data, "midurlinfo");
        String sip = "https://dl.stream.qqmusic.qq.com/";
        JsonArray sips = JsonExt.arrOrNull(data, "sip");
        if (sips != null && sips.size() > 0 && !sips.get(0).isJsonNull()) {
            String value = sips.get(0).getAsString();
            if (value != null) sip = value;
        }
        if (sip.startsWith("http://")) sip = "https://" + sip.substring("http://".length());

        boolean standardRequested = false;
        boolean allStandardDenied = true;
        for (int i = 0; i < cands.size(); i++) {
            String purl = null;
            int stepResult = -1;
            if (infos != null && i < infos.size() && infos.get(i).isJsonObject()) {
                JsonObject info = infos.get(i).getAsJsonObject();
                JsonElement purlEl = info.get("purl");
                if (purlEl != null && !purlEl.isJsonNull()) purl = purlEl.getAsString();
                JsonElement resEl = info.get("result");
                if (resEl != null && !resEl.isJsonNull()) stepResult = resEl.getAsInt();
            }
            if (cands.get(i).q == AudioQuality.STANDARD) {
                standardRequested = true;
                allStandardDenied &= stepResult == SongUrl.RESULT_NO_PERMISSION;
            }
            if (purl != null && !purl.isEmpty()) {
                QCand cand = cands.get(i);
                MuLog.info("QQ vkey " + mid + ": " + cand.prefix + " ok");
                return new SongUrl(sip + purl, cand.q, cand.ext, 0L, false, 0L, 0L, null,
                        stepResult, cand.prefix);
            }
        }

        int result = -1;
        boolean needBuy = false;
        if (infos != null && infos.size() > 0 && infos.get(0).isJsonObject()) {
            JsonObject info0 = infos.get(0).getAsJsonObject();
            JsonElement resultEl = info0.get("result");
            if (resultEl != null && !resultEl.isJsonNull()) result = resultEl.getAsInt();
            JsonElement buyEl = info0.get("pneedbuy");
            if (buyEl != null && !buyEl.isJsonNull()) needBuy = buyEl.getAsInt() == 1;
        }
        // result 码分级（QQMusicApi download.md 码表）：104003 无权限 / 104004 VKey 失败 /
        // 104013 设备受限；其余按付费语义归因。文案供播放失败归因直读。
        String reason;
        switch (result) {
            case SongUrl.RESULT_NO_PERMISSION:
                reason = "需要绿钻会员（或无版权）";
                break;
            case SongUrl.RESULT_VKEY_FAILED:
                reason = "VKey 获取失败（可重试）";
                break;
            case SongUrl.RESULT_DEVICE_LIMIT:
                reason = "登录设备已达上限，请在 QQ 音乐 App 内移除设备";
                break;
            default:
                reason = !needBuy && !track.getVip() ? "暂时无法播放" : "需要 QQ 音乐会员/付费";
        }
        MuLog.info("QQ vkey " + mid + ": 无 purl, result=" + result + " → " + reason);
        return SongUrl.unavailable(quality, reason, result, standardRequested && allStandardDenied);
    }

    // ── 歌词 ───────────────────────────────────────────────────────────────

    public Lyric getLyric(Track track) {
        String mid = track.getMid();
        if (mid == null || mid.isEmpty()) {
            throw new MusicApiException("QQ：缺少 songmid", null);
        }
        Map<String, String> query = linkedStr("songmid", mid, "format", "json",
                "nobase64", "1", "g_tk", "5381");
        MuHttp.Response resp = http.get("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg",
                query, linkedStr("Referer", "https://y.qq.com/"), null);
        String body = resp.getBody().trim();
        String jsonText = body.startsWith("{") ? body
                : beforeLast(after(body, '('), ')');
        JsonObject json;
        try {
            json = JsonParser.parseString(jsonText).getAsJsonObject();
        } catch (Exception e) {
            json = null;
        }
        if (json == null) {
            return new Lyric("", null, null, new ArrayList<>());
        }
        // 请求带 nobase64=1：响应是明文 LRC，不走 Base64 解码（实测 2026-11-02，
        // 探针拿到 [ti:晴天] 明文头）。decodeBase64 只留给未带该参数的调用形态。
        String lrc = textField(json, "lyric");
        if (lrc == null) lrc = decodeBase64Field(json, "lyric");
        if (lrc == null) lrc = "";
        String trans = textField(json, "trans");
        if (trans == null) trans = decodeBase64Field(json, "trans");
        return new Lyric(lrc, trans, null, LyricParser.INSTANCE.parse(lrc, trans, null));
    }

    /** 直接读明文字段；缺失/空返回 null。 */
    private static String textField(JsonObject json, String field) {
        JsonElement element = json.get(field);
        if (element == null || element.isJsonNull()) return null;
        String raw = element.getAsString();
        return (raw == null || raw.isBlank()) ? null : raw;
    }

    /** Base64 形态兜底解码（未带 nobase64 参数的响应）；失败返回 null。 */
    private static String decodeBase64Field(JsonObject json, String field) {
        String raw = textField(json, field);
        if (raw == null) return null;
        try {
            return new String(Base64.getDecoder().decode(raw), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }


    // ── 用户信息 ───────────────────────────────────────────────────────────

    public QQUserInfo getUserInfo() {
        if (!getLoggedIn()) return null;
        Map<String, String> query = linkedStr("ct", "20", "cv", "4747474",
                "cid", "205360838", "userid", musicid);
        MuHttp.Response resp = http.get("https://c6.y.qq.com/rsc/fcgi-bin/fcg_get_profile_homepage.fcg",
                query, linkedStr("Referer", "https://y.qq.com/"), credentialCookies());
        String body = resp.getBody();
        String text = (!body.startsWith("callback(") && !body.contains(")("))
                ? body : beforeLast(after(body, '('), ')');
        JsonObject creator = null;
        try {
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            JsonObject data = JsonExt.objOrNull(json, "data");
            creator = data == null ? null : JsonExt.objOrNull(data, "creator");
        } catch (Exception ignored) {
        }
        String nick = creator != null && creator.get("nick") != null && !creator.get("nick").isJsonNull()
                ? creator.get("nick").getAsString() : null;
        if (nick != null && nick.matches("^[A-Za-z0-9+/]+={0,2}$") && nick.length() % 4 == 0) {
            // 昵称疑似 Base64：解码后全为可打印字符才采用
            try {
                String decoded = new String(Base64.getDecoder().decode(nick), StandardCharsets.UTF_8);
                boolean printable = !decoded.isBlank();
                if (printable) {
                    for (int i = 0; i < decoded.length(); i++) {
                        char c = decoded.charAt(i);
                        if (c < ' ' || c == 0x7F) {
                            printable = false;
                            break;
                        }
                    }
                }
                if (printable) nick = decoded;
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (nick == null || nick.isEmpty()) nick = "QQ用户" + musicid;
        String headpic = creator != null && creator.get("headpic") != null && !creator.get("headpic").isJsonNull()
                ? creator.get("headpic").getAsString() : null;
        String avatar = (headpic != null && !headpic.isBlank())
                ? headpic : "https://q1.qlogo.cn/g?b=qq&nk=" + musicid + "&s=100";
        return new QQUserInfo(musicid, nick, avatar);
    }

    /** 新建 QQ 自有歌单；返回 tid，失败抛出带上游阶段信息的异常。 */
    public long createPlaylist(String name) {
        String cleanName = requirePlaylistName(name);
        JsonObject data = musicu("music.musicasset.PlaylistBaseWrite", "AddPlaylist",
                linked("dirName", cleanName), false, null, "req", null);
        JsonObject result = writeResult(data);
        long tid = longOr(result, "tid", 0L);
        long dirId = longOr(result, "dirId", 0L);
        if (tid <= 0L || dirId <= 0L || dirId >= 200L) {
            throw new MusicApiException("QQ：新建歌单未返回有效目录信息", null);
        }
        JsonObject owned = findOwnedPlaylist(tid);
        if (owned == null || longOr(owned, "dirId", 0L) != dirId
                || !cleanName.equals(textOrEmpty(owned, "dirName"))) {
            throw new MusicApiException("QQ：歌单已提交，但写后核对未通过", null);
        }
        return tid;
    }

    /** 重命名本人创建的普通歌单，并在写后重新读取确认。 */
    public boolean renamePlaylist(long tid, String name) {
        if (tid <= 0L) return false;
        String cleanName = requirePlaylistName(name);
        JsonObject owned = findOwnedPlaylist(tid);
        long dirId = owned == null ? 0L : longOr(owned, "dirId", 0L);
        if (dirId <= 0L || dirId >= 200L || intOr(owned, "dirType", 0) != 0) return false;

        JsonObject beforeData = musicu("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo",
                linked("dirid", dirId, "optype", 3, "tag", 1, "userinfo", 0, "pic_dpi", 300),
                false, null, "req", null);
        JsonObject before = JsonExt.objOrNull(beforeData, "dirinfo");
        if (before == null || longOr(before, "dirid", 0L) != dirId) return false;
        String description = textOrEmpty(before, "desc");
        String picUrl = textOrEmpty(before, "picurl");
        int visibility = intOr(before, "dir_show", 0);
        if (visibility != 1 && visibility != 2) return false;
        JsonArray tags = JsonExt.arrOrNull(before, "tag");
        List<Integer> tagIds = new ArrayList<>();
        if (tags != null) {
            for (JsonElement tag : tags) {
                if (tag == null || !tag.isJsonObject()) return false;
                int tagId = intOr(tag.getAsJsonObject(), "id", 0);
                if (tagId <= 0) return false;
                tagIds.add(tagId);
            }
        }

        JsonObject result = writeResult(musicu("music.musicasset.PlaylistBaseWrite", "EditPlaylist",
                linked("dirId", dirId, "mask", 95, "dirNewName", cleanName,
                        "dirNewDesc", description, "dirNewPicUrl", picUrl, "dirNewPicUrl2", "",
                        "dirNewtaglist", joinInts(tagIds), "dirShow", visibility),
                false, null, "req", null));
        if (longOr(result, "dirId", 0L) != dirId || longOr(result, "tid", 0L) != tid) return false;
        JsonObject afterData = musicu("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo",
                linked("dirid", dirId, "optype", 3, "tag", 1, "userinfo", 0, "pic_dpi", 300),
                false, null, "req", null);
        JsonObject after = JsonExt.objOrNull(afterData, "dirinfo");
        return after != null && cleanName.equals(textOrEmpty(after, "title"))
                && description.equals(textOrEmpty(after, "desc"))
                && picUrl.equals(textOrEmpty(after, "picurl"))
                && visibility == intOr(after, "dir_show", 0);
    }

    /** 删除本人创建的普通歌单；写后确认该 tid 与目录 id 均已消失。 */
    public boolean deletePlaylist(long tid) {
        if (tid <= 0L) return false;
        JsonObject owned = findOwnedPlaylist(tid);
        long dirId = owned == null ? 0L : longOr(owned, "dirId", 0L);
        if (dirId <= 0L || dirId >= 200L || intOr(owned, "dirType", 0) != 0) return false;
        JsonObject result = writeResult(musicu("music.musicasset.PlaylistBaseWrite", "DelPlaylist",
                linked("dirId", dirId), false, null, "req", null));
        if (longOr(result, "dirId", 0L) != dirId || longOr(result, "tid", 0L) != tid
                || longOr(result, "updateTime", -1L) != 0L) return false;
        return findOwnedPlaylist(tid) == null;
    }

    /** 往本人创建的普通歌单加/删一首歌；仅在 QQ 明确回报对应目录和 tid 时返回成功。 */
    public boolean updatePlaylistTrack(long tid, long songId, boolean add) {
        if (tid <= 0L || songId <= 0L) return false;
        JsonObject owned = findOwnedPlaylist(tid);
        long dirId = owned == null ? 0L : longOr(owned, "dirId", 0L);
        if (dirId <= 0L || dirId >= 200L || intOr(owned, "dirType", 0) != 0) return false;
        JsonObject song = new JsonObject();
        song.addProperty("songId", songId);
        song.addProperty("songType", 0);
        JsonArray songs = new JsonArray();
        songs.add(song);
        JsonObject result = writeResult(musicu("music.musicasset.PlaylistDetailWrite",
                add ? "AddSonglist" : "DelSonglist",
                linked("dirId", dirId, "v_songInfo", GSON.fromJson(songs, Object.class)),
                false, null, "req", null));
        return longOr(result, "dirId", 0L) == dirId && longOr(result, "tid", 0L) == tid;
    }

    /** 设置 QQ「我喜欢」；先校验曲目身份，写入后再读回确认。 */
    public boolean setLike(long songId, String mid, boolean liked) {
        if (songId <= 0L || mid == null || mid.isEmpty() || !getLoggedIn()) return false;
        var owner = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.capture(
                com.muoniumplayer.core.ncm.music.MusicPlatform.QQ);
        JsonObject detail = musicu("music.pf_song_detail_svr", "get_song_detail_yqq",
                linked("song_type", 0, "song_mid", mid), false, null, "req", null);
        JsonObject track = JsonExt.objOrNull(detail, "track_info");
        if (owner.invalidated() || track == null || longOr(track, "id", 0L) != songId
                || !mid.equals(textOrEmpty(track, "mid"))) return false;

        if (readLike(mid) == liked) return !owner.invalidated();
        if (owner.invalidated()) return false;
        JsonObject song = new JsonObject();
        song.addProperty("songId", songId);
        song.addProperty("songType", 0);
        JsonArray songs = new JsonArray();
        songs.add(song);
        JsonObject result = writeResult(musicu("music.musicasset.PlaylistDetailWrite",
                liked ? "AddSonglist" : "DelSonglist",
                linked("dirId", 201, "v_songInfo", GSON.fromJson(songs, Object.class)),
                false, null, "req", null));
        if (!((longOr(result, "dirId", 0L) == 201L && longOr(result, "tid", 0L) > 0L)
                || (longOr(result, "dirId", -1L) == 0L && longOr(result, "tid", -1L) == 0L))) {
            return false;
        }
        return !owner.invalidated() && readLike(mid) == liked && !owner.invalidated();
    }

    private boolean readLike(String mid) {
        Boolean liked = readLikes(java.util.Collections.singletonList(mid)).get(mid);
        if (liked == null) throw new MusicApiException("QQ 未确认收藏状态", null);
        return liked;
    }

    Map<String, Boolean> readLikes(List<String> mids) {
        if (mids.isEmpty() || !getLoggedIn()) return java.util.Collections.emptyMap();
        JsonObject data = musicu("music.musicasset.SongFavRead", "IsSongFanByMid",
                linked("v_songMid", mids), false, null, "req", null);
        return readMembership(JsonExt.objOrNull(data, "m_fan"), mids);
    }

    static Map<String, Boolean> readMembership(JsonObject fans, List<String> mids) {
        Map<String, Boolean> result = new java.util.LinkedHashMap<>();
        if (fans == null) return result;
        for (String mid : mids) {
            JsonElement value = fans.get(mid);
            if (value == null || !value.isJsonPrimitive()) continue;
            String flag = value.getAsString();
            if ("true".equalsIgnoreCase(flag) || "1".equals(flag)) result.put(mid, true);
            if ("false".equalsIgnoreCase(flag) || "0".equals(flag)) result.put(mid, false);
        }
        return result;
    }

    JsonObject likedPlaylistDirectory() {
        return likedPlaylistDirectory(accountPlaylistDirectories());
    }

    static JsonObject likedPlaylistDirectory(JsonArray directories) {
        if (directories == null) return null;
        for (JsonElement item : directories) {
            if (!item.isJsonObject()) continue;
            JsonObject row = item.getAsJsonObject();
            if (longOr(row, "dirId", -1L) != 201L) continue;
            long tid = longOr(row, "tid", 0L);
            if (tid > 0L) return row;
        }
        return null;
    }

    private JsonArray accountPlaylistDirectories() {
        JsonObject data = musicu("music.musicasset.PlaylistBaseRead", "GetPlaylistByUin",
                linked("uin", musicid), false, null, "req", null);
        return JsonExt.arrOrNull(data, "v_playlist");
    }

    private JsonObject findOwnedPlaylist(long tid) {
        JsonArray playlists = accountPlaylistDirectories();
        if (playlists == null) return null;
        JsonObject match = null;
        for (JsonElement item : playlists) {
            if (item == null || !item.isJsonObject()) continue;
            JsonObject playlist = item.getAsJsonObject();
            if (longOr(playlist, "tid", 0L) != tid) continue;
            if (match != null) throw new MusicApiException("QQ：自建歌单目录 id 不唯一", null);
            match = playlist;
        }
        if (match == null || intOr(match, "dirType", 0) != 0) return null;
        return match;
    }

    private static JsonObject writeResult(JsonObject data) {
        if (data == null || intOr(data, "retCode", -1) != 0) {
            throw new MusicApiException("QQ：歌单写入被拒绝", null);
        }
        JsonObject result = JsonExt.objOrNull(data, "result");
        if (result == null) throw new MusicApiException("QQ：歌单写入响应格式异常", null);
        return result;
    }

    private static String requirePlaylistName(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty() || clean.codePointCount(0, clean.length()) > 20
                || clean.chars().anyMatch(c -> c < 32 || c == 127)) {
            throw new IllegalArgumentException("QQ 歌单名需为 1-20 个字符且不能包含控制字符");
        }
        return clean;
    }

    private static String joinInts(List<Integer> values) {
        StringBuilder result = new StringBuilder();
        for (Integer value : values) {
            if (result.length() > 0) result.append(',');
            result.append(value);
        }
        return result.toString();
    }

    // ── QQ 扫码登录 ────────────────────────────────────────────────────────

    /**
     * 带 cookie jar 的 GET（对应原 jar 的 jarGet）：请求携带 jar，响应 Set-Cookie 并回。
     * 扫码链路（ptqrshow → ptqrlogin → check_sig → authorize）全部依赖这条语义——
     * qrsig / p_skey 等中间票据都住在 jar 里，漏一步后面全断。
     */
    private MuHttp.Response jarGet(String url, Map<String, String> query, String referer) {
        MuHttp.Response r = http.get(url, query, linkedStr("Referer", referer), loginJar);
        mergeIntoJar(r.getSetCookies());
        return r;
    }

    private MuHttp.Response jarPostForm(String url, Map<String, String> form, String referer) {
        MuHttp.Response r = http.postForm(url, form, new LinkedHashMap<>(), loginJar);
        mergeIntoJar(r.getSetCookies());
        return r;
    }

    private void mergeIntoJar(Map<String, String> setCookies) {
        if (setCookies == null) return;
        for (Map.Entry<String, String> entry : setCookies.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                loginJar.put(entry.getKey(), entry.getValue());
            }
        }
    }

    public QrCode createQrCode() {
        loginJar.clear();
        Map<String, String> query = linkedStr("appid", "716027609", "e", "2", "l", "M",
                "s", "3", "d", "72", "v", "4", "t", "0." + loginNonce(),
                "daid", "383", "pt_3rd_aid", "100497308");
        MuHttp.Response show = jarGet("https://ssl.ptlogin2.qq.com/ptqrshow", query,
                "https://xui.ptlogin2.qq.com/");
        String qrsig = loginJar.get("qrsig");
        if (qrsig == null) {
            throw new MusicApiException("QQ：获取 qrsig 失败", null);
        }
        // ptqrshow 的响应体就是二维码 PNG 本体（探针实测 440+ 字节）；UI 直接渲染
        // data URL（AccountManagerOverlay 的 upstreamImage 路径），漏了它就是
        // 「二维码图片为空」——2026-11-03 实机截图报错即此。
        String dataUrl = "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(show.getBytes());
        return new QrCode(qrsig, dataUrl);
    }

    public QrLoginState checkQrCode(QrCode qr) {
        Map<String, String> args = linkedStr(
                "u1", "https://graph.qq.com/oauth2.0/login_jump",
                "ptqrtoken", String.valueOf(MuHash33.hash33(qr.getKey(), 0)),
                "ptredirect", "0", "h", "1", "t", "1", "g", "1", "from_ui", "1",
                "ptlang", "2052", "action", "0-0-" + loginNonce(),
                "js_ver", "20102616", "js_type", "1", "login_sig", "",
                "pt_uistyle", "40", "aid", "716027609", "daid", "383",
                "pt_3rd_aid", "100497308", "has_onekey", "1");
        MuHttp.Response resp = jarGet("https://ssl.ptlogin2.qq.com/ptqrlogin", args,
                "https://xui.ptlogin2.qq.com/");
        Matcher cb = PTUI_CB.matcher(resp.getBody());
        if (!cb.find()) return QrLoginState.ERROR;
        String sigx = cb.group(1);

        List<String> argsList = new ArrayList<>();
        Matcher argMatcher = PTUI_ARG.matcher(sigx);
        while (argMatcher.find()) {
            argsList.add(argMatcher.group(1).replace("\\'", "'").replace("\\\\", "\\"));
        }
        if (argsList.isEmpty()) return QrLoginState.ERROR;
        String state = argsList.get(0);
        switch (state) {
            case "0": {
                String url = argsList.size() > 2 ? argsList.get(2) : null;
                if (url == null) return QrLoginState.ERROR;
                Matcher sigxMatcher = SIGX_RE.matcher(url);
                if (!sigxMatcher.find()) return QrLoginState.ERROR;
                String sigxValue = sigxMatcher.group(1);
                Matcher uinMatcher = UIN_RE.matcher(url);
                if (!uinMatcher.find()) return QrLoginState.ERROR;
                String uin = uinMatcher.group(1);
                try {
                    authorizeQq(uin, sigxValue);
                    return QrLoginState.CONFIRMED;
                } catch (Exception e) {
                    MuLog.error("QQ 授权失败", e);
                    return QrLoginState.ERROR;
                }
            }
            case "65":
                return QrLoginState.EXPIRED;
            case "66":
                return QrLoginState.WAITING;
            case "67":
                return QrLoginState.SCANNED;
            default:
                return QrLoginState.ERROR;
        }
    }

    private void authorizeQq(String uin, String sigx) {
        Map<String, String> checkSig = linkedStr(
                "uin", uin, "pttype", "1", "service", "ptqrlogin", "nodirect", "0",
                "ptsigx", sigx, "s_url", "https://graph.qq.com/oauth2.0/login_jump",
                "ptlang", "2052", "ptredirect", "100", "aid", "716027609", "daid", "383",
                "j_later", "0", "low_login_hour", "0", "regmaster", "0",
                "pt_login_type", "3", "pt_aid", "0", "pt_aaid", "16", "pt_light", "0",
                "pt_3rd_aid", "100497308");
        jarGet("https://ssl.ptlogin2.graph.qq.com/check_sig", checkSig,
                "https://xui.ptlogin2.qq.com/");
        String pSkey = loginJar.get("p_skey");
        if (pSkey == null) {
            throw new MusicApiException("QQ：获取 p_skey 失败", null);
        }
        Map<String, String> form = linkedStr(
                "response_type", "code", "client_id", "100497308",
                "redirect_uri", "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/",
                "scope", "get_user_info,get_app_friends", "state", "state", "switch", "",
                "from_ptlogin", "1", "src", "1", "update_auth", "1", "openapi", "1010_1030",
                "g_tk", String.valueOf(MuHash33.hash33(pSkey, 5381)),
                "auth_time", loginNonce(), "ui", UUID.randomUUID().toString());
        MuHttp.Response authorize = jarPostForm("https://graph.qq.com/oauth2.0/authorize",
                form, "https://graph.qq.com/");
        String code = followForCode(authorize);
        Map<String, Object> param = linked("code", code);
        Map<String, Object> extraComm = linked("tmeLoginType", 2);
        JsonObject data = musicu("QQConnectLogin.LoginServer", "QQLogin",
                param, false, extraComm, null, null);
        musicid = textOrEmpty(data, "musicid");
        musicKey = textOrEmpty(data, "musickey");
        if (!getLoggedIn()) {
            throw new MusicApiException("QQ：登录换取凭证失败", null);
        }
        // 续期材料随登录捕获（2026-11 补齐）：QQLogin 响应若带 refresh 字段则暂存，
        // 宿主 persistLogin 时读走落盘；不带则保持空串（续期链路对空材料有保护）。
        lastLoginRefreshKey = textOrEmpty(data, "refresh_key");
        lastLoginRefreshToken = textOrEmpty(data, "refresh_token");
        lastLoginOpenid = textOrEmpty(data, "openid");
        lastLoginUnionid = textOrEmpty(data, "unionid");
        lastLoginExpiredAt = longOr(data, "expired_at", 0L);
        lastLoginType = 1; // QQ 扫码通道
    }

    // 最近一次 QQLogin 成功响应里的续期材料（宿主 persistLogin 消费后无残留意义）。
    private String lastLoginRefreshKey = "";
    private String lastLoginRefreshToken = "";
    private String lastLoginOpenid = "";
    private String lastLoginUnionid = "";
    private long lastLoginExpiredAt = 0L;
    private int lastLoginType = 0;

    public String consumeLastLoginRefreshKey() {
        String v = lastLoginRefreshKey;
        lastLoginRefreshKey = "";
        return v;
    }

    public String consumeLastLoginRefreshToken() {
        String v = lastLoginRefreshToken;
        lastLoginRefreshToken = "";
        return v;
    }

    public String consumeLastLoginOpenid() {
        String v = lastLoginOpenid;
        lastLoginOpenid = "";
        return v;
    }

    public String consumeLastLoginUnionid() {
        String v = lastLoginUnionid;
        lastLoginUnionid = "";
        return v;
    }

    public long consumeLastLoginExpiredAt() {
        long v = lastLoginExpiredAt;
        lastLoginExpiredAt = 0L;
        return v;
    }

    public int consumeLastLoginType() {
        int v = lastLoginType;
        lastLoginType = 0;
        return v;
    }

    private String followForCode(MuHttp.Response start) {
        String loc = start.header("Location");
        String body = start.getBody();
        MuLog.info("QQ authorize resp: status=" + start.getStatus() + ", firstLoc='"
                + abbreviate(loc == null ? "" : loc, 220) + "'");
        String code = extractCode(loc);
        if (code != null) return code;
        for (int hop = 0; loc != null && hop < 6; hop++) {
            String url = loc.startsWith("http") ? loc : "https://graph.qq.com" + loc;
            MuHttp.Response r = jarGet(url, new LinkedHashMap<>(), "https://graph.qq.com/");
            body = r.getBody();
            loc = r.header("Location");
            code = extractCode(loc);
            if (code != null) return code;
            code = extractCode(body);
            if (code != null) return code;
        }
        Matcher title = Pattern.compile("<title>(.*?)</title>", Pattern.CASE_INSENSITIVE)
                .matcher(body);
        String detail = title.find() ? title.group(1) : "";
        throw new MusicApiException("QQ：授权跳转未取得 code" + (detail.isEmpty() ? "" : "（" + detail + "）"), null);
    }

    // ── musicu RPC 内核 ────────────────────────────────────────────────────

    private JsonObject musicu(String module, String method, Map<String, Object> param,
                              boolean sign, Map<String, Object> extraComm, String reqKey,
                              Map<String, Object> overrideComm) {
        Map<String, Object> comm = overrideComm != null ? overrideComm : buildComm(extraComm);
        if (reqKey == null) reqKey = "req";
        JsonObject body = new JsonObject();
        body.add("comm", GSON.toJsonTree(comm));
        JsonObject request = new JsonObject();
        request.addProperty("module", module);
        request.addProperty("method", method);
        request.add("param", GSON.toJsonTree(param));
        body.add(reqKey, request);
        // 签名必须基于实际发送的那串字节（与 SPlayer request.ts 同理）：先序列化，再对同一串签名。
        String payload = GSON.toJson(body);
        Map<String, String> query = new LinkedHashMap<>();
        String url;
        if (sign) {
            // SPlayer 的签名请求只带 sign，不带时间戳；带多余参数会改变风控判定，保持一致。
            query.put("sign", MuSign.sign(payload));
            url = "https://u.y.qq.com/cgi-bin/musics.fcg";
        } else {
            url = "https://u.y.qq.com/cgi-bin/musicu.fcg";
        }
        Map<String, String> headers = linkedStr("Referer", "https://y.qq.com/");
        headers.put("User-Agent", QQ_CLIENT_USER_AGENT);
        MuHttp.Response resp = http.postJson(url, payload, query, headers, credentialCookies());
        JsonObject json;
        try {
            json = JsonParser.parseString(resp.getBody()).getAsJsonObject();
        } catch (Exception e) {
            throw new MusicApiException("QQ：响应解析失败 (" + module + '.' + method + ')', e);
        }
        if (json == null) {
            throw new MusicApiException("QQ：响应解析失败 (" + module + '.' + method + ')', null);
        }
        // 外层 code 与内层 code 都要看（SPlayer 同样两层都查）：外层非 0 时内层可能缺失或语义不同。
        int outerCode = intOr(json, "code", 0);
        JsonObject reqObj = JsonExt.objOrNull(json, reqKey);
        if (reqObj == null) {
            throw new MusicApiException("QQ：响应缺少 " + reqKey + " (outer=" + outerCode + ", "
                    + module + '.' + method + ')', null);
        }
        int code = reqObj.get("code") != null ? reqObj.get("code").getAsInt() : -1;
        if (outerCode != 0 || code != 0) {
            MuLog.warn("QQ RPC 被拒绝: outer=" + outerCode + " inner=" + code + " (" + module + '.' + method + ')');
            throw new MusicApiException("QQ：接口返回 outer=" + outerCode + " inner=" + code
                    + " (" + module + '.' + method + ')', null);
        }
        JsonObject data = JsonExt.objOrNull(reqObj, "data");
        return data != null ? data : new JsonObject();
    }

    private JsonObject vkeyRequest(Map<String, Object> param) {
        MuLog.info("QQ vkey req: cookies=" + credentialCookies().keySet()
                + ", keystPrefix='" + abbreviate(musicKey, 6) + "' guid=" + guid);
        JsonObject body = new JsonObject();
        // comm 必须随取流请求发送：2026-12 实测 GET 只带 req_0/param（无 comm）时，
        // 上游对已登录账号也返回空 purl（104009 invalidq）；补上 ct/cv/uin/qq/authst
        // 这套身份后同一 guid、同一请求路径正常出 purl。与 musicu RPC 共用 buildComm。
        body.add("comm", GSON.toJsonTree(buildComm(null)));
        JsonObject request = new JsonObject();
        request.addProperty("module", "vkey.GetVkeyServer");
        request.addProperty("method", "CgiGetVkey");
        request.add("param", GSON.toJsonTree(param));
        body.add("req_0", request);
        Map<String, String> query = linkedStr("format", "json", "platform", "yqq.json",
                "needNewCode", "0", "data", GSON.toJson(body));
        MuHttp.Response resp = http.get("https://u.y.qq.com/cgi-bin/musicu.fcg", query,
                linkedStr("Referer", "https://y.qq.com/"), credentialCookies());
        try {
            JsonObject json = JsonParser.parseString(resp.getBody()).getAsJsonObject();
            JsonObject req0 = JsonExt.objOrNull(json, "req_0");
            JsonObject data = req0 == null ? null : JsonExt.objOrNull(req0, "data");
            return data != null ? data : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    /**
     * 默认 comm：伪装 Android 客户端（与 SPlayer {@code qqmusic/core/config.ts} 的
     * {@code getCommonParams()} 逐字段一致）。
     *
     * <p>为什么要带设备字段：上游按 {@code User-Agent + cv} 认客户端。原先的 {@code cv=12080008}
     * 配桌面浏览器 UA，搜索类接口会被静默拒绝（{@code code=0} 但结果数组全空）或返回
     * {@code 2001}/{@code 104403}。签名算法本身与 SPlayer 黄金基准逐位一致，问题只在身份。</p>
     */
    private Map<String, Object> buildComm(Map<String, Object> extra) {
        Map<String, Object> comm = new LinkedHashMap<>();
        comm.put("ct", 11);
        comm.put("cv", 14090008);
        comm.put("v", 14090008);
        comm.put("chid", "10003505");
        comm.put("os_ver", "15");
        comm.put("phonetype", "24122RKC7C");
        comm.put("tmeAppID", "qqmusic");
        comm.put("nettype", "NETWORK_WIFI");
        comm.put("udid", "0");
        comm.put("OpenUDID", "0");
        comm.put("QIMEI36", "0");
        comm.put("uin", musicid.isEmpty() ? "0" : musicid);
        if (getLoggedIn()) {
            comm.put("qq", musicid);
            comm.put("authst", musicKey);
        }
        if (extra != null) comm.putAll(extra);
        return comm;
    }

    private Map<String, String> credentialCookies() {
        if (!getLoggedIn()) return new LinkedHashMap<>();
        Map<String, String> cookies = new LinkedHashMap<>();
        cookies.put("uin", musicid);
        cookies.put("qqmusic_uin", musicid);
        cookies.put("qm_keyst", musicKey);
        cookies.put("qqmusic_key", musicKey);
        return cookies;
    }

    private String loginNonce() {
        return String.valueOf(System.currentTimeMillis() + nonceCounter.getAndIncrement());
    }

    private static Track parseTrack(JsonObject o) {
        JsonElement midEl = o.get("mid") != null ? o.get("mid") : o.get("songmid");
        String mid = midEl != null && !midEl.isJsonNull() ? midEl.getAsString() : null;
        JsonElement idEl = o.get("id") != null ? o.get("id") : o.get("songid");
        String id = idEl != null && !idEl.isJsonNull() && idEl.getAsString() != null
                ? idEl.getAsString() : (mid != null ? mid : "");

        String singers = "";
        JsonArray singerArr = JsonExt.arrOrNull(o, "singer");
        if (singerArr != null) {
            List<String> names = new ArrayList<>();
            for (JsonElement element : singerArr) {
                JsonElement name = element.getAsJsonObject().get("name");
                if (name != null && !name.isJsonNull()) names.add(name.getAsString());
            }
            singers = String.join(" / ", names);
        }

        JsonObject album = JsonExt.objOrNull(o, "album");
        String albumName = "";
        if (album != null && album.get("name") != null && !album.get("name").isJsonNull()) {
            albumName = album.get("name").getAsString();
        } else {
            JsonElement alt = o.get("albumname");
            if (alt != null && !alt.isJsonNull()) albumName = alt.getAsString();
        }

        String albumPmid = null;
        if (album != null) {
            JsonElement pmid = album.get("pmid");
            if (pmid != null && !pmid.isJsonNull()) albumPmid = pmid.getAsString();
            if (albumPmid == null) {
                JsonElement albumMid = album.get("mid");
                if (albumMid != null && !albumMid.isJsonNull()) albumPmid = albumMid.getAsString();
            }
        }
        if (albumPmid == null) {
            JsonElement albumMid = o.get("albummid");
            if (albumMid != null && !albumMid.isJsonNull()) albumPmid = albumMid.getAsString();
        }

        long interval = longOr(o, "interval", 0L);
        boolean vip = false;
        JsonObject pay = JsonExt.objOrNull(o, "pay");
        if (pay != null && pay.get("pay_play") != null && !pay.get("pay_play").isJsonNull()) {
            vip = pay.get("pay_play").getAsInt() == 1;
        }

        JsonElement nameEl = o.get("name") != null ? o.get("name")
                : o.get("title") != null ? o.get("title") : o.get("songname");
        String name = nameEl != null && !nameEl.isJsonNull() ? nameEl.getAsString() : "";

        String coverUrl = albumPmid != null
                ? "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + albumPmid + ".jpg" : null;
        return new Track(MusicSource.QQ, id, mid, name, singers, albumName,
                interval * 1000L, coverUrl, vip);
    }

    private static List<Track> parseTrackArray(JsonArray rows, boolean nestedTrack) {
        List<Track> out = new ArrayList<>();
        if (rows == null) return out;
        for (JsonElement element : rows) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            JsonObject song = nestedTrack ? JsonExt.objOrNull(row, "Track") : row;
            if (song == null) continue;
            try {
                Track track = parseTrack(song);
                if (track != null && track.getMid() != null && !track.getMid().isEmpty()) out.add(track);
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    private static List<Track> parseNestedTrackArray(JsonArray rows) {
        List<Track> out = new ArrayList<>();
        if (rows == null) return out;
        for (JsonElement element : rows) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject song = JsonExt.objOrNull(element.getAsJsonObject(), "track");
            if (song == null) continue;
            try {
                Track track = parseTrack(song);
                if (track != null && track.getMid() != null && !track.getMid().isEmpty()) out.add(track);
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    // ── 小工具 ─────────────────────────────────────────────────────────────

    private static String extractCode(String text) {
        if (text == null) return null;
        Matcher m = CODE_RE.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String after(String s, char c) {
        int idx = s.indexOf(c);
        return idx < 0 ? s : s.substring(idx + 1);
    }

    private static String beforeLast(String s, char c) {
        int idx = s.lastIndexOf(c);
        return idx < 0 ? s : s.substring(0, idx);
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String textOrEmpty(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && !element.isJsonNull() ? element.getAsString() : "";
    }

    private static int intOr(JsonObject parent, String key, int fallback) {
        JsonElement element = parent.get(key);
        try {
            return element != null && !element.isJsonNull() ? element.getAsInt() : fallback;
        } catch (NumberFormatException | UnsupportedOperationException e) {
            return fallback;
        }
    }

    private static long longOr(JsonObject parent, String key, long fallback) {
        JsonElement element = parent.get(key);
        try {
            return element != null && !element.isJsonNull() ? element.getAsLong() : fallback;
        } catch (NumberFormatException | UnsupportedOperationException e) {
            return fallback;
        }
    }

    private static Map<String, Object> linked(Object... pairs) {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static Map<String, String> linkedStr(String... pairs) {
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }
}

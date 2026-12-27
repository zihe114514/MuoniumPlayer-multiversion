package com.muoniumplayer.core.ncm.netease;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import lombok.Getter;
import lombok.NonNull;
import lombok.SneakyThrows;
import lombok.experimental.UtilityClass;
import com.muoniumplayer.core.ncm.DeviceIdGenerator;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.RequestUtil;
import com.muoniumplayer.core.utils.json.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.stream.Collectors;

/**
 */
@UtilityClass
public class CloudMusicApi {

    /**
     * 用户主页详情。这里只用它读别人的 {@code profile.vipType}。
     *
     * <p>一起听要判断"房里有没有人是非会员"，而房间快照只给 {@code userId / nickname / avatarUrl}，
     * 不带会员信息。与其去赌某个未公开字段，不如按 userId 逐个查公开的用户详情 —— 这条是
     * 确定可用的，第三方客户端显示 VIP 标记走的就是它。</p>
     */
    public RequestUtil.RequestAnswer userDetail(long uid) {
        Map<String, Object> data = new HashMap<>();
        return RequestUtil.createRequest("/api/v1/user/detail/" + uid, data,
                OptionsUtil.createOptions("weapi"));
    }

    // ── 一起听（listen together）─────────────────────────────────────────────
    //
    // 端点与参数按 api-enhanced 的 module/listentogether_*.js 一一对应，走默认 eapi
    // （`status/get` 上游用的是 weapi，这里保持一致）。
    //
    // 上游<b>没有</b>「拉取主机指令」的端点：真实客户端靠一条长连接接收推送。因此本项目里
    // 主机侧是完整的（建房 → 上报 → 心跳 → 结束），客机侧只能主动拉（接受邀请、房间快照、
    // 房间播放列表），不能自动跟随主机的每一次暂停/切歌。

    /** 一起听：创建房间。返回 {@code data.roomInfo.roomId}。 */
    public RequestUtil.RequestAnswer listenTogetherRoomCreate() {
        Map<String, Object> data = new HashMap<>();
        data.put("refer", "songplay_more");
        return RequestUtil.createRequest("/api/listen/together/room/create", data, OptionsUtil.createOptions());
    }

    /**
     * 一起听：房间快照。
     *
     * <p>建房之后上游要求紧跟一次 check，房间才真正进入可邀请状态（参考实现里 create 之后
     * 立刻调它，且忽略返回值）。</p>
     */
    public RequestUtil.RequestAnswer listenTogetherRoomCheck(String roomId) {
        Map<String, Object> data = new HashMap<>();
        data.put("roomId", roomId);
        return RequestUtil.createRequest("/api/listen/together/room/check", data, OptionsUtil.createOptions());
    }

    /** 一起听：当前账号的房间状态，含 {@code data.inRoom} 与 {@code data.roomInfo.roomUsers}。 */
    public RequestUtil.RequestAnswer listenTogetherStatus() {
        return RequestUtil.createRequest("/api/listen/together/status/get", new HashMap<>(),
                OptionsUtil.createOptions("weapi"));
    }

    /** 一起听：接受邀请加入房间。 */
    public RequestUtil.RequestAnswer listenTogetherAccept(String roomId, long inviterId) {
        Map<String, Object> data = new HashMap<>();
        data.put("refer", "inbox_invite");
        data.put("roomId", roomId);
        data.put("inviterId", inviterId);
        return RequestUtil.createRequest("/api/listen/together/play/invitation/accept", data,
                OptionsUtil.createOptions());
    }

    /** 一起听：结束房间。 */
    public RequestUtil.RequestAnswer listenTogetherEnd(String roomId) {
        Map<String, Object> data = new HashMap<>();
        data.put("roomId", roomId);
        return RequestUtil.createRequest("/api/listen/together/end/v2", data, OptionsUtil.createOptions());
    }

    /** 一起听：心跳保活。{@code playStatus} 取 {@code PLAY} / {@code PAUSE}，{@code progress} 单位毫秒。 */
    public RequestUtil.RequestAnswer listenTogetherHeartbeat(String roomId, long songId,
                                                            String playStatus, long progressMillis) {
        Map<String, Object> data = new HashMap<>();
        data.put("roomId", roomId);
        data.put("songId", songId);
        data.put("playStatus", playStatus);
        data.put("progress", progressMillis);
        return RequestUtil.createRequest("/api/listen/together/heartbeat", data, OptionsUtil.createOptions());
    }

    /**
     * 一起听：上报一条播放指令。
     *
     * <p>{@code commandInfo} 是<b>一个 JSON 字符串</b>而不是嵌套对象（上游就这么要求），
     * 所以这里手工序列化后再作为普通字段传进去。</p>
     *
     * @param commandType {@code PLAY} / {@code PAUSE} / {@code SEEK} / {@code GOTO}
     * @param clientSeq   客户端自增序号，用于让服务端丢弃过期指令
     */
    public RequestUtil.RequestAnswer listenTogetherPlayCommand(String roomId, String commandType,
                                                              long progressMillis, String playStatus,
                                                              long formerSongId, long targetSongId,
                                                              long clientSeq) {
        JsonObject commandInfo = new JsonObject();
        commandInfo.addProperty("commandType", commandType);
        commandInfo.addProperty("progress", progressMillis);
        commandInfo.addProperty("playStatus", playStatus);
        commandInfo.addProperty("formerSongId", String.valueOf(formerSongId));
        commandInfo.addProperty("targetSongId", String.valueOf(targetSongId));
        commandInfo.addProperty("clientSeq", clientSeq);

        Map<String, Object> data = new HashMap<>();
        data.put("roomId", roomId);
        data.put("commandInfo", commandInfo.toString());
        return RequestUtil.createRequest("/api/listen/together/play/command/report", data,
                OptionsUtil.createOptions());
    }

    /**
     * 一起听：同步房间播放列表。
     *
     * @param commandType 参考实现只用 {@code REPLACE}
     * @param songIds     逗号分隔的网易云 songId，顺序即播放顺序
     */
    public RequestUtil.RequestAnswer listenTogetherSyncList(String roomId, String commandType,
                                                            long userId, long version, String songIds) {
        JsonArray versions = new JsonArray();
        JsonObject versionEntry = new JsonObject();
        versionEntry.addProperty("userId", userId);
        versionEntry.addProperty("version", version);
        versions.add(versionEntry);

        JsonArray ids = new JsonArray();
        for (String id : (songIds == null ? "" : songIds).split(",")) {
            if (!id.trim().isEmpty()) ids.add(id.trim());
        }

        JsonObject param = new JsonObject();
        param.addProperty("commandType", commandType);
        param.add("version", versions);
        param.addProperty("anchorSongId", "");
        param.addProperty("anchorPosition", -1);
        param.add("randomList", ids);
        param.add("displayList", ids);

        Map<String, Object> data = new HashMap<>();
        data.put("roomId", roomId);
        data.put("playlistParam", param.toString());
        return RequestUtil.createRequest("/api/listen/together/sync/list/command/report", data,
                OptionsUtil.createOptions());
    }

    /** 一起听：读取房间当前播放列表。 */
    public RequestUtil.RequestAnswer listenTogetherPlaylistGet(String roomId) {
        Map<String, Object> data = new HashMap<>();
        data.put("roomId", roomId);
        return RequestUtil.createRequest("/api/listen/together/sync/playlist/get", data,
                OptionsUtil.createOptions());
    }

    /** 请求已登录歌曲的网易云动态封面元数据。 */
    public RequestUtil.RequestAnswer songDynamicCover(long id) {
        Map<String, Object> data = new HashMap<>();
        data.put("songId", id);
        return RequestUtil.createRequest("/api/songplay/dynamic-cover", data, OptionsUtil.createOptions());
    }
    public RequestUtil.RequestAnswer lyricNew(long id) {

        Map<String, Object> data = new HashMap<>();

        data.put("id", id);
        data.put("cp", false);
        data.put("tv", 0);
        data.put("lv", 0);
        data.put("rv", 0);
        data.put("kv", 0);
        data.put("yv", 0);
        data.put("ytv", 0);
        data.put("yrv", 0);

        return RequestUtil.createRequest("/api/song/lyric/v1", data, OptionsUtil.createOptions());
    }

    /**
     * 网易云副歌（高潮段）区间。
     *
     * <p>端点和参数与 {@link #lyricNew(long)} <b>完全相同</b>，唯一的差别是 {@code cp} 传 {@code true}
     * ——响应里因此多出一个 {@code chorus} 数组，每项给出该段的起止毫秒。上游参考实现
     * （NeteaseCloudMusicApi 的 {@code chorus} 模块）就是同一个 {@code /api/song/lyric/v1} 加这一个开关。
     * 单独一个方法而不是改 {@code lyricNew}，是为了不让歌词主链路的响应形状跟着变。</p>
     *
     * <p>未登录、无版权、纯音乐都会正常返回只是没有 {@code chorus} 字段，调用方按「没有区间」处理。</p>
     */
    public RequestUtil.RequestAnswer chorus(long id) {

        Map<String, Object> data = new HashMap<>();

        data.put("id", id);
        data.put("cp", true);
        data.put("tv", 0);
        data.put("lv", 0);
        data.put("rv", 0);
        data.put("kv", 0);
        data.put("yv", 0);
        data.put("ytv", 0);
        data.put("yrv", 0);

        return RequestUtil.createRequest("/api/song/lyric/v1", data, OptionsUtil.createOptions());
    }

    public RequestUtil.RequestAnswer loginStatus() {

        RequestUtil.RequestAnswer request = RequestUtil.createRequest("/api/w/nuser/account/get", new HashMap<>(), OptionsUtil.createOptions("weapi"));

        JsonObject result = request.toJsonObject();

        if (request.getStatus() == 200) {

            JsonObject objResult = new JsonObject();

            objResult.addProperty("status", 200);
            objResult.add("data", request.toJsonObject());
            if (request.getCookies() != null) {
                objResult.addProperty("cookie", String.join(";", request.getCookies()));
            }

            result = objResult;
        }

        return RequestUtil.RequestAnswer.of(result, 200, request.getCookies());
    }

    @SneakyThrows
    public RequestUtil.RequestAnswer cloudSearch(String keyWord, @NonNull SearchType type) {
        return cloudSearch(keyWord, type, 0, 100);
    }

    @SneakyThrows
    public RequestUtil.RequestAnswer cloudSearch(String keyWord, @NonNull SearchType type, int offset, int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("s", keyWord == null ? "" : keyWord.trim());
        data.put("type", type.getId());
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);
        return RequestUtil.createRequest("/api/cloudsearch/pc", data, OptionsUtil.createOptions());
    }

    /**
     * 获取网易云云盘条目中内嵌的歌词。
     * 增强 API 将其暴露为 /cloud/lyric/get，并要求 eapi
     * 参数名为 userId/songId（uid/sid 是公开查询名）。
     */
    public static RequestUtil.RequestAnswer cloudLyricGet(long userId, long songId) {
        Map<String, Object> data = new HashMap<>();
        data.put("userId", userId);
        data.put("songId", songId);
        data.put("lv", -1);
        data.put("kv", -1);
        return RequestUtil.createRequest("/api/cloud/lyric/get", data, OptionsUtil.createOptions("eapi"));
    }

    /** 返回已登录用户的网易云云盘条目。 */
    public RequestUtil.RequestAnswer userCloudSongs(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(200, limit)));
        data.put("offset", Math.max(0, offset));
        return RequestUtil.createRequest("/api/v1/cloud/get", data, OptionsUtil.createOptions("weapi"));
    }

    /** SPlayer artist search contract: cloudsearch type 100 with bounded paging. */
    public RequestUtil.RequestAnswer searchArtists(String keyword, int offset, int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("s", keyword == null ? "" : keyword.trim());
        data.put("type", SearchType.Singer.getId());
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);
        return RequestUtil.createRequest("/api/cloudsearch/pc", data, OptionsUtil.createOptions("weapi"));
    }

    /** Artist detail plus the provider's hot-song preview. */
    public RequestUtil.RequestAnswer artistInfo(String artistId) {
        String id = artistId == null ? "" : artistId.trim();
        if (!id.matches("[0-9]+")) throw new IllegalArgumentException("网易云歌手 ID 无效");
        return RequestUtil.createRequest("/api/v1/artist/" + id, new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    /** Artist albums with a bounded page size. */
    public RequestUtil.RequestAnswer artistAlbums(String artistId, int offset, int limit) {
        String id = artistId == null ? "" : artistId.trim();
        if (!id.matches("[0-9]+")) throw new IllegalArgumentException("网易云歌手 ID 无效");
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(200, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);
        return RequestUtil.createRequest("/api/artist/albums/" + id, data, OptionsUtil.createOptions("weapi"));
    }

    /** Paged artist songs. */
    public RequestUtil.RequestAnswer artistSongs(String artistId, String order, int offset, int limit) {
        String id = artistId == null ? "" : artistId.trim();
        if (!id.matches("[0-9]+")) throw new IllegalArgumentException("网易云歌手 ID 无效");
        Map<String, Object> data = new HashMap<>();
        data.put("id", id);
        data.put("private_cloud", "true");
        data.put("work_type", 1);
        data.put("order", "time".equals(order) ? "time" : "hot");
        data.put("offset", Math.max(0, offset));
        data.put("limit", Math.max(1, Math.min(100, limit)));
        return RequestUtil.createRequest("/api/v1/artist/songs", data, OptionsUtil.createOptions("weapi"));
    }

    public enum SearchType {

        Single(1),
        Album(10),
        Singer(100),
        Playlist(1000),
        User(1002),
        MV(1004),
        Lyric(1006),
        Radio(1009),
        Video(1014),
        All(1018),
        Sound(2000);

        @Getter
        private final int id;

        SearchType(int id) {
            this.id = id;
        }

    }

    /** 获取已登录用户私人 FM 的一小批推荐。 */
    public RequestUtil.RequestAnswer personalFm() {
        return RequestUtil.createRequest("/api/v1/radio/get", new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    /** 获取指定私人 FM 模式的一小批推荐。 */
    public RequestUtil.RequestAnswer personalFmMode(String mode, String submode, int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("mode", mode == null || mode.trim().isEmpty() ? "DEFAULT" : mode.trim());
        if (submode != null && !submode.trim().isEmpty()) data.put("subMode", submode.trim());
        data.put("limit", Math.max(1, Math.min(3, limit)));
        return RequestUtil.createRequest("/api/v1/radio/get", data, OptionsUtil.createOptions());
    }

    /** 在用户明确操作后将某首私人 FM 曲目标记为已跳过。 */
    public RequestUtil.RequestAnswer personalFmTrash(long songId) {
        Map<String, Object> data = new HashMap<>();
        data.put("songId", songId);
        data.put("alg", "RT");
        data.put("time", 25);
        return RequestUtil.createRequest("/api/radio/trash/add", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 搜索建议（联想词）。严格对应 api-enhanced 的 {@code module/search_suggest.js}：
     * 端点 {@code /api/search/suggest/web}（或 {@code .../keyword}），weapi，唯一参数是 {@code s}。
     *
     * @param mobile {@code true} 走 {@code keyword} 变体（返回 {@code result.allMatch[].keyword} 纯联想词），
     *               {@code false} 走默认的 {@code web} 变体（返回按 {@code result.order} 分组的
     *               歌曲 / 歌手 / 专辑 / 歌单）
     */
    public RequestUtil.RequestAnswer searchSuggest(String keywords, boolean mobile) {
        Map<String, Object> data = new HashMap<>();
        data.put("s", keywords == null ? "" : keywords);
        return RequestUtil.createRequest("/api/search/suggest/" + (mobile ? "keyword" : "web"), data,
                OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer searchHotDetail() {
        return RequestUtil.createRequest("/api/hotsearchlist/get", new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer topLists() {
        return RequestUtil.createRequest("/api/toplist", new HashMap<>(), OptionsUtil.createOptions());
    }

    /**
     * 两个 API 来源文档共同记载的稳定排行榜摘要路由。
     */
    public RequestUtil.RequestAnswer topListDetail() {
        return RequestUtil.createRequest("/api/toplist/detail", new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer topListDetailV2() {
        return RequestUtil.createRequest("/api/toplist/detail/v2", new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer topArtists(int areaType) {
        Map<String, Object> data = new HashMap<>();
        data.put("type", Math.max(1, Math.min(4, areaType)));
        data.put("limit", 100);
        data.put("offset", 0);
        data.put("total", true);
        return RequestUtil.createRequest("/api/toplist/artist", data, OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer digitalAlbumPurchased(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);
        return RequestUtil.createRequest("/api/digitalAlbum/purchased", data, OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer album(long albumId) {
        return RequestUtil.createRequest("/api/v1/album/" + albumId, new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer albumPrivilege(long albumId) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", albumId);
        return RequestUtil.createRequest("/api/album/privilege", data, OptionsUtil.createOptions());
    }


    public RequestUtil.RequestAnswer eventList(int pageSize, long lastTime) {
        Map<String, Object> data = new HashMap<>();
        data.put("pagesize", Math.max(1, Math.min(50, pageSize)));
        data.put("lasttime", lastTime <= 0 ? -1 : lastTime);
        return RequestUtil.createRequest("/api/v1/event/get", data, OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer recentSongs(int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        return RequestUtil.createRequest("/api/play-record/song/list", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 为本地播放器实际播放过的歌曲提交一条收听记录。
     * 该接口接受一个网易云歌曲 id、一个可选的来源播放列表 id 以及真实播放的
     * 秒数。调用方负责获取用户授权、本地计时和去重。
     */
    public RequestUtil.RequestAnswer reportListeningHistory(long songId, long sourcePlaylistId, int playedSeconds) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", songId);
        data.put("sourceid", Math.max(0L, sourcePlaylistId));
        data.put("time", Math.max(1, playedSeconds));
        return RequestUtil.createRequest("/api/feedback/weblog", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 校验导入的 Cookie，但不改动当前账号状态。调用方仅在
     * 响应证明存在有效的网易云账号后才持久化保存它。
     */
    public RequestUtil.RequestAnswer loginStatusWithCookie(String cookie) {
        RequestUtil.RequestOptions options = RequestUtil.RequestOptions.builder()
                .crypto("weapi")
                .cookie(cookie == null ? "" : cookie.trim())
                .ua("")
                .proxy("")
                .encryptedResponse(null)
                .build();
        return RequestUtil.createRequest("/api/w/nuser/account/get", new HashMap<>(), options);
    }

    public RequestUtil.RequestAnswer likeList(long uid) {

        Map<String, Object> data = new HashMap<>();
        data.put("uid", uid);

        return RequestUtil.createRequest("/api/song/like/get", data, OptionsUtil.createOptions());

    }

    public RequestUtil.RequestAnswer loginQrKey() {

        Map<String, Object> data = new HashMap<>();
        data.put("type", 3);

        RequestUtil.RequestAnswer request = RequestUtil.createRequest("/api/login/qrcode/unikey", data, OptionsUtil.createOptions());

        JsonObject obj = new JsonObject();
        obj.addProperty("status", 200);
        obj.add("data", request.toJsonObject());
        if (request.getCookies() != null) {
            obj.addProperty("cookie", String.join(";", request.getCookies()));
        }

        return RequestUtil.RequestAnswer.of(obj, 200, request.getCookies());
    }

    public RequestUtil.RequestAnswer loginQrCheck(String key) {

        Map<String, Object> data = new HashMap<>();
        data.put("key", key);
        data.put("type", 3);

        RequestUtil.RequestAnswer request = RequestUtil.createRequest("/api/login/qrcode/client/login", data, OptionsUtil.createOptions());

//        JsonObject obj = new JsonObject();
//        obj.addProperty("status", 200);
//
//        JsonObject objBody = new JsonObject();
//
//        if (request.getStatus() == 200) {
//            JsonObject jsonObject = gson.fromJson(request.toJsonString(), JsonObject.class);
//            jsonObject.addProperty("cookie", String.join(";", request.getCookies()));
//            objBody.add("body", jsonObject);
//        }
//
//        obj.add("body", objBody);
//        obj.addProperty("cookie", String.join(";", request.getCookies()));
//
//        return RequestUtil.RequestAnswer.of(obj, 200, request.getCookies());

        if (request.getCookies() != null) {
            ((Map<String, Object>) request.getBody()).put("cookie", String.join(";", request.getCookies()));

        }

        return request;
    }

    /**
     * 使用当前所选
     * 音质解析网易云音乐播放 URL。既有调用方通过此
     * 兼容重载保持其 FLAC 偏好。
     */
    public RequestUtil.RequestAnswer songUrlV1(long id, String level) {
        return songUrlV1(id, level, "flac");
    }

    /**
     * 解析指定音质与容器的网易云音乐播放 URL。部分专辑曲目并不提供请求的无损流，
     * 尽管其标准 MP3 流仍可播放，调用方仍可
     * 发起受控的 MP3 降级请求，
     * 而无需改动当前所选音质。
     */
    public RequestUtil.RequestAnswer songUrlV1(long id, String level, String encodeType) {
        String requestedLevel = level == null || level.trim().isEmpty() ? "standard" : level.trim();
        String requestedEncodeType = encodeType == null || encodeType.trim().isEmpty()
                ? "mp3" : encodeType.trim();

        Map<String, Object> data = new HashMap<>();
        data.put("ids", "[" + id + "]");
        data.put("level", requestedLevel);
        data.put("encodeType", requestedEncodeType);

        if ("sky".equalsIgnoreCase(requestedLevel)) {
            data.put("immerseType", "c51");
        }

        return RequestUtil.createRequest("/api/song/enhance/player/url/v1", data, OptionsUtil.createOptions("eapi"));
    }

    /**
     * 当所选音质没有可播放 URL 时使用的稳定播放降级方案。
     * 它对齐参考 API 的标准 MP3 请求，
     * 并与用户的常规音质偏好分开维护。
     */
    public RequestUtil.RequestAnswer songUrlStandardMp3(long id) {
        return songUrlV1(id, "standard", "mp3");
    }

    /**
     * 「音乐是否可用」。严格对应 api-enhanced 的 {@code module/check_music.js}。
     *
     * <p>上游<b>没有</b>专用端点：它就是把取流端点 {@code /api/song/enhance/player/url}（weapi，
     * 参数只有 {@code ids} 与 {@code br}）请一遍，再看返回体里<b>这一首</b>自己的 {@code code}。
     * 所以判定条件是 {@code body.code == 200 && body.data[0].code == 200}，
     * 见 {@link #isMusicPlayable(long)}。</p>
     *
     * @param br 码率，默认 999000（与参考实现一致）；传 &lt;= 0 时按默认值
     */
    public RequestUtil.RequestAnswer checkMusic(long id, int br) {
        Map<String, Object> data = new HashMap<>();
        data.put("ids", "[" + id + "]");
        data.put("br", br <= 0 ? 999000 : br);
        return RequestUtil.createRequest("/api/song/enhance/player/url", data,
                OptionsUtil.createOptions("weapi"));
    }

    /**
     * 这一首在当前账号下能不能放。
     *
     * <p>请求失败、返回体不合规一律当作「不可用」——调用方只在官方链路已经取不到流之后才问它，
     * 此时把网络故障和真正的灰色歌都归为「拿不到官方流」不会带来误判损失。</p>
     */
    public boolean isMusicPlayable(long id) {
        try {
            RequestUtil.RequestAnswer answer = checkMusic(id, 999000);
            if (answer == null || answer.getStatus() != 200) return false;
            JsonObject root = answer.toJsonObject();
            if (root == null || !root.has("code") || root.get("code").isJsonNull()) return false;
            if (root.get("code").getAsInt() != 200) return false;
            if (!root.has("data") || !root.get("data").isJsonArray()) return false;
            JsonArray data = root.getAsJsonArray("data");
            if (data.size() == 0 || !data.get(0).isJsonObject()) return false;
            JsonObject first = data.get(0).getAsJsonObject();
            return first.has("code") && !first.get("code").isJsonNull() && first.get("code").getAsInt() == 200;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public RequestUtil.RequestAnswer like(long id, boolean like) {
        return like(id, like, OptionsUtil.createOptions("weapi"));
    }

    public RequestUtil.RequestAnswer like(long id, boolean like, RequestUtil.RequestOptions options) {

        Map<String, Object> data = new HashMap<>();
        data.put("alg", "itembased");
        data.put("trackId", id);
        data.put("like", like);
        data.put("time", 3);

        return RequestUtil.createRequest("/api/radio/like", data, options);
    }

    /**
     * 一次性加载播放列表中的所有歌曲，而不必把全部曲目 id 塞进单个请求。
     *
     * <p>v6 播放列表响应提供有序的 {@code trackIds} 列表，但
     * {@code /api/v3/song/detail} 在 {@code c} 载荷过大时会拒绝或超时。
     * 分批获取详情可保证大播放列表稳定，
     * 而最终响应再恢复播放列表原有的歌曲顺序。</p>
     */
    public RequestUtil.RequestAnswer playlistTrackAll(long id, int s) {
        return playlistTrackAll(id, s, null);
    }

    public RequestUtil.RequestAnswer playlistTrackAll(long id, int s, java.util.function.Consumer<JsonObject> first) {
        final int detailBatchSize = 200;

        Map<String, Object> data = new HashMap<>();
        data.put("id", id);
        data.put("n", 100000);
        data.put("s", s);

        RequestUtil.RequestAnswer v6Detail = RequestUtil.createRequest(
                "/api/v6/playlist/detail", data, OptionsUtil.createOptions());
        JsonObject v6Obj = v6Detail.toJsonObject();
        JsonObject playlist = v6Obj.getAsJsonObject("playlist");
        if (playlist == null) {
            throw new IllegalStateException("playlist detail missing 'playlist' field (status="
                    + v6Detail.getStatus() + ")");
        }

        JsonArray trackIds = playlist.getAsJsonArray("trackIds");
        if (trackIds == null) {
            throw new IllegalStateException("playlist detail missing 'trackIds' field (status="
                    + v6Detail.getStatus() + ")");
        }

        List<Long> orderedIds = new ArrayList<>(trackIds.size());
        for (JsonElement trackId : trackIds) {
            if (trackId != null && trackId.isJsonObject()
                    && trackId.getAsJsonObject().has("id")) {
                orderedIds.add(trackId.getAsJsonObject().get("id").getAsLong());
            }
        }

        Map<Long, JsonObject> songsById = new HashMap<>();
        // 保留完整的权益载荷，以便播放列表消费方展示提供方的
        // 标称最高音质与云盘状态，而不只是 fee/payed 标志。
        Map<Long, JsonObject> privilegesById = new HashMap<>();
        JsonArray orderedSongs = new JsonArray();
        JsonArray orderedPrivileges = new JsonArray();
        for (int start = 0; start < orderedIds.size(); start += detailBatchSize) {
            songsById.clear();
            privilegesById.clear();
            int end = Math.min(start + detailBatchSize, orderedIds.size());
            List<String> batch = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                batch.add("{\"id\":" + orderedIds.get(index) + "}");
            }

            Map<String, Object> detailData = new HashMap<>();
            detailData.put("c", "[" + String.join(",", batch) + "]");
            RequestUtil.RequestAnswer detailAnswer = RequestUtil.createRequest(
                    "/api/v3/song/detail", detailData, OptionsUtil.createOptions());
            // Retry only the missing batch on transient server failure. Keep earlier batches intact.
            if (detailAnswer.getStatus() >= 500 && detailAnswer.getStatus() < 600) {
                detailAnswer = RequestUtil.createRequest("/api/v3/song/detail", detailData, OptionsUtil.createOptions());
            }
            JsonObject detailBody = detailAnswer.toJsonObject();
            JsonArray songs = detailBody.getAsJsonArray("songs");
            if (songs == null) {
                throw new IllegalStateException("song detail batch missing 'songs' field (status="
                        + detailAnswer.getStatus() + ")");
            }

            // 该接口将授权信息与歌曲元数据分开返回。在 DTO 解析之前保留每首歌的 fee/payed，
            // 以便 GUI 区分普通歌曲、VIP 歌曲和数字专辑曲目。
            JsonArray privileges = detailBody.getAsJsonArray("privileges");
            if (privileges != null) {
                for (JsonElement privilegeElement : privileges) {
                    if (privilegeElement == null || !privilegeElement.isJsonObject()) continue;
                    JsonObject privilege = privilegeElement.getAsJsonObject();
                    if (privilege.has("id") && !privilege.get("id").isJsonNull()) {
                        privilegesById.put(privilege.get("id").getAsLong(), privilege);
                    }
                }
            }

            for (JsonElement songElement : songs) {
                if (songElement != null && songElement.isJsonObject()) {
                    JsonObject song = songElement.getAsJsonObject();
                    if (song.has("id") && !song.get("id").isJsonNull()) {
                        long songId = song.get("id").getAsLong();
                        JsonObject privilege = privilegesById.get(songId);
                        if (privilege != null) {
                            copyPrivilegeField(privilege, song, "fee");
                            copyPrivilegeField(privilege, song, "payed");
                        }
                        songsById.put(songId, song);
                    }
                }
            }
            for (int i = start; i < end; i++) {
                Long songId = orderedIds.get(i);
                JsonObject song = songsById.get(songId);
                if (song == null) continue;
                orderedSongs.add(song);
                JsonObject privilege = privilegesById.get(songId);
                orderedPrivileges.add(privilege == null ? new JsonObject() : privilege);
            }
            if (first != null && end < orderedIds.size() && orderedSongs.size() > 0) {
                JsonObject prefix = new JsonObject();
                prefix.add("songs", orderedSongs);
                prefix.add("privileges", orderedPrivileges);
                first.accept(prefix);
                first = null;
            }
        }

        JsonObject result = new JsonObject();
        result.add("songs", orderedSongs);
        result.add("privileges", orderedPrivileges);
        return RequestUtil.RequestAnswer.of(result, v6Detail.getStatus(), v6Detail.getCookies());
    }

    private static void copyPrivilegeField(JsonObject privilege, JsonObject song, String field) {
        if (privilege.has(field) && !privilege.get(field).isJsonNull()) {
            song.add(field, privilege.get(field));
        }
    }

    public RequestUtil.RequestAnswer playlistUpdatePlaycount(long id) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", id);

        return RequestUtil.createRequest("/api/playlist/update/playcount", data, OptionsUtil.createOptions());
    }

    /**
     * 对歌单中的歌曲执行添加或删除操作。
     *
     * <p>返回真实的 HTTP 响应和服务端响应体，调用方必须同时校验 HTTP 状态与响应中的 {@code code}。
     * 这里不能再把失败包装成 200，否则 UI 会把权限、登录或网络错误错误地提示为成功。</p>
     *
     * @param operation {@code add} 或 {@code del}
     * @param trackId   歌单 Id
     * @param musics    用英文逗号分割的音乐 Id
     */
    public RequestUtil.RequestAnswer playlistTracks(String operation, long trackId, String musics) {
        String[] split = musics.split(",");
        Map<String, Object> data = new HashMap<>();
        data.put("op", operation);
        data.put("pid", trackId);
        data.put("trackIds", JsonUtils.toJsonString(split));
        data.put("imme", "true");

        // 歌单编辑接口使用 weapi 请求链路，与桌面客户端接口的会话校验保持一致。
        return RequestUtil.createRequest(
                "/api/playlist/manipulate/tracks",
                data,
                OptionsUtil.createOptions("weapi")
        );
    }

    private static final int PLAYLIST_TRACK_VERIFICATION_ATTEMPTS = 3;
    private static final long PLAYLIST_TRACK_VERIFICATION_RETRY_DELAY_MILLIS = 250L;

    /**
     * 将单曲加入指定歌单，并在请求完成后重新读取歌单 trackIds。
     *
     * <p>网易云的 manipulate/tracks 接口只代表服务端已接收请求；它不能作为
     * 收藏成功的唯一依据。尤其是用户歌单、权限异常或服务端异步落库时，HTTP 200
     * 并不表示歌曲已经出现在目标歌单中。因此只有在二次读取确认 trackIds 包含
     * 对应歌曲后，才向界面报告成功。</p>
     */
    public PlaylistTrackOperationResult addTrackToPlaylist(long playlistId, long musicId) {
        if (playlistId <= 0L) {
            return new PlaylistTrackOperationResult(false, false, false, 400, -1, "目标歌单 ID 无效");
        }
        if (musicId <= 0L) {
            return new PlaylistTrackOperationResult(false, false, false, 400, -1, "歌曲 ID 无效，无法加入歌单");
        }

        // 先确认歌曲是否已经存在：对“我的歌单”中再次收藏同一首歌的场景给出
        // 明确反馈，同时避免不必要的 manipulate 请求。
        PlaylistTrackVerificationResult before = verifyPlaylistContainsTrack(playlistId, musicId);
        if (before.isVerified() && before.isPresent()) {
            return new PlaylistTrackOperationResult(true, true, true, before.getHttpStatus(), 200,
                    "已确认歌曲已在目标歌单中");
        }

        RequestUtil.RequestAnswer request = playlistTracks("add", playlistId, String.valueOf(musicId));
        JsonObject body = null;
        int apiCode = -1;
        String message = "";

        try {
            body = request.toJsonObject();
            apiCode = getInt(body, "code", -1);
            message = getMessage(body);
        } catch (Exception ignored) {
            // 请求工具在遇到非 JSON 响应时也会保留 HTTP 状态；下面会给出可读的失败提示。
        }

        boolean httpSuccess = request.getStatus() >= 200 && request.getStatus() < 300;
        boolean apiSuccess = apiCode == 200;
        boolean alreadyExists = isAlreadyInPlaylist(message);
        boolean requestAccepted = httpSuccess && apiSuccess;

        // 除了“已存在”外，服务端已明确拒绝请求时无需把它伪装成成功。
        if (!requestAccepted && !alreadyExists) {
            return new PlaylistTrackOperationResult(false, false, false, request.getStatus(), apiCode,
                    resolvePlaylistOperationFailureMessage(request.getStatus(), apiCode, message));
        }

        // 新增后服务端可能有短暂的落库延迟；在后台线程中有限重试，仍然只以
        // trackIds 的实际内容作为结果判断依据。
        PlaylistTrackVerificationResult after = verifyPlaylistContainsTrackWithRetry(playlistId, musicId);
        if (after.isVerified() && after.isPresent()) {
            String confirmedMessage = alreadyExists
                    ? "已确认歌曲已在目标歌单中"
                    : "网易云已确认歌曲已加入目标歌单";
            return new PlaylistTrackOperationResult(true, alreadyExists, true, after.getHttpStatus(), apiCode,
                    confirmedMessage);
        }

        if (after.isVerified()) {
            return new PlaylistTrackOperationResult(false, false, true, after.getHttpStatus(), apiCode,
                    "服务端未确认歌曲已加入目标歌单，请重试");
        }

        String verificationMessage = after.getMessage();
        if (verificationMessage == null || verificationMessage.trim().isEmpty()) {
            verificationMessage = "无法读取目标歌单内容";
        }
        return new PlaylistTrackOperationResult(false, false, false, after.getHttpStatus(), apiCode,
                "请求已发送，但" + verificationMessage + "，未确认收藏成功");
    }

    /**
     * 轻量读取目标歌单的 trackIds。与 playlistTrackAll 不同，此方法不再批量请求
     * 每首歌曲详情，避免大歌单在结果校验阶段额外产生大量网络请求。
     */
    private PlaylistTrackVerificationResult verifyPlaylistContainsTrack(long playlistId, long musicId) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", playlistId);
        data.put("n", 100000);
        data.put("s", 8);

        RequestUtil.RequestAnswer answer = RequestUtil.createRequest(
                "/api/v6/playlist/detail", data, OptionsUtil.createOptions());
        int httpStatus = answer.getStatus();
        boolean httpSuccess = httpStatus >= 200 && httpStatus < 300;
        if (!httpSuccess) {
            return new PlaylistTrackVerificationResult(false, false, httpStatus,
                    "读取目标歌单失败（HTTP " + httpStatus + "）");
        }

        try {
            JsonObject body = answer.toJsonObject();
            int apiCode = getInt(body, "code", 200);
            if (apiCode != 200) {
                return new PlaylistTrackVerificationResult(false, false, httpStatus,
                        "网易云返回错误（代码 " + apiCode + "）");
            }

            JsonObject playlist = body == null ? null : body.getAsJsonObject("playlist");
            JsonArray trackIds = playlist == null ? null : playlist.getAsJsonArray("trackIds");
            if (trackIds == null) {
                return new PlaylistTrackVerificationResult(false, false, httpStatus,
                        "目标歌单响应缺少歌曲列表");
            }

            for (JsonElement element : trackIds) {
                if (element == null || !element.isJsonObject()) {
                    continue;
                }
                JsonObject track = element.getAsJsonObject();
                if (track.has("id") && !track.get("id").isJsonNull()
                        && track.get("id").getAsLong() == musicId) {
                    return new PlaylistTrackVerificationResult(true, true, httpStatus, "");
                }
            }
            return new PlaylistTrackVerificationResult(true, false, httpStatus, "");
        } catch (Exception ignored) {
            return new PlaylistTrackVerificationResult(false, false, httpStatus,
                    "无法解析目标歌单响应");
        }
    }

    private PlaylistTrackVerificationResult verifyPlaylistContainsTrackWithRetry(long playlistId, long musicId) {
        PlaylistTrackVerificationResult result = null;
        for (int attempt = 0; attempt < PLAYLIST_TRACK_VERIFICATION_ATTEMPTS; attempt++) {
            result = verifyPlaylistContainsTrack(playlistId, musicId);
            if (result.isVerified() && result.isPresent()) {
                return result;
            }
            if (attempt + 1 < PLAYLIST_TRACK_VERIFICATION_ATTEMPTS) {
                try {
                    Thread.sleep(PLAYLIST_TRACK_VERIFICATION_RETRY_DELAY_MILLIS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return result == null
                ? new PlaylistTrackVerificationResult(false, false, 502, "无法读取目标歌单内容")
                : result;
    }

    private String resolvePlaylistOperationFailureMessage(int httpStatus, int apiCode, String serverMessage) {
        if (serverMessage != null && !serverMessage.trim().isEmpty()) {
            return serverMessage.trim();
        }
        if (httpStatus == 401) {
            return "登录状态已失效，请重新登录";
        }
        if (httpStatus == 403) {
            return "没有操作此歌单的权限";
        }
        if (httpStatus < 200 || httpStatus >= 300) {
            return "网络请求失败（HTTP " + httpStatus + "）";
        }
        if (apiCode != -1) {
            return "网易云音乐返回错误（代码 " + apiCode + "）";
        }
        return "服务端返回异常，请稍后重试";
    }

    private int getInt(JsonObject object, String key, int defaultValue) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
            return defaultValue;
        }
        try {
            return object.get(key).getAsInt();
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private String getMessage(JsonObject object) {
        if (object == null) {
            return "";
        }
        for (String key : Arrays.asList("message", "msg")) {
            if (!object.has(key) || object.get(key).isJsonNull()) {
                continue;
            }
            try {
                String value = object.get(key).getAsString();
                if (value != null && !value.trim().isEmpty()) {
                    return value.trim();
                }
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    private boolean isAlreadyInPlaylist(String message) {
        if (message == null || message.isEmpty()) {
            return false;
        }
        String text = message.toLowerCase(Locale.ROOT);
        return text.contains("已存在")
                || text.contains("已经存在")
                || text.contains("已收藏")
                || text.contains("already exists")
                || text.contains("already in");
    }

    @Getter
    public static class PlaylistTrackVerificationResult {
        private final boolean verified;
        private final boolean present;
        private final int httpStatus;
        private final String message;

        public PlaylistTrackVerificationResult(boolean verified, boolean present, int httpStatus, String message) {
            this.verified = verified;
            this.present = present;
            this.httpStatus = httpStatus;
            this.message = message;
        }
    }

    @Getter
    public static class PlaylistTrackOperationResult {
        private final boolean success;
        private final boolean alreadyExists;
        /**
         * 仅当 /api/v6/playlist/detail 确认最终 trackIds 状态时才为 true。
         */
        private final boolean verified;
        private final int httpStatus;
        private final int apiCode;
        private final String message;

        public PlaylistTrackOperationResult(boolean success, boolean alreadyExists, int httpStatus, int apiCode, String message) {
            this(success, alreadyExists, false, httpStatus, apiCode, message);
        }

        public PlaylistTrackOperationResult(boolean success, boolean alreadyExists, boolean verified,
                                            int httpStatus, int apiCode, String message) {
            this.success = success;
            this.alreadyExists = alreadyExists;
            this.verified = verified;
            this.httpStatus = httpStatus;
            this.apiCode = apiCode;
            this.message = message;
        }
    }

    public RequestUtil.RequestAnswer userPlaylist(long uid, int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("uid", uid);
        data.put("limit", limit);
        data.put("offset", offset);
        data.put("includeVideo", true);

        return RequestUtil.createRequest("/api/user/playlist", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 收藏/取消收藏歌单（原项目无此接口，需新增；复用 weapi 加密与 OptionsUtil 链路）。
     * 网易云歌单收藏接口：POST /weapi/playlist/subscribe 或 /weapi/playlist/unsubscribe，data={id}。
     *
     * @param id  歌单 Id
     * @param sub true=收藏，false=取消收藏
     */
    public RequestUtil.RequestAnswer subscribe(long id, boolean sub) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", id);

        return RequestUtil.createRequest("/api/playlist/" + (sub ? "subscribe" : "unsubscribe"), data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 心动模式（智能播放）：以种子歌曲 {@code id} 加「我喜欢的音乐」歌单 {@code pid}，
     * 返回一批按听歌口味排序的推荐曲目。对应 SPlayer 的 {@code playmode/intelligence}。
     * 参数与 {@code api-enhanced/module/playmode_intelligence_list.js} 一致：{@code startMusicId} 缺省即种子 id，
     * {@code count} 是每批返回的曲目数。
     */
    public RequestUtil.RequestAnswer playmodeIntelligence(long songId, long playlistId) {
        Map<String, Object> data = new HashMap<>();
        data.put("songId", songId);
        data.put("type", "fromPlayOne");
        data.put("playlistId", playlistId);
        data.put("startMusicId", songId);
        data.put("count", 20);
        return RequestUtil.createRequest("/api/playmode/intelligence/list", data, OptionsUtil.createOptions("weapi"));
    }

    /** 歌单创建、改名、改简介、删除这类写操作的业务结果：HTTP 与响应 {@code code} 都要成功才算成功。 */
    public static final class PlaylistWriteResult {
        private final boolean success;
        private final String message;

        public PlaylistWriteResult(boolean success, String message) {
            this.success = success;
            this.message = message;
        }

        public boolean isSuccess() {
            return this.success;
        }

        public String getMessage() {
            return message;
        }
    }

    /**
     * 智能播放的结果：只认 {@code code == 200} 且带非空 {@code data} 的响应；网络、风控或无推荐都算失败。
     */
    public static final class HeartModeResult {
        private final boolean success;
        private final List<Long> trackIds;
        private final String message;

        public HeartModeResult(boolean success, List<Long> trackIds, String message) {
            this.success = success;
            this.trackIds = trackIds;
            this.message = message;
        }

        public boolean isSuccess() {
            return success;
        }

        public List<Long> getTrackIds() {
            return trackIds;
        }

        public String getMessage() {
            return message;
        }
    }


    /** 单次写操作的 HTTP 与业务状态校验。 */
    private PlaylistWriteResult awaitWriteResult(RequestUtil.RequestAnswer answer) {
        if (answer == null) return new PlaylistWriteResult(false, "网络请求失败");
        int status = answer.getStatus();
        int code = -1;
        String message = "";
        try {
            JsonObject body = answer.toJsonObject();
            code = getInt(body, "code", -1);
            message = getMessage(body);
        } catch (Exception ignored) {
            // 非 JSON 响应保留 HTTP 状态；下面据此给出可读提示。
        }
        boolean ok = status >= 200 && status < 300 && code == 200;
        return new PlaylistWriteResult(ok,
                ok ? "" : resolvePlaylistOperationFailureMessage(status, code, message));
    }

    /**
     * 给服务层用的简化版：空串表示上游已确认成功，否则是给用户看的原因。
     * HTTP 与响应 {@code code} 两个条件缺一不可，所以不能只看请求有没有抛异常。
     */
    public String awaitNeteaseWrite(RequestUtil.RequestAnswer answer) {
        return awaitWriteResult(answer).getMessage();
    }

    /**
     * 解析智能播放响应：{@code data[].songInfo.id}。HTTP 2xx 且 {@code code == 200} 且至少解析出一首
     * 才算成功；无推荐、风控与非 JSON 响应都返回失败并带原因。
     */
    public HeartModeResult parseHeartModeResponse(RequestUtil.RequestAnswer answer) {
        if (answer == null) return new HeartModeResult(false, Collections.emptyList(), "网络请求失败");
        int status = answer.getStatus();
        JsonObject body;
        try {
            body = answer.toJsonObject();
        } catch (Exception e) {
            body = null;
        }
        if (body == null) {
            return new HeartModeResult(false, Collections.emptyList(),
                    resolvePlaylistOperationFailureMessage(status, -1, ""));
        }
        int code = getInt(body, "code", -1);
        JsonArray data = body.has("data") && body.get("data").isJsonArray() ? body.getAsJsonArray("data") : null;
        if (data == null) {
            return new HeartModeResult(false, Collections.emptyList(),
                    resolvePlaylistOperationFailureMessage(status, code, getMessage(body)));
        }
        List<Long> ids = new ArrayList<>();
        for (JsonElement entry : data) {
            if (!entry.isJsonObject()) continue;
            JsonObject item = entry.getAsJsonObject();
            JsonElement song = item.get("songInfo");
            if (song == null || !song.isJsonObject()) continue;
            long id = getLong(song.getAsJsonObject(), "id");
            if (id > 0L && !ids.contains(id)) ids.add(id);
        }
        if (ids.isEmpty()) {
            return new HeartModeResult(false, Collections.emptyList(),
                    code == 200 ? "网易云没有返回推荐曲目"
                            : resolvePlaylistOperationFailureMessage(status, code, getMessage(body)));
        }
        return new HeartModeResult(true, ids, "");
    }

    private long getLong(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return 0L;
        try {
            return object.get(key).getAsLong();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static String joinIds(List<Long> ids) {
        StringBuilder joined = new StringBuilder();
        for (Long id : ids) {
            if (joined.length() > 0) joined.append(',');
            joined.append(id);
        }
        return joined.toString();
    }

    /** 读一次歌单详情，返回其 {@code playlist.trackIds} 的 id 集合；读不到返回 {@code null}。 */
    private Set<Long> readPlaylistTrackIds(long playlistId) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", playlistId);
        data.put("n", 100000);
        data.put("s", 8);
        RequestUtil.RequestAnswer answer = RequestUtil.createRequest(
                "/api/v6/playlist/detail", data, OptionsUtil.createOptions());
        if (answer.getStatus() < 200 || answer.getStatus() >= 300) return null;
        try {
            JsonObject playlist = answer.toJsonObject().getAsJsonObject("playlist");
            if (playlist == null || !playlist.has("trackIds") || !playlist.get("trackIds").isJsonArray()) {
                return null;
            }
            Set<Long> ids = new HashSet<>();
            for (JsonElement entry : playlist.getAsJsonArray("trackIds")) {
                if (entry.isJsonObject()) {
                    long id = getLong(entry.getAsJsonObject(), "id");
                    if (id > 0L) ids.add(id);
                }
            }
            return ids;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 批量加/删曲目。沿用单曲加入的校验口径：写入后再读一次歌单 trackIds，只有全部目标曲目
     * 确实出现/消失才报成功。
     */
    public PlaylistWriteResult manipulateTracks(long playlistId, List<Long> trackIds, boolean add) {
        if (playlistId <= 0L || trackIds == null || trackIds.isEmpty()) {
            return new PlaylistWriteResult(false, "目标歌单或曲目 ID 无效");
        }
        RequestUtil.RequestAnswer answer = playlistTracks(add ? "add" : "del", playlistId, joinIds(trackIds));
        PlaylistWriteResult accepted = awaitWriteResult(answer);
        if (!accepted.isSuccess()) return accepted;
        Set<Long> after = readPlaylistTrackIds(playlistId);
        if (after == null) {
            return new PlaylistWriteResult(false, "请求已发送，但无法读取目标歌单内容");
        }
        List<Long> mismatched = new ArrayList<>();
        for (Long id : trackIds) {
            if (after.contains(id) != add) mismatched.add(id);
        }
        if (mismatched.isEmpty()) return new PlaylistWriteResult(true, "");
        return new PlaylistWriteResult(false, add
                ? "网易云未确认 " + mismatched.size() + " 首歌曲已加入，请重试"
                : "网易云未确认 " + mismatched.size() + " 首歌曲已移除，请重试");
    }

    /** 歌单改名，对应 {@code playlist_name_update}。 */
    public RequestUtil.RequestAnswer playlistNameUpdate(long id, String name) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", id);
        data.put("name", name);
        return RequestUtil.createRequest("/api/playlist/update/name", data, OptionsUtil.createOptions("weapi"));
    }

    /** 歌单改简介，对应 {@code playlist_desc_update}。 */
    public RequestUtil.RequestAnswer playlistDescUpdate(long id, String desc) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", id);
        data.put("desc", desc);
        return RequestUtil.createRequest("/api/playlist/desc/update", data, OptionsUtil.createOptions());
    }

    /** 歌单删除，对应 {@code playlist_delete}。 */
    public RequestUtil.RequestAnswer playlistDelete(long id) {
        Map<String, Object> data = new HashMap<>();
        data.put("ids", "[" + id + "]");
        return RequestUtil.createRequest("/api/playlist/remove", data, OptionsUtil.createOptions("weapi"));
    }

    private final String ID_XOR_KEY_1 = "3go8&$8*3*3h0k(2)2";

    private String ncmDllEncodeId(String someId) {
        StringBuilder xoredString = new StringBuilder();

        for (int i = 0; i < someId.length(); i++) {
            char charCode = (char) (someId.charAt(i) ^
                    ID_XOR_KEY_1.charAt(i % ID_XOR_KEY_1.length()));
            xoredString.append(charCode);
        }

        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] hashBytes = md5.digest(xoredString.toString().getBytes(StandardCharsets.UTF_8));

            return Base64.getEncoder().encodeToString(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("MD5 algorithm not available", e);
        }
    }

    @SneakyThrows
    public RequestUtil.RequestAnswer registerAnonimous() {
        String deviceId = DeviceIdGenerator.generate();
        RequestUtil.globalDeviceId = deviceId;

        System.out.println("Device ID: " + deviceId);

        String encodedId = Base64.getEncoder().encodeToString(
                (deviceId + " " + ncmDllEncodeId(deviceId)).getBytes(StandardCharsets.UTF_8)
        );

        Map<String, Object> data = new HashMap<>();
        data.put("username", encodedId);

        RequestUtil.RequestAnswer request = RequestUtil.createRequest("/api/register/anonimous", data, OptionsUtil.createOptions("weapi"));
//        System.out.println(request);
        return request;
    }

    public RequestUtil.RequestAnswer songDetail(long id) {
        return songDetail(Collections.singletonList(id));
    }

    public RequestUtil.RequestAnswer songDetail(List<Long> ids) {

        Map<String, Object> data = new HashMap<>();

        StringBuilder sb = new StringBuilder();

        for (Long id : ids) {
            if (sb.length() != 0)
                sb.append(",");
            sb.append("{\"id\":").append(id).append("}");
        }

        data.put("c", "[" + sb + "]");

        return RequestUtil.createRequest("/api/v3/song/detail", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 每日推荐歌单接口
     */
    public RequestUtil.RequestAnswer recommendResource() {
        return RequestUtil.createRequest("/api/v1/discovery/recommend/resource", null, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 发现页推荐歌单。每日推荐接口只会返回少量与账号相关的歌单，不能单独
     * 作为播放器主页的完整数据源，因此用此接口补足主页内容。
     */
    public RequestUtil.RequestAnswer personalizedPlaylists(int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(limit, 100)));
        data.put("total", true);
        data.put("n", 1000);

        return RequestUtil.createRequest("/api/personalized/playlist", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 热门歌单分页接口。用于在个性化推荐数量不足时继续补页，避免主页永远
     * 只显示每日推荐接口返回的少量内容。
     */
    public RequestUtil.RequestAnswer topPlaylists(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("cat", "全部");
        data.put("order", "hot");
        data.put("limit", Math.max(1, Math.min(limit, 100)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);

        return RequestUtil.createRequest("/api/playlist/list", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 每日推荐歌曲
     */
    public RequestUtil.RequestAnswer recommendSongs() {
        return RequestUtil.createRequest("/api/v3/discovery/recommend/songs", null, OptionsUtil.createOptions("weapi"));
    }

    // ── 电台 / 播客（djradio）────────────────────────────────────────────────
    // 网易云把"播客"并入电台体系：播客就是 djradio，播客里的声音就是节目（program）。
    // 端点与参数严格对齐 api-enhanced 的 module/dj_*.js。

    /** 电台分类列表（{@code /api/djradio/category/get}）。 */
    public RequestUtil.RequestAnswer djCategoryList() {
        return RequestUtil.createRequest("/api/djradio/category/get", new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    /** 精选电台推荐，需要登录（{@code /api/djradio/recommend/v1}）。 */
    public RequestUtil.RequestAnswer djRecommend() {
        return RequestUtil.createRequest("/api/djradio/recommend/v1", new HashMap<>(), OptionsUtil.createOptions("weapi"));
    }

    /** 按分类推荐电台（{@code /api/djradio/recommend}），cateId 取自 {@link #djCategoryList()}。 */
    public RequestUtil.RequestAnswer djRecommendByCategory(String cateId) {
        Map<String, Object> data = new HashMap<>();
        data.put("cateId", cateId == null || cateId.trim().isEmpty() ? "2001" : cateId.trim());
        return RequestUtil.createRequest("/api/djradio/recommend", data, OptionsUtil.createOptions("weapi"));
    }

    /** 热门电台分页（{@code /api/djradio/hot/v1}）。 */
    public RequestUtil.RequestAnswer djHot(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        return RequestUtil.createRequest("/api/djradio/hot/v1", data, OptionsUtil.createOptions("weapi"));
    }

    /** 电台个性推荐（{@code /api/djradio/personalize/rcmd}），需要登录。 */
    public RequestUtil.RequestAnswer djPersonalizeRecommend(int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(30, limit)));
        return RequestUtil.createRequest("/api/djradio/personalize/rcmd", data, OptionsUtil.createOptions("weapi"));
    }

    /** 新晋/热门电台榜（{@code /api/djradio/toplist}），type：0 新晋、1 热门。 */
    public RequestUtil.RequestAnswer djToplist(int type, int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("type", type == 1 ? 1 : 0);
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        return RequestUtil.createRequest("/api/djradio/toplist", data, OptionsUtil.createOptions("weapi"));
    }

    /** 付费精选电台（{@code /api/djradio/home/paygift/list}）。 */
    public RequestUtil.RequestAnswer djPaygift(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("_nmclfl", 1);
        return RequestUtil.createRequest("/api/djradio/home/paygift/list", data, OptionsUtil.createOptions("weapi"));
    }

    /** 电台详情（{@code /api/djradio/v2/get}），含订阅态、DJ、分类与简介。 */
    public RequestUtil.RequestAnswer djDetail(long rid) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", rid);
        return RequestUtil.createRequest("/api/djradio/v2/get", data, OptionsUtil.createOptions("weapi"));
    }

    /** 电台的节目列表（{@code /api/dj/program/byradio}），asc=false 时按发布时间倒序。 */
    public RequestUtil.RequestAnswer djProgramByRadio(long rid, int limit, int offset, boolean asc) {
        Map<String, Object> data = new HashMap<>();
        data.put("radioId", rid);
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("asc", asc);
        return RequestUtil.createRequest("/api/dj/program/byradio", data, OptionsUtil.createOptions("weapi"));
    }

    /** 单个节目详情（{@code /api/dj/program/detail}），mainSong 才是可播放对象。 */
    public RequestUtil.RequestAnswer djProgramDetail(long programId) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", programId);
        return RequestUtil.createRequest("/api/dj/program/detail", data, OptionsUtil.createOptions("weapi"));
    }

    /** 订阅/取消订阅电台（{@code /api/djradio/sub} / {@code /api/djradio/unsub}），需要登录。 */
    public RequestUtil.RequestAnswer djSub(long rid, boolean sub) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", rid);
        return RequestUtil.createRequest("/api/djradio/" + (sub ? "sub" : "unsub"), data, OptionsUtil.createOptions("weapi"));
    }

    /** 我的电台订阅列表（{@code /api/djradio/get/subed}），需要登录。 */
    public RequestUtil.RequestAnswer djSublist(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);
        return RequestUtil.createRequest("/api/djradio/get/subed", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 我收藏的专辑列表（{@code /api/album/sublist}），需要登录。参数与 {@link #djSublist} 同形。
     *
     * <p>端点与参数取自 {@code api-enhanced/module/album_sublist.js}（{@code limit} / {@code offset} /
     * {@code total}，weapi）。<b>未做线上实测</b>：响应按 {@code data}（专辑数组）加可选的 {@code hasMore}
     * 解析，字段对不上时调用方拿到空列表而不是崩。</p>
     */
    public RequestUtil.RequestAnswer albumSublist(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);
        return RequestUtil.createRequest("/api/album/sublist", data, OptionsUtil.createOptions("weapi"));
    }

    /**
     * 我收藏的歌手列表（{@code /api/artist/sublist}），需要登录。参数与 {@link #djSublist} 同形。
     *
     * <p>端点与参数取自 {@code api-enhanced/module/artist_sublist.js}。<b>未做线上实测</b>，解析约定同
     * {@link #albumSublist}。</p>
     */
    public RequestUtil.RequestAnswer artistSublist(int limit, int offset) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        data.put("offset", Math.max(0, offset));
        data.put("total", true);
        return RequestUtil.createRequest("/api/artist/sublist", data, OptionsUtil.createOptions("weapi"));
    }

    /** 最近播放-播客（{@code /api/play-record/djradio/list}），需要登录。 */
    public RequestUtil.RequestAnswer recordRecentDjRadio(int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("limit", Math.max(1, Math.min(100, limit)));
        return RequestUtil.createRequest("/api/play-record/djradio/list", data, OptionsUtil.createOptions("weapi"));
    }

    // ── DIFM 电台（按曲风连续播放的策展频道，走默认 eapi 链路）────────────────

    /** DIFM 全部分类频道（{@code /api/dj/difm/all/style/channel/v2}），sources 形如 {@code "[0]"}。 */
    public RequestUtil.RequestAnswer djDifmStyleChannels(String sources) {
        Map<String, Object> data = new HashMap<>();
        data.put("sources", sources == null || sources.trim().isEmpty() ? "[0]" : sources.trim());
        return RequestUtil.createRequest("/api/dj/difm/all/style/channel/v2", data, OptionsUtil.createOptions());
    }

    /** DIFM 我的收藏频道（{@code /api/dj/difm/subscribe/channels/get/v2}）。 */
    public RequestUtil.RequestAnswer djDifmSubscribedChannels(String sources) {
        Map<String, Object> data = new HashMap<>();
        data.put("sources", sources == null || sources.trim().isEmpty() ? "[0]" : sources.trim());
        return RequestUtil.createRequest("/api/dj/difm/subscribe/channels/get/v2", data, OptionsUtil.createOptions());
    }

    /** 收藏 DIFM 频道（{@code /api/dj/difm/channel/subscribe}）。 */
    public RequestUtil.RequestAnswer djDifmSubscribeChannel(long channelId) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", channelId);
        return RequestUtil.createRequest("/api/dj/difm/channel/subscribe", data, OptionsUtil.createOptions());
    }

    /** 取消收藏 DIFM 频道（{@code /api/dj/difm/channel/unsubscribe}）。 */
    public RequestUtil.RequestAnswer djDifmUnsubscribeChannel(long channelId) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", channelId);
        return RequestUtil.createRequest("/api/dj/difm/channel/unsubscribe", data, OptionsUtil.createOptions());
    }

    /** DIFM 频道正在播的曲目列表（{@code /api/dj/difm/playing/tracks/list}）。 */
    public RequestUtil.RequestAnswer djDifmPlayingTracks(int source, long channelId, int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("source", source);
        data.put("channelId", channelId);
        data.put("limit", Math.max(1, Math.min(50, limit)));
        return RequestUtil.createRequest("/api/dj/difm/playing/tracks/list", data, OptionsUtil.createOptions());
    }

    // ── 广播电台（真实 FM，浏览/收藏；直播流播放见 RadioPanel 的降级说明）──────

    /** 广播电台分类/地区信息（{@code /api/voice/broadcast/category/region/get}）。 */
    public RequestUtil.RequestAnswer broadcastCategoryRegion() {
        return RequestUtil.createRequest("/api/voice/broadcast/category/region/get", new HashMap<>(), OptionsUtil.createOptions());
    }

    /** 广播电台列表分页（{@code /api/voice/broadcast/channel/list}），id 取 0 表示从头。 */
    public RequestUtil.RequestAnswer broadcastChannelList(long categoryId, long regionId, int limit, long lastId) {
        Map<String, Object> data = new HashMap<>();
        data.put("categoryId", categoryId <= 0 ? "0" : String.valueOf(categoryId));
        data.put("regionId", regionId <= 0 ? "0" : String.valueOf(regionId));
        data.put("limit", Math.max(1, Math.min(50, limit)));
        data.put("lastId", lastId <= 0 ? "0" : String.valueOf(lastId));
        data.put("score", "-1");
        return RequestUtil.createRequest("/api/voice/broadcast/channel/list", data, OptionsUtil.createOptions());
    }

    /** 广播电台当前节目信息（{@code /api/voice/broadcast/channel/currentinfo}）。 */
    public RequestUtil.RequestAnswer broadcastChannelCurrentInfo(long channelId) {
        Map<String, Object> data = new HashMap<>();
        data.put("channelId", channelId);
        return RequestUtil.createRequest("/api/voice/broadcast/channel/currentinfo", data, OptionsUtil.createOptions());
    }

    /** 我的广播电台收藏（{@code /api/content/channel/collect/list}），需要登录。 */
    public RequestUtil.RequestAnswer broadcastChannelCollectList() {
        Map<String, Object> data = new HashMap<>();
        data.put("contentType", "BROADCAST");
        data.put("limit", "99999");
        data.put("timeReverseOrder", "true");
        data.put("startDate", "4762584922000");
        return RequestUtil.createRequest("/api/content/channel/collect/list", data, OptionsUtil.createOptions());
    }

    /** 收藏/取消收藏广播电台（{@code /api/content/interact/collect}），需要登录。 */
    public RequestUtil.RequestAnswer broadcastCollect(long channelId, boolean collect) {
        Map<String, Object> data = new HashMap<>();
        data.put("contentType", "BROADCAST");
        data.put("contentId", channelId);
        data.put("cancelCollect", collect ? "false" : "true");
        return RequestUtil.createRequest("/api/content/interact/collect", data, OptionsUtil.createOptions());
    }

}

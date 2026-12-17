package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.muoniumplayer.core.music.source.AudioQuality;
import com.muoniumplayer.core.music.source.Lyric;
import com.muoniumplayer.core.music.source.MuCredentialStore;
import com.muoniumplayer.core.music.source.MuHttp;
import com.muoniumplayer.core.music.source.MuMusicApi;
import com.muoniumplayer.core.music.source.MuQQApi;
import com.muoniumplayer.core.music.source.MusicPlaylist;
import com.muoniumplayer.core.music.source.MusicSource;
import com.muoniumplayer.core.music.source.QQRadioGroup;
import com.muoniumplayer.core.music.source.QQUserInfo;
import com.muoniumplayer.core.music.source.QrCode;
import com.muoniumplayer.core.music.source.QrLoginState;
import com.muoniumplayer.core.music.source.SongUrl;
import com.muoniumplayer.core.music.source.Track;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.api.CloudMusicApi;
import com.muoniumplayer.core.ncm.kugou.KuGouProfile;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.PlaylistRefreshResult;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.Tuple;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 内置音源层宿主适配。所有 QQ 音乐请求和新的跨平台网易云请求都从这里进入，
 * UI/播放器不直接持有 内置音源层登录态与凭证文件。
 */
public final class NeteaseMusicService {

    private static final MuMusicApi SERVICE = new MuMusicApi();
    private static final MuCredentialStore CREDENTIALS = new MuCredentialStore(
            ConfigPaths.MUSIC_AUTH);
    private static final MuHttp QQ_HTTP = new MuHttp();
    private static final Object QQ_PLAYLIST_LOCK = new Object();
    private static final long QQ_PLAYLIST_RETRY_DELAY_MS = 15_000L;

    private static volatile MusicPlatform currentPlatform = MusicPlatform.NETEASE;
    private static volatile boolean currentPlatformLoaded;
    private static volatile QQUserInfo qqUserInfo;
    private static volatile List<PlayList> qqUserPlaylists = Collections.emptyList();
    private static volatile boolean qqUserPlaylistsLoaded;
    private static volatile boolean qqUserPlaylistsLoading;
    private static volatile long qqUserPlaylistsLastAttempt;
    private static volatile boolean initialized;

    private NeteaseMusicService() {
    }

    public static synchronized void initialize(String legacyNeteaseCookie) {
        ensureCurrentPlatformLoaded();

        if (!initialized) {
            CREDENTIALS.load();
            SERVICE.getQq().setMusicid(nonNull(CREDENTIALS.getQqMusicId()));
            SERVICE.getQq().setMusicKey(nonNull(CREDENTIALS.getQqMusicKey()));
            initialized = true;
            if (SERVICE.getQq().getLoggedIn()) {
                refreshQQAccountDataAsyncSafe(null, false);
                refreshQQCredentialSilentlyIfDue();
            }
        }

        String cookie = !isBlank(legacyNeteaseCookie)
                ? legacyNeteaseCookie
                : CREDENTIALS.getNeteaseCookie();
        SERVICE.getNetease().setCookie(nonNull(cookie));
        if (!isBlank(cookie)) {
            OptionsUtil.setCookie(cookie);
            CREDENTIALS.setNetease(cookie);
        }

        if (isLoggedIn(MusicPlatform.QQ) && qqUserInfo == null) {
            refreshQQAccountDataAsyncSafe(null, false);
        }
    }

    public static MusicPlatform getCurrentPlatform() {
        ensureCurrentPlatformLoaded();
        return currentPlatform;
    }

    public static synchronized void setCurrentPlatform(MusicPlatform platform) {
        MusicPlatform selected = platform == null ? MusicPlatform.NETEASE : platform;
        if (selected != MusicPlatform.GD) {
            // GD 是可选的持久化提供方。选择官方源时也必须
            // 禁用持久化的 GD 选择；否则 initialize() 会在每次搜索前恢复 GD，
            // 于是 UI 看似切回官方源，而请求
            // 仍发往第三方 GD API。
            GdStudioSourceSettings.setPlatform("");
        }
        currentPlatform = selected;
        NCMPlayerConfig.setMusicSourcePlatform(selected);
        // FM 的批次/历史是跨源共用的(见 PersonalFmManager#onPlatformChanged 的说明):
        // 换源这一下最该把旧源的推荐清掉,否则新源 FM 页一打开摆的还是上一个源的歌。
        PersonalFmManager.onPlatformChanged(selected);
        if (selected == MusicPlatform.QISHUI) {
            // 玩家选了汽水源:后端没起就按需处理——已装则隐藏拉起,缺失则下载伴生包
            // (进度走动态岛「汽水音乐源」持久卡);都失败时汽水源降级试听并提示。
            //
            // 平台闸先行:伴生包只有 Windows 形态,其它平台不下载不拉起(见
            // QishuiCompanionDownload.supportedPlatform),界面会提示完整版仅支持 Windows。
            //
            // 判据用只读缓存(peek),不在这里探活:这里是来源按钮的点击处理器,跑在主线程上,
            // 而探活要发一次健康检查。探测与拉起都交给 ensureStartedForGame —— 它内部整段
            // 在后台线程上跑(见 QishuiBackendLifecycle)。冷启动时缓存还没值,它自己会探。
            if (QishuiCompanionDownload.supportedPlatform() && !QishuiBackend.peekAvailable()) {
                if (QishuiCompanionDownload.isInstalled()) {
                    QishuiBackendLifecycle.ensureStartedForGame();
                } else {
                    QishuiCompanionDownload.onBackendMissing();
                }
            }
            // 听歌模式清单(45 个真实场景模式)在这里先热一份:面板装配与渲染回调绝不能
            // 自己发请求(见 QishuiMusicService#getFeedModes),早一步拉好,首次打开就是真实清单。
            QishuiMusicService.refreshFeedModesAsync();
            // 发现页那条链路也顺手建连:实测冷启动第一次采样有约 1.6 秒花在 DNS/TCP/TLS 上,
            // 预热过之后主页首个回调从两秒缩到三百毫秒(见 warmDiscoverConnectionAsync)。
            QishuiMusicService.warmDiscoverConnectionAsync();
        }
    }

    public static List<Music> search(String keyword, int limit) {
        if (isBlank(keyword)) {
            return Collections.emptyList();
        }
        // 自定义源（LX 脚本）先答一次。没搜到就安静地落回下面的内置链路，而且连
        // initialize() 都不必跑 —— 脚本能答上时不需要网易云会话。
        List<Music> fromScript = searchViaLxSource(keyword, limit);
        if (!fromScript.isEmpty()) return fromScript;
        initialize(OptionsUtil.getCookie());
        if (currentPlatform == MusicPlatform.GD) {
            return searchGd(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.KUGOU) {
            return KuGouMusicService.search(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.YOUTUBE) {
            return searchYouTube(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.BILIBILI) {
            return searchBilibili(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.QISHUI) {
            return searchQishui(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.KUWO) {
            return KuwoMusicService.search(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.MIGU) {
            return MiguMusicService.search(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.SPOTIFY) {
            return searchSpotify(keyword, limit);
        }
        if (currentPlatform == MusicPlatform.APPLE) {
            return searchApple(keyword, limit);
        }
        try {
            List<Track> tracks = SERVICE.search(currentPlatform.toMuSource(), keyword.trim(), Math.max(1, limit));
            return adaptTracks(tracks);
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Search failed for " + currentPlatform + ": " + throwable.getMessage());
            return Collections.emptyList();
        }
    }

    /** Spotify 搜索：元数据行（无本家音频），播放由换源流水线接管。 */
    private static List<Music> searchSpotify(String keyword, int limit) {
        List<Music> result = new ArrayList<>();
        for (com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.Track track
                : com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.search(keyword, limit)) {
            Music adapted = Music.fromSpotifyTrack(track);
            if (adapted != null) result.add(adapted);
        }
        return result;
    }

    /** Apple Music 搜索：目录元数据行（完整版走本机引擎，preview 只是兜底）。 */
    private static List<Music> searchApple(String keyword, int limit) {
        List<Music> result = new ArrayList<>();
        for (com.muoniumplayer.core.ncm.apple.AppleMusicService.Track track
                : com.muoniumplayer.core.ncm.apple.AppleMusicService.search(keyword, limit)) {
            Music adapted = Music.fromAppleTrack(track);
            if (adapted != null) result.add(adapted);
        }
        return result;
    }
    /**
     * 问一次自定义源要搜索结果。
     *
     * <p><b>上游 lx 的搜索并不走自定义源</b>：初始化用户 API 的钩子只把脚本包成
     * {@code getMusicUrl} / {@code getLyric} / {@code getPic} 三个方法，搜索走的是内置
     * {@code musicSdk/<源>/musicSearch.js}。所以这条是宿主加在上游之外的扩展：脚本要在
     * 自己的 {@code inited} 里把 {@code search} 声明进 actions，宿主还要开着扩展开关。
     * 返回结构照抄内置 musicSearch 的 {@code {list, allPage, total, limit}}，
     * 脚本作者按自家那份 musicSearch.js 写就行。</p>
     *
     * <p>与取流一致，这里失败一律返回空列表让调用方继续走内置链路 —— 一份坏脚本
     * 不该让人搜不到东西。</p>
     */
    private static List<Music> searchViaLxSource(String keyword, int limit) {
        if (!com.muoniumplayer.core.ncm.lxsource.LxSourceService.isEnabled()) {
            return Collections.emptyList();
        }
        String sourceKey = com.muoniumplayer.core.ncm.lxsource.LxSourceService
                .sourceKeyFor(currentPlatform.name(), GdStudioSourceSettings.getPlatform());
        if (sourceKey == null) return Collections.emptyList();
        // 只接能反查回本播放器的源（wy / tx / kg / kw / mg）：kw 与 mg 的曲目取流只认
        // 自定义源，脚本自己能搜自己就能播，闭环成立；反查不回来的 key（local 等）丢掉。
        if (com.muoniumplayer.core.ncm.lxsource.LxSourceService.platformForSourceKey(sourceKey) == null) {
            return Collections.emptyList();
        }
        com.muoniumplayer.core.ncm.lxsource.LxSourceService.SearchResult result =
                com.muoniumplayer.core.ncm.lxsource.LxSourceService
                        .resolveSearch(sourceKey, keyword, 1, limit);
        if (result == null || result.hits.isEmpty()) return Collections.emptyList();
        List<Music> out = new ArrayList<>();
        for (com.muoniumplayer.core.ncm.lxsource.LxSourceService.SearchHit hit : result.hits) {
            Music music = Music.fromLxSearchHit(hit);
            if (music != null) out.add(music);
        }
        if (!out.isEmpty()) {
            System.out.println("[Music/LX] 自定义源搜到 " + out.size() + " 条（源 " + sourceKey
                    + "，共 " + result.total + " 条 / " + result.allPage + " 页）");
        }
        return out;
    }

    private static List<Music> searchGd(String keyword, int limit) {
        String platform = GdStudioSourceSettings.getPlatform();
        if (platform.isEmpty()) return Collections.emptyList();
        // GD API 文档默认每页 20 条；保持在该范围内可避免过大的载荷。
        // searchWithFallback 总是先试选中的源，仅在该源真正失败时才把查询
        // 交给一个健康的源，因此界面绝不会静默变空。
        GdStudioMusicService.SearchOutcome outcome = GdStudioMusicService.searchWithFallback(
                platform, keyword.trim(), Math.min(20, Math.max(1, limit)), 1);
        if (outcome.isFallback()) {
            DownloadDynamicIsland.showGdSearchFallback(GdStudioMusicService.displayName(platform),
                    GdStudioMusicService.displayName(outcome.source), outcome.requestedSourceFailed);
        } else if (outcome.isEmpty() && !outcome.failureReason.isEmpty()) {
            System.err.println("[Music/GD] Search failed for " + platform + ": " + outcome.failureReason);
            DownloadDynamicIsland.showGdSearchFailure(GdStudioMusicService.displayName(platform),
                    outcome.failureReason);
        }
        String servedSource = outcome.source.isEmpty() ? platform : outcome.source;
        List<Music> result = new ArrayList<>();
        for (GdStudioMusicService.GdTrack track : outcome.tracks) {
            Music adapted = Music.fromGdTrack(track, servedSource);
            if (adapted != null) result.add(adapted);
        }
        return result;
    }


    private static List<Music> searchYouTube(String keyword, int limit) {
        List<Music> result = new ArrayList<>();
        for (YouTubeMusicService.Track track : YouTubeMusicService.search(keyword, limit)) {
            Music adapted = Music.fromYouTubeMusicTrack(track);
            if (adapted != null) result.add(adapted);
        }
        return result;
    }

    private static List<Music> searchBilibili(String keyword, int limit) {
        List<Music> result = new ArrayList<>();
        for (BilibiliMusicService.Track track : BilibiliMusicService.search(keyword, limit)) {
            Music adapted = Music.fromBilibiliTrack(track);
            if (adapted != null) result.add(adapted);
        }
        return result;
    }

    private static List<Music> searchQishui(String keyword, int limit) {
        List<Music> result = new ArrayList<>();
        for (QishuiMusicService.Track track : QishuiMusicService.search(keyword, limit)) {
            Music adapted = Music.fromQishuiTrack(track);
            if (adapted != null) result.add(adapted);
        }
        return result;
    }

    /**
     * 在不改变可见提供方的前提下，执行一次调用方选定的官方提供方搜索。
     * 仅用于调用方显式选择的平台。
     */
    public static List<Music> search(MusicPlatform platform, String keyword, int limit) {
        if (isBlank(keyword) || platform == null) return Collections.emptyList();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.search(keyword, limit);
        if (platform == MusicPlatform.YOUTUBE) return searchYouTube(keyword, limit);
        if (platform == MusicPlatform.BILIBILI) return searchBilibili(keyword, limit);
        if (platform == MusicPlatform.QISHUI) return searchQishui(keyword, limit);
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.search(keyword, limit);
        // 酷我 / 咪咕没有内置音源层通道，宿主照上游 musicSdk 内置了它们的搜索（供
        // 换源流水线拿它们当候选）；取流则只认自定义源，见 Music#getPlayUrl 的早退。
        if (platform == MusicPlatform.KUWO) return KuwoMusicService.search(keyword, limit);
        if (platform == MusicPlatform.MIGU) return MiguMusicService.search(keyword, limit);
        // Spotify 没有候选用途：它在这里只可能是用户显式选中的平台。行是元数据行，
        // 播放由换源流水线在其余平台找替身（Music#getPlayUrl 对它恒返回空）。
        if (platform == MusicPlatform.SPOTIFY) return searchSpotify(keyword, limit);
        // Apple 同理没有候选用途（没有完整流可以给别人换），只服务用户显式选中的搜索。
        if (platform == MusicPlatform.APPLE) return searchApple(keyword, limit);
        if (!platform.isMuSourceBacked()) return Collections.emptyList();
        initialize(OptionsUtil.getCookie());
        try {
            return adaptTracks(SERVICE.search(platform.toMuSource(), keyword.trim(), Math.max(1, limit)));
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Manual source search failed for " + platform + ": " + throwable.getMessage());
            return Collections.emptyList();
        }
    }
    public static List<Music> getQQTopTracks(int limit) {
        initialize(OptionsUtil.getCookie());
        try {
            return adaptTracks(SERVICE.getQq().getToplist(26, Math.max(1, limit)));
        } catch (Throwable first) {
            try {
                return adaptTracks(SERVICE.getQq().getToplist(4, Math.max(1, limit)));
            } catch (Throwable second) {
                System.err.println("[Music/Netease] QQ toplist failed: " + second.getMessage());
                return Collections.emptyList();
            }
        }
    }

    /** QQ 发现页推荐歌单。失败时返回空列表，由主页决定是否回退到排行榜。 */
    public static List<PlayList> getQQRecommendPlaylists(int limit) {
        initialize(OptionsUtil.getCookie());
        try {
            List<MusicPlaylist> playlists = SERVICE.getQq().getRecommendPlaylists(Math.max(1, limit));
            return adaptQQPlaylists(playlists, false);
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] QQ recommendations failed: " + throwable.getMessage());
            return Collections.emptyList();
        }
    }

    public static List<Music> getQQGuessYouLike() {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 猜你喜欢需要先登录");
        return adaptTracks(SERVICE.getQq().getGuessYouLike());
    }

    public static List<Music> getQQDailySongs() {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 每日歌曲需要先登录");
        return adaptTracks(SERVICE.getQq().getDailySongs());
    }

    public static List<Music> getQQPersonalFm(int page) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 私人 FM 需要先登录");
        return adaptTracks(SERVICE.getQq().getPersonalFm(page));
    }

    public static List<QQRadioGroup> getQQRadioGroups() {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 电台需要先登录");
        return SERVICE.getQq().getRadioGroups();
    }

    public static List<QQRadioGroup.Radio> getQQRecommendedRadioModes() {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 电台推荐需要先登录");
        return SERVICE.getQq().getRecommendedRadioModes();
    }

    public static List<Music> getQQRadioTracks(int radioId) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 电台需要先登录");
        return adaptTracks(SERVICE.getQq().getRadioTracks(radioId));
    }

    public static List<Music> getQQRecommendedRadioTracks(int radioId) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 电台推荐需要先登录");
        return adaptTracks(SERVICE.getQq().getRecommendedRadioTracks(radioId));
    }

    public static List<Music> getQQCloudTracks(int limit) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 音乐云盘需要先登录");
        return adaptTracks(SERVICE.getQq().getCloudSongs(limit));
    }

    public static List<Music> getQQAutoplayTracks(List<Long> seedIds) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 自动接歌需要先登录");
        return adaptTracks(SERVICE.getQq().getAutoplayTracks(seedIds));
    }

    public static List<Music> getQQSimilarAutoplayTracks(long seedId) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 相似接歌需要先登录");
        return adaptTracks(SERVICE.getQq().getSimilarAutoplayTracks(seedId));
    }

    public static long createQQPlaylist(String name) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn()) throw new IllegalStateException("QQ 歌单管理需要先登录");
        return SERVICE.getQq().createPlaylist(name);
    }

    public static boolean renameQQPlaylist(String playlistId, String name) {
        initialize(OptionsUtil.getCookie());
        long tid = parseQQPlaylistId(playlistId);
        return SERVICE.getQq().getLoggedIn() && SERVICE.getQq().renamePlaylist(tid, name);
    }

    public static boolean deleteQQPlaylist(String playlistId) {
        initialize(OptionsUtil.getCookie());
        long tid = parseQQPlaylistId(playlistId);
        return SERVICE.getQq().getLoggedIn() && SERVICE.getQq().deletePlaylist(tid);
    }

    public static boolean updateQQPlaylistTrack(String playlistId, Music music, boolean add) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn() || music == null || !music.isQQ()) return false;
        long songId = parseQQSongId(music);
        return SERVICE.getQq().updatePlaylistTrack(parseQQPlaylistId(playlistId), songId, add);
    }

    // ── 网易云自建歌单的写操作（阻塞；由调用方放到后台线程）────────────────────

    /**
     * 网易云的「我喜欢的音乐」歌单：账号歌单里<b>第一张自建歌单</b>就是它（{@code /api/user/playlist}
     * 按创建顺序返回，红心单是每个账号最早的一张）。账号歌单还没到手上、或第一张是收藏来的单子时
     * 返回 {@code null}。
     *
     * <p>这是全仓<b>唯一</b>的识别口径：侧栏的固定栏目、心动模式的种子歌单、歌单页判断「这张能不能
     * 改名 / 删除」都调它。以前这份判据抄在三个私有方法里，任何一处改了另两处就跟不上。</p>
     */
    public static PlayList likedNeteasePlaylist() {
        List<PlayList> playlists = CloudMusic.playLists;
        if (playlists == null || playlists.isEmpty()) return null;
        for (PlayList candidate : playlists) {
            if (candidate == null || candidate.isSubscribed()) continue;
            return candidate;
        }
        return null;
    }

    /** {@link #likedNeteasePlaylist()} 的 id；拿不到时为 0。 */
    public static long likedNeteasePlaylistId() {
        PlayList liked = likedNeteasePlaylist();
        return liked == null ? 0L : liked.getId();
    }

    /**
     * 我收藏的专辑（{@code /api/album/sublist}）。阻塞调用，放到工作线程；未登录返回空列表。
     *
     * <p>端点与字段对齐 SPlayer 的 {@code fetchUserAlbums}/{@code toAlbum}：响应 {@code data} 数组
     * 逐条取 {@code id} / {@code name} / {@code picUrl} / {@code artists[].name}（或 {@code artist.name}）
     * / {@code size}，按 {@code hasMore} 翻页（封顶 500 条）。字段缺失或类型不对的条目整条跳过，
     * 请求失败返回空列表而不是抛出。<b>未做线上实测</b>。</p>
     */
    public static List<ArtistCatalogService.ArtistAlbum> subscribedNeteaseAlbums() {
        if (CloudMusic.likeList == null) return Collections.emptyList();
        List<ArtistCatalogService.ArtistAlbum> albums = new ArrayList<>();
        try {
            int offset = 0;
            while (offset < 500) {
                JsonObject body = CloudMusicApi.albumSublist(100, offset).toJsonObject();
                JsonArray entries = body.has("data") && body.get("data").isJsonArray()
                        ? body.getAsJsonArray("data") : null;
                if (entries == null) break;
                for (JsonElement element : entries) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject entry = element.getAsJsonObject();
                    long id = jsonLong(entry, "id");
                    String name = jsonString(entry, "name");
                    if (id <= 0L || name == null || name.trim().isEmpty()) continue;
                    albums.add(new ArtistCatalogService.ArtistAlbum(String.valueOf(id), name,
                            jsonString(entry, "picUrl"), (int) Math.max(0L, jsonLong(entry, "size")),
                            albumArtistsOf(entry)));
                }
                if (entries.size() < 100 || !body.has("hasMore") || body.get("hasMore").isJsonNull()
                        || !body.get("hasMore").getAsBoolean()) break;
                offset += entries.size();
            }
        } catch (Throwable failure) {
            MultiThreadingUtil.LOGGER.catching(failure);
            return Collections.emptyList();
        }
        return albums;
    }

    /** 专辑条目的歌手名：{@code artists[].name} 用「 / 」连接，没有时退 {@code artist.name}。 */
    private static String albumArtistsOf(JsonObject entry) {
        if (entry.has("artists") && entry.get("artists").isJsonArray()) {
            StringBuilder joined = new StringBuilder();
            for (JsonElement element : entry.getAsJsonArray("artists")) {
                if (element == null || !element.isJsonObject()) continue;
                String name = jsonString(element.getAsJsonObject(), "name");
                if (name == null || name.trim().isEmpty()) continue;
                if (joined.length() > 0) joined.append(" / ");
                joined.append(name.trim());
            }
            if (joined.length() > 0) return joined.toString();
        }
        JsonObject artist = entry.has("artist") && entry.get("artist").isJsonObject()
                ? entry.getAsJsonObject("artist") : null;
        return artist == null ? "" : jsonString(artist, "name");
    }

    /**
     * 我收藏的歌手（{@code /api/artist/sublist}）。阻塞调用，放到工作线程；未登录返回空列表。
     * 字段对齐 SPlayer 的 {@code toArtist}：{@code id} / {@code name} / {@code img1v1Url ?? picUrl} /
     * {@code albumSize}，按 {@code hasMore} 翻页。<b>未做线上实测</b>。
     */
    public static List<ArtistCatalogService.ArtistRef> subscribedNeteaseArtists() {
        if (CloudMusic.likeList == null) return Collections.emptyList();
        List<ArtistCatalogService.ArtistRef> artists = new ArrayList<>();
        try {
            int offset = 0;
            while (offset < 500) {
                JsonObject body = CloudMusicApi.artistSublist(100, offset).toJsonObject();
                JsonArray entries = body.has("data") && body.get("data").isJsonArray()
                        ? body.getAsJsonArray("data") : null;
                if (entries == null) break;
                for (JsonElement element : entries) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject entry = element.getAsJsonObject();
                    long id = jsonLong(entry, "id");
                    String name = jsonString(entry, "name");
                    if (id <= 0L || name == null || name.trim().isEmpty()) continue;
                    String cover = jsonString(entry, "img1v1Url");
                    if (cover == null || cover.trim().isEmpty()) cover = jsonString(entry, "picUrl");
                    artists.add(new ArtistCatalogService.ArtistRef(MusicPlatform.NETEASE, String.valueOf(id),
                            name, cover, 0, (int) Math.max(0L, jsonLong(entry, "albumSize"))));
                }
                if (entries.size() < 100 || !body.has("hasMore") || body.get("hasMore").isJsonNull()
                        || !body.get("hasMore").getAsBoolean()) break;
                offset += entries.size();
            }
        } catch (Throwable failure) {
            MultiThreadingUtil.LOGGER.catching(failure);
            return Collections.emptyList();
        }
        return artists;
    }

    /** 容错读一个数值字段：缺键、null 或类型不对都返回 0。 */
    private static long jsonLong(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return 0L;
        try {
            return object.get(key).getAsLong();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /** 容错读一个字符串字段：缺键、null 或类型不对都返回 null。 */
    private static String jsonString(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return null;
        try {
            return object.get(key).getAsString();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 改网易云自建歌单的名字。{@code message} 为空表示成功，否则是给用户看的原因。 */
    public static String renameNeteasePlaylist(long playlistId, String name) {
        return CloudMusicApi.awaitNeteaseWrite(CloudMusicApi.playlistNameUpdate(playlistId, name));
    }

    /** 改网易云自建歌单的简介；空串即清空。 */
    public static String updateNeteasePlaylistDescription(long playlistId, String description) {
        return CloudMusicApi.awaitNeteaseWrite(CloudMusicApi.playlistDescUpdate(playlistId,
                description == null ? "" : description));
    }

    /** 删除网易云自建歌单（不可恢复；红心歌单由调用方拦住，不走到这里）。 */
    public static String deleteNeteasePlaylist(long playlistId) {
        return CloudMusicApi.awaitNeteaseWrite(CloudMusicApi.playlistDelete(playlistId));
    }

    /**
     * 批量加 / 删网易云歌单里的曲目。{@code message} 为空表示上游已确认每一首都生效；
     * 部分未确认时带上未生效的首数。
     */
    public static String manipulateNeteasePlaylistTracks(long playlistId, List<Long> trackIds, boolean add) {
        return CloudMusicApi.manipulateTracks(playlistId, trackIds, add).getMessage();
    }

    public static boolean setQQLike(Music music, boolean liked) {
        initialize(OptionsUtil.getCookie());
        if (!SERVICE.getQq().getLoggedIn() || music == null || !music.isQQ()) return false;
        long songId = parseQQSongId(music);
        return SERVICE.getQq().setLike(songId, music.getSourceMid(), liked);
    }

    private static long parseQQSongId(Music music) {
        try {
            long id = Long.parseLong(music.getSourceId());
            if (id > 0L) return id;
        } catch (NumberFormatException ignored) {
        }
        throw new IllegalArgumentException("QQ 曲目缺少有效的原始歌曲 ID");
    }

    private static long parseQQPlaylistId(String playlistId) {
        if (isBlank(playlistId) || playlistId.startsWith("qq-")) {
            throw new IllegalArgumentException("不是可管理的 QQ 自建歌单");
        }
        try {
            long id = Long.parseLong(playlistId.trim());
            if (id <= 0L) throw new NumberFormatException("non-positive id");
            return id;
        } catch (NumberFormatException malformed) {
            throw new IllegalArgumentException("非法 QQ 歌单标识 " + playlistId, malformed);
        }
    }

    /**
     * 指定 QQ 榜单的曲目。
     *
     * <p>{@link #getQQTopTracks(int)} 是"随便给我一个热歌榜"，这条是"给我这个 topId 的榜"，
     * 榜单卡片墙需要后者。</p>
     */
    public static List<Music> getQQTopTracks(int topId, int limit) {
        initialize(OptionsUtil.getCookie());
        try {
            return adaptTracks(SERVICE.getQq().getToplist(topId, Math.max(1, limit)));
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] QQ toplist " + topId + " failed: " + throwable.getMessage());
            return Collections.emptyList();
        }
    }

    public static List<Music> searchQQTracks(String keyword, int page, int limit) {
        return searchQQTracksPage(keyword, page, limit).items;
    }

    /** 单曲搜索，连同上游给的总数。总数缺失时 {@code total} 等于本页条数。 */
    public static com.muoniumplayer.core.music.source.MuQQApi.SearchPage<Music> searchQQTracksPage(
            String keyword, int page, int limit) {
        initialize(OptionsUtil.getCookie());
        try {
            com.muoniumplayer.core.music.source.MuQQApi.SearchPage<com.muoniumplayer.core.music.source.Track> found =
                    SERVICE.getQq().searchPage(keyword, Math.max(1, page), Math.max(1, Math.min(50, limit)));
            return new com.muoniumplayer.core.music.source.MuQQApi.SearchPage<Music>(adaptTracks(found.items), found.total);
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] song search failed: " + failure.getMessage());
            return new com.muoniumplayer.core.music.source.MuQQApi.SearchPage<Music>(Collections.<Music>emptyList(), 0);
        }
    }

    public static com.muoniumplayer.core.music.source.MuQQApi.SearchCatalogPage searchQQAlbums(
            String keyword, int page, int limit) {
        initialize(OptionsUtil.getCookie());
        try {
            return SERVICE.getQq().searchAlbums(keyword, page, limit);
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] album search failed: " + failure.getMessage());
            return new com.muoniumplayer.core.music.source.MuQQApi.SearchCatalogPage(
                    Collections.emptyList(), 0);
        }
    }

    public static com.muoniumplayer.core.music.source.MuQQApi.SearchCatalogPage searchQQPlaylists(
            String keyword, int page, int limit) {
        initialize(OptionsUtil.getCookie());
        try {
            return SERVICE.getQq().searchPlaylists(keyword, page, limit);
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] playlist search failed: " + failure.getMessage());
            return new com.muoniumplayer.core.music.source.MuQQApi.SearchCatalogPage(
                    Collections.emptyList(), 0);
        }
    }

    /** Search QQ singer entities through the authenticated QQ client wrapper. */
    public static List<ArtistCatalogService.ArtistRef> searchQQArtists(String keyword, int offset, int limit) {
        initialize(OptionsUtil.getCookie());
        int pageSize = Math.max(1, Math.min(30, limit));
        try {
            List<com.muoniumplayer.core.music.source.MuQQApi.ArtistSearchItem> found =
                    SERVICE.getQq().searchArtists(keyword, offset / pageSize + 1, pageSize);
            List<ArtistCatalogService.ArtistRef> result = new ArrayList<>(found.size());
            for (com.muoniumplayer.core.music.source.MuQQApi.ArtistSearchItem item : found) {
                String cover = item.coverUrl;
                if (isBlank(cover)) cover = "https://y.gtimg.cn/music/photo_new/T001R300x300M000" + item.mid + ".jpg";
                result.add(new ArtistCatalogService.ArtistRef(MusicPlatform.QQ, item.mid, item.name,
                        cover, item.songCount, item.albumCount));
            }
            return result;
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] artist search failed: " + failure.getMessage());
            return Collections.emptyList();
        }
    }

    public static ArtistCatalogService.ArtistPage loadQQArtist(ArtistCatalogService.ArtistRef ref,
                                                                 int offset, int limit) {
        if (ref == null) return null;
        initialize(OptionsUtil.getCookie());
        try {
            com.muoniumplayer.core.music.source.MuQQApi.ArtistPage page =
                    SERVICE.getQq().artistPage(ref.id, offset, limit, 100);
            List<Music> tracks = adaptTracks(page.songs);
            List<ArtistCatalogService.ArtistAlbum> albums = new ArrayList<>(page.albums.size());
            for (com.muoniumplayer.core.music.source.MuQQApi.ArtistAlbum album : page.albums) {
                String cover = "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + album.mid + ".jpg";
                albums.add(new ArtistCatalogService.ArtistAlbum(album.mid, album.name, cover, album.trackCount));
            }
            ArtistCatalogService.ArtistRef artist = new ArtistCatalogService.ArtistRef(MusicPlatform.QQ,
                    page.mid, isBlank(page.name) ? ref.name : page.name,
                    isBlank(ref.cover) ? "https://y.gtimg.cn/music/photo_new/T001R300x300M000" + page.mid + ".jpg" : ref.cover,
                    page.songCount, page.albumCount);
            return new ArtistCatalogService.ArtistPage(artist, tracks, albums,
                    offset + tracks.size() < page.songCount);
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] artist detail failed: " + failure.getMessage());
            return null;
        }
    }

    public static List<Music> loadQQAlbum(String albumMid, int limit) {
        initialize(OptionsUtil.getCookie());
        try {
            return adaptTracks(SERVICE.getQq().albumTracks(albumMid, 0, Math.max(1, Math.min(999, limit))));
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] album request failed: " + failure.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 按 QQ 原始 dissid/tid 读取歌单曲目。
     *
     * <p>{@code toplist:<id>} 是本项目自己约定的前缀，用来让榜单卡片走和歌单完全相同的懒加载路径
     * （{@code PlayList#queryMusics}），不必为榜单再写一套取曲目的分支。</p>
     */
    public static List<Music> getQQPlaylistTracks(String playlistId, int limit) {
        if (isBlank(playlistId)) return Collections.emptyList();
        String trimmed = playlistId.trim();
        if ("qq-cloud".equals(trimmed)) return getQQCloudTracks(limit);
        if ("qq-daily".equals(trimmed)) return getQQDailySongs();
        if ("qq-guess".equals(trimmed)) return getQQGuessYouLike();
        if (trimmed.startsWith("qq-radio:")) {
            try {
                return getQQRecommendedRadioTracks(Integer.parseInt(trimmed.substring("qq-radio:".length())));
            } catch (NumberFormatException malformed) {
                throw new IllegalArgumentException("非法 QQ 雷达标识 " + trimmed, malformed);
            }
        }
        if (trimmed.startsWith("qq-account-radio:")) {
            try {
                return getQQRadioTracks(Integer.parseInt(trimmed.substring("qq-account-radio:".length())));
            } catch (NumberFormatException malformed) {
                throw new IllegalArgumentException("非法 QQ 账号电台标识 " + trimmed, malformed);
            }
        }
        if (trimmed.startsWith("toplist:")) {
            try {
                return getQQTopTracks(Integer.parseInt(trimmed.substring("toplist:".length()).trim()),
                        Math.max(1, limit));
            } catch (NumberFormatException malformed) {
                System.err.println("[Music/Netease] 非法的 QQ 榜单标识 " + trimmed);
                return Collections.emptyList();
            }
        }
        initialize(OptionsUtil.getCookie());
        try {
            return adaptTracks(SERVICE.getQq().getPlaylistTracks(playlistId.trim(), Math.max(1, limit)));
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] QQ playlist " + playlistId + " failed: " + throwable.getMessage());
            throw new IllegalStateException("QQ playlist request failed", throwable);
        }
    }

    public static List<PlayList> getQQUserPlaylistsSnapshot() {
        return new ArrayList<>(qqUserPlaylists);
    }

    /** 仅返回 QQ 明确标记为本人创建、且具有可管理数字 tid 的歌单。 */
    public static List<PlayList> getQQWritableUserPlaylistsSnapshot() {
        List<PlayList> writable = new ArrayList<>();
        for (PlayList playlist : qqUserPlaylists) {
            if (playlist == null || playlist.getPlatform() != MusicPlatform.QQ || playlist.isSubscribed()) continue;
            try {
                if (Long.parseLong(playlist.getPlatformPlaylistId()) > 0L) writable.add(playlist);
            } catch (NumberFormatException ignored) {
                // 云盘等虚拟入口不是可写歌单。
            }
        }
        return writable;
    }

    public static boolean areQQUserPlaylistsLoaded() {
        return qqUserPlaylistsLoaded;
    }

    public static boolean areQQUserPlaylistsLoading() {
        return qqUserPlaylistsLoading;
    }

    /** 回调运行在后台线程；UI 调用方应自行切回主线程。 */
    public static void ensureQQUserPlaylistsAsync(Runnable callback) {
        refreshQQAccountDataAsyncSafe(callback, false);
    }

    /**
     * 侧栏刷新按钮：无视「已加载」强制重拉 QQ 账号资料与歌单。
     *
     * <p>ensure 那条路一局只会拉一次，没有这个入口侧栏快照就再也不更新。结果在
     * <b>后台线程</b>回调（UI 调用方自己切主线程）；刷新已在路上时被 loading 标志挡住
     * 并立刻回报失败，由调用方决定怎么提示。两条子请求各自吞异常（与 ensure 线程体
     * 同一条规则），成败最终看 {@link #areQQUserPlaylistsLoaded()}。</p>
     */
    public static void forceRefreshQQAccountAsync(Consumer<PlaylistRefreshResult> callback) {
        long startedAt = System.currentTimeMillis();
        initializeIfNeeded();
        if (!SERVICE.getQq().getLoggedIn()) {
            if (callback != null) callback.accept(PlaylistRefreshResult.failure(
                    System.currentTimeMillis() - startedAt, "未登录QQ音乐账号"));
            return;
        }
        synchronized (QQ_PLAYLIST_LOCK) {
            if (qqUserPlaylistsLoading) {
                if (callback != null) callback.accept(PlaylistRefreshResult.failure(
                        System.currentTimeMillis() - startedAt, "QQ音乐歌单正在刷新中"));
                return;
            }
            qqUserPlaylistsLoading = true;
            qqUserPlaylistsLastAttempt = System.currentTimeMillis();
        }

        Thread thread = new Thread(() -> {
            PlaylistRefreshResult outcome;
            try {
                refreshQQUserInfo();
                refreshQQUserPlaylists(true);
                outcome = qqUserPlaylistsLoaded
                        ? PlaylistRefreshResult.success(System.currentTimeMillis() - startedAt, qqUserPlaylists.size())
                        : PlaylistRefreshResult.failure(System.currentTimeMillis() - startedAt, "QQ音乐歌单刷新失败");
            } catch (Throwable throwable) {
                outcome = PlaylistRefreshResult.failure(System.currentTimeMillis() - startedAt, throwable.getMessage());
            } finally {
                synchronized (QQ_PLAYLIST_LOCK) {
                    qqUserPlaylistsLoading = false;
                }
            }
            if (callback != null) {
                try {
                    callback.accept(outcome);
                } catch (Throwable ignored) {
                }
            }
        }, "Mu QQ Refresh");
        thread.setDaemon(true);
        thread.start();
    }

    /** 登录成功后强制刷新用户资料、创建歌单和收藏歌单。 */
    public static void refreshQQAccountData() {
        refreshQQUserInfo();
        refreshQQUserPlaylists(true);
    }

    /** 对旧调用方按当前配置的档位解析。 */
    public static Tuple<String, String> getSongUrl(Music music) {
        return getSongUrl(music, CloudMusic.quality);
    }

    /** 在不改动全局偏好的前提下，按显式档位解析一次内置音源层流尝试。 */
    public static Tuple<String, String> getSongUrl(Music music, Quality requestedQuality) {
        if (music == null) return null;
        if (music.isYouTube()) {
            Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
            YouTubeMusicService.ResolveResult result =
                    YouTubeMusicService.getSongUrl(music.getSourceId(), effectiveQuality);
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isBilibili()) {
            Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
            BilibiliMusicService.ResolveResult result =
                    BilibiliMusicService.getSongUrl(music.getSourceId(), effectiveQuality);
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isQishui()) {
            Quality effectiveQuality = requestedQuality == null ? Quality.STANDARD : requestedQuality;
            QishuiMusicService.ResolveResult result =
                    QishuiMusicService.getSongUrl(music.getSourceId(), effectiveQuality);
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isBodian()) {
            BodianMusicService.ResolveResult result = BodianMusicService.getSongUrl(
                    music.getSourceId(), requestedQuality == null ? Quality.LOSSLESS : requestedQuality);
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isKuGou()) {
            return KuGouMusicService.getSongUrl(music, requestedQuality);
        }
        if (music.isGd()) {
            try {
                Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
                GdStudioMusicService.ResolveResult result = GdStudioMusicService.resolveTrackWithFallback(
                        music.getGdPlatform(), music.getSourceId(), music.getName(),
                        music.getArtistsName(), effectiveQuality);
                return result == null ? null : new Tuple<>(result.url, result.format);
            } catch (Throwable throwable) {
                System.err.println("[Music/GD] Song URL failed for " + music.getStableKey() + ": " + throwable.getMessage());
                return null;
            }
        }
        if (music.isLxOnlyChannel()) {
            // 酷我 / 咪咕没有内置取流：继续往下会把它们当成内置音源层网易云曲目，
            // 拿错平台的 id 解出别人的歌。这一路的活路是自定义源（Music#resolveLxPlayUrl）。
            return null;
        }
        if (music.isSpotify()) {
            // Spotify 行是元数据行（官方 Web API 无音频出口）：返回 null 让播放链路落进
            // CrossSourceSwitcher。继续往下会把它当网易云曲目，拿 spotify id 解出别人的歌。
            return null;
        }
        if (music.isApple()) {
            // Apple 行同理：完整版走本机引擎（Music#resolveApplePlayUrl 的伪 URL 链），
            // 这条统一取流链路只认网易云 id。继续往下会拿 apple 数字 id 解出别人的歌。
            return null;
        }
        if (music.isLocal()) {
            // 本地行取流走 muonium-local:// 伪 URL（Music#resolveLocalPlayUrl → CloudMusic
            // 分派点直读磁盘）。这条链路只认网易云 id，LOCAL 行的 sourceId 是磁盘路径，
            // 送下去只会解出别人的歌。
            return null;
        }
        initialize(OptionsUtil.getCookie());
        try {
            // 上一次解析残留的归因先清掉：本次失败时不读，避免播放层把旧失败说成这次的。
            music.setQqResultCode(-1);
            music.setQqTrialResolve(false);
            Track track = music.toMuTrack();
            Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
            SongUrl result = SERVICE.getSongUrl(track, mapQuality(effectiveQuality));
            if (result == null || !result.getAvailable() || isBlank(result.getUrl())) {
                // 失败归因留给播放层读：result 码落行上（104003/104004/104013 分级文案）。
                if (result != null && track.getSource() == MusicSource.QQ) {
                    music.setQqResultCode(result.getResultCode());
                    music.setQqTrialResolve(false);
                }
                return null;
            }
            // 试听/命中档位是取流层权益状态，随流落行——播放层不再靠解码时长瞎猜。
            music.setQqResultCode(result.getResultCode());
            music.setQqTrialResolve(result.isTrial());
            String format = isBlank(result.getFormat()) ? inferFormat(result.getUrl()) : result.getFormat();
            return new Tuple<>(result.getUrl(), format);
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Song URL failed for " + music.getStableKey() + ": " + throwable.getMessage());
            return null;
        }
    }

    public static Lyric getLyric(Music music) {
        if (music == null) return null;
        if (music.isBilibili()) {
            // B 站的「歌词」就是播放器字幕，且未登录时上游恒返回空清单。
            // 拿不到时必须返回 null 而不是空 Lyric —— 空 Lyric 会让 LyricLoadService
            // 认为这一源已经有结果，从而跳过 AMLL 的按标题匹配兜底。
            return getBilibiliLyric(music);
        }
        if (music.isYouTube() || music.isQishui()) {
            // 汽水音乐有自己的逐字提供方；其他匿名源使用兜底匹配器。
            return null;
        }
        if (music.isBodian()) {
            try {
                String lrc = BodianMusicService.getLyricText(music.getSourceId());
                if (isBlank(lrc)) return null;
                List<com.muoniumplayer.core.music.source.LyricLine> lines =
                        com.muoniumplayer.core.music.source.LyricParser.INSTANCE.parse(lrc, "", "");
                return new Lyric(lrc, "", "", lines);
            } catch (Throwable throwable) {
                System.err.println("[Music/Bodian] Lyric failed for " + music.getStableKey() + ": "
                        + throwable.getMessage());
                return null;
            }
        }
        if (music.isKuGou()) {
            // 酷狗的歌词走 KRC（逐字），在 LyricLoadService 里比这条统一兜底链路更早被问。
            // 这里返回 null 而不是硬凑一个空 Lyric：null 才会让调用方继续往下走兜底。
            return null;
        }
        if (music.isGd()) {
            try {
                com.muoniumplayer.core.utils.Tuple<String, String> lrc =
                        GdStudioMusicService.getLyricWithFallback(music.getGdPlatform(),
                                music.getGdLyricId(), music.getName(), music.getArtistsName());
                if (lrc == null) return null;
                String original = lrc.getA() == null ? "" : lrc.getA();
                String translated = lrc.getB() == null ? "" : lrc.getB();
                List<com.muoniumplayer.core.music.source.LyricLine> lines =
                        com.muoniumplayer.core.music.source.LyricParser.INSTANCE.parse(original, translated, "");
                return new Lyric(original, translated, "", lines);
            } catch (Throwable throwable) {
                System.err.println("[Music/GD] Lyric failed for " + music.getStableKey() + ": " + throwable.getMessage());
                return null;
            }
        }
        if (music.isLxOnlyChannel()) {
            // 酷我 / 咪咕没有本家歌词通道；null 让调用方继续走标题匹配的 AMLL 兜底，
            // 绝不能把酷我的数字 id 当网易云 id 送去拿词（会拿到别的歌的词）。
            return null;
        }
        if (music.isApple()) {
            // Apple 的歌词走自己的 TTML 链（LyricLoadService 里的 Apple 早段），这里
            // 返回 null；继续往下会把 apple 数字 id 当网易云 id 送去拿词。
            return null;
        }
        if (music.isLocal()) {
            // 本地文件的歌词：嵌入轨（LyricLoadService 的 LOCAL 早段）+ 按标题的在线逐字匹配
            // （AMLL/QQ QRC/酷狗）。这条统一兜底链只认网易云 id，LOCAL 行的 sourceId 是磁盘
            // 路径，送下去只会拿到别人的词。null 让调用方继续走匹配兜底。
            return null;
        }
        initialize(OptionsUtil.getCookie());
        try {
            return SERVICE.getLyric(music.toMuTrack());
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Lyric failed for " + music.getStableKey() + ": " + throwable.getMessage());
            return null;
        }
    }

    /**
     * Bilibili 字幕 → {@link Lyric}。
     *
     * <p>字幕只有整句、没有逐字时间戳，所以 {@code parse(lrc, "", "")} 出来的
     * {@code LyricLine} 只带行级时间 —— 逐字渲染器要能接受这种行，这已在
     * {@code LyricLoadService} 的非逐字兜底路径上覆盖。</p>
     */
    private static Lyric getBilibiliLyric(Music music) {
        try {
            String lrc = BilibiliSubtitleService.getLyricText(music.getSourceId());
            if (isBlank(lrc)) return null;
            List<com.muoniumplayer.core.music.source.LyricLine> lines =
                    com.muoniumplayer.core.music.source.LyricParser.INSTANCE.parse(lrc, "", "");
            return new Lyric(lrc, "", "", lines);
        } catch (Throwable throwable) {
            System.err.println("[Music/Bilibili] Lyric failed for " + music.getStableKey() + ": "
                    + throwable.getMessage());
            return null;
        }
    }

    public static QrCode createQrCode(MusicPlatform platform) {
        return createQrCode(platform, false);
    }

    /**
     * 申请一次扫码登录的二维码。
     *
     * <p>{@code kuGouConcept} <b>只对酷狗有效</b>：概念版与标准版在同一个登录端点上签的是
     * <b>两种凭证</b>（二维码文本里嵌的 {@code appid} 一个是 3116、一个是 1005），签完就得让
     * 之后所有请求跟着这个身份走。身份由 {@link KuGouMusicService#createQrSession} 记在
     * 会话里，轮询与落盘自动跟随，调用方不必再传第二次。</p>
     *
     * <p>酷狗概念版这一档<b>优先用上游回的二维码图</b>（塞进 {@link QrCode} 的内容位，
     * 账号面板认 {@code data:image} 前缀）：概念版从没在真机上测过，本地按 URL 重画二维码等于
     * 拿我们猜的形态去赌上游的判定；上游给的那张图就是它自己要给手机扫的东西。
     * 标准版仍走本地生成——那是实测能扫通的一条，不为对齐参考实现去动它。</p>
     */
    public static QrCode createQrCode(MusicPlatform platform, boolean kuGouConcept) {
        if (platform == MusicPlatform.YOUTUBE) {
            // YouTube 没有可用的扫码端点，登录方式是粘贴浏览器 Cookie
            // （OAuth 设备码要自备 Google Cloud 的 client 凭据，不适合公开分发）。
            // 这里不能只说「不需要登录」——那是在骗人，歌词与私人歌单确实要登录。
            throw new UnsupportedOperationException(
                    "YouTube Music 用粘贴 Cookie 登录：音乐来源 → YouTube Music → 登录");
        }
        if (platform == MusicPlatform.BILIBILI) {
            return BilibiliLogin.createQrCode();
        }
        if (platform == MusicPlatform.QISHUI) {
            return QishuiMusicService.createQrCode();
        }
        if (platform == MusicPlatform.BODIAN) {
            return BodianMusicService.createQrCode();
        }
        if (platform == MusicPlatform.KUGOU) {
            KuGouMusicService.KuGouSession session = KuGouMusicService.createQrSession(
                    kuGouConcept ? KuGouProfile.CONCEPT : KuGouProfile.STANDARD);
            if (session == null || isBlank(session.key)) {
                throw new IllegalStateException("酷狗未返回扫码 key");
            }
            if (kuGouConcept && !isBlank(session.imageDataUrl)) {
                return new QrCode(session.key, session.imageDataUrl);
            }
            return new QrCode(session.key, KuGouMusicService.qrContent(session.key, kuGouConcept));
        }
        initialize(OptionsUtil.getCookie());
        return SERVICE.createQrCode(platform.toMuSource());
    }

    /**
     * QQ 音乐的<b>微信</b>扫码登录：申请二维码。
     *
     * <p>单独一条方法而不是给 {@link #createQrCode(MusicPlatform)} 加参数，是因为它与 QQ 扫码
     * 完全不共用步骤（微信开放平台的网页 OAuth vs QQ 的 ptlogin），混在一个方法里很容易在某个分支
     * 上误用另一条链路的会话 —— 那正是账号面板里"微信选项不能误触发 QQ 扫码"的约束。</p>
     *
     * <p>{@code qrContent} 返回的是 {@code data:image/...;base64,...}：微信只给图片、不给可重新
     * 编码的二维码文本，而账号面板的 QQ 分支本来就认识 data URL，正好复用同一条渲染路径。</p>
     */
    public static QrCode createQqWechatQrCode() {
        com.muoniumplayer.core.ncm.qq.QQWechatLogin.Session session =
                com.muoniumplayer.core.ncm.qq.QQWechatLogin.create();
        return new QrCode(session.uuid, session.imageDataUrl);
    }

    /**
     * QQ 微信扫码的一次状态检查。确认后立刻把凭证写入 内置音源层 QQ 会话并落盘。
     *
     * <p>写入用的是 {@code str_musicid} 优先的那个 id（由 {@code QQWechatLogin} 解析），
     * 微信凭证的 {@code musicid} 字段里是占位值。</p>
     */
    public static QrLoginState checkQqWechatQrCode(QrCode qrCode) {
        if (qrCode == null) return QrLoginState.ERROR;
        initializeIfNeeded();
        com.muoniumplayer.core.ncm.qq.QQWechatLogin.Poll poll =
                com.muoniumplayer.core.ncm.qq.QQWechatLogin.poll(qrCode.getKey());
        switch (poll.status) {
            case com.muoniumplayer.core.ncm.qq.QQWechatLogin.STATUS_WAITING:
                return QrLoginState.WAITING;
            case com.muoniumplayer.core.ncm.qq.QQWechatLogin.STATUS_SCANNED:
                return QrLoginState.SCANNED;
            case com.muoniumplayer.core.ncm.qq.QQWechatLogin.STATUS_EXPIRED:
                return QrLoginState.EXPIRED;
            case com.muoniumplayer.core.ncm.qq.QQWechatLogin.STATUS_REFUSED:
                // 用户在手机上点了取消：这是一个明确的终态，按过期处理让面板提示重新获取。
                return QrLoginState.EXPIRED;
            case com.muoniumplayer.core.ncm.qq.QQWechatLogin.STATUS_CONFIRMED:
                break;
            default:
                System.err.println("[Music/QQ-WeChat] 未识别的上游状态码 " + poll.status);
                return QrLoginState.ERROR;
        }

        try {
            com.muoniumplayer.core.ncm.qq.QQWechatLogin.Credential credential =
                    com.muoniumplayer.core.ncm.qq.QQWechatLogin.exchange(poll.code);
            synchronized (NeteaseMusicService.class) {
                SERVICE.getQq().setMusicid(credential.musicId);
                SERVICE.getQq().setMusicKey(credential.musicKey);
                CREDENTIALS.setQq(credential.musicId, credential.musicKey);
                HomeRecommendations.invalidate(MusicPlatform.QQ);
            }
            refreshQQUserInfo();
            return QrLoginState.CONFIRMED;
        } catch (Throwable throwable) {
            System.err.println("[Music/QQ-WeChat] 凭证兑换失败: " + throwable.getMessage());
            return QrLoginState.ERROR;
        }
    }

    public static QrLoginState checkQrCode(MusicPlatform platform, QrCode qrCode) {
        initialize(OptionsUtil.getCookie());
        return checkQrCodeSession(platform, qrCode);
    }

    /**
     * 检查已创建的 QR 会话状态，而不重新初始化
     * 网易云 cookie。每次轮询都重新初始化，会用此前活动账号的 cookie
     * 覆盖临时 QR 登录会话，
     * 导致新扫码的网易云账号无法持久化。
     *
     * <p>QR 会话仅由 {@link #createQrCode(MusicPlatform)} 初始化一次。
     * QQ 调用方保留同一内置音源层状态，刻意不改动。</p>
     */
    public static QrLoginState checkQrCodeSession(MusicPlatform platform, QrCode qrCode) {
        if (platform == null || qrCode == null) {
            return QrLoginState.ERROR;
        }
        if (platform == MusicPlatform.YOUTUBE) {
            return QrLoginState.ERROR;
        }
        if (platform == MusicPlatform.BILIBILI) {
            // BilibiliLogin 在返回 CONFIRMED 之前就把 Cookie 落盘并刷新了资料，
            // 和汽水/酷狗一样不需要这里的 persistLogin 二次写入。
            return BilibiliLogin.checkQrCode(qrCode);
        }
        if (platform == MusicPlatform.QISHUI) {
            QrLoginState state = QishuiMusicService.checkQrCode(qrCode);
            return state;
        }
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.checkQrCode(qrCode);
        if (platform == MusicPlatform.KUGOU) {
            // 酷狗不经内置音源层：上游给的是原始码，这里翻成宿主的状态机。
            switch (KuGouMusicService.checkQr(qrCode.getKey())) {
                case 4:
                    KuGouMusicService.ensureUserPlaylistsAsync(null);
                    return QrLoginState.CONFIRMED;
                case 2:
                    return QrLoginState.SCANNED;
                case 1:
                    return QrLoginState.WAITING;
                case 0:
                    return QrLoginState.EXPIRED;
                default:
                    return QrLoginState.ERROR;
            }
        }
        initializeIfNeeded();
        QrLoginState state = SERVICE.checkQrCode(platform.toMuSource(), qrCode);
        if (state == QrLoginState.CONFIRMED) {
            persistLogin(platform);
        }
        return state;
    }

    public static synchronized void persistLogin(MusicPlatform platform) {
        if (platform == MusicPlatform.YOUTUBE || platform == MusicPlatform.BILIBILI) {
            return;
        }
        if (platform == MusicPlatform.APPLE) {
            return; // Apple 的 cookies 在导入那一刻已由 AppleCookieSupport 原子落盘。
        }
        if (platform == MusicPlatform.QISHUI) {
            return; // QishuiMusicService 在扫码确认时已经原子写入自己的凭据文件。
        }
        if (platform == MusicPlatform.BODIAN) return;
        if (platform == MusicPlatform.KUGOU) {
            // 酷狗的 token 在扫码成功那一刻已由 KuGouDevice 落盘，这里无需二次写入。
            return;
        }
        if (platform == MusicPlatform.QQ) {
            CREDENTIALS.setQq(SERVICE.getQq().getMusicid(), SERVICE.getQq().getMusicKey());
            HomeRecommendations.invalidate(MusicPlatform.QQ);
            // 扫码响应里的续期材料随登录落盘（refresh_key 等）；QQLogin 响应不带这些
            // 字段时落空串，续期链路对空材料有保护（探针已确认刷新端点形状被接受）。
            CREDENTIALS.setQqRefreshMaterial(SERVICE.getQq().consumeLastLoginRefreshKey(),
                    SERVICE.getQq().consumeLastLoginRefreshToken(),
                    SERVICE.getQq().consumeLastLoginOpenid(),
                    SERVICE.getQq().consumeLastLoginUnionid(),
                    SERVICE.getQq().consumeLastLoginType(),
                    SERVICE.getQq().consumeLastLoginExpiredAt());
            refreshQQUserInfo();
        } else {
            String cookie = SERVICE.getNetease().getCookie();
            OptionsUtil.setCookie(nonNull(cookie));
            CREDENTIALS.setNetease(nonNull(cookie));
        }
    }

    public static synchronized void logout(MusicPlatform platform) {
        // 搜索结果缓存跟账号走：任何平台登出都清掉，不能把上个账号搜到的结果再端出来。
        UnifiedMusicSearchService.clearCache();
        if (platform == MusicPlatform.YOUTUBE) {
            // 用户主动退出才清凭据；上游判定过期走的是 markReauthRequired，只打标记。
            YouTubeSessionStore.clear();
            return;
        }
        if (platform == MusicPlatform.BILIBILI) {
            // 必须挡在 initialize 之前返回：下面的 else 分支会清网易云 cookie，
            // B 站掉进去就会把网易云账号一起注销。
            BilibiliMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.QISHUI) {
            QishuiMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.BODIAN) {
            BodianMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.KUGOU) {
            // 必须挡在 initialize 之前返回：下面的 else 分支会清网易云 cookie，
            // 酷狗掉进去就会把网易云一起注销。
            KuGouMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.SPOTIFY) {
            // 同理挡在 initialize 之前：Spotify 的凭据文件与网易云 cookie 互不相干。
            com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.APPLE) {
            // 同理挡在 initialize 之前：Apple 的 cookies.txt 与网易云 cookie 互不相干，
            // 掉进下面的 else 会把网易云账号一起注销。
            com.muoniumplayer.core.ncm.apple.AppleMusicService.logout();
            return;
        }
        initialize(OptionsUtil.getCookie());
        if (platform == MusicPlatform.QQ) {
            SERVICE.getQq().clearLogin();
            HomeRecommendations.invalidate(MusicPlatform.QQ);
            CREDENTIALS.clearQq();
            qqUserInfo = null;
            clearQQPlaylistCache();
        } else {
            SERVICE.getNetease().clearLogin();
            CREDENTIALS.clearNetease();
            OptionsUtil.setCookie("");
            CloudMusic.profile = null;
            CloudMusic.playLists = null;
            CloudMusic.likeList = null;
            if (CloudMusic.COOKIE_FILE.exists() && !CloudMusic.COOKIE_FILE.delete()) {
                System.err.println("[Music/Netease] Could not delete legacy NCM cookie file.");
            }
        }
    }

    public static boolean isLoggedIn(MusicPlatform platform) {
        if (platform == MusicPlatform.YOUTUBE) return YouTubeSessionStore.isLoggedIn();
        if (platform == MusicPlatform.BILIBILI) return BilibiliMusicService.isLoggedIn();
        if (platform == MusicPlatform.QISHUI) return QishuiMusicService.isLoggedIn();
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.isLoggedIn();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.isLoggedIn();
        // 必须挡在 initializeIfNeeded 之前：Spotify 的登录态与网易云 cookie 无关，
        // 掉进下面的 内置音源层 分支会为了查登录态去初始化一整套网易云会话。
        if (platform == MusicPlatform.SPOTIFY) {
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.isLoggedIn();
        }
        if (platform == MusicPlatform.APPLE) {
            return com.muoniumplayer.core.ncm.apple.AppleMusicService.isLoggedIn();
        }
        // 本地文件没有账号态；挡在这里避免为它初始化网易云会话。
        if (platform == MusicPlatform.LOCAL) {
            return false;
        }
        initializeIfNeeded();
        if (platform == MusicPlatform.QQ) {
            return SERVICE.getQq().getLoggedIn();
        }
        return !isBlank(SERVICE.getNetease().getCookie()) || !isBlank(OptionsUtil.getCookie());
    }

    public static String getAccountName(MusicPlatform platform) {
        if (platform == MusicPlatform.YOUTUBE) {
            // 匿名能搜能播，所以「未登录」不是错误状态，只是能力受限：歌词与私人歌单要登录。
            if (!YouTubeSessionStore.isLoggedIn()) return "无需登录（匿名）";
            String name = YouTubeSessionStore.snapshot().accountName;
            return name.isEmpty() ? "YouTube 账号" : name;
        }
        if (platform == MusicPlatform.BILIBILI) return BilibiliMusicService.getAccountName();
        if (platform == MusicPlatform.QISHUI) return QishuiMusicService.getAccountName();
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.getAccountName();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.getAccountName();
        if (platform == MusicPlatform.SPOTIFY) {
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.getAccountName();
        }
        if (platform == MusicPlatform.APPLE) {
            return com.muoniumplayer.core.ncm.apple.AppleMusicService.getAccountName();
        }
        if (platform == MusicPlatform.QQ) {
            QQUserInfo info = qqUserInfo;
            if (info != null && !isBlank(info.getNickname())) return info.getNickname();
            return isLoggedIn(platform) ? "QQ 音乐账号" : "未登录";
        }
        return CloudMusic.profile == null ? (isLoggedIn(platform) ? "网易云账号" : "未登录") : CloudMusic.profile.getName();
    }

    public static String getQQAvatarUrl() {
        QQUserInfo info = qqUserInfo;
        return info == null ? "" : nonNull(info.getAvatarUrl());
    }

    /** 网易云头像的取图参数。原来写死 32y32，全屏歌词里的头像比那大得多，32 px 放大后是一团糊。 */
    private static final String NETEASE_AVATAR_PARAM = "?param=128y128";

    /**
     * 当前登录账号头像的远端地址；未登录或账号没有头像时返回空串。
     *
     * <p>提到这里是因为需要它的地方不止一处（侧边栏的账号行、群唱样式的右侧头像），
     * 而两处必须请出<b>同一个</b>地址：贴图位置是按账号定的，两处若请求不同尺寸就会互相覆盖。</p>
     */
    public static String getAccountAvatarUrl(MusicPlatform platform) {
        if (platform == MusicPlatform.YOUTUBE) return YouTubeSessionStore.snapshot().avatarUrl;
        if (platform == MusicPlatform.BILIBILI) return BilibiliMusicService.getAvatarUrl();
        if (platform == MusicPlatform.QISHUI) return QishuiMusicService.getAvatarUrl();
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.getAvatarUrl();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.getAvatarUrl();
        if (platform == MusicPlatform.SPOTIFY) {
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.getAvatarUrl();
        }
        if (platform == MusicPlatform.APPLE) {
            // Apple 不提供账号头像；空串让 UI 落到字母头像兜底。
            return "";
        }
        if (platform == MusicPlatform.QQ) return getQQAvatarUrl();
        if (CloudMusic.profile == null) return "";
        String url = nonNull(CloudMusic.profile.getAvatarUrl());
        return url.isEmpty() ? "" : url + NETEASE_AVATAR_PARAM;
    }

    /** 同 {@link #getAccountAvatarUrl(MusicPlatform)}，取当前平台。 */
    public static String getAccountAvatarUrl() {
        return getAccountAvatarUrl(getCurrentPlatform());
    }

    /**
     * 当前登录账号头像的贴图位置；没有头像可下时返回 {@code null}。
     *
     * <p>返回非 {@code null} 只表示「这个账号有头像、该往这个位置放」，<b>不表示贴图已经就绪</b>。
     * 就绪判断交给 {@link com.muoniumplayer.core.rendering.texture.AccountAvatar}。</p>
     */
    public static Location getAccountAvatarLocation(MusicPlatform platform) {
        if (platform == MusicPlatform.YOUTUBE) return null;
        if (platform == MusicPlatform.APPLE) return null; // 无头像可下，走字母头像兜底。
        if (platform == MusicPlatform.SPOTIFY) {
            // Spotify 头像走 AccountAvatar 的远端下载路径，与 B 站 / 汽水同一形态。
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.getAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/spotify_avatar.png");
        }
        if (platform == MusicPlatform.BILIBILI) {
            return BilibiliMusicService.getAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/bilibili_avatar.png");
        }
        if (platform == MusicPlatform.QISHUI) {
            String url = QishuiMusicService.getAvatarUrl();
            return QishuiMusicService.avatarLocation(QishuiMusicService.getAccountId(), url);
        }
        if (platform == MusicPlatform.BODIAN) {
            return BodianMusicService.getAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/bodian_avatar.png");
        }
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.getAvatarLocation();
        if (platform == MusicPlatform.QQ) {
            return getQQAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/qq_avatar.png");
        }
        return CloudMusic.profile == null ? null : CloudMusic.profile.getAvatarLocation();
    }

    /** 同 {@link #getAccountAvatarLocation(MusicPlatform)}，取当前平台。 */
    public static Location getAccountAvatarLocation() {
        return getAccountAvatarLocation(getCurrentPlatform());
    }

    public static void refreshQQUserInfo() {
        if (!SERVICE.getQq().getLoggedIn()) {
            qqUserInfo = null;
            return;
        }
        try {
            qqUserInfo = SERVICE.getQq().getUserInfo();
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] QQ user info failed: " + throwable.getMessage());
        }
    }

    private static void refreshQQAccountDataAsyncSafe(Runnable callback, boolean force) {
        initializeIfNeeded();
        if (!SERVICE.getQq().getLoggedIn()) {
            qqUserInfo = null;
            clearQQPlaylistCache();
            if (callback != null) callback.run();
            return;
        }

        long now = System.currentTimeMillis();
        synchronized (QQ_PLAYLIST_LOCK) {
            if (qqUserPlaylistsLoading) return;
            if (!force && qqUserPlaylistsLoaded) {
                if (callback != null) callback.run();
                return;
            }
            if (!force && now - qqUserPlaylistsLastAttempt < QQ_PLAYLIST_RETRY_DELAY_MS) return;
            qqUserPlaylistsLoading = true;
            qqUserPlaylistsLastAttempt = now;
        }

        Thread thread = new Thread(() -> {
            try {
                refreshQQUserInfo();
                refreshQQUserPlaylists(force);
            } finally {
                synchronized (QQ_PLAYLIST_LOCK) {
                    qqUserPlaylistsLoading = false;
                }
                if (callback != null) {
                    try {
                        callback.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "内置音源层 QQ Account");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * QQ 凭证静默续期（到期前 3 天窗口内触发一次）。续期材料（refresh_key 等）存
     * {@link MuCredentialStore}；QQ 扫码通道此前拿不到这套材料，探针确认能刷才生效，
     * 拿不到时本方法静默退出、维持重扫语义。失败只记日志：续期不是播放的前置条件。
     */
    private static volatile boolean qqCredentialRefreshAttempted;

    private static void refreshQQCredentialSilentlyIfDue() {
        if (qqCredentialRefreshAttempted) return;
        long expiredAt = CREDENTIALS.getQqExpiredAt();
        if (expiredAt <= 0L) {
            // 旧档案没有到期时间戳：探针形态——没材料就退，不打无效请求。
            if (CREDENTIALS.getQqRefreshKey().isEmpty() && CREDENTIALS.getQqRefreshToken().isEmpty()) {
                return;
            }
        }
        long now = System.currentTimeMillis();
        // 3 天内到期（或已过期）才刷；远未到期不动。
        if (expiredAt > 0L && expiredAt - now > 3L * 24 * 3600 * 1000L) return;
        qqCredentialRefreshAttempted = true;
        Thread thread = new Thread(() -> {
            try {
                MuQQApi.RefreshResult result = SERVICE.getQq().refreshCredential(
                        CREDENTIALS.getQqMusicId(), CREDENTIALS.getQqMusicKey(),
                        CREDENTIALS.getQqRefreshKey(), CREDENTIALS.getQqRefreshToken(),
                        CREDENTIALS.getQqOpenid(), CREDENTIALS.getQqUnionid(),
                        CREDENTIALS.getQqLoginType(), CREDENTIALS.getQqExpiredAt());
                if (!result.ok) {
                    System.out.println("[Music/QQ] 凭证静默续期未成（维持重扫语义）: " + result.reason);
                    return;
                }
                synchronized (NeteaseMusicService.class) {
                    SERVICE.getQq().setMusicid(result.musicid);
                    SERVICE.getQq().setMusicKey(result.musicKey);
                    CREDENTIALS.setQq(result.musicid, result.musicKey);
                    CREDENTIALS.setQqRefreshMaterial(result.refreshKey, result.refreshToken,
                            result.openid, result.unionid, CREDENTIALS.getQqLoginType(),
                            result.expiredAt);
                }
                System.out.println("[Music/QQ] 凭证静默续期成功");
            } catch (Throwable t) {
                System.err.println("[Music/QQ] 凭证静默续期异常: " + t.getMessage());
            }
        }, "内置音源层 QQ Credential Refresh");
        thread.setDaemon(true);
        thread.start();
    }

    private static void refreshQQUserPlaylists(boolean force) {
        if (!SERVICE.getQq().getLoggedIn()) {
            clearQQPlaylistCache();
            return;
        }
        if (!force && qqUserPlaylistsLoaded) return;

        try {
            List<PlayList> loaded = requestQQUserPlaylists();
            loaded.add(createQQPlaylist("qq-cloud", "QQ 音乐云盘", "", 0,
                    "显示已匹配到 QQ 曲库的云盘歌曲", true));
            qqUserPlaylists = Collections.unmodifiableList(new ArrayList<>(loaded));
            qqUserPlaylistsLoaded = true;
            System.out.println("[Music/Netease] Loaded " + loaded.size() + " QQ account playlists.");
        } catch (Throwable throwable) {
            qqUserPlaylistsLoaded = false;
            System.err.println("[Music/Netease] QQ account playlists failed: " + throwable.getMessage());
        }
    }

    private static List<PlayList> requestQQUserPlaylists() {
        String musicId = nonNull(SERVICE.getQq().getMusicid()).trim();
        String musicKey = nonNull(SERVICE.getQq().getMusicKey()).trim();
        if (isBlank(musicId) || isBlank(musicKey)) return Collections.emptyList();

        LinkedHashMap<String, PlayList> merged = new LinkedHashMap<>();
        int successfulRequests = 0;
        Map<String, String> common = qqCommonQuery();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Referer", "https://y.qq.com/");
        headers.put("Origin", "https://y.qq.com");
        Map<String, String> cookies = qqCredentialCookies(musicId, musicKey);

        try {
            Map<String, String> query = new LinkedHashMap<>(common);
            query.put("hostuin", musicId);
            query.put("sin", "0");
            query.put("size", "100");
            JsonObject response = qqGetJson(
                    "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss", query, headers, cookies);
            appendQQAccountPlaylists(merged, response, false,
                    "disslist", "list", "playlist", "v_playlist");
            successfulRequests++;
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] QQ created playlists failed: " + throwable.getMessage());
        }

        try {
            Map<String, String> query = new LinkedHashMap<>(common);
            query.put("ct", "20");
            query.put("cv", "4747474");
            query.put("cid", "205360956");
            query.put("userid", musicId);
            query.put("reqtype", "3");
            query.put("sin", "0");
            query.put("ein", "99");
            JsonObject response = qqGetJson(
                    "https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg", query, headers, cookies);
            appendQQAccountPlaylists(merged, response, true,
                    "cdlist", "disslist", "list", "playlist");
            successfulRequests++;
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] QQ collected playlists failed: " + throwable.getMessage());
        }

        if (successfulRequests == 0) {
            throw new IllegalStateException("all QQ account playlist endpoints failed");
        }
        return new ArrayList<>(merged.values());
    }

    private static Map<String, String> qqCommonQuery() {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("format", "json");
        query.put("inCharset", "utf8");
        query.put("outCharset", "utf-8");
        query.put("platform", "yqq.json");
        query.put("needNewCode", "0");
        return query;
    }

    private static Map<String, String> qqCredentialCookies(String musicId, String musicKey) {
        Map<String, String> cookies = new LinkedHashMap<>();
        cookies.put("uin", musicId);
        cookies.put("qqmusic_uin", musicId);
        cookies.put("qm_keyst", musicKey);
        cookies.put("qqmusic_key", musicKey);
        return cookies;
    }

    private static JsonObject qqGetJson(String url, Map<String, String> query,
                                        Map<String, String> headers, Map<String, String> cookies) {
        MuHttp.Response response = QQ_HTTP.get(url, query, headers, cookies);
        if (response == null || response.getStatus() < 200 || response.getStatus() >= 300) {
            throw new IllegalStateException("HTTP " + (response == null ? "null" : response.getStatus()));
        }

        String body = nonNull(response.getBody()).trim();
        int start = body.indexOf('{');
        int end = body.lastIndexOf('}');
        if (start > 0 && end > start) body = body.substring(start, end + 1);
        JsonElement parsed = new JsonParser().parse(body);
        if (parsed == null || !parsed.isJsonObject()) {
            throw new IllegalStateException("QQ response is not a JSON object");
        }
        JsonObject object = parsed.getAsJsonObject();
        JsonElement code = object.get("code");
        if (code != null && !code.isJsonNull() && code.getAsInt() != 0) {
            throw new IllegalStateException("QQ API code=" + code.getAsInt());
        }
        return object;
    }

    private static void appendQQAccountPlaylists(Map<String, PlayList> destination, JsonObject root,
                                                  boolean subscribed, String... arrayNames) {
        JsonArray array = findArray(root, arrayNames);
        if (array == null) return;
        for (JsonElement element : array) {
            if (element == null || !element.isJsonObject()) continue;
            try {
                JsonObject object = element.getAsJsonObject();
                String id = firstString(object, "dissid", "tid", "id", "dirid");
                String name = firstString(object, "diss_name", "dissname", "name", "title", "dirname");
                if (isBlank(id) || isBlank(name)) continue;
                String cover = firstString(object, "logo", "logoUrl", "picurl", "coverUrl", "cover");
                int count = firstInt(object, "song_cnt", "songnum", "song_count", "trackCount");
                String description = firstString(object, "desc", "description", "dissdesc");
                destination.putIfAbsent(id,
                        createQQPlaylist(id, name, cover, count, description, subscribed));
            } catch (Throwable ignored) {
                // 一个畸形条目绝不能中止其余账号歌单。
            }
        }
    }

    private static JsonArray findArray(JsonObject root, String... names) {
        return findArray(root, 0, names);
    }

    /**
     * QQ 的旧接口会把同一份结果包在 data、req_0、body 或若干未知包装对象中。
     * 不要只依赖某一层固定结构，否则接口字段轻微变化时“我的歌单”会变成空列表。
     * JSON 树没有循环引用，因此做一个有深度上限的递归搜索即可避免异常响应拖垮 UI。
     */
    private static JsonArray findArray(JsonObject root, int depth, String... names) {
        if (root == null || depth > 6) return null;

        for (String name : names) {
            JsonElement direct = root.get(name);
            if (direct != null && direct.isJsonArray()) return direct.getAsJsonArray();
        }

        for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
            JsonElement value = entry.getValue();
            if (value == null || !value.isJsonObject()) continue;
            JsonArray nested = findArray(value.getAsJsonObject(), depth + 1, names);
            if (nested != null) return nested;
        }
        return null;
    }
    private static String firstString(JsonObject object, String... names) {
        for (String name : names) {
            JsonElement value = object.get(name);
            if (value == null || value.isJsonNull()) continue;
            if (value.isJsonPrimitive()) {
                String text = value.getAsString();
                if (!isBlank(text)) return text.trim();
            } else if (value.isJsonObject()) {
                String nested = firstString(value.getAsJsonObject(), "url", "medium_url", "small_url");
                if (!isBlank(nested)) return nested;
            }
        }
        return "";
    }

    private static int firstInt(JsonObject object, String... names) {
        for (String name : names) {
            JsonElement value = object.get(name);
            if (value == null || value.isJsonNull()) continue;
            try {
                return Math.max(0, value.getAsInt());
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    private static List<PlayList> adaptQQPlaylists(List<MusicPlaylist> playlists, boolean subscribed) {
        LinkedHashMap<String, PlayList> unique = new LinkedHashMap<>();
        if (playlists == null) return new ArrayList<>();
        for (MusicPlaylist playlist : playlists) {
            if (playlist == null || isBlank(playlist.getId()) || isBlank(playlist.getName())) continue;
            unique.putIfAbsent(playlist.getId(), createQQPlaylist(playlist.getId(), playlist.getName(),
                    playlist.getCoverUrl(), playlist.getTrackCount(), playlist.getDescription(), subscribed));
        }
        return new ArrayList<>(unique.values());
    }

    private static PlayList createQQPlaylist(String sourceId, String name, String cover, int count,
                                              String description, boolean subscribed) {
        String cleanId = nonNull(sourceId).trim();
        PlayList playlist = new PlayList(stablePlaylistId(cleanId), nonNull(name), nonNull(cover),
                Math.max(0, count), 0L, null, nonNull(description), 0L);
        playlist.setSubscribed(subscribed);
        playlist.setPlatform(MusicPlatform.QQ);
        playlist.setPlatformPlaylistId(cleanId);
        return playlist;
    }

    private static long stablePlaylistId(String sourceId) {
        try {
            return Long.parseLong(sourceId);
        } catch (NumberFormatException ignored) {
            byte[] bytes = ("QQ:playlist:" + nonNull(sourceId)).getBytes(StandardCharsets.UTF_8);
            long hash = 0xcbf29ce484222325L;
            for (byte value : bytes) {
                hash ^= value & 0xffL;
                hash *= 0x100000001b3L;
            }
            return hash & Long.MAX_VALUE;
        }
    }

    private static void clearQQPlaylistCache() {
        qqUserPlaylists = Collections.emptyList();
        qqUserPlaylistsLoaded = false;
        qqUserPlaylistsLoading = false;
        qqUserPlaylistsLastAttempt = 0L;
        // 搜索结果缓存也跟账号走：换号/登出后不能把上个账号搜到的结果再端出来。
        UnifiedMusicSearchService.clearCache();
    }
    private static void ensureCurrentPlatformLoaded() {
        if (currentPlatformLoaded) return;
        synchronized (NeteaseMusicService.class) {
            if (currentPlatformLoaded) return;
            currentPlatform = NCMPlayerConfig.getMusicSourcePlatform();
            if (GdStudioSourceSettings.isEnabled()) {
                currentPlatform = MusicPlatform.GD;
            }
            currentPlatformLoaded = true;
        }
    }

    private static void initializeIfNeeded() {
        if (!initialized) initialize(OptionsUtil.getCookie());
    }

    private static List<Music> adaptTracks(List<Track> tracks) {
        List<Music> result = new ArrayList<>();
        if (tracks == null) return result;
        for (Track track : tracks) {
            if (track != null) result.add(Music.fromMuSourceTrack(track));
        }
        return result;
    }

    private static AudioQuality mapQuality(Quality quality) {
        if (quality == Quality.LOSSLESS || quality == Quality.HIRES
                || quality == Quality.JYEFFECT || quality == Quality.JYMASTER) {
            return AudioQuality.LOSSLESS;
        }
        if (quality == Quality.HIGHER || quality == Quality.EXHIGH || quality == Quality.SKY) {
            return AudioQuality.HIGH;
        }
        return AudioQuality.STANDARD;
    }

    private static String inferFormat(String url) {
        String clean = url == null ? "" : url.toLowerCase();
        int query = clean.indexOf('?');
        if (query >= 0) clean = clean.substring(0, query);
        int dot = clean.lastIndexOf('.');
        return dot >= 0 && dot < clean.length() - 1 ? clean.substring(dot + 1) : "mp3";
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}

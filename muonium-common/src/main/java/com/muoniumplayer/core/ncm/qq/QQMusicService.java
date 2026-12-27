package com.muoniumplayer.core.ncm.qq;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import com.muoniumplayer.core.music.source.MuCredentialStore;
import com.muoniumplayer.core.music.source.MuHttp;
import com.muoniumplayer.core.music.source.MusicPlaylist;
import com.muoniumplayer.core.music.source.QrCode;
import com.muoniumplayer.core.music.source.QrLoginState;
import com.muoniumplayer.core.music.source.Track;
import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.HomeRecommendations;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.AccountPlaylists;
import com.muoniumplayer.core.ncm.music.library.PlaylistRefreshResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** QQ 音乐的曲库、扫码与账号缓存。与跨平台入口共用同一份 API 会话和凭据存储。 */
public final class QQMusicService {
    private final MuQQApi api;
    private final QQFavorites favorites;
    private final MuCredentialStore credentials;
    private final Runnable initialize;
    private final MuHttp http = new MuHttp();
    private final Object lock;
    private final AccountPlaylists playlists = new AccountPlaylists(com.muoniumplayer.core.ncm.music.MusicPlatform.QQ, "QQ音乐", "Mu QQ Refresh");
    private volatile long generation;
    private volatile QQUserInfo qqUserInfo;
    private boolean qqCredentialRefreshAttempted;

    public QQMusicService(MuQQApi api, MuCredentialStore credentials, Runnable initialize) {
        this.api = api;
        favorites = new QQFavorites(api::readLikes);
        this.lock = credentials;
        this.credentials = credentials;
        this.initialize = initialize;
    }

    public void restore() {
        synchronized (lock) {
            api.setMusicid(nonNull(credentials.getQqMusicId()));
            api.setMusicKey(nonNull(credentials.getQqMusicKey()));
            invalidateAccount();
        }
    }

    public void warmAccount() {
        if (api.getLoggedIn()) {
            ensureQQUserPlaylistsAsync(null);
            refreshQQCredentialSilentlyIfDue();
        }
    }

    public void persistLogin() {
        synchronized (lock) {
            invalidateAccount();
            credentials.setQq(api.getMusicid(), api.getMusicKey());
            HomeRecommendations.invalidate(MusicPlatform.QQ);
            // 扫码响应里的续期材料随登录落盘（refresh_key 等）；QQLogin 响应不带这些
            // 字段时落空串，续期链路对空材料有保护（探针已确认刷新端点形状被接受）。
            credentials.setQqRefreshMaterial(api.consumeLastLoginRefreshKey(),
                    api.consumeLastLoginRefreshToken(),
                    api.consumeLastLoginOpenid(),
                    api.consumeLastLoginUnionid(),
                    api.consumeLastLoginType(),
                    api.consumeLastLoginExpiredAt());
        }
        refreshQQUserInfo();
    }

    public void logout() {
        synchronized (lock) {
            invalidateAccount();
            api.clearLogin();
            credentials.clearQq();
        }
        HomeRecommendations.invalidate(MusicPlatform.QQ);
    }

    /** 只在 lock 内换代。旧线程不能发布资料、覆盖新凭据或清除新请求的 loading。 */
    private void invalidateAccount() {
        favorites.reset();
        generation++;
        qqUserInfo = null;
        qqCredentialRefreshAttempted = false;
        playlists.clear();
        UnifiedMusicSearchService.clearCache();
    }

    long currentGeneration() {
        return generation;
    }

    /** 仅接受当前账号的返回值。资料和歌单可以独立失败。 */
    void publishProfile(long request, QQUserInfo info) {
        synchronized (lock) {
            if (generation == request && api.getLoggedIn()) qqUserInfo = info;
        }
    }

    public String accountName() {
        QQUserInfo info = qqUserInfo;
        if (info != null && !isBlank(info.getNickname())) return info.getNickname();
        return api.getLoggedIn() ? "QQ 音乐账号" : "未登录";
    }

    public String getQQAvatarUrl() {
        QQUserInfo info = qqUserInfo;
        return info == null ? "" : nonNull(info.getAvatarUrl());
    }

    /**
     * QQ 音乐的<b>微信</b>扫码登录：申请二维码。
     *
     * <p>单独一条方法而不是给 跨平台扫码入口 加参数，是因为它与 QQ 扫码
     * 完全不共用步骤（微信开放平台的网页 OAuth vs QQ 的 ptlogin），混在一个方法里很容易在某个分支
     * 上误用另一条链路的会话 —— 那正是账号面板里"微信选项不能误触发 QQ 扫码"的约束。</p>
     *
     * <p>{@code qrContent} 返回的是 {@code data:image/...;base64,...}：微信只给图片、不给可重新
     * 编码的二维码文本，而账号面板的 QQ 分支本来就认识 data URL，正好复用同一条渲染路径。</p>
     */
    public QrCode createQqWechatQrCode() {
        QQWechatLogin.Session session =
                QQWechatLogin.create();
        return new QrCode(session.uuid, session.imageDataUrl);
    }

    /**
     * QQ 微信扫码的一次状态检查。确认后立刻把凭证写入 内置音源层 QQ 会话并落盘。
     *
     * <p>写入用的是 {@code str_musicid} 优先的那个 id（由 {@code QQWechatLogin} 解析），
     * 微信凭证的 {@code musicid} 字段里是占位值。</p>
     */
    public QrLoginState checkQqWechatQrCode(QrCode qrCode) {
        if (qrCode == null) return QrLoginState.ERROR;
        initialize.run();
        long request = generation;
        QQWechatLogin.Poll poll =
                QQWechatLogin.poll(qrCode.getKey());
        switch (poll.status) {
            case QQWechatLogin.STATUS_WAITING:
                return QrLoginState.WAITING;
            case QQWechatLogin.STATUS_SCANNED:
                return QrLoginState.SCANNED;
            case QQWechatLogin.STATUS_EXPIRED:
                return QrLoginState.EXPIRED;
            case QQWechatLogin.STATUS_REFUSED:
                // 用户在手机上点了取消：这是一个明确的终态，按过期处理让面板提示重新获取。
                return QrLoginState.EXPIRED;
            case QQWechatLogin.STATUS_CONFIRMED:
                break;
            default:
                System.err.println("[Music/QQ-WeChat] 未识别的上游状态码 " + poll.status);
                return QrLoginState.ERROR;
        }

        try {
            QQWechatLogin.Credential credential =
                    QQWechatLogin.exchange(poll.code);
            synchronized (lock) {
                if (request != generation) return QrLoginState.EXPIRED;
                invalidateAccount();
                api.setMusicid(credential.musicId);
                api.setMusicKey(credential.musicKey);
                credentials.setQq(credential.musicId, credential.musicKey);
                HomeRecommendations.invalidate(MusicPlatform.QQ);
            }
            refreshQQUserInfo();
            return QrLoginState.CONFIRMED;
        } catch (Throwable throwable) {
            System.err.println("[Music/QQ-WeChat] 凭证兑换失败: " + throwable.getMessage());
            return QrLoginState.ERROR;
        }
    }

    public List<Music> getQQTopTracks(int limit) {
        initialize.run();
        try {
            return adaptTracks(api.getToplist(26, Math.max(1, limit)));
        } catch (Throwable first) {
            try {
                return adaptTracks(api.getToplist(4, Math.max(1, limit)));
            } catch (Throwable second) {
                System.err.println("[Music/QQ] toplist failed: " + second.getMessage());
                return Collections.emptyList();
            }
        }
    }

    /** QQ 发现页推荐歌单。失败时返回空列表，由主页决定是否回退到排行榜。 */
    public List<PlayList> getQQRecommendPlaylists(int limit) {
        initialize.run();
        try {
            List<MusicPlaylist> playlists = api.getRecommendPlaylists(Math.max(1, limit));
            return adaptQQPlaylists(playlists, false);
        } catch (Throwable throwable) {
            System.err.println("[Music/QQ] recommendations failed: " + throwable.getMessage());
            return Collections.emptyList();
        }
    }

    public List<Music> getQQGuessYouLike() {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 猜你喜欢需要先登录");
        return adaptTracks(api.getGuessYouLike());
    }

    public List<Music> getQQDailySongs() {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 每日歌曲需要先登录");
        return adaptTracks(api.getDailySongs());
    }

    public List<Music> getQQPersonalFm(int page) {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 私人 FM 需要先登录");
        return adaptTracks(api.getPersonalFm(page));
    }

    public List<QQRadioGroup> getQQRadioGroups() {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 电台需要先登录");
        return api.getRadioGroups();
    }

    public List<QQRadioGroup.Radio> getQQRecommendedRadioModes() {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 电台推荐需要先登录");
        return api.getRecommendedRadioModes();
    }

    public List<Music> getQQRadioTracks(int radioId) {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 电台需要先登录");
        return adaptTracks(api.getRadioTracks(radioId));
    }

    public List<Music> getQQRecommendedRadioTracks(int radioId) {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 电台推荐需要先登录");
        return adaptTracks(api.getRecommendedRadioTracks(radioId));
    }

    public List<Music> getQQCloudTracks(int limit) {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 音乐云盘需要先登录");
        return adaptTracks(api.getCloudSongs(limit));
    }

    public List<Music> getQQAutoplayTracks(List<Long> seedIds) {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 自动接歌需要先登录");
        return adaptTracks(api.getAutoplayTracks(seedIds));
    }

    public List<Music> getQQSimilarAutoplayTracks(long seedId) {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 相似接歌需要先登录");
        return adaptTracks(api.getSimilarAutoplayTracks(seedId));
    }

    public long createQQPlaylist(String name) {
        initialize.run();
        if (!api.getLoggedIn()) throw new IllegalStateException("QQ 歌单管理需要先登录");
        return api.createPlaylist(name);
    }

    public boolean renameQQPlaylist(String playlistId, String name) {
        initialize.run();
        long tid = parseQQPlaylistId(playlistId);
        return api.getLoggedIn() && api.renamePlaylist(tid, name);
    }

    public boolean deleteQQPlaylist(String playlistId) {
        initialize.run();
        long tid = parseQQPlaylistId(playlistId);
        return api.getLoggedIn() && api.deletePlaylist(tid);
    }

    public boolean updateQQPlaylistTrack(String playlistId, Music music, boolean add) {
        initialize.run();
        if (!api.getLoggedIn() || music == null || !music.isQQ()) return false;
        long songId = parseQQSongId(music);
        return api.updatePlaylistTrack(parseQQPlaylistId(playlistId), songId, add);
    }

    public boolean isQQLiked(Music music) {
        return music != null && api.getLoggedIn() && favorites.contains(music.getSourceMid());
    }

    public boolean setQQLike(Music music, boolean liked) {
        var owner = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.capture(MusicPlatform.QQ);
        initialize.run();
        if (!api.getLoggedIn() || music == null || !music.isQQ()) return false;
        long songId = parseQQSongId(music);
        if (owner.invalidated() || !api.setLike(songId, music.getSourceMid(), liked)) return false;
        favorites.change(owner, music.getSourceMid(), liked);
        return !owner.invalidated();
    }

    private long parseQQSongId(Music music) {
        try {
            long id = Long.parseLong(music.getSourceId());
            if (id > 0L) return id;
        } catch (NumberFormatException ignored) {
        }
        throw new IllegalArgumentException("QQ 曲目缺少有效的原始歌曲 ID");
    }

    private long parseQQPlaylistId(String playlistId) {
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
    public List<Music> getQQTopTracks(int topId, int limit) {
        initialize.run();
        try {
            return adaptTracks(api.getToplist(topId, Math.max(1, limit)));
        } catch (Throwable throwable) {
            System.err.println("[Music/QQ] toplist " + topId + " failed: " + throwable.getMessage());
            return Collections.emptyList();
        }
    }

    public List<Music> searchQQTracks(String keyword, int page, int limit) {
        return searchQQTracksPage(keyword, page, limit).items;
    }

    /** 单曲搜索，连同上游给的总数。总数缺失时 {@code total} 等于本页条数。 */
    public MuQQApi.SearchPage<Music> searchQQTracksPage(
            String keyword, int page, int limit) {
        initialize.run();
        try {
            MuQQApi.SearchPage<com.muoniumplayer.core.music.source.Track> found =
                    api.searchPage(keyword, Math.max(1, page), Math.max(1, Math.min(50, limit)));
            return new MuQQApi.SearchPage<Music>(adaptTracks(found.items), found.total);
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] song search failed: " + failure.getMessage());
            return new MuQQApi.SearchPage<Music>(Collections.<Music>emptyList(), 0);
        }
    }

    public MuQQApi.SearchCatalogPage searchQQAlbums(
            String keyword, int page, int limit) {
        initialize.run();
        try {
            return api.searchAlbums(keyword, page, limit);
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] album search failed: " + failure.getMessage());
            return new MuQQApi.SearchCatalogPage(
                    Collections.emptyList(), 0);
        }
    }

    public MuQQApi.SearchCatalogPage searchQQPlaylists(
            String keyword, int page, int limit) {
        initialize.run();
        try {
            return api.searchPlaylists(keyword, page, limit);
        } catch (Throwable failure) {
            System.err.println("[Music/QQ] playlist search failed: " + failure.getMessage());
            return new MuQQApi.SearchCatalogPage(
                    Collections.emptyList(), 0);
        }
    }

    /** Search QQ singer entities through the authenticated QQ client wrapper. */
    public List<ArtistCatalogService.ArtistRef> searchQQArtists(String keyword, int offset, int limit) {
        initialize.run();
        int pageSize = Math.max(1, Math.min(30, limit));
        try {
            List<MuQQApi.ArtistSearchItem> found =
                    api.searchArtists(keyword, offset / pageSize + 1, pageSize);
            List<ArtistCatalogService.ArtistRef> result = new ArrayList<>(found.size());
            for (MuQQApi.ArtistSearchItem item : found) {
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

    public ArtistCatalogService.ArtistPage loadQQArtist(ArtistCatalogService.ArtistRef ref,
                                                                 int offset, int limit) {
        if (ref == null) return null;
        initialize.run();
        try {
            MuQQApi.ArtistPage page =
                    api.artistPage(ref.id, offset, limit, 100);
            List<Music> tracks = adaptTracks(page.songs);
            List<ArtistCatalogService.ArtistAlbum> albums = new ArrayList<>(page.albums.size());
            for (MuQQApi.ArtistAlbum album : page.albums) {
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

    public List<Music> loadQQAlbum(String albumMid, int limit) {
        initialize.run();
        try {
            return adaptTracks(api.albumTracks(albumMid, 0, Math.max(1, Math.min(999, limit))));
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
    public List<Music> getQQPlaylistTracks(String playlistId, int limit) {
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
                System.err.println("[Music/QQ] 非法的 QQ 榜单标识 " + trimmed);
                return Collections.emptyList();
            }
        }
        initialize.run();
        try {
            return adaptTracks(api.getPlaylistTracks(playlistId.trim(), Math.max(1, limit)));
        } catch (Throwable throwable) {
            System.err.println("[Music/QQ] playlist " + playlistId + " failed: " + throwable.getMessage());
            throw new IllegalStateException("QQ playlist request failed", throwable);
        }
    }

    public List<PlayList> getQQUserPlaylistsSnapshot() {
        return playlists.snapshot();
    }

    /** 由喜欢页的后台加载器调用。201 是账号目录号，详情接口需要对应的 tid。 */
    public PlayList likedQQPlaylist() {
        long request = currentGeneration();
        if (!api.getLoggedIn()) return null;
        JsonObject row = api.likedPlaylistDirectory();
        if (row == null || request != generation || !api.getLoggedIn()) return null;
        return createQQPlaylist(firstString(row, "tid"), "我喜欢的音乐",
                firstString(row, "logo", "picurl", "coverUrl"),
                firstInt(row, "songCnt", "songNum", "song_cnt", "songnum"), "", false);
    }

    /** 仅返回 QQ 明确标记为本人创建、且具有可管理数字 tid 的歌单。 */
    public List<PlayList> getQQWritableUserPlaylistsSnapshot() {
        List<PlayList> writable = new ArrayList<>();
        for (PlayList playlist : playlists.snapshot()) {
            if (playlist == null || playlist.getPlatform() != MusicPlatform.QQ || playlist.isSubscribed()) continue;
            try {
                if (Long.parseLong(playlist.getPlatformPlaylistId()) > 0L) writable.add(playlist);
            } catch (NumberFormatException ignored) {
                // 云盘等虚拟入口不是可写歌单。
            }
        }
        return writable;
    }

    public boolean areQQUserPlaylistsLoaded() {
        return playlists.loaded();
    }

    public boolean areQQUserPlaylistsLoading() {
        return playlists.loading();
    }


    public void ensureQQUserPlaylistsAsync(Runnable callback) {
        refreshAsync(false, callback == null ? null : result -> callback.run());
    }

    public void forceRefreshQQAccountAsync(Consumer<PlaylistRefreshResult> callback) {
        refreshAsync(true, callback);
    }

    private void refreshAsync(boolean force, Consumer<PlaylistRefreshResult> callback) {
        initialize.run();
        if (!api.getLoggedIn()) {
            if (callback != null) callback.accept(PlaylistRefreshResult.failure(0, "未登录QQ音乐账号"));
            return;
        }
        playlists.refresh(force, this::loadAccountPlaylists, callback);
    }

    public void refreshQQAccountData() {
        initialize.run();
        if (api.getLoggedIn()) playlists.reload(this::loadAccountPlaylists);
    }

    private List<PlayList> loadAccountPlaylists() {
        long request = currentGeneration();
        refreshQQUserInfo(request);
        if (request != generation || !api.getLoggedIn()) return List.of();
        List<PlayList> loaded = new ArrayList<>(requestQQUserPlaylists());
        loaded.add(createQQPlaylist("qq-cloud", "QQ 音乐云盘", "", 0,
                "显示已匹配到 QQ 曲库的云盘歌曲", true));
        return loaded;
    }


    private void refreshQQUserInfo() {
        refreshQQUserInfo(generation);
    }

    private void refreshQQUserInfo(long request) {
        if (generation != request || !api.getLoggedIn()) return;
        try {
            publishProfile(request, api.getUserInfo());
        } catch (Exception failure) {
            System.err.println("[Music/QQ] 用户信息刷新失败: " + failure.getMessage());
        }
    }

    /** 仅在启动恢复后的临期窗口内发起。退出或重新扫码后，旧结果失效。 */
    private void refreshQQCredentialSilentlyIfDue() {
        long request = generation;
        if (qqCredentialRefreshAttempted) return;
        long expiredAt = credentials.getQqExpiredAt();
        if (expiredAt <= 0L) {
            // 旧档案没有到期时间戳：探针形态——没材料就退，不打无效请求。
            if (credentials.getQqRefreshKey().isEmpty() && credentials.getQqRefreshToken().isEmpty()) {
                return;
            }
        }
        long now = System.currentTimeMillis();
        // 3 天内到期（或已过期）才刷；远未到期不动。
        if (expiredAt > 0L && expiredAt - now > 3L * 24 * 3600 * 1000L) return;
        qqCredentialRefreshAttempted = true;
        Thread thread = new Thread(() -> {
            try {
                MuQQApi.RefreshResult result = api.refreshCredential(
                        credentials.getQqMusicId(), credentials.getQqMusicKey(),
                        credentials.getQqRefreshKey(), credentials.getQqRefreshToken(),
                        credentials.getQqOpenid(), credentials.getQqUnionid(),
                        credentials.getQqLoginType(), credentials.getQqExpiredAt());
                if (!result.ok) {
                    System.out.println("[Music/QQ] 凭证静默续期未成（维持重扫语义）: " + result.reason);
                    return;
                }
                synchronized (lock) {
                    if (generation != request || !api.getLoggedIn()) return;
                    api.setMusicid(result.musicid);
                    api.setMusicKey(result.musicKey);
                    credentials.setQq(result.musicid, result.musicKey);
                    credentials.setQqRefreshMaterial(result.refreshKey, result.refreshToken,
                            result.openid, result.unionid, credentials.getQqLoginType(),
                            result.expiredAt);
                }
                HomeRecommendations.invalidate(MusicPlatform.QQ);
                UnifiedMusicSearchService.clearCache();
                System.out.println("[Music/QQ] 凭证静默续期成功");
            } catch (Throwable t) {
                System.err.println("[Music/QQ] 凭证静默续期异常: " + t.getMessage());
            }
        }, "内置音源层 QQ Credential Refresh");
        thread.setDaemon(true);
        thread.start();
    }

    private List<PlayList> requestQQUserPlaylists() {
        String musicId = nonNull(api.getMusicid()).trim();
        String musicKey = nonNull(api.getMusicKey()).trim();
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
            System.err.println("[Music/QQ] created playlists failed: " + throwable.getMessage());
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
            System.err.println("[Music/QQ] collected playlists failed: " + throwable.getMessage());
        }

        if (successfulRequests == 0) {
            throw new IllegalStateException("all QQ account playlist endpoints failed");
        }
        return new ArrayList<>(merged.values());
    }

    private Map<String, String> qqCommonQuery() {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("format", "json");
        query.put("inCharset", "utf8");
        query.put("outCharset", "utf-8");
        query.put("platform", "yqq.json");
        query.put("needNewCode", "0");
        return query;
    }

    private Map<String, String> qqCredentialCookies(String musicId, String musicKey) {
        Map<String, String> cookies = new LinkedHashMap<>();
        cookies.put("uin", musicId);
        cookies.put("qqmusic_uin", musicId);
        cookies.put("qm_keyst", musicKey);
        cookies.put("qqmusic_key", musicKey);
        return cookies;
    }

    private JsonObject qqGetJson(String url, Map<String, String> query,
                                        Map<String, String> headers, Map<String, String> cookies) {
        MuHttp.Response response = http.get(url, query, headers, cookies);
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

    void appendQQAccountPlaylists(Map<String, PlayList> destination, JsonObject root,
                                                  boolean subscribed, String... arrayNames) {
        JsonArray array = findArray(root, arrayNames);
        if (array == null) return;
        for (JsonElement element : array) {
            if (element == null || !element.isJsonObject()) continue;
            try {
                JsonObject object = element.getAsJsonObject();
                String id = firstString(object, "dissid", "tid", "id").trim();
                if (Long.parseLong(id) <= 0L) continue;
                String name = firstString(object, "diss_name", "dissname", "name", "title", "dirname");
                if (isBlank(name)) continue;
                if (!subscribed) {
                    int dir = firstInt(object, "dirid", "dirId");
                    if (dir >= 200 || (dir == 0 && "QZone背景音乐".equalsIgnoreCase(name.trim()))) continue;
                }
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

    private JsonArray findArray(JsonObject root, String... names) {
        return findArray(root, 0, names);
    }

    /**
     * QQ 的旧接口会把同一份结果包在 data、req_0、body 或若干未知包装对象中。
     * 不要只依赖某一层固定结构，否则接口字段轻微变化时“我的歌单”会变成空列表。
     * JSON 树没有循环引用，因此做一个有深度上限的递归搜索即可避免异常响应拖垮 UI。
     */
    private JsonArray findArray(JsonObject root, int depth, String... names) {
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
    private String firstString(JsonObject object, String... names) {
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

    private int firstInt(JsonObject object, String... names) {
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

    private List<PlayList> adaptQQPlaylists(List<MusicPlaylist> playlists, boolean subscribed) {
        LinkedHashMap<String, PlayList> unique = new LinkedHashMap<>();
        if (playlists == null) return new ArrayList<>();
        for (MusicPlaylist playlist : playlists) {
            if (playlist == null || isBlank(playlist.getId()) || isBlank(playlist.getName())) continue;
            unique.putIfAbsent(playlist.getId(), createQQPlaylist(playlist.getId(), playlist.getName(),
                    playlist.getCoverUrl(), playlist.getTrackCount(), playlist.getDescription(), subscribed));
        }
        return new ArrayList<>(unique.values());
    }

    private PlayList createQQPlaylist(String sourceId, String name, String cover, int count,
                                              String description, boolean subscribed) {
        String cleanId = nonNull(sourceId).trim();
        PlayList playlist = new PlayList(stablePlaylistId(cleanId), nonNull(name), nonNull(cover),
                Math.max(0, count), 0L, null, nonNull(description), 0L);
        playlist.setSubscribed(subscribed);
        playlist.setPlatform(MusicPlatform.QQ);
        playlist.setPlatformPlaylistId(cleanId);
        return playlist;
    }

    private long stablePlaylistId(String sourceId) {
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

    private static List<Music> adaptTracks(List<Track> tracks) {
        List<Music> result = new ArrayList<>();
        if (tracks == null) return result;
        for (Track track : tracks) {
            if (track != null) result.add(Music.fromMuSourceTrack(track));
        }
        return result;
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}

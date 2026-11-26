package com.muoniumplayer.core.ncm.music.dto;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import lombok.Data;
import com.muoniumplayer.core.ncm.RequestUtil;
import com.muoniumplayer.core.ncm.api.CloudMusicApi;
import com.muoniumplayer.core.ncm.music.BilibiliPlaylistService;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.YouTubeMusicService;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.json.JsonUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 歌单对象
 */
@Data
public class PlayList {

    @SerializedName("id")
    private final long id;

    @SerializedName("name")
    private final String name;

    @SerializedName(value = "coverImgUrl")
    private final String coverUrl;

    @SerializedName("trackCount")
    private final int count;

    @SerializedName(value = "playCount")
    private final long playCount;

    @SerializedName("creator")
    private final User creator;

    @SerializedName("description")
    private final String description;

    @SerializedName("subscribed")
    private boolean subscribed;

    @SerializedName("createTime")
    private final long createTime;

    // 特有字段
    public transient List<Music> musics;
    private transient boolean searchMode = false;
    /**
     * 真正来自搜索框的结果列表。
     *
     * <p>{@code searchMode} 被发现页（热搜/榜单/专辑/最近播放）复用来表示"曲目已经在内存里，不要再去
     * 拉歌单详情"，所以它区分不出"这是搜索结果"。起播行为只对搜索结果特殊处理，因此单独一个标记。</p>
     */
    private transient boolean searchResultList = false;
    /** 搜索结果打开的专辑/歌单详情，用于展示上游副标题而不隐藏详情头部。 */
    private transient boolean searchCollection = false;
    /**
     * 歌单来源。旧网易云对象没有该字段时保持 NETEASE，QQ 歌单则由
     * NeteaseMusicService 在适配时显式写入。
     */
    private transient MusicPlatform platform = MusicPlatform.NETEASE;
    /** QQ 的 dissid/tid 原始字符串，避免把跨平台标识强行压缩成网易云 long id。 */
    private transient String platformPlaylistId;
    /** 酷狗搜索歌手保留的两类计数，避免把专辑数误当歌曲数。 */
    private transient int searchSongCount;
    private transient int searchAlbumCount;
    /** 当为私人 FM session 所拥有的临时队列时返回 true。 */
    private transient boolean personalFm;
    /**
     * 用户在本机自建的歌单，曲目由 {@code LocalPlaylistStore} 直接带在 {@link #musics} 上。
     *
     * <p>它改变的是<b>这一张单子的歌从哪来、加/删歌去哪儿</b>：线上单走上游接口，本地单只动本机
     * JSON。曲目已经在手上这件事由 {@link #musicsQueried}/{@link #musicsLoaded} 表达，
     * 所以 {@code getMusics()}/{@link #loadMusicsWithCallback} 会在它们面前早返回，
     * {@code queryMusics()} 那条按平台分派的链根本不会被调到 —— 这里不需要再加分叉。</p>
     */
    private transient boolean localPlaylist;
    public transient volatile boolean musicsQueried = false, musicsLoaded = false;

    public final Location getCoverLocation() {
        String source = getPlatform().name().toLowerCase(java.util.Locale.ROOT);
        return Location.of("muonium/textures/playlist/" + source + "/" + this.id + "/cover.png");
    }

    public MusicPlatform getPlatform() {
        return platform == null ? MusicPlatform.NETEASE : platform;
    }

    public String getPlatformPlaylistId() {
        if (platformPlaylistId != null && !platformPlaylistId.trim().isEmpty()) {
            return platformPlaylistId;
        }
        return String.valueOf(id);
    }

    public List<Music> getMusics() {
        boolean startQuery = false;
        List<Music> currentMusics;

        synchronized (this) {
            ensureMusicsList();
            currentMusics = this.musics;
            if (!this.musicsQueried && !searchMode) {
                this.musicsQueried = true;
                startQuery = true;
            }
        }

        if (startQuery) {
            startMusicQuery();
        }
        return currentMusics;
    }

    /**
     * 为当前加载注册一个监听器，包括已经由 {@link #getMusics()}
     * 启动的加载。这可避免面板在大型播放列表仍在下载时打开而
     * 错过加载结果。
     */
    public void loadMusicsWithCallback(MusicsLoadedCallback callback) {
        if (callback == null) {
            return;
        }

        boolean startQuery = false;
        List<Music> alreadyLoaded = null;
        synchronized (this) {
            ensureMusicsList();
            if (this.musicsLoaded || (searchMode && !this.musics.isEmpty())) {
                alreadyLoaded = this.musics;
            } else {
                getMusicLoadCallbacks().add(callback);
                if (!this.musicsQueried && !searchMode) {
                    this.musicsQueried = true;
                    startQuery = true;
                }
            }
        }

        if (alreadyLoaded != null) {
            callback.onMusicsLoaded(alreadyLoaded);
        } else if (startQuery) {
            startMusicQuery();
        }
    }

    private transient List<MusicsLoadedCallback> musicLoadCallbacks;

    private void ensureMusicsList() {
        if (this.musics == null) {
            this.musics = new CopyOnWriteArrayList<>();
        }
    }

    private List<MusicsLoadedCallback> getMusicLoadCallbacks() {
        if (this.musicLoadCallbacks == null) {
            this.musicLoadCallbacks = new ArrayList<>();
        }
        return this.musicLoadCallbacks;
    }

    private void startMusicQuery() {
        MultiThreadingUtil.runAsync(() -> {
            queryMusics();
            notifyMusicLoadCallbacks();
        });
    }

    private void notifyMusicLoadCallbacks() {
        final List<MusicsLoadedCallback> callbacks;
        final List<Music> result;
        synchronized (this) {
            callbacks = new ArrayList<>(getMusicLoadCallbacks());
            getMusicLoadCallbacks().clear();
            result = this.musics;
        }

        if (callbacks.isEmpty()) {
            return;
        }

        // UI 面板会在这些回调中创建控件，因此要把它们派发到
        // Minecraft 主线程上执行，而不是后台 HTTP 工作线程。
        MultiThreadingUtil.runOnMainThread(() -> {
            for (MusicsLoadedCallback callback : callbacks) {
                try {
                    callback.onMusicsLoaded(result);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void queryMusics() {
        try {
            List<Music> loadedMusics;
            if (getPlatform() == MusicPlatform.QQ) {
                // QQ 的歌单 id 是字符串 dissid/tid，并且曲目对象需要保留 QQ source/mid。
                loadedMusics = NeteaseMusicService.getQQPlaylistTracks(
                        getPlatformPlaylistId(), Math.max(100, count > 0 ? count : 100));
                if (loadedMusics == null) {
                    throw new IllegalStateException("QQ playlist track response is null");
                }
            } else if (getPlatform() == MusicPlatform.KUGOU) {
                // 酷狗有三种歌单（精选 specialid / 榜单 rankid / 用户 global_collection_id），
                // 取曲目的端点不同，前缀编码在 platformPlaylistId 里，由服务层分派。
                // count 一起带上：云端歌单靠它决定分页取全的载入上限，不传只会拿到第一页 300 首。
                loadedMusics = com.muoniumplayer.core.ncm.music.KuGouMusicService
                        .playlistTracks(getPlatformPlaylistId(), count > 0 ? count : 300);
                if (loadedMusics == null) {
                    throw new IllegalStateException("KuGou playlist track response is null");
                }
            } else if (getPlatform() == MusicPlatform.QISHUI) {
                String qishuiId = getPlatformPlaylistId();
                int requested = Math.max(100, count > 0 ? count : 100);
                loadedMusics = qishuiId.startsWith("radio:")
                        ? QishuiMusicService.radioTracks(qishuiId, requested)
                        : QishuiMusicService.playlistTracks(qishuiId, requested);
                if (loadedMusics == null) {
                    throw new IllegalStateException("Qishui playlist track response is null");
                }
            } else if (getPlatform() == MusicPlatform.BODIAN) {
                loadedMusics = com.muoniumplayer.core.ncm.music.BodianMusicService
                        .playlistTracks(getPlatformPlaylistId(), Math.max(100, count > 0 ? count : 100));
                if (loadedMusics == null) {
                    throw new IllegalStateException("Bodian playlist track response is null");
                }
            } else if (getPlatform() == MusicPlatform.BILIBILI) {
                // B 站没有「歌单」这个对象：分 P / 合集 / 收藏夹三种形态都编在 platformPlaylistId
                // 的前缀里，由服务层按前缀分派。缺这一支的话 B 站歌单会掉进下面的 else，
                // 拿一个字符串 id 去调网易云的 playlistTrackAll —— 静默返回空列表，界面一片空白。
                loadedMusics = BilibiliPlaylistService.tracks(getPlatformPlaylistId());
                if (loadedMusics == null) {
                    throw new IllegalStateException("Bilibili playlist track response is null");
                }
            } else if (getPlatform() == MusicPlatform.SPOTIFY) {
                // Spotify 的 platformPlaylistId 有三种形状：裸 base62 是歌单、"liked" 是喜欢的歌
                // 虚拟单、"album:<id>" 是专辑——由服务层按形状分派。行是元数据行，播放由
                // 换源流水线在其余平台找替身。
                List<com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.Track> spotifyTracks =
                        com.muoniumplayer.core.ncm.spotify.SpotifyMusicService
                                .playlistTracks(getPlatformPlaylistId(), Math.max(100, count > 0 ? count : 100));
                if (spotifyTracks == null) {
                    throw new IllegalStateException("Spotify playlist track response is null");
                }
                loadedMusics = new ArrayList<>(spotifyTracks.size());
                for (com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.Track track : spotifyTracks) {
                    Music music = Music.fromSpotifyTrack(track);
                    if (music != null) {
                        loadedMusics.add(music);
                    }
                }
            } else if (getPlatform() == MusicPlatform.APPLE) {
                // Apple 的 platformPlaylistId 有五种形状:chart:<sf> 是 RSS 榜单虚拟单、pl.… 是
                // catalog 公开歌单、p.数字 是资料库歌单、"library-songs" 是资料库歌曲虚拟单、
                // "album:<id>" 是专辑——由服务层按形状分派。缺这一支的话 Apple 歌单会掉进
                // 下面的 else,拿一个 pl.… id 去调网易云的 playlistTrackAll —— 静默返回空列表。
                String appleShape = getPlatformPlaylistId();
                if (appleShape != null
                        && appleShape.startsWith(com.muoniumplayer.core.ncm.apple.chart.AppleChartsService.CHART_PLAYLIST_PREFIX)) {
                    String chartSf = appleShape.substring(
                            com.muoniumplayer.core.ncm.apple.chart.AppleChartsService.CHART_PLAYLIST_PREFIX.length());
                    loadedMusics = new ArrayList<>(com.muoniumplayer.core.ncm.apple.chart.AppleChartsService
                            .chartTracks(chartSf));
                } else {
                List<com.muoniumplayer.core.ncm.apple.AppleMusicService.Track> appleTracks =
                        com.muoniumplayer.core.ncm.apple.AppleMusicService
                                .playlistTracks(getPlatformPlaylistId(), Math.max(100, count > 0 ? count : 100));
                if (appleTracks == null) {
                    throw new IllegalStateException("Apple playlist track response is null");
                }
                loadedMusics = new ArrayList<>(appleTracks.size());
                for (com.muoniumplayer.core.ncm.apple.AppleMusicService.Track track : appleTracks) {
                    Music music = Music.fromAppleTrack(track);
                    if (music != null) {
                        loadedMusics.add(music);
                    }
                }
                }
            } else if (getPlatform() == MusicPlatform.YOUTUBE) {
                // YouTube 的 platformPlaylistId 有两种：裸的 PL/RD/OLAK… 是歌单（内部再补 VL 前缀），
                // radio:<videoId> 是「以某首为种子的电台」——与汽水电台同一套前缀约定。
                String youtubeId = getPlatformPlaylistId();
                List<YouTubeMusicService.Track> tracks;
                if (youtubeId != null && youtubeId.startsWith("radio:")) {
                    tracks = YouTubeMusicService.getRadio(youtubeId.substring("radio:".length()).trim(), 50);
                } else {
                    tracks = YouTubeMusicService.getPlaylist(youtubeId, 0).tracks;
                }
                if (tracks == null) {
                    throw new IllegalStateException("YouTube playlist track response is null");
                }
                if (tracks.isEmpty()) {
                    // 服务层把「解析失败」也归成空表，这里当成失败抛出去：静默给一片空白，
                    // 用户会以为歌单真的没歌，而不是链接过期或网络被墙。
                    throw new IllegalStateException("YouTube 没有解析出曲目（歌单可能是私有的，或链接已过期）");
                }
                loadedMusics = new ArrayList<>(tracks.size());
                for (YouTubeMusicService.Track track : tracks) {
                    Music music = Music.fromYouTubeMusicTrack(track);
                    if (music != null) {
                        loadedMusics.add(music);
                    }
                }
            } else {
                RequestUtil.RequestAnswer requestAnswer = CloudMusicApi.playlistTrackAll(id, 8);
                JsonObject response = requestAnswer.toJsonObject();
                JsonArray songs = response == null ? null : response.getAsJsonArray("songs");
                JsonArray privileges = response == null ? null : response.getAsJsonArray("privileges");
                if (songs == null) {
                    throw new IllegalStateException("playlist song detail response does not contain songs");
                }

                // CopyOnWriteArrayList 在每次 add 时都会复制其底层数组。
                // 先解析，再用一次 addAll 调用发布完整结果。网易云
                // 在并行的权限数组中返回最高质量/权限数据。
                loadedMusics = new ArrayList<>(songs.size());
                for (int index = 0; index < songs.size(); index++) {
                    JsonObject songObject = songs.get(index).getAsJsonObject();
                    Music music = JsonUtils.parse(songObject, Music.class);
                    JsonObject privilege = privileges != null && index < privileges.size()
                            && privileges.get(index).isJsonObject()
                            ? privileges.get(index).getAsJsonObject() : null;
                    music.applyNeteaseMetadata(songObject, privilege);
                    loadedMusics.add(music);
                }
            }
            synchronized (this) {
                ensureMusicsList();
                this.musics.clear();
                this.musics.addAll(loadedMusics);
                this.musicsLoaded = true;
            }
        } catch (Exception e) {
            synchronized (this) {
                this.musicsQueried = false;
                this.musicsLoaded = false;
            }
            e.printStackTrace();
        }
    }
    public interface MusicsLoadedCallback {
        void onMusicsLoaded(List<Music> musics);
    }

    public void updPlayCount() {
        if (getPlatform() == MusicPlatform.NETEASE) {
            CloudMusicApi.playlistUpdatePlaycount(this.id);
        }
    }

    /**
     * 加入歌单并返回真实的服务端校验结果，供需要展示反馈的界面使用。
     */
    public CloudMusicApi.PlaylistTrackOperationResult addToListWithResult(long musicId) {
        if (getPlatform() == MusicPlatform.SPOTIFY) {
            return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, 400, -1,
                    "Spotify 曲目必须使用平台曲目 ID");
        }
        if (getPlatform() == MusicPlatform.BODIAN) {
            boolean success = com.muoniumplayer.core.ncm.music.BodianMusicService.addTrackToPlaylist(
                    getPlatformPlaylistId(), String.valueOf(musicId));
            return new CloudMusicApi.PlaylistTrackOperationResult(success, false, success ? 200 : 500,
                    success ? 200 : -1, success ? "波点音乐已加入歌单" : "波点音乐加入歌单失败");
        }
        return CloudMusicApi.addTrackToPlaylist(this.id, musicId);
    }

    public CloudMusicApi.PlaylistTrackOperationResult addToListWithResult(String sourceTrackId) {
        if (getPlatform() == MusicPlatform.SPOTIFY) {
            try {
                com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.addTrackToPlaylist(
                        getPlatformPlaylistId(), sourceTrackId);
                return new CloudMusicApi.PlaylistTrackOperationResult(true, false, true, 200, 200,
                        "Spotify 已确认添加");
            } catch (com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.SpotifyWritePermissionException missingScope) {
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, 403, -1,
                        "Spotify 授权缺少写入权限，请重新登录并同意新增权限");
            } catch (IllegalArgumentException invalid) {
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, 400, -1,
                        "Spotify 歌单或曲目 ID 无效");
            } catch (java.io.IOException | com.muoniumplayer.core.ncm.spotify.SpotifyWebApiClient.SpotifyApiException failure) {
                int status = failure instanceof com.muoniumplayer.core.ncm.spotify.SpotifyWebApiClient.SpotifyApiException
                        ? ((com.muoniumplayer.core.ncm.spotify.SpotifyWebApiClient.SpotifyApiException) failure).statusCode : 0;
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, status, -1,
                        "Spotify 未确认歌单变更：" + failure.getMessage());
            }
        }
        if (getPlatform() != MusicPlatform.BODIAN) {
            try {
                return addToListWithResult(Long.parseLong(sourceTrackId));
            } catch (NumberFormatException malformed) {
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, 400, -1,
                        "歌曲 ID 无效");
            }
        }
        boolean success = com.muoniumplayer.core.ncm.music.BodianMusicService.addTrackToPlaylist(
                getPlatformPlaylistId(), sourceTrackId);
        return new CloudMusicApi.PlaylistTrackOperationResult(success, false, success ? 200 : 500,
                success ? 200 : -1, success ? "波点音乐已加入歌单" : "波点音乐加入歌单失败");
    }

    /**
     * 兼容旧调用点：仍可直接提交加入请求，但不读取结果。
     */
    public void addToList(long musicId) {
        addToListWithResult(musicId);
    }

    /**
     * 收藏/取消收藏本歌单。本地状态由 Lombok 生成的 setSubscribed 维护，
     * 此方法仅负责调用原 API 链路。
     *
     * <p>两个源在这里分派：网易云走 {@code /weapi/playlist/subscribe|unsubscribe}；
     * 酷狗那边「收藏」和「取消收藏」是<b>两个不同的端点</b>
     * （{@code cloudlist.service/v5/add_list} 带 {@code type=1} 与 {@code cloudlist/v2/delete_list}），
     * 而且收藏时要带上原歌单的主键三元组，所以不能套用网易云那种「一个端点带布尔开关」的形态。</p>
     */
    public void subscribe(boolean subscribed) {
        if (getPlatform() == MusicPlatform.NETEASE) {
            CloudMusicApi.subscribe(this.id, subscribed);
            return;
        }
        if (getPlatform() == MusicPlatform.QISHUI) {
            // 账号歌单(acct: 前缀)本就在账号里,setPlaylistCollected 对它们直接幂等成功。
            QishuiMusicService.setPlaylistCollected(getPlatformPlaylistId(), subscribed);
            return;
        }
        if (getPlatform() == MusicPlatform.BODIAN) {
            // 波点把公开歌单收藏写成 source=4 的 collect 操作；账号自建单不需要再次收藏。
            if (!com.muoniumplayer.core.ncm.music.BodianMusicService
                    .isVirtualPlaylistId(getPlatformPlaylistId())
                    && !getPlatformPlaylistId().startsWith("pl-5-")) {
                com.muoniumplayer.core.ncm.music.BodianMusicService.setPlaylistCollected(
                        getPlatformPlaylistId(), subscribed);
            }
            setSubscribed(subscribed);
            return;
        }
        if (getPlatform() == MusicPlatform.KUGOU) {
            if (subscribed) {
                KuGouMusicService.subscribePlaylist(this);
            } else {
                KuGouMusicService.unsubscribePlaylist(this);
            }
        }
    }

    public void removeFromList(long musicId) {
        if (getPlatform() == MusicPlatform.NETEASE) {
            CloudMusicApi.playlistTracks("del", this.id, String.valueOf(musicId));
            return;
        }
        if (getPlatform() == MusicPlatform.QISHUI) {
            // 汽水自建歌单的删歌写回云端；删歌接口认上游 track id（source id），照酷狗的先例
            // 在已加载的曲目里把对象找出来再拿 source id。虚拟单（每日推荐/电台）没有上游可删。
            // 注意:曲目行的 ✕ 按钮目前只对本地单显示,这条分发留着给将来的入口用。
            String pid = getPlatformPlaylistId();
            if (pid.startsWith("acct:")) {
                Music target = findQishuiMusic(musicId);
                if (target != null) {
                    QishuiMusicService.removeSongFromCloudPlaylist(pid, target.getSourceId());
                }
            }
            return;
        }
        if (getPlatform() == MusicPlatform.BODIAN) {
            Music target = findBodianMusic(musicId);
            if (target != null) {
                com.muoniumplayer.core.ncm.music.BodianMusicService.removeTrackFromPlaylist(
                        getPlatformPlaylistId(), target.getSourceId());
            }
            return;
        }
        if (getPlatform() == MusicPlatform.KUGOU) {
            // 酷狗的删曲接口只认 fileid，而枚举曲目的那个端点不给它：要先按稳定 id 找到这一首，
            // 再由适配层拿它的 hash 去 get_list_all_file_v3 的结果里换出 fileid。
            // 只读已加载的 musics 而不是调 getMusics()——删除不该触发一次整单加载。
            Music target = findKuGouMusic(musicId);
            if (target != null) {
                KuGouMusicService.removeTrackFromPlaylist(getPlatformPlaylistId(), target);
            }
        }
    }

    /** 在已加载的曲目里按稳定 id 找一首汽水歌；没加载或找不到返回 {@code null}。 */
    private Music findQishuiMusic(long musicId) {
        List<Music> loaded = this.musics;
        if (loaded == null) return null;
        for (Music music : loaded) {
            if (music != null && music.getId() == musicId) return music;
        }
        return null;
    }

    private Music findBodianMusic(long musicId) {
        List<Music> loaded = this.musics;
        if (loaded == null) return null;
        for (Music music : loaded) {
            if (music != null && music.getId() == musicId) return music;
        }
        return null;
    }

    /** 在已加载的曲目里按稳定 id 找一首；没加载或找不到返回 {@code null}。 */
    private Music findKuGouMusic(long musicId) {
        List<Music> loaded = this.musics;
        if (loaded == null) return null;
        for (Music music : loaded) {
            if (music != null && music.getId() == musicId) return music;
        }
        return null;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        PlayList playList = (PlayList) o;
        return id == playList.id && getPlatform() == playList.getPlatform();
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, getPlatform());
    }
}

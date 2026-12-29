package com.muoniumplayer.core.ncm.music.dto;

import com.google.gson.annotations.SerializedName;
import lombok.Data;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.library.PlaylistService;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import com.muoniumplayer.core.ncm.music.library.PlaylistPages;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 歌单对象
 */
@Data
public class PlayList {
    /** An incoming immutable selection can be played, but is never a writable source playlist. */
    public boolean isReadOnlySelection() { return false; }


    @SerializedName("id")
    private final long id;

    @SerializedName("name")
    private final String name;

    @SerializedName(value = "coverImgUrl")
    private final String coverUrl;

    @SerializedName("trackCount")
    private final int count;
    private transient volatile Integer confirmedCount;
    private transient java.util.Map<String, TrackChange> changesWhileLoading;
    private record TrackChange(Music track, boolean adding) {}

    public int getCount() {
        Integer latest = confirmedCount;
        return latest == null ? count : latest;
    }

    public boolean staleAccount() {
        MusicSourceIdentity source = loadedSource;
        return source != null && source.invalidated();
    }

    /** Bulk removal publishes one array, even when thousands of songs are selected. */
    public synchronized void applyConfirmedRemovals(java.util.Set<Music> songs, MusicSourceIdentity owner) {
        if (localPlaylist || searchMode || owner.invalidated() || getPlatform() != owner.platform()) return;
        if (loadedSource != null && !owner.equals(loadedSource)) return;
        if (musicsLoaded && musics != null) {
            if (!(musics instanceof CopyOnWriteArrayList<?>)) musics = new CopyOnWriteArrayList<>(musics);
            musics.removeAll(songs);
            confirmedCount = musics.size();
        } else {
            if (musicsQueried) {
                if (changesWhileLoading == null) changesWhileLoading = new java.util.LinkedHashMap<>();
                for (Music track : songs) changesWhileLoading.put(track.getSourceId(), new TrackChange(track, false));
            }
            confirmedCount = Math.max(0, getCount() - songs.size());
        }
    }

    public synchronized void applyConfirmedTrack(Music track, boolean adding, MusicSourceIdentity owner) {
        if (localPlaylist || searchMode || owner.invalidated() || getPlatform() != owner.platform()) return;
        if (loadedSource != null && !owner.equals(loadedSource)) return;
        if (musicsQueried && !musicsLoaded) {
            if (changesWhileLoading == null) changesWhileLoading = new java.util.LinkedHashMap<>();
            changesWhileLoading.put(track.getSourceId(), new TrackChange(track, adding));
        }
        if (musicsLoaded && musics != null) {
            if (!(musics instanceof CopyOnWriteArrayList<?>)) musics = new CopyOnWriteArrayList<>(musics);
            if (adding) {
                if (musics.contains(track)) return;
                musics.add(0, track);
            } else if (!musics.remove(track)) return;
            confirmedCount = musics.size();
        } else {
            confirmedCount = Math.max(0, getCount() + (adding ? 1 : -1));
        }
    }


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
    public transient volatile List<Music> musics;
    private transient boolean searchMode = false;
    /**
     * 真正来自搜索框的结果列表。
     *
     * <p>{@code searchMode} 被发现页（榜单/专辑/最近播放）复用来表示"曲目已经在内存里，不要再去
     * 拉歌单详情"，所以它区分不出"这是搜索结果"。起播行为只对搜索结果特殊处理，因此单独一个标记。</p>
     */
    private transient boolean searchResultList = false;
    /** 搜索结果打开的专辑/歌单详情，用于展示上游副标题而不隐藏详情头部。 */
    private transient boolean searchCollection = false;
    /**
     * 歌单来源。旧网易云对象没有该字段时保持 NETEASE，QQ 歌单则由
     * MusicServices 在适配时显式写入。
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
        MusicSourceIdentity request = null;
        List<Music> currentMusics;

        synchronized (this) {
            ensureMusicsList();
            currentMusics = this.musics;
            if (!localPlaylist && !this.musicsQueried && !searchMode) {
                this.musicsQueried = true;
                request = loadedSource = MusicSourceIdentity.capture(getPlatform());
            }
        }

        if (request != null) {
            startMusicQuery(request);
        }
        return currentMusics;
    }

    /**
     * 为当前加载注册一个监听器，包括已经由 {@link #getMusics()}
     * 启动的加载。这可避免面板在大型播放列表仍在下载时打开而
     * 错过加载结果。
     */
    public void loadMusicsWithCallback(MusicsLoadedCallback callback) {
        loadMusicsWithCallback(callback, null);
    }

    // Room and batch consumers subscribe only to completion. UI may opt into an early prefix.
    private transient List<MusicsLoadedCallback> previewCallbacks;
    private transient volatile List<Music> prefix;
    private transient volatile MusicSourceIdentity loadedSource;
    private transient boolean favoriteCollection;
    private transient long readStarted;

    public List<Music> playableTracks() {
        MusicSourceIdentity source = loadedSource;
        if (source != null && source.invalidated()) return List.of();
        List<Music> early = prefix;
        if (early != null) return early;
        List<Music> current = musics;
        return current == null ? List.of() : current;
    }

    public boolean hasPreview() {
        MusicSourceIdentity source = loadedSource;
        return source != null && !source.invalidated() && prefix != null;
    }

    public void loadMusicsWithCallback(MusicsLoadedCallback callback, MusicsLoadedCallback preview) {
        if (callback == null) {
            return;
        }

        MusicSourceIdentity request = null;
        boolean online = !localPlaylist && !searchMode;
        if (online) PlaybackPerformance.Count.LIST_PROBE.mark();
        List<Music> alreadyLoaded = null;
        List<Music> early = null;
        synchronized (this) {
            ensureMusicsList();
            if (localPlaylist || this.musicsLoaded || (searchMode && !this.musics.isEmpty())) {
                alreadyLoaded = this.musics;
                if (online) PlaybackPerformance.Count.LIST_HIT.mark();
            } else {
                getMusicLoadCallbacks().add(callback);
                if (preview != null) {
                    if (previewCallbacks == null) previewCallbacks = new ArrayList<>();
                    previewCallbacks.add(preview);
                    early = prefix;
                }
                if (!localPlaylist && !this.musicsQueried && !searchMode) {
                    this.musicsQueried = true;
                    request = loadedSource = MusicSourceIdentity.capture(getPlatform());
                }
            }
        }

        if (early != null) preview.onMusicsLoaded(early);
        if (alreadyLoaded != null) {
            callback.onMusicsLoaded(alreadyLoaded);
        } else if (request != null) {
            startMusicQuery(request);
        }
    }

    private transient List<MusicsLoadedCallback> musicLoadCallbacks;

    private void ensureMusicsList() {
        if (loadedSource != null && loadedSource.invalidated() && !localPlaylist && !searchMode) {
            if (musicLoadCallbacks != null) musicLoadCallbacks.clear();
            previewCallbacks = null;
            prefix = null;
            musicsLoaded = musicsQueried = false;
            musics = null;
            loadedSource = null;
            confirmedCount = null;
            changesWhileLoading = null;
        }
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

    private void startMusicQuery(MusicSourceIdentity request) {
        readStarted = System.nanoTime();
        com.muoniumplayer.core.ncm.music.library.PlaylistChanges.observe(this, request);
        PlaylistPages.request(this, () -> request.invalidated() ? null : PlaylistService.loadTracks(this),
                (tracks, complete) -> receive(request, tracks, complete));
    }

    void receive(MusicSourceIdentity request, List<Music> tracks, boolean complete) {
        List<MusicsLoadedCallback> callbacks;
        List<Music> result;
        synchronized (this) {
            if (loadedSource != request) return;
            if (!complete) {
                if (prefix != null || loadedSource.invalidated()) return;
                prefix = tracks;
                result = tracks;
                callbacks = previewCallbacks == null ? List.of() : List.copyOf(previewCallbacks);
            } else {
                if (tracks != null && !loadedSource.invalidated()) {
                    if (changesWhileLoading != null) {
                        List<Music> merged = new ArrayList<>(tracks);
                        java.util.Set<String> removed = new java.util.HashSet<>();
                        List<Music> added = new ArrayList<>();
                        for (TrackChange change : changesWhileLoading.values()) {
                            if (!change.adding) removed.add(change.track.getSourceId());
                            else if (!merged.contains(change.track)) added.add(change.track);
                        }
                        if (!removed.isEmpty()) merged.removeIf(song -> removed.contains(song.getSourceId()));
                        java.util.Collections.reverse(added);
                        merged.addAll(0, added);
                        tracks = merged;
                        confirmedCount = merged.size();
                    }
                    musics.clear();
                    musics.addAll(tracks);
                    musicsLoaded = true;
                } else {
                    musicsQueried = musicsLoaded = false;
                }
                changesWhileLoading = null;
                result = request.invalidated() ? List.of() : musics;
                callbacks = List.copyOf(getMusicLoadCallbacks());
                getMusicLoadCallbacks().clear();
                previewCallbacks = null;
                if (musicsLoaded || loadedSource.invalidated()) prefix = null;
            }
            if (readStarted != 0 && tracks != null && !tracks.isEmpty()) {
                PlaybackPerformance.elapsed(PlaybackPerformance.Metric.PLAYLIST_FIRST, readStarted);
                readStarted = 0;
            }
        }
        for (MusicsLoadedCallback callback : callbacks) {
            try { callback.onMusicsLoaded(result); }
            catch (RuntimeException failure) { MultiThreadingUtil.LOGGER.catching(failure); }
        }
    }

    public interface MusicsLoadedCallback {
        void onMusicsLoaded(List<Music> musics);
    }

    public void updPlayCount() {
        PlaylistService.updPlayCount(this);
    }

    /**
     * 加入歌单并返回真实的服务端校验结果，供需要展示反馈的界面使用。
     */
    public CloudMusicApi.PlaylistTrackOperationResult addToListWithResult(long musicId) {
        return PlaylistService.addToListWithResult(this, musicId);
    }

    public CloudMusicApi.PlaylistTrackOperationResult addToListWithResult(String sourceTrackId) {
        return PlaylistService.addToListWithResult(this, sourceTrackId);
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
        PlaylistService.subscribe(this, subscribed);
    }

    public void removeFromList(long musicId) {
        PlaylistService.removeFromList(this, musicId);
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

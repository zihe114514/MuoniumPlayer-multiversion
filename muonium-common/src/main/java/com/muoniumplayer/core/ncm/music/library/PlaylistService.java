package com.muoniumplayer.core.ncm.music.library;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.apple.AppleMusicService;
import com.muoniumplayer.core.ncm.apple.chart.AppleChartsService;
import com.muoniumplayer.core.ncm.bilibili.BilibiliPlaylistService;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.spotify.SpotifyMusicService;
import com.muoniumplayer.core.ncm.spotify.SpotifyWebApiClient;
import com.muoniumplayer.core.utils.json.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** 歌单的平台分派与曲目转换。调用方负责异步调度，服务不接触页面和回调队列。 */
public final class PlaylistService {
    private PlaylistService() {}

    /** 空列表是有效结果，空响应是上游失败，交给歌单保留重试资格。 */
    public static List<Music> loadTracks(PlayList playlist) {
        if (playlist.isLocalPlaylist()) {
            return playlist.musics == null ? List.of() : new ArrayList<>(playlist.musics);
        }
        String id = playlist.getPlatformPlaylistId();
        int count = playlist.getCount();
        int limit = Math.max(100, count);
        List<Music> tracks = switch (playlist.getPlatform()) {
            case QQ -> MusicServices.QQ.getQQPlaylistTracks(id, limit);
            case KUGOU -> KuGouMusicService.playlistTracks(id, count > 0 ? count : 300);
            case QISHUI -> id.startsWith("radio:")
                    ? QishuiMusicService.radioTracks(id, limit) : QishuiMusicService.playlistTracks(id, limit);
            case BODIAN -> BodianMusicService.playlistTracks(id, limit);
            case BILIBILI -> BilibiliPlaylistService.tracks(id);
            case SPOTIFY -> convert(SpotifyMusicService.playlistTracks(id, limit), Music::fromSpotifyTrack);
            case APPLE -> appleTracks(id, limit);
            case YOUTUBE -> youtubeTracks(id);
            default -> neteaseTracks(playlist.getId());
        };
        if (tracks == null) {
            throw new IllegalStateException(playlist.getPlatform() + " playlist track response is null");
        }
        return tracks;
    }

    /** Cached identities only. In particular the KuGou resolver performs I/O and is never called here. */
    static boolean isFavoriteCollection(PlayList list) {
        String id = list.getPlatformPlaylistId();
        return switch (list.getPlatform()) {
            case NETEASE -> list.getId() > 0 && list.getId() == com.muoniumplayer.core.ncm.netease.NeteaseLibrary.likedNeteasePlaylistId();
            case SPOTIFY -> SpotifyMusicService.LIKED_PLAYLIST_ID.equals(id);
            case BODIAN -> id.startsWith("liked-");
            case BILIBILI -> com.muoniumplayer.core.ncm.bilibili.BilibiliFavoriteService.isDefaultPlaylist(id);
            case YOUTUBE -> "LM".equals(id);
            case QISHUI -> list.equals(QishuiMusicService.likedQishuiPlaylist());
            default -> false;
        };
    }

    private static <T> List<Music> convert(List<T> source, Function<T, Music> adapt) {
        if (source == null) return null;
        List<Music> tracks = new ArrayList<>(source.size());
        for (T track : source) {
            Music music = adapt.apply(track);
            if (music != null) tracks.add(music);
        }
        return tracks;
    }

    private static List<Music> appleTracks(String id, int limit) {
        if (id.startsWith(AppleChartsService.CHART_PLAYLIST_PREFIX)) {
            String storefront = id.substring(AppleChartsService.CHART_PLAYLIST_PREFIX.length());
            return new ArrayList<>(AppleChartsService.chartTracks(storefront));
        }
        return convert(AppleMusicService.playlistTracks(id, limit), Music::fromAppleTrack);
    }

    private static List<Music> youtubeTracks(String id) {
        List<YouTubeMusicService.Track> tracks = id.startsWith("radio:")
                ? YouTubeMusicService.getRadio(id.substring("radio:".length()).trim(), 50)
                : YouTubeMusicService.getPlaylist(id, 0).tracks;
        if (tracks != null && tracks.isEmpty()) {
            throw new IllegalStateException("YouTube 没有解析出曲目（歌单可能是私有的，或链接已过期）");
        }
        return convert(tracks, Music::fromYouTubeMusicTrack);
    }

    private static List<Music> neteaseTracks(long id) {
        var answer = CloudMusicApi.playlistTrackAll(id, 8,
                batch -> PlaylistPages.preview(() -> neteaseSongs(batch)));
        return neteaseSongs(answer.getBody() instanceof JsonObject body ? body : answer.toJsonObject());
    }

    private static List<Music> neteaseSongs(JsonObject response) {
        JsonArray songs = response == null ? null : response.getAsJsonArray("songs");
        JsonArray privileges = response == null ? null : response.getAsJsonArray("privileges");
        if (songs == null) throw new IllegalStateException("playlist song detail response does not contain songs");
        List<Music> result = new ArrayList<>(songs.size());
        for (int index = 0; index < songs.size(); index++) {
            JsonObject song = songs.get(index).getAsJsonObject();
            Music music = JsonUtils.parse(song, Music.class);
            JsonObject privilege = privileges != null && index < privileges.size()
                    && privileges.get(index).isJsonObject() ? privileges.get(index).getAsJsonObject() : null;
            music.applyNeteaseMetadata(song, privilege);
            result.add(music);
        }
        return result;
    }

    // 自建歌单沿用 NETEASE 平台占位，绝不能把本地负数 ID 当上游歌单发送。
    private static CloudMusicApi.PlaylistTrackOperationResult localWriteRejected() {
        return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, 400, -1, "本地歌单需要完整曲目信息");
    }

    public static void updPlayCount(PlayList playlist) {
        if (playlist.isLocalPlaylist()) return;
        if (playlist.getPlatform() == MusicPlatform.NETEASE) {
            CloudMusicApi.playlistUpdatePlaycount(playlist.getId());
        }
    }

    public static CloudMusicApi.PlaylistTrackOperationResult addToListWithResult(PlayList playlist, long musicId) {
        if (playlist.isLocalPlaylist()) return localWriteRejected();
        if (playlist.getPlatform() == MusicPlatform.SPOTIFY) {
            return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, 400, -1,
                    "Spotify 曲目必须使用平台曲目 ID");
        }
        if (playlist.getPlatform() == MusicPlatform.BODIAN) {
            return addToListWithResult(playlist, String.valueOf(musicId));
        }
        return CloudMusicApi.addTrackToPlaylist(playlist.getId(), musicId);
    }

    public static CloudMusicApi.PlaylistTrackOperationResult addToListWithResult(PlayList playlist, String sourceTrackId) {
        if (playlist.isLocalPlaylist()) return localWriteRejected();
        if (playlist.getPlatform() == MusicPlatform.SPOTIFY) {
            try {
                SpotifyMusicService.addTrackToPlaylist(
                        playlist.getPlatformPlaylistId(), sourceTrackId);
                return new CloudMusicApi.PlaylistTrackOperationResult(true, false, true, 200, 200,
                        "Spotify 已确认添加");
            } catch (SpotifyMusicService.SpotifyWritePermissionException missingScope) {
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, 403, -1,
                        "Spotify 授权缺少写入权限，请重新登录并同意新增权限");
            } catch (IllegalArgumentException invalid) {
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, 400, -1,
                        "Spotify 歌单或曲目 ID 无效");
            } catch (java.io.IOException | SpotifyWebApiClient.SpotifyApiException failure) {
                int status = failure instanceof SpotifyWebApiClient.SpotifyApiException
                        ? ((SpotifyWebApiClient.SpotifyApiException) failure).statusCode : 0;
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, false, status, -1,
                        "Spotify 未确认歌单变更：" + failure.getMessage());
            }
        }
        if (playlist.getPlatform() != MusicPlatform.BODIAN) {
            try {
                return addToListWithResult(playlist, Long.parseLong(sourceTrackId));
            } catch (NumberFormatException malformed) {
                return new CloudMusicApi.PlaylistTrackOperationResult(false, false, 400, -1,
                        "歌曲 ID 无效");
            }
        }
        boolean success = BodianMusicService.addTrackToPlaylist(
                playlist.getPlatformPlaylistId(), sourceTrackId);
        return new CloudMusicApi.PlaylistTrackOperationResult(success, false, success, success ? 200 : 500,
                success ? 200 : -1, success ? "波点音乐已加入歌单" : "波点音乐加入歌单失败");
    }

    public static void subscribe(PlayList playlist, boolean subscribed) {
        if (changeSubscription(playlist, subscribed)) playlist.setSubscribed(subscribed);
    }

    public static boolean changeSubscription(PlayList playlist, boolean subscribed) {
        if (playlist == null || playlist.isLocalPlaylist()) return false;
        String id = playlist.getPlatformPlaylistId();
        return switch (playlist.getPlatform()) {
            case NETEASE -> {
                var response = CloudMusicApi.subscribe(playlist.getId(), subscribed);
                yield com.muoniumplayer.core.ncm.netease.NeteaseAccountSession.confirmedLike(response);
            }
            case QISHUI -> QishuiMusicService.setPlaylistCollected(id, subscribed);
            case BODIAN -> !BodianMusicService.isVirtualPlaylistId(id) && !id.startsWith("pl-5-")
                    && BodianMusicService.setPlaylistCollected(id, subscribed);
            case KUGOU -> subscribed ? KuGouMusicService.subscribePlaylist(playlist)
                    : KuGouMusicService.unsubscribePlaylist(playlist);
            default -> false;
        };
    }

    public static void removeFromList(PlayList playlist, long musicId) {
        if (playlist.isLocalPlaylist()) return;
        if (playlist.getPlatform() == MusicPlatform.NETEASE) {
            CloudMusicApi.playlistTracks("del", playlist.getId(), String.valueOf(musicId));
            return;
        }
        if (playlist.getPlatform() == MusicPlatform.QISHUI) {
            // 汽水自建歌单的删歌写回云端；删歌接口认上游 track id（source id），照酷狗的先例
            // 在已加载的曲目里把对象找出来再拿 source id。虚拟单（每日推荐/电台）没有上游可删。
            // 注意:曲目行的 ✕ 按钮目前只对本地单显示,这条分发留着给将来的入口用。
            String pid = playlist.getPlatformPlaylistId();
            if (pid.startsWith("acct:")) {
                Music target = findLoaded(playlist, musicId);
                if (target != null) {
                    QishuiMusicService.removeSongFromCloudPlaylist(pid, target.getSourceId());
                }
            }
            return;
        }
        if (playlist.getPlatform() == MusicPlatform.BODIAN) {
            Music target = findLoaded(playlist, musicId);
            if (target != null) {
                BodianMusicService.removeTrackFromPlaylist(
                        playlist.getPlatformPlaylistId(), target.getSourceId());
            }
            return;
        }
        if (playlist.getPlatform() == MusicPlatform.KUGOU) {
            // 酷狗的删曲接口只认 fileid，而枚举曲目的那个端点不给它：要先按稳定 id 找到这一首，
            // 再由适配层拿它的 hash 去 get_list_all_file_v3 的结果里换出 fileid。
            // 只读已加载的 musics 而不是调 getMusics()——删除不该触发一次整单加载。
            Music target = findLoaded(playlist, musicId);
            if (target != null) {
                KuGouMusicService.removeTrackFromPlaylist(playlist.getPlatformPlaylistId(), target);
            }
        }
    }

    private static Music findLoaded(PlayList playlist, long musicId) {
        List<Music> loaded = playlist.musics;
        if (loaded == null) return null;
        for (Music music : loaded) {
            if (music != null && music.getId() == musicId) return music;
        }
        return null;
    }
}

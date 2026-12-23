package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.apple.AppleMusicService;
import com.muoniumplayer.core.ncm.bilibili.BilibiliFavoriteService;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.spotify.SpotifyMusicService;

import java.util.List;

/** 同一次侧栏装配使用同一个平台。账号服务只提供快照，异步完成由宿主请求重建。 */
record SidebarLibrary(List<PlayList> account, List<PlayList> subscribed, String status) {
    static boolean usesNeteaseLibrary(MusicPlatform platform) {
        return switch (platform) {
            case QQ, KUGOU, YOUTUBE, BILIBILI, QISHUI, BODIAN, SPOTIFY, APPLE -> false;
            default -> true;
        };
    }

    static SidebarLibrary load(MusicPlatform platform, Runnable refresh) {
        List<PlayList> rows = switch (platform) {
            case QQ -> MusicServices.QQ.getQQUserPlaylistsSnapshot();
            case KUGOU -> KuGouMusicService.getUserPlaylistsSnapshot();
            case BILIBILI -> BilibiliFavoriteService.getUserPlaylistsSnapshot();
            case QISHUI -> QishuiMusicService.getUserPlaylistsSnapshot();
            case BODIAN -> BodianMusicService.getUserPlaylistsSnapshot();
            case SPOTIFY -> SpotifyMusicService.getUserPlaylistsSnapshot();
            case APPLE -> AppleMusicService.getUserPlaylistsSnapshot();
            case YOUTUBE -> List.of();
            default -> CloudMusic.playLists;
        };
        if (!usesNeteaseLibrary(platform) && platform != MusicPlatform.YOUTUBE) {
            if (refresh != null) requestIfMissing(platform, refresh);
            if (rows == null || rows.isEmpty()) return new SidebarLibrary(List.of(), List.of(), emptyStatus(platform));
        }
        return group(platform, rows);
    }

    static SidebarLibrary group(MusicPlatform platform, List<PlayList> rows) {
        if (rows == null || rows.isEmpty()) return new SidebarLibrary(List.of(), List.of(), null);
        if (!usesNeteaseLibrary(platform)) return new SidebarLibrary(rows, List.of(), null);
        // 第一张自建歌单已在固定栏目「我喜欢的音乐」出现，收藏按原顺序单独成组。
        return new SidebarLibrary(rows.stream().filter(row -> !row.isSubscribed()).skip(1).toList(),
                rows.stream().filter(PlayList::isSubscribed).toList(), null);
    }

    static void requestIfMissing(MusicPlatform platform, Runnable refresh) {
        if (usesNeteaseLibrary(platform) || platform == MusicPlatform.YOUTUBE || !MusicServices.isLoggedIn(platform)) return;
        switch (platform) {
            case QQ -> {
                if (!MusicServices.QQ.areQQUserPlaylistsLoaded()) MusicServices.QQ.ensureQQUserPlaylistsAsync(refresh);
            }
            case KUGOU -> {
                if (!KuGouMusicService.areUserPlaylistsLoaded()) KuGouMusicService.ensureUserPlaylistsAsync(refresh);
            }
            case BILIBILI -> {
                if (!BilibiliFavoriteService.areUserPlaylistsLoaded()) BilibiliFavoriteService.ensureUserPlaylistsAsync(refresh);
            }
            case QISHUI -> {
                if (!QishuiMusicService.areUserPlaylistsLoaded()) QishuiMusicService.ensureUserPlaylistsAsync(refresh);
            }
            case BODIAN -> {
                if (!BodianMusicService.areUserPlaylistsLoaded()) BodianMusicService.ensureUserPlaylistsAsync(refresh);
            }
            case SPOTIFY -> {
                if (!SpotifyMusicService.areUserPlaylistsLoaded()) SpotifyMusicService.ensureUserPlaylistsAsync(refresh);
            }
            case APPLE -> {
                if (!AppleMusicService.areUserPlaylistsLoaded()) AppleMusicService.ensureUserPlaylistsAsync(refresh);
            }
            default -> throw new IllegalArgumentException(platform.name());
        }
    }

    private static String emptyStatus(MusicPlatform platform) {
        String status;
        if (platform == MusicPlatform.BILIBILI) {
            status = !MusicServices.isLoggedIn(MusicPlatform.BILIBILI)
                    ? "登录哔哩哔哩后加载收藏夹"
                    : (BilibiliFavoriteService.areUserPlaylistsLoading()
                    ? "正在加载 B 站收藏夹…" : "暂无可用收藏夹");
        } else if (platform == MusicPlatform.KUGOU) {
            status = !MusicServices.isLoggedIn(MusicPlatform.KUGOU)
                    ? "登录酷狗音乐后加载歌单"
                    : (KuGouMusicService.areUserPlaylistsLoading()
                    ? "正在加载酷狗歌单…" : "暂无可用酷狗歌单");
        } else if (platform == MusicPlatform.QISHUI) {
            status = !MusicServices.isLoggedIn(MusicPlatform.QISHUI)
                    ? "登录汽水音乐后加载歌单"
                    : (QishuiMusicService.areUserPlaylistsLoading()
                    ? "正在加载汽水歌单…" : "暂无可用汽水歌单");
        } else if (platform == MusicPlatform.BODIAN) {
            status = !MusicServices.isLoggedIn(MusicPlatform.BODIAN)
                    ? "登录波点音乐后加载歌单"
                    : (BodianMusicService.areUserPlaylistsLoading()
                    ? "正在加载波点歌单…" : "暂无可用波点歌单");
        } else if (platform == MusicPlatform.SPOTIFY) {
            status = !MusicServices.isLoggedIn(MusicPlatform.SPOTIFY)
                    ? "完成 Spotify 授权后加载歌单（音源浮层里登录）"
                    : (SpotifyMusicService.areUserPlaylistsLoading()
                    ? "正在加载 Spotify 歌单…" : "暂无可用 Spotify 歌单");
        } else if (platform == MusicPlatform.APPLE) {
            status = !MusicServices.isLoggedIn(MusicPlatform.APPLE)
                    ? "导入 Apple cookies 后加载歌单（音源浮层里登录）"
                    : (AppleMusicService.areUserPlaylistsLoading()
                    ? "正在加载 Apple 歌单…" : "暂无可用 Apple 歌单");
        } else {
            status = !MusicServices.isLoggedIn(MusicPlatform.QQ)
                    ? "登录 QQ 音乐后加载歌单"
                    : (MusicServices.QQ.areQQUserPlaylistsLoading()
                    ? "正在加载 QQ 歌单…" : "暂无可用 QQ 歌单");
        }
        return status;
    }
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.BilibiliFavoriteService;
import com.muoniumplayer.core.ncm.music.BodianMusicService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.library.PlaylistRefreshResult;
import com.muoniumplayer.core.ncm.music.QishuiMusicService;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;

/** 按当前账号歌单的实际来源刷新。请求和转圈状态由主线程持有，跨侧栏重建。 */
final class SidebarRefresh {
    record Request(MusicSourceIdentity source, long host, NCMPanel panel) {}

    private final Map<MusicPlatform, Request> pending = new EnumMap<>(MusicPlatform.class);

    boolean spinning() {
        if (pending.isEmpty()) return false;
        Request request = pending.get(NeteaseMusicService.getCurrentPlatform());
        return request != null && !request.source().invalidated()
                && request.host() == NCMScreen.getInstance().getContentHostGeneration();
    }

    void refresh() {
        NCMScreen screen = NCMScreen.getInstance();
        MusicSourceIdentity source = MusicSourceIdentity.current();
        Request request = new Request(source, screen.getContentHostGeneration(), screen.getCurrentPanel());
        if (source.platform() == MusicPlatform.YOUTUBE) {
            DownloadDynamicIsland.showPlaylistRefreshFailure("YouTube 模式没有账号歌单可刷新");
            return;
        }
        DownloadDynamicIsland.showPlaylistRefreshInProgress();
        if (spinning()) return;
        switch (source.platform()) {
            case QQ -> start(request, NeteaseMusicService.areQQUserPlaylistsLoading(),
                    NeteaseMusicService::forceRefreshQQAccountAsync);
            case KUGOU -> start(request, KuGouMusicService.areUserPlaylistsLoading(),
                    KuGouMusicService::forceRefreshUserPlaylistsAsync);
            case BILIBILI -> start(request, BilibiliFavoriteService.areUserPlaylistsLoading(),
                    BilibiliFavoriteService::forceRefreshUserPlaylistsAsync);
            case QISHUI -> start(request, QishuiMusicService.areUserPlaylistsLoading(),
                    QishuiMusicService::forceRefreshUserPlaylistsAsync);
            case BODIAN -> start(request, BodianMusicService.areUserPlaylistsLoading(),
                    BodianMusicService::forceRefreshUserPlaylistsAsync);
            // 其余模式沿用侧栏显示的网易云账号歌单。
            default -> refreshNetease(request);
        }
    }

    boolean claim(Request request, boolean busy) {
        // 其他入口的在途请求不会回调这里，不能锁住按钮。
        if (busy) return false;
        pending.put(request.source().platform(), request);
        return true;
    }

    boolean release(Request request) {
        MusicPlatform platform = request.source().platform();
        if (pending.get(platform) != request) return false;
        pending.remove(platform);
        return true;
    }

    private void start(Request request, boolean busy, Consumer<Consumer<PlaylistRefreshResult>> starter) {
        if (!claim(request, busy)) return;
        try {
            starter.accept(result -> MultiThreadingUtil.runOnMainThread(() -> complete(request, result)));
        } catch (RuntimeException failure) {
            complete(request, PlaylistRefreshResult.failure(0, failure.getMessage()));
        }
    }

    private void complete(Request request, PlaylistRefreshResult result) {
        if (!release(request)) return;
        NCMScreen screen = NCMScreen.getInstance();
        if (request.host() != screen.getContentHostGeneration()
                || !request.source().equals(MusicSourceIdentity.current())) return;
        if (result.isSuccess()) {
            screen.markDirty();
            if (screen.isContentPanelActive(request.panel())) screen.reloadCurrentPanel();
            DownloadDynamicIsland.showPlaylistRefreshSuccess(result.getPlaylistCount(), result.getElapsedMillis());
        } else {
            DownloadDynamicIsland.showPlaylistRefreshFailure(result.getMessage());
        }
    }

    private void refreshNetease(Request request) {
        if (!CloudMusic.beginNeteaseRefresh()) return;
        claim(request, false);
        try {
            MultiThreadingUtil.runAsync(() -> {
                PlaylistRefreshResult result;
                try {
                    CloudMusic.NeteaseRefreshResult refreshed = CloudMusic.refreshNeteaseAccountData();
                    result = refreshed.isSuccess()
                            ? PlaylistRefreshResult.success(refreshed.getElapsedMillis(), refreshed.getPlaylistCount())
                            : PlaylistRefreshResult.failure(refreshed.getElapsedMillis(), refreshed.getMessage());
                } catch (RuntimeException failure) {
                    result = PlaylistRefreshResult.failure(0, failure.getMessage());
                }
                PlaylistRefreshResult outcome = result;
                MultiThreadingUtil.runOnMainThread(() -> {
                    CloudMusic.endNeteaseRefresh();
                    complete(request, outcome);
                });
            });
        } catch (RuntimeException failure) {
            CloudMusic.endNeteaseRefresh();
            complete(request, PlaylistRefreshResult.failure(0, failure.getMessage()));
        }
    }
}

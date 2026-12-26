package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.LocalPlaylistStore;
import com.muoniumplayer.core.ncm.netease.NeteaseLibrary;
import com.muoniumplayer.core.ncm.netease.NeteaseAccountSession;
import com.muoniumplayer.core.ncm.music.library.PlaylistChanges;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 歌曲列表的批量选择（SPlayer 的 {@code useMultiSelect}）：一次「批量管理」会话里选了哪些歌，
 * 以及对这批歌能做什么。
 *
 * <p>选择集按<b>稳定键</b>存，不存对象：歌曲行是分帧建的，换源后同一个位置会是另一个对象，
 * 但用户选的是「那一首」。列表重建、滚动、过滤都不该让选择丢掉。</p>
 *
 * <p>这个类只管状态与动作，不画任何东西；页面在每帧里读它来决定行首画序号还是复选框。</p>
 */
public final class TrackBatch {

    /** 一批操作结束后的回调；参数是给用户看的一句结果。 */
    public interface Done {
        void done(String message, boolean success);
    }

    private PlayList playlist;

    void bindPlaylist(PlayList resolved) {
        this.playlist = resolved;
    }
    private final Set<String> selectedKeys = new LinkedHashSet<>();
    private boolean active;

    TrackBatch(PlayList playlist) {
        this.playlist = playlist;
    }

    public boolean isActive() {
        return this.active;
    }

    public int size() {
        return this.selectedKeys.size();
    }

    public boolean isEmpty() {
        return this.selectedKeys.isEmpty();
    }

    public boolean isSelected(Music music) {
        return music != null && this.active && this.selectedKeys.contains(music.getStableKey());
    }

    /** 进入批量模式；之前残留的选择一并清掉。 */
    public void enter() {
        this.active = true;
        this.selectedKeys.clear();
    }

    public void exit() {
        this.active = false;
        this.selectedKeys.clear();
    }

    public void toggle(Music music) {
        if (!this.active || music == null) return;
        String key = music.getStableKey();
        if (!this.selectedKeys.remove(key)) this.selectedKeys.add(key);
    }

    void retainVisible(List<Music> visible) {
        if (selectedKeys.isEmpty()) return;
        Set<String> retained = new LinkedHashSet<>();
        for (Music song : visible) if (isSelected(song)) retained.add(song.getStableKey());
        selectedKeys.retainAll(retained);
    }

    /** 全选 / 全不选（已全选时清空）。返回是否处于全选。 */
    public boolean toggleAll(List<Music> all) {
        if (!this.active) return false;
        if (all.isEmpty()) return false;
        boolean allSelected = all.stream().allMatch(this::isSelected);
        this.selectedKeys.clear();
        if (!allSelected) {
            for (Music music : all) {
                if (music != null) this.selectedKeys.add(music.getStableKey());
            }
        }
        return !allSelected;
    }

    public void invert(List<Music> all) {
        if (!this.active) return;
        Set<String> next = new LinkedHashSet<>();
        for (Music music : all) {
            if (music != null && !this.selectedKeys.contains(music.getStableKey())) {
                next.add(music.getStableKey());
            }
        }
        this.selectedKeys.clear();
        this.selectedKeys.addAll(next);
    }

    /** 在给定列表里挑出被选中的歌，保持列表原顺序。 */
    public List<Music> selectedIn(List<Music> all) {
        List<Music> chosen = new ArrayList<>();
        if (!this.active) return chosen;
        for (Music music : all) {
            if (music != null && this.selectedKeys.contains(music.getStableKey())) chosen.add(music);
        }
        return chosen;
    }

    /** 把选中的歌依次排到当前曲目之后。 */
    public void playNext(List<Music> all) {
        List<Music> chosen = this.selectedIn(all);
        if (chosen.isEmpty()) return;
        for (Music music : chosen) CloudMusic.playNext(music);
        this.exit();
        DownloadDynamicIsland.showModelOperationResult("批量操作",
                "已把 " + chosen.size() + " 首排到当前曲目之后", true);
    }

    /**
     * 这批歌能否从所在歌单移除：本地单随时可以；网易云自建歌单要登录；其余平台与虚拟单不行。
     * 红心歌单里的歌是「取消喜欢」而不是「移除」，所以也不在这里做。
     */
    public boolean canRemove() {
        if (this.playlist == null) return false;
        if (this.playlist.isLocalPlaylist()) return true;
        // 只有自己建的网易云歌单能删歌：收藏来的单子对上游没有写权限，点了也只会失败。
        return this.playlist.getPlatform() == com.muoniumplayer.core.ncm.music.MusicPlatform.NETEASE
                && CloudMusic.likeList != null
                && CloudMusic.profile != null
                && this.playlist.getCreator() != null
                && this.playlist.getCreator().getId() == CloudMusic.profile.getId();
    }

    static void removed(PlayList playlist, Music music, boolean ok) {
        com.muoniumplayer.core.rendering.DownloadDynamicIsland.showModelOperationResult("本地歌单",
                ok ? "已从「" + playlist.getName() + "」移除《" + music.getName() + "》"
                        : "移除失败，请刷新后重试", ok);
        if (ok) refreshLocal(playlist);
    }

    static void refreshLocal(PlayList playlist) {
        NCMScreen screen = NCMScreen.getInstance();
        screen.markDirty();
        if (screen.getCurrentPanel() instanceof PlaylistPanel page && page.playList == playlist)
            page.refreshTracks();
    }

    /** 从所在歌单移除选中的歌。本地单即时生效；网易云等上游逐首确认。 */
    public void remove(List<Music> all, Done done) {
        final List<Music> chosen = this.selectedIn(all);
        if (chosen.isEmpty() || this.playlist == null) return;
        if (this.playlist.isLocalPlaylist()) {
            PlayList target = this.playlist;
            LocalPlaylistStore.edit(() -> LocalPlaylistStore.removeTracks(target, chosen), (removed, failure) -> {
                boolean ok = failure == null && removed > 0;
                if (ok) {
                    if (this.playlist == target) this.exit();
                    refreshLocal(target);
                }
                done.done(ok ? "已从「" + target.getName() + "」移除 " + removed + " 首" : "移除失败，请重试", ok);
            });
            return;
        }
        PlayList target = this.playlist;
        if (!canRemove()) return;
        long owner = NeteaseAccountSession.currentGeneration();
        Set<Music> songs = new LinkedHashSet<>();
        Set<Long> ids = new LinkedHashSet<>();
        for (Music music : chosen) {
            if (music.isNetease() && music.getId() > 0L && ids.add(music.getId())) songs.add(music);
        }
        PlaylistChanges change = PlaylistChanges.beginRemoval(target, songs);
        if (change == null) return;
        boolean favorites = target.getId() == NeteaseLibrary.likedNeteasePlaylistId();
        MultiThreadingUtil.runAsync(() -> {
            String failure = "服务器未确认移除";
            try {
                if (change.current() && owner == NeteaseAccountSession.currentGeneration())
                    failure = NeteaseLibrary.manipulateNeteasePlaylistTracks(target.getId(), new ArrayList<>(ids), false);
            } finally {
                String error = failure;
                MultiThreadingUtil.runOnMainThread(() -> {
                    boolean current = owner == NeteaseAccountSession.currentGeneration();
                    boolean ok = current && error.isEmpty();
                    if (!change.finish(ok, false) || !current) return;
                    if (ok) {
                        if (favorites) NeteaseAccountSession.removeLikes(owner, ids);
                        if (this.playlist == target) this.exit();
                        NCMScreen.getInstance().markDirty();
                    }
                    done.done(ok ? "已从「" + target.getName() + "」移除 " + ids.size() + " 首"
                            : "移除失败：" + error, ok);
                });
            }
        }).whenComplete((unused, failure) -> {
            if (failure != null) MultiThreadingUtil.LOGGER.catching(failure);
        });
    }
}

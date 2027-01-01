package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.LocalPlaylistStore;
import com.muoniumplayer.core.screens.ncm.LibraryPicker;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌曲操作菜单（SPlayer 的 {@code useTrackMenu}）：歌曲行右键与播放栏「喜欢」旁的「…」共用这一份。
 *
 * <p>每一项都按<b>这首歌所在平台此刻真实具备的能力</b>决定出不出现，而不是出现后点了没反应：
 * 不支持收藏的平台不出「喜欢」，不支持写歌单的平台不出「添加到歌单」，不在可编辑歌单里的歌
 * 不出「从歌单移除」。换源是本模组原有的右键动作，现在作为列表菜单的第一项保留；中键选词不变。</p>
 */
public final class TrackMenu {

    private TrackMenu() {
    }

    /** 菜单弹出的位置：决定「播放」「下一首播放」「从歌单移除」这些与上下文绑定的动作出不出现。 */
    public enum Where {
        /** 歌曲列表里的一行：有所属歌单，可以从中移除。 */
        LIST,
        /** 播放栏：正在播的这一首，没有「播放」「下一首播放」，也不属于任何一张单。 */
        PLAYER_BAR
    }

    /** 这首歌能否写进歌单：与歌曲行上那颗「加入歌单」同一口径（云歌单按平台，任何源的歌都能进本地单）。 */
    public static boolean canAddToPlaylist(Music music) {
        return music != null && (music.isNetease() || music.isQQ() || music.isKuGou()
                || music.isBodian() || LocalPlaylistStore.hasAny());
    }

    /** 列表里的这一行能否从它所在的歌单移除（本地单、波点自建单）。 */
    public static boolean canRemoveFromPlaylist(PlayList playlist) {
        if (playlist == null) return false;
        return MusicWidget.canRemoveFromPlaylist(playlist);
    }

    /**
     * 组装菜单项，顺序与分组沿用 SPlayer 的 {@code useTrackMenu}：播放类 → 添加到歌单 →
     * 从歌单移除 → 同名搜索 → 更多操作。换源是本模组自己的能力，接在「添加到歌单」那一组后面；
     * 原先它独占右键，现在是菜单里的一项。
     *
     * @param music    操作的歌曲
     * @param where    弹出位置
     * @param playlist 列表行所在的歌单；播放栏传 {@code null}
     * @param index    列表行在歌单里的序号；播放栏传 0
     * @return 按显示顺序排列的菜单项；没有任何可用项时为空列表
     */
    public static List<DropdownMenu.Item> items(Music music, Where where, PlayList playlist, int index) {
        List<DropdownMenu.Item> items = new ArrayList<>();
        if (music == null) return items;
        // SPlayer 的 hidePlayActions：播放栏是「正在播的这一首」，播放类动作没有意义。
        boolean playActions = where == Where.LIST;

        if (playActions) {
            items.add(DropdownMenu.Item.item(SPlayerIcons.PLAY, "播放", () -> play(music, playlist, index)));
            // 排队成功由 playNext 自己报「已加入下一首播放 · 歌名 · 下一首就播…」，这里不再另弹一条。
            // 当前没有在播的歌时它不排队、直接起播（showQueuedNextStarted 是空的，不另报）。
            items.add(DropdownMenu.Item.item(SPlayerIcons.LIST_MUSIC, "下一首播放", () -> CloudMusic.playNext(music)));
        }
        if (music.isLocal()) {
            var library = com.muoniumplayer.core.ncm.music.library.MusicLibrary.instance();
            String key = music.getSourceId();
            var indexed = com.muoniumplayer.core.ncm.music.library.LibraryLocations.track(key);
            if (indexed != null) {
                if (!indexed.available()) items.add(DropdownMenu.Item.item(SPlayerIcons.FOLDER, "重新定位文件",
                        () -> LibraryPicker.relocate(indexed)));
                if (library.hasMetadata(key)) {
                    items.add(DropdownMenu.Item.item(SPlayerIcons.REFRESH, "恢复原始标签", () ->
                            NCMScreen.getInstance().openConfirmation("恢复原始标签？", "将清除这首歌在资料库里保存的在线补全信息。",
                                    "恢复", () -> {
                                        if (!library.metadata(indexed, null))
                                            DownloadDynamicIsland.showModelOperationResult("资料库", "请稍后重试", false);
                                    })));
                } else if (indexed.available()) {
                    items.add(DropdownMenu.Item.item(SPlayerIcons.SEARCH, "在线补全信息",
                            () -> NCMScreen.getInstance().setCurrentPanel(new LibraryMatchPanel(indexed))));
                }
                if (indexed.available()) items.add(DropdownMenu.Item.submenu(SPlayerIcons.FOLDER, "本地歌词与封面",
                        DropdownMenu.Item.item(SPlayerIcons.MUSIC, "指定歌词文件", () -> LibraryPicker.attach(key, false)),
                        DropdownMenu.Item.item(SPlayerIcons.DISC, "指定封面图片", () -> LibraryPicker.attach(key, true)),
                        DropdownMenu.Item.item(SPlayerIcons.REFRESH, "恢复自动读取歌词", () -> library.attachments().select(key, false, null)),
                        DropdownMenu.Item.item(SPlayerIcons.REFRESH, "恢复自动读取封面", () -> library.attachments().select(key, true, null))));
                items.add(DropdownMenu.Item.item(SPlayerIcons.MUSIC, "本地文件信息",
                        () -> NCMScreen.getInstance().openConfirmation(indexed.title(), indexed.path()
                                + " · " + indexed.size() + " 字节" + (indexed.available() ? "" : " · 文件失效"),
                                "确定", () -> {})));
            }
            if (library.ready()) {
                items.add(DropdownMenu.Item.item(SPlayerIcons.HEART,
                        library.favorites().contains(key) ? "取消资料库收藏" : "收藏到资料库",
                        () -> library.favorite(key)));
            }
        }
        boolean sharedSelection = playlist != null && playlist.isReadOnlySelection();
        if (!sharedSelection && canAddToPlaylist(music)) {
            // SPlayer：addToPlaylist 的 separator 取 showPlay —— 没有播放类动作时它就是第一项，不画线。
            DropdownMenu.Item add = playActions
                    ? DropdownMenu.Item.separated(SPlayerIcons.LIST_PLUS, "添加到歌单",
                    () -> NCMScreen.getInstance().openAddToPlaylist(music))
                    : DropdownMenu.Item.item(SPlayerIcons.LIST_PLUS, "添加到歌单",
                    () -> NCMScreen.getInstance().openAddToPlaylist(music));
            items.add(add);
        }
        if (playActions) {
            // 换源：本模组原有右键动作，整合进菜单，与「添加到歌单」同一组（都作用于这首歌的来源）。
            if (!sharedSelection && !music.isLocal()) items.add(DropdownMenu.Item.item(SPlayerIcons.SHUFFLE, "换源",
                    () -> CrossSourceSwitcher.requestManualSwitch(music, playlist, index)));
            if (!sharedSelection && canRemoveFromPlaylist(playlist)) {
                items.add(DropdownMenu.Item.separated(SPlayerIcons.MINUS, "从歌单移除",
                        () -> removeFromPlaylist(music, playlist)));
            }
        }
        if (!playActions) {
            // 播放栏专属：输出信息与播放速度。参考 SPlayer 的 Toolbar「更多」菜单顺序。
            items.add(DropdownMenu.Item.separated(SPlayerIcons.AUDIO_LINES, "输出信息",
                    () -> NCMScreen.getInstance().openOutputInfo()));
            items.add(DropdownMenu.Item.separated(SPlayerIcons.GAUGE, "播放速度",
                    () -> NCMScreen.getInstance().openPlaybackSpeed()));
            items.add(DropdownMenu.Item.item(SPlayerIcons.AUDIO_LINES, "重载音频输出",
                    CloudMusic::reloadAudioOutputAsync));
        }
        items.add(DropdownMenu.Item.separated(SPlayerIcons.SEARCH, "同名搜索",
                () -> NCMScreen.getInstance().searchSameName(music)));

        // SPlayer 的「更多操作」子菜单：复制歌曲名称 / 复制歌曲 ID / 分享歌曲链接。本项目没有评论功能，
        // 所以不出「歌曲评论」——不留点了没反应的入口。
        List<DropdownMenu.Item> more = new ArrayList<>();
        more.add(DropdownMenu.Item.item(SPlayerIcons.COPY, "复制歌曲名称",
                () -> copy(music.getName(), "已复制歌曲名称")));
        if (!music.isLocal()) {
            more.add(DropdownMenu.Item.item(SPlayerIcons.COPY, "复制歌曲 ID",
                    () -> copy(music.getSourceId(), "已复制歌曲 ID")));
        }
        String shareUrl = shareUrl(music);
        if (shareUrl != null) {
            more.add(DropdownMenu.Item.item(SPlayerIcons.COPY, "分享歌曲链接", () -> copy(shareUrl, "已复制歌曲链接")));
        }
        if (!more.isEmpty()) {
            items.add(DropdownMenu.Item.submenu(SPlayerIcons.ELLIPSIS, "更多操作",
                    more.toArray(new DropdownMenu.Item[0])));
        }
        return items;
    }

    /**
     * 在线平台的歌曲网页链接（SPlayer {@code getTrackShareUrl} 的三个平台与格式）。
     * 只有网易、QQ、酷狗有可核实的格式；其余平台返回 {@code null}，菜单里就不出「分享歌曲链接」。
     *
     * <p>拼链接一律用 {@code getSourceId()}：非网易平台的 {@code getId()} 是本地的稳定哈希而不是平台 id，
     * 拿去拼会得到错的地址。{@code getSourceId()} 对网易是歌曲 id（为空时退化成 {@code id} 的字符串）、
     * QQ 是 songmid、酷狗是 hash。</p>
     */
    public static String shareUrl(Music music) {
        if (music == null || music.isLocal()) return null;
        String sourceId = music.getSourceId();
        if (sourceId == null || sourceId.trim().isEmpty() || music.getId() <= 0L) return null;
        String id = sourceId.trim();
        if (music.isNetease()) return "https://music.163.com/#/song?id=" + id;
        if (music.isQQ()) return "https://y.qq.com/n/ryqq_v2/songDetail/" + id;
        if (music.isKuGou()) return "https://www.kugou.com/mixsong/" + id + ".html";
        return null;
    }

    /** 右键菜单头部的封面 + 歌名 + 歌手。 */
    public static DropdownMenu.Header header(Music music) {
        return new DropdownMenu.Header(music.getSmallCoverLocation(), music.getName(), music.getArtistsName());
    }

    static void play(Music music, PlayList playlist, int index) {
        if (playlist == null) return;
        CloudMusic.currentPlaylistContext = playlist.isSearchMode() ? null : playlist;
        if (playlist.isPersonalFm()) {
            CloudMusic.playFm(playlist.getMusics(), index);
        } else if (playlist.isSearchResultList()) {
            CloudMusic.playFromSearchSelection(music, playlist.getMusics(), index);
        } else {
            CloudMusic.playPlaylist(playlist, index);
        }
    }

    /**
     * 从歌单移除。本地单直接改本地文件；波点自建单写回云端并等上游确认。复用歌曲行「✕」的既有路径，
 * 结果提示与成功后的刷新口径完全一致。
     */
    private static void removeFromPlaylist(Music music, PlayList playlist) {
        NCMScreen screen = NCMScreen.getInstance();
        if (playlist.isLocalPlaylist()) {
            LocalPlaylistStore.edit(() -> LocalPlaylistStore.removeTrack(playlist, music),
                    (removed, failure) -> TrackBatch.removed(playlist, music, Boolean.TRUE.equals(removed)));
            return;
        }
        removeBodianTrack(music, playlist);
    }

    static void removeBodianTrack(Music music, PlayList playlist) {
        var change = com.muoniumplayer.core.ncm.music.library.PlaylistChanges.begin(playlist, music);
        if (change == null) return;
        MultiThreadingUtil.runAsync(() -> {
            boolean saved = false;
            try {
                saved = change.current() && com.muoniumplayer.core.ncm.bodian.BodianMusicService.removeTrackFromPlaylist(
                        playlist.getPlatformPlaylistId(), music.getSourceId());
            } finally {
                boolean removed = saved;
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!change.finish(removed, false)) return;
                    NCMScreen screen = NCMScreen.getInstance();
                    DownloadDynamicIsland.showModelOperationResult("波点音乐歌单",
                            removed ? "已从「" + playlist.getName() + "」移除《" + music.getName() + "》"
                                    : "移除失败：上游未确认写入", removed);
                    if (removed && screen.getCurrentPanel() instanceof PlaylistPanel page
                            && page.playList == playlist) page.refreshTracks();
                });
            }
        });
    }

    private static void copy(String text, String doneMessage) {
        if (text == null || text.isEmpty()) return;
        KeyboardUtils.setClipboardString(text);
        DownloadDynamicIsland.showModelOperationResult("已复制到剪贴板", doneMessage, true);
    }

    /**
     * 歌曲行右键：在鼠标落点弹出菜单。{@code localX}/{@code localY} 是行控件回调给的<b>行内</b>坐标；
     * {@code AbstractWidget#getX()} 已是屏幕坐标，两者相加就是指针在屏幕上的位置。
     */
    public static void showOnRow(DropdownMenu menu, Music music, PlayList playlist, int index,
                                 AbstractWidget<?> row, double localX, double localY) {
        List<DropdownMenu.Item> items = items(music, Where.LIST, playlist, index);
        if (items.isEmpty()) return;
        menu.showAtScreen(() -> items, header(music), row.getX() + localX, row.getY() + localY);
    }
}

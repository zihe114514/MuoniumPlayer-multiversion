package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.library.ImportedPlaylistStore;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.library.LocalPlaylistStore;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.FoliaLucideIcons;
import com.muoniumplayer.core.rendering.FontelloIcons;
import com.muoniumplayer.core.rendering.MusicBrandIcons;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.PlayerWarmup;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.List;
import java.util.Map;

/** 按音源组装侧栏内容。行的注册、选中和转场由 NavigateBar 统一管理。 */
final class SidebarSections {
    private final NavigateBar bar;

    SidebarSections(NavigateBar bar) {
        this.bar = bar;
    }

    void populate() {
        addHomeAndStats();
        MusicPlatform platform = MusicServices.getCurrentPlatform();
        addDiscovery(platform);
        addLibraryLinks(SidebarLibrary.usesNeteaseLibrary(platform));
        addLocalPlaylists();
        addAccountPlaylists(platform);
    }

    private void addHomeAndStats() {
        {
            PlaylistItem item = new PlaylistItem("A",
                    () -> "主页", () -> {
                        NCMScreen screen = NCMScreen.getInstance();
                        NCMPanel current = screen.getCurrentPanel();
                        if (current instanceof HomePanel && ((HomePanel) current).isDefaultHomePage()) return;
                        screen.openHome();
                    });
            item.setSelected(true);
            bar.registerHome(item);

            item.setShouldOverrideMouseCursor(true);

            bar.transitions.addSidebarRow("nav:home", item);
        }

        {
            PlaylistItem stats = PlaylistItem.withLucideIcon(SPlayerIcons.CHART_PIE,
                    () -> "统计", () -> {
                        NCMScreen screen = NCMScreen.getInstance();
                        if (screen.getCurrentPanel() instanceof StatisticsPanel) return;
                        screen.openStatistics();
                    });
            bar.transitions.addSidebarRow("nav:stats", stats);
        }
    }

    private void addDiscovery(MusicPlatform platform) {
        boolean qqMode = platform == MusicPlatform.QQ;
        boolean kugouMode = platform == MusicPlatform.KUGOU;
        boolean youtubeMode = platform == MusicPlatform.YOUTUBE;
        boolean bilibiliMode = platform == MusicPlatform.BILIBILI;
        boolean qishuiMode = platform == MusicPlatform.QISHUI;
        boolean bodianMode = platform == MusicPlatform.BODIAN;
        boolean spotifyMode = platform == MusicPlatform.SPOTIFY;
        boolean appleMode = platform == MusicPlatform.APPLE;
        NavigateBar.SectionHeader lblDiscovery = new NavigateBar.SectionHeader(
                qishuiMode ? "汽水音乐" : bodianMode ? "波点音乐" : bilibiliMode ? "哔哩哔哩" : youtubeMode ? "YouTube Music"
                        : kugouMode ? "酷狗音乐发现" : spotifyMode ? "Spotify"
                        : appleMode ? "Apple Music"
                        : qqMode ? "QQ 音乐发现" : "网易云发现", true);
        bar.transitions.addSidebarSection("section:discovery", lblDiscovery);

        // 卡片墙和歌曲列表各自在目标页面加载，历史中只保留目标页。
        if (!youtubeMode && !bilibiliMode && !qishuiMode && !bodianMode && !spotifyMode) {
            bar.transitions.addSidebarRow("nav:chart", new PlaylistItem(FontelloIcons.LEADERBOARD, FontManager.fontello16,
                    () -> "排行榜", () -> {
                if (qqMode) {
                    NCMScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "排行榜", SPlayerIcons.MUSIC, "暂无排行榜数据", () -> {
                                List<PlayList> cards = NeteaseDiscoveryPanel.loadQQTopListsCardItems();
                                return cards.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(cards, "QQ 音乐榜单 · " + cards.size());
                            }));
                } else if (kugouMode) {
                    NCMScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "排行榜", SPlayerIcons.MUSIC, "暂无排行榜数据", () -> {
                                List<PlayList> ranks = KuGouMusicService.rankPlaylists();
                                return ranks == null || ranks.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(ranks, "酷狗榜单 · " + ranks.size());
                            }));
                } else if (appleMode) {
                    NCMScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "排行榜", SPlayerIcons.MUSIC, "暂无排行榜数据", () -> {
                                List<PlayList> cards = com.muoniumplayer.core.ncm.apple.chart.AppleChartCards.chartCards();
                                return cards == null || cards.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(cards, "Apple Music 排行榜 · " + cards.size());
                            }));
                } else {
                    NCMScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "排行榜", SPlayerIcons.MUSIC, "暂无排行榜数据", () -> {
                                List<PlayList> cards = NeteaseDiscoveryPanel.loadTopListsCardItems();
                                return cards.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(cards, "排行榜 · " + cards.size());
                            }));
                }
            }));
        }
        addRadioEntries(qqMode, qishuiMode);
        addSourceEntries(platform);
    }

    private void addRadioEntries(boolean qqMode, boolean qishuiMode) {
        if (qqMode) {
            bar.transitions.addSidebarRow("nav:radio", new PlaylistItem("台", FontManager.pf12bold,
                    () -> "电台", () -> NCMScreen.getInstance().setCurrentPanel(new RadioHubPanel())));
            bar.transitions.addSidebarRow("nav:fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM,
                    FontManager.musicBrand16,
                    () -> "私人 FM", () -> NCMScreen.getInstance()
                    .setCurrentPanel(new PersonalFmPanel())));
        }
        if (qishuiMode) {
            bar.transitions.addSidebarRow("nav:qishui-radio", new PlaylistItem("台", FontManager.pf12bold,
                    () -> "电台", () -> NCMScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "汽水电台", SPlayerIcons.RADIO, "暂无汽水电台内容", () -> {
                                List<PlayList> radios = QishuiMusicService.recommendRadios(80);
                                return radios.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(radios, "汽水电台 · " + radios.size());
                            }))));
        }
    }

    private void addSourceEntries(MusicPlatform platform) {
        boolean kugouMode = platform == MusicPlatform.KUGOU;
        boolean neteaseMode = SidebarLibrary.usesNeteaseLibrary(platform);
        boolean qishuiMode = platform == MusicPlatform.QISHUI;
        boolean spotifyMode = platform == MusicPlatform.SPOTIFY;
        if (kugouMode) {
            bar.transitions.addSidebarRow("nav:recent", new PlaylistItem("D",
                    () -> "最近播放", () -> NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "最近播放", SPlayerIcons.HISTORY, "暂无最近播放记录或登录状态已失效",
                            NeteaseDiscoveryPanel::loadKuGouRecentSongsPlaylist))).withSPlayerIcon(SPlayerIcons.HISTORY));
            bar.transitions.addSidebarRow("nav:daily", new PlaylistItem("每", FontManager.pf12bold,
                    () -> "每日推荐", () -> NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "每日推荐", SPlayerIcons.MUSIC, "酷狗每日推荐暂无内容",
                            NeteaseDiscoveryPanel::loadKuGouDailyPlaylist))));
            bar.transitions.addSidebarRow("nav:free-listen", new PlaylistItem("免", FontManager.pf12bold,
                    () -> "免费听", () -> NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "酷狗免费听", SPlayerIcons.MUSIC, "酷狗概念版免费听暂无内容",
                            NeteaseDiscoveryPanel::loadKuGouFreeListenPlaylist))));
            bar.transitions.addSidebarRow("nav:fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM, FontManager.musicBrand16,
                    () -> "私人 FM", () -> NCMScreen.getInstance().setCurrentPanel(new PersonalFmPanel())));
        }
        if (neteaseMode) {
            bar.transitions.addSidebarRow("nav:recent", new PlaylistItem("D",
                    () -> "最近播放", () -> NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "最近播放", SPlayerIcons.HISTORY, "暂无最近播放记录或登录状态已失效",
                            NeteaseDiscoveryPanel::loadRecentSongsPlaylist))).withSPlayerIcon(SPlayerIcons.HISTORY));
            bar.transitions.addSidebarRow("nav:radio", new PlaylistItem("台", FontManager.pf12bold,
                    () -> "电台 · 播客", () -> NCMScreen.getInstance().setCurrentPanel(new RadioHubPanel())));
            bar.transitions.addSidebarRow("nav:digital-albums", PlaylistItem.withLucideIcon(FoliaLucideIcons.ALBUM,
                    () -> "已购专辑", () -> NCMScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "已购专辑", SPlayerIcons.DISC, "还没有已购数字专辑", () -> {
                                java.util.Map<Long, Runnable> actions = new java.util.HashMap<>();
                                List<PlayList> cards = NeteaseDiscoveryPanel.loadDigitalAlbumCardItems(actions);
                                return cards.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(cards, "我的数字专辑 · " + cards.size(), actions);
                            }))));
            bar.transitions.addSidebarRow("nav:netease-cloud", PlaylistItem.withLucideIcon(FoliaLucideIcons.CLOUD_DOWNLOAD,
                    () -> "音乐云盘", () -> NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "音乐云盘", SPlayerIcons.FOLDER, "音乐云盘暂无歌曲",
                            NeteaseDiscoveryPanel::loadCloudSongsPlaylist))));
            bar.transitions.addSidebarRow("nav:fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM, FontManager.musicBrand16,
                    () -> "私人 FM", () -> NCMScreen.getInstance().setCurrentPanel(new PersonalFmPanel())));
        }
        if (qishuiMode) {
            bar.transitions.addSidebarRow("nav:qishui-recent", new PlaylistItem("D",
                    () -> "最近播放", () -> NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "最近播放", SPlayerIcons.HISTORY, "暂无最近播放记录或登录状态已失效",
                            NeteaseDiscoveryPanel::loadQishuiRecentSongsPlaylist))).withSPlayerIcon(SPlayerIcons.HISTORY));
            // 汽水发现流与私人 FM 同构（上报已听 → 无限续个性化流），复用同一面板。
            // 面板里的模式选择器在汽水下不生效——发现流没有模式参数，状态文案会说明。
            bar.transitions.addSidebarRow("nav:qishui-fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM,
                    FontManager.musicBrand16,
                    () -> "发现流 FM", () -> NCMScreen.getInstance().setCurrentPanel(new PersonalFmPanel())));
        }
        if (spotifyMode) {
            // Spotify 的设备控制：遥控 / 接管账号里正在播放的 Spotify 客户端
            //（Web API 客户端控制，见 SpotifyConnectSheet 与 SpotifyConnectMirror）。
            bar.transitions.addSidebarRow("nav:spotify-devices", new PlaylistItem("控", FontManager.pf12bold,
                    () -> "设备控制", () -> NCMScreen.getInstance().openSpotifyConnectSheet()));
        }
    }

    private void addLibraryLinks(boolean neteaseMode) {
        // 固定栏目（SPlayer 的 sidebarNav：首页 … 统计 / 我喜欢的音乐 / 我的收藏 / 我的云盘 …）。
        // 这两行不属于任何平台：网易云、QQ、酷狗还是别的源，它们都在同一个位置。它们是「页面」而
        // 不是「某张歌单」—— 行上不挂 PlayList，内容由各自的面板按当前平台去取。
        // 「我喜欢的音乐」：行尾一颗心动模式按钮（SPlayer renderHeartModeTrailing）。
        // 心动模式走的是网易云智能播放接口，所以只有网易云源下才出这颗按钮；行本身任何源都在。
        PlaylistItem liked = PlaylistItem.withLucideIcon(SPlayerIcons.HEART,
                () -> "我喜欢的音乐", () -> NCMScreen.getInstance().openLikedMusic());
        liked.setShouldOverrideMouseCursor(true);
        if (neteaseMode) liked.withHeartModeTrailing();
        bar.transitions.addSidebarRow("nav:liked", liked);

        PlaylistItem favorites = PlaylistItem.withLucideIcon(SPlayerIcons.STAR,
                () -> "我的收藏", () -> NCMScreen.getInstance().openFavorites());
        favorites.setShouldOverrideMouseCursor(true);
        bar.transitions.addSidebarRow("nav:favorites", favorites);
    }

    private void addLocalPlaylists() {
        // 「Mu本地歌单」独立成栏，排在账号歌单之上：这一栏里的单子只活在本机 —— 上面几张是用户
        // 自己新建的（连曲目一起存），下面几张是粘贴链接带进来的引用。标题行右侧那颗「＋」开建单页，
        // 建单页里另有一颗「从链接导入」：建单和导入回答的是同一个问题，不必各占一个入口。
        // 标题行右侧那颗「＋」开建单页（SPlayer「我的歌单」分组头的同款 26px 圆按钮）。
        NavigateBar.SectionHeader importHeader = new NavigateBar.SectionHeader("Mu本地歌单", true)
                .withAction(SPlayerIcons.PLUS, () -> NCMScreen.getInstance().openPlaylistCreate());
        bar.transitions.addSidebarSection("section:local", importHeader);

        // 自建单排在前、导入引用排在后：前者是「我造的容器」，后者是「别人家的单子借个座」。
        // 两者点开都是 PlaylistPanel，右键都只动本机 —— 差别只在曲目是存下来的还是要回上游拉的。
        if (!PlayerWarmup.localRowsReady()) return;
        List<PlayList> localPlaylists = LocalPlaylistStore.list();
        List<PlayList> importedPlaylists = ImportedPlaylistStore.list();
        if (localPlaylists.isEmpty() && importedPlaylists.isEmpty()) {
            PlaylistItem hint = new PlaylistItem("·",
                    () -> "点「＋」新建一张",
                    () -> NCMScreen.getInstance().openPlaylistCreate());
            hint.setShouldOverrideMouseCursor(true);
            bar.transitions.addSidebarRow("hint:local-empty", hint);
        }
        for (PlayList ready : localPlaylists) {
            PlaylistItem item = playlistItem(ready);
            item.setOnSecondaryClick(() -> removeLocalPlaylist(ready));
            bar.transitions.addSidebarRow(NavigateBar.playlistRowKey("local", ready), item);
        }
        for (PlayList ready : importedPlaylists) {
            PlaylistItem item = playlistItem(ready);
            item.setOnSecondaryClick(() -> removeImportedPlaylist(ready));
            bar.transitions.addSidebarRow(NavigateBar.playlistRowKey("imported", ready), item);
        }
    }

    private PlaylistItem playlistItem(PlayList ready) {
        PlaylistItem item = new PlaylistItem("D",
                ready::getName,
                () -> NCMScreen.getInstance().setCurrentPanel(new PlaylistPanel(ready)));
        item.setPlaylist(ready);
        item.setShouldOverrideMouseCursor(true);
        bar.registerPlaylist(item);
        return item;
    }

    static void refreshLibrary() {
        MultiThreadingUtil.runOnMainThread(() -> NCMScreen.getInstance().markDirty());
    }

    private void addAccountPlaylists(MusicPlatform platform) {
        NavigateBar.SectionHeader playlistsHeader = new NavigateBar.SectionHeader("我的账号歌单", true);
        bar.transitions.addSidebarSection("section:account", playlistsHeader);
        addAccountActions(platform);
        // 空闲预热只读现有快照，真正显示后再补缺失的账号歌单。
        boolean visible = NCMScreen.getInstance().isHostOpen();
        if (!visible) bar.deferredLibrary = platform;
        SidebarLibrary library = SidebarLibrary.load(platform, visible ? SidebarSections::refreshLibrary : null);
        for (PlayList playList : library.account()) {
            bar.transitions.addSidebarRow(NavigateBar.playlistRowKey("account", playList), playlistItem(playList));
        }
        if (library.status() != null) {
            String status = library.status();
            PlaylistItem statusItem = new PlaylistItem("·",
                    () -> status,
                    () -> NCMScreen.getInstance().openAccountManager());
            statusItem.setShouldOverrideMouseCursor(true);
            bar.transitions.addSidebarRow("status:" + status, statusItem);
        }
        NavigateBar.SectionHeader lblSubscribed = new NavigateBar.SectionHeader("收藏歌单", true);
        lblSubscribed.setHidden(!SidebarLibrary.usesNeteaseLibrary(platform));
        bar.transitions.addSidebarSection("section:subscribed", lblSubscribed);
        for (PlayList playList : library.subscribed()) {
            bar.transitions.addSidebarRow(NavigateBar.playlistRowKey("subscribed", playList), playlistItem(playList));
        }
    }

    private void addAccountActions(MusicPlatform platform) {
        if (platform == MusicPlatform.QISHUI) {
            if (MusicServices.isLoggedIn(MusicPlatform.QISHUI)) {
                // 账号歌单不再独占一行跳到二级页：走快照异步加载，
                // 直接摊在下面「我的账号歌单」栏里（与 QQ / 酷狗一致）。
                // 「我收藏的歌曲」那一行由上面的固定栏目「我喜欢的音乐」接管（同一份数据），不再重复出。
                // 云歌单建单入口：写请求经本机签名后端落在汽水账号里，建好直接进详情页。
                PlaylistItem cloudCreate = new PlaylistItem("+",
                        () -> "新建云歌单",
                        () -> NCMScreen.getInstance().openQishuiCloudPlaylistCreate());
                cloudCreate.setShouldOverrideMouseCursor(true);
                bar.transitions.addSidebarRow("nav:qishui-cloud-create", cloudCreate);
            } else {
                PlaylistItem login = new PlaylistItem("·",
                        () -> "登录可同步账号歌单",
                        () -> NCMScreen.getInstance().openAccountManager());
                login.setShouldOverrideMouseCursor(true);
                bar.transitions.addSidebarRow("nav:qishui-login", login);
            }
        }

        if (platform == MusicPlatform.QQ && MusicServices.isLoggedIn(MusicPlatform.QQ)) {
            PlaylistItem qqCreate = new PlaylistItem("+",
                    () -> "新建 QQ 音乐歌单",
                    () -> NCMScreen.getInstance().openPlaylistCreate());
            qqCreate.setShouldOverrideMouseCursor(true);
            bar.transitions.addSidebarRow("nav:qq-playlist-create", qqCreate);
        }

        if (platform == MusicPlatform.BODIAN && MusicServices.isLoggedIn(MusicPlatform.BODIAN)) {
            PlaylistItem bodianCreate = new PlaylistItem("+",
                    () -> "新建波点云歌单",
                    () -> NCMScreen.getInstance().openPlaylistCreate());
            bodianCreate.setShouldOverrideMouseCursor(true);
            bar.transitions.addSidebarRow("nav:bodian-playlist-create", bodianCreate);
        }
    }

    /** 移除一条本地导入的歌单引用（右键触发）；不影响上游，也不涉及账号。 */
    private void removeImportedPlaylist(PlayList playlist) {
        ImportedPlaylistStore.remove(playlist);
        NCMScreen.getInstance().markDirty();
        DownloadDynamicIsland.showModelOperationResult("导入歌单",
                "已移除「" + (playlist.getName() == null || playlist.getName().isEmpty()
                        ? playlist.getPlatformPlaylistId() : playlist.getName()) + "」", true);
    }

    /**
     * 删掉一张自建本地单（右键触发）。和上面那条的区别只在代价：导入的单子这里断的只是一个引用，
     * 本地单的曲目本来就只存在这份 JSON 里，删了就真没了。正打开着的那页不受影响 —— 它握着的是
     * {@link PlayList} 对象本身，曲目列表挂在对象上，不在这张表里也照样能放完。
     */
    private void removeLocalPlaylist(PlayList playlist) {
        LocalPlaylistStore.edit(() -> {
            LocalPlaylistStore.remove(playlist);
            return true;
        }, (ok, failure) -> {
            if (failure == null) NCMScreen.getInstance().markDirty();
            DownloadDynamicIsland.showModelOperationResult("本地歌单", failure == null
                    ? "已删除「" + playlist.getName() + "」及其 " + playlist.getMusics().size() + " 首曲目"
                    : "删除失败，请检查磁盘后重试", failure == null);
        });
    }
}

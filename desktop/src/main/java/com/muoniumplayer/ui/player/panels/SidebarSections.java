package com.muoniumplayer.ui.player.panels;

import com.muoniumplayer.render.assets.FontManager;
import com.muoniumplayer.source.kugou.KuGouMusicService;
import com.muoniumplayer.player.MusicPlatform;
import com.muoniumplayer.player.MusicServices;
import com.muoniumplayer.source.qishui.QishuiMusicService;
import com.muoniumplayer.player.model.Music;
import com.muoniumplayer.player.model.PlayList;
import com.muoniumplayer.render.FoliaLucideIcons;
import com.muoniumplayer.render.FontelloIcons;
import com.muoniumplayer.render.MusicBrandIcons;
import com.muoniumplayer.render.SPlayerIcons;
import com.muoniumplayer.ui.player.NCMPanel;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.util.other.multithreading.MultiThreadingUtil;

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
        addAccountPlaylists(platform);
    }

    private void addHomeAndStats() {
        {
            PlaylistItem item = new PlaylistItem("A",
                    () -> "主页", () -> {
                        PlayerScreen screen = PlayerScreen.getInstance();
                        NCMPanel current = screen.getCurrentPanel();
                        if (current instanceof HomePanel && ((HomePanel) current).isDefaultHomePage()) return;
                        screen.openHome();
                    });
            item.setSelected(true);
            bar.registerHome(item);

            item.setShouldOverrideMouseCursor(true);

            bar.transitions.addSidebarRow("nav:home", item);
        }

        PlaylistItem library = PlaylistItem.withLucideIcon(SPlayerIcons.LIBRARY,
                () -> "资料库", () -> {
                    PlayerScreen screen = PlayerScreen.getInstance();
                    if (!(screen.getCurrentPanel() instanceof LibraryPanel)) screen.setCurrentPanel(new LibraryPanel());
                });
        bar.transitions.addSidebarRow("nav:library", library);

        {
            PlaylistItem stats = PlaylistItem.withLucideIcon(SPlayerIcons.CHART_PIE,
                    () -> "统计", () -> {
                        PlayerScreen screen = PlayerScreen.getInstance();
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
                    PlayerScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "排行榜", SPlayerIcons.MUSIC, "暂无排行榜数据", () -> {
                                List<PlayList> cards = NeteaseDiscoveryPanel.loadQQTopListsCardItems();
                                return cards.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(cards, "QQ 音乐榜单 · " + cards.size());
                            }));
                } else if (kugouMode) {
                    PlayerScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "排行榜", SPlayerIcons.MUSIC, "暂无排行榜数据", () -> {
                                List<PlayList> ranks = KuGouMusicService.rankPlaylists();
                                return ranks == null || ranks.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(ranks, "酷狗榜单 · " + ranks.size());
                            }));
                } else if (appleMode) {
                    PlayerScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "排行榜", SPlayerIcons.MUSIC, "暂无排行榜数据", () -> {
                                List<PlayList> cards = com.muoniumplayer.source.apple.chart.AppleChartCards.chartCards();
                                return cards == null || cards.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(cards, "Apple Music 排行榜 · " + cards.size());
                            }));
                } else {
                    PlayerScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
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
                    () -> "电台", () -> PlayerScreen.getInstance().setCurrentPanel(new RadioHubPanel())));
            bar.transitions.addSidebarRow("nav:fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM,
                    FontManager.musicBrand16,
                    () -> "私人 FM", () -> PlayerScreen.getInstance()
                    .setCurrentPanel(new PersonalFmPanel())));
        }
        if (qishuiMode) {
            bar.transitions.addSidebarRow("nav:qishui-radio", new PlaylistItem("台", FontManager.pf12bold,
                    () -> "电台", () -> PlayerScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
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
                    () -> "最近播放", () -> PlayerScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "最近播放", SPlayerIcons.HISTORY, "暂无最近播放记录或登录状态已失效",
                            NeteaseDiscoveryPanel::loadKuGouRecentSongsPlaylist))).withSPlayerIcon(SPlayerIcons.HISTORY));
            bar.transitions.addSidebarRow("nav:daily", new PlaylistItem("每", FontManager.pf12bold,
                    () -> "每日推荐", () -> PlayerScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "每日推荐", SPlayerIcons.MUSIC, "酷狗每日推荐暂无内容",
                            NeteaseDiscoveryPanel::loadKuGouDailyPlaylist))));
            bar.transitions.addSidebarRow("nav:free-listen", new PlaylistItem("免", FontManager.pf12bold,
                    () -> "免费听", () -> PlayerScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "酷狗免费听", SPlayerIcons.MUSIC, "酷狗概念版免费听暂无内容",
                            NeteaseDiscoveryPanel::loadKuGouFreeListenPlaylist))));
            bar.transitions.addSidebarRow("nav:fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM, FontManager.musicBrand16,
                    () -> "私人 FM", () -> PlayerScreen.getInstance().setCurrentPanel(new PersonalFmPanel())));
        }
        if (neteaseMode) {
            bar.transitions.addSidebarRow("nav:recent", new PlaylistItem("D",
                    () -> "最近播放", () -> PlayerScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "最近播放", SPlayerIcons.HISTORY, "暂无最近播放记录或登录状态已失效",
                            NeteaseDiscoveryPanel::loadRecentSongsPlaylist))).withSPlayerIcon(SPlayerIcons.HISTORY));
            bar.transitions.addSidebarRow("nav:radio", new PlaylistItem("台", FontManager.pf12bold,
                    () -> "电台 · 播客", () -> PlayerScreen.getInstance().setCurrentPanel(new RadioHubPanel())));
            bar.transitions.addSidebarRow("nav:digital-albums", PlaylistItem.withLucideIcon(FoliaLucideIcons.ALBUM,
                    () -> "已购专辑", () -> PlayerScreen.getInstance().setCurrentPanel(HomePanel.asyncCards(
                            "已购专辑", SPlayerIcons.DISC, "还没有已购数字专辑", () -> {
                                java.util.Map<Long, Runnable> actions = new java.util.HashMap<>();
                                List<PlayList> cards = NeteaseDiscoveryPanel.loadDigitalAlbumCardItems(actions);
                                return cards.isEmpty() ? null
                                        : new HomePanel.AsyncCardsResult(cards, "我的数字专辑 · " + cards.size(), actions);
                            }))));
            bar.transitions.addSidebarRow("nav:netease-cloud", PlaylistItem.withLucideIcon(FoliaLucideIcons.CLOUD_DOWNLOAD,
                    () -> "音乐云盘", () -> PlayerScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "音乐云盘", SPlayerIcons.FOLDER, "音乐云盘暂无歌曲",
                            NeteaseDiscoveryPanel::loadCloudSongsPlaylist))));
            bar.transitions.addSidebarRow("nav:fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM, FontManager.musicBrand16,
                    () -> "私人 FM", () -> PlayerScreen.getInstance().setCurrentPanel(new PersonalFmPanel())));
        }
        if (qishuiMode) {
            bar.transitions.addSidebarRow("nav:qishui-recent", new PlaylistItem("D",
                    () -> "最近播放", () -> PlayerScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                            "最近播放", SPlayerIcons.HISTORY, "暂无最近播放记录或登录状态已失效",
                            NeteaseDiscoveryPanel::loadQishuiRecentSongsPlaylist))).withSPlayerIcon(SPlayerIcons.HISTORY));
            // 汽水发现流与私人 FM 同构（上报已听 → 无限续个性化流），复用同一面板。
            // 面板里的模式选择器在汽水下不生效——发现流没有模式参数，状态文案会说明。
            bar.transitions.addSidebarRow("nav:qishui-fm", new PlaylistItem(MusicBrandIcons.PERSONAL_FM,
                    FontManager.musicBrand16,
                    () -> "发现流 FM", () -> PlayerScreen.getInstance().setCurrentPanel(new PersonalFmPanel())));
        }
        if (spotifyMode) {
            // Spotify 的设备控制：遥控 / 接管账号里正在播放的 Spotify 客户端
            //（Web API 客户端控制，见 SpotifyConnectSheet 与 SpotifyConnectMirror）。
            bar.transitions.addSidebarRow("nav:spotify-devices", new PlaylistItem("控", FontManager.pf12bold,
                    () -> "设备控制", () -> PlayerScreen.getInstance().openSpotifyConnectSheet()));
        }
    }

    private void addLibraryLinks(boolean neteaseMode) {
        // 固定栏目（SPlayer 的 sidebarNav：首页 … 统计 / 我喜欢的音乐 / 我的收藏 / 我的云盘 …）。
        // 这两行不属于任何平台：网易云、QQ、酷狗还是别的源，它们都在同一个位置。它们是「页面」而
        // 不是「某张歌单」—— 行上不挂 PlayList，内容由各自的面板按当前平台去取。
        // 「我喜欢的音乐」：行尾一颗心动模式按钮（SPlayer renderHeartModeTrailing）。
        // 心动模式走的是网易云智能播放接口，所以只有网易云源下才出这颗按钮；行本身任何源都在。
        PlaylistItem liked = PlaylistItem.withLucideIcon(SPlayerIcons.HEART,
                () -> "我喜欢的音乐", () -> PlayerScreen.getInstance().openLikedMusic());
        liked.setShouldOverrideMouseCursor(true);
        if (neteaseMode) liked.withHeartModeTrailing();
        bar.transitions.addSidebarRow("nav:liked", liked);

        PlaylistItem favorites = PlaylistItem.withLucideIcon(SPlayerIcons.STAR,
                () -> "我的收藏", () -> PlayerScreen.getInstance().openFavorites());
        favorites.setShouldOverrideMouseCursor(true);
        bar.transitions.addSidebarRow("nav:favorites", favorites);
    }

    private PlaylistItem playlistItem(PlayList ready) {
        PlaylistItem item = new PlaylistItem("D",
                ready::getName,
                () -> PlayerScreen.getInstance().setCurrentPanel(new PlaylistPanel(ready)));
        item.setPlaylist(ready);
        item.setShouldOverrideMouseCursor(true);
        bar.registerPlaylist(item);
        return item;
    }

    static void refreshLibrary() {
        MultiThreadingUtil.runOnMainThread(() -> PlayerScreen.getInstance().markDirty());
    }

    private void addAccountPlaylists(MusicPlatform platform) {
        NavigateBar.SectionHeader playlistsHeader = new NavigateBar.SectionHeader("我的账号歌单", true);
        bar.transitions.addSidebarSection("section:account", playlistsHeader);
        addAccountActions(platform);
        // 空闲预热只读现有快照，真正显示后再补缺失的账号歌单。
        boolean visible = PlayerScreen.getInstance().isHostOpen();
        if (!visible) bar.deferredLibrary = platform;
        SidebarLibrary library = SidebarLibrary.load(platform, visible ? SidebarSections::refreshLibrary : null);
        for (PlayList playList : library.account()) {
            bar.transitions.addSidebarRow(NavigateBar.playlistRowKey("account", playList), playlistItem(playList));
        }
        if (library.status() != null) {
            String status = library.status();
            PlaylistItem statusItem = new PlaylistItem("·",
                    () -> status,
                    () -> PlayerScreen.getInstance().openAccountManager());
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
                        () -> PlayerScreen.getInstance().openQishuiCloudPlaylistCreate());
                cloudCreate.setShouldOverrideMouseCursor(true);
                bar.transitions.addSidebarRow("nav:qishui-cloud-create", cloudCreate);
            } else {
                PlaylistItem login = new PlaylistItem("·",
                        () -> "登录可同步账号歌单",
                        () -> PlayerScreen.getInstance().openAccountManager());
                login.setShouldOverrideMouseCursor(true);
                bar.transitions.addSidebarRow("nav:qishui-login", login);
            }
        }

        if (platform == MusicPlatform.QQ && MusicServices.isLoggedIn(MusicPlatform.QQ)) {
            PlaylistItem qqCreate = new PlaylistItem("+",
                    () -> "新建 QQ 音乐歌单",
                    () -> PlayerScreen.getInstance().openPlaylistCreate());
            qqCreate.setShouldOverrideMouseCursor(true);
            bar.transitions.addSidebarRow("nav:qq-playlist-create", qqCreate);
        }

        if (platform == MusicPlatform.BODIAN && MusicServices.isLoggedIn(MusicPlatform.BODIAN)) {
            PlaylistItem bodianCreate = new PlaylistItem("+",
                    () -> "新建波点云歌单",
                    () -> PlayerScreen.getInstance().openPlaylistCreate());
            bodianCreate.setShouldOverrideMouseCursor(true);
            bar.transitions.addSidebarRow("nav:bodian-playlist-create", bodianCreate);
        }
    }

}

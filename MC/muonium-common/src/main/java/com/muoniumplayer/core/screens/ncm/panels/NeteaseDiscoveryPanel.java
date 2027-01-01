package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.netease.NeteaseRecentPlaysService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.utils.json.JsonUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
* 一个小巧可复用的网易发现界面。它刻意将服务商负载保留在边界处，并为可播放的歌曲集合打开现有的
* PlaylistPanel，从而使发现功能不会分叉出独立的播放器、歌词或下载流水线。
*/
public final class NeteaseDiscoveryPanel extends NCMPanel {

    public enum Page {
        DIGITAL_ALBUMS("我的数字专辑", "已购买的数字专辑"),
        TOP_LISTS("排行榜", "网易云音乐榜单"),
        RECENT_SONGS("最近播放", "最近播放的歌曲"),
        FREE_LISTEN("免费听", "酷狗概念版免费推荐流");

        final String title;
        final String subtitle;

        Page(String title, String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    private final Page page;
    private final MusicPlatform platform;
    private volatile List<Entry> entries = Collections.emptyList();
    private volatile boolean loading;
    private volatile String status = "";
    /** 上一次请求是不是抛异常失败的：只有这种空态才可点重试。 */
    private volatile boolean failed;
    private SPlayerContentSlot contentSlot;
    private ScrollPanel list;

    public NeteaseDiscoveryPanel(Page page) {
        this(page, MusicPlatform.NETEASE);
    }

    /**
     * 共享发现界面：QQ 路由复用与现有网易页面相同的列表、排版和
     * 播放流水线，而非复制一套 UI。
     */
    public NeteaseDiscoveryPanel(Page page, MusicPlatform platform) {
        this.page = page == null ? Page.DIGITAL_ALBUMS : page;
        this.platform = platform == null ? MusicPlatform.NETEASE : platform;
    }

    @Override
    public boolean isContentLoading() {
        return this.loading;
    }

    @Override
    public void onInit() {
        this.loading = true;
        this.failed = false;
        this.status = "正在获取…";
        this.buildShell();
        this.syncContentSlot();
        this.loadPage();
    }

    private void buildShell() {
        this.getChildren().clear();
        final double margin = 12.0;

        LabelWidget title = new LabelWidget(() -> pageTitle(), SPlayerStyle.pageTitle());
        this.addChild(title);
        title.setClickable(false);
        title.setBeforeRenderCallback(() -> title.setAlpha(pageEntrance.label(false))
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT))
                .setMaxWidth(Math.max(1.0, getWidth() - margin * 2.0))
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                .setPosition(margin, SPlayerStyle.centeredTextY(SPlayerStyle.pageTitle(), SPlayerStyle.TITLE_CENTER) + PlayerEntrance.lift(title.getWidgetAlpha())));

        LabelWidget subtitle = new LabelWidget(() -> status.isEmpty() ? pageSubtitle() : status, SPlayerStyle.pageMeta());
        this.addChild(subtitle);
        subtitle.setClickable(false);
        subtitle.setBeforeRenderCallback(() -> subtitle.setAlpha(pageEntrance.label(true))
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                .setMaxWidth(Math.max(1.0, getWidth() - margin * 2.0))
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                .setPosition(margin, SPlayerStyle.centeredTextY(SPlayerStyle.pageMeta(), SPlayerStyle.px(57)) + PlayerEntrance.lift(subtitle.getWidgetAlpha())));

        this.contentSlot = new SPlayerContentSlot();
        this.addChild(this.contentSlot);
        this.contentSlot.setBeforeRenderCallback(() -> this.contentSlot.setBounds(margin, 60,
                Math.max(1.0, getWidth() - margin * 2.0), Math.max(1.0, getHeight() - 74)));

        this.list = new ScrollPanel();
        this.contentSlot.contentHost().addChild(this.list);
        this.list.setSpacing(6);
        this.list.setScrollStrength(40);
        this.list.setAlignment(ScrollPanel.Alignment.VERTICAL);
        this.list.setBeforeRenderCallback(() -> this.list.setMargin(0));
    }

    private void renderLayout() {
        if (this.contentSlot == null || this.list == null) {
            this.buildShell();
        }
        this.syncContentSlot();
    }

    private void syncContentSlot() {
        if (this.contentSlot == null || this.list == null) return;
        if (this.entries.isEmpty()) {
            this.list.getChildren().clear();
            if (this.loading) {
                this.contentSlot.showLoading(null);
            } else {
                this.contentSlot.showEmptyOrFailed(emptyIcon(), this.failed, PanelStateWidget.failureDetail(this.status),
                        this.status.isEmpty() ? "暂无可显示内容" : this.status, () -> {
                            this.loadPage();
                            MultiThreadingUtil.runOnMainThread(this::syncContentSlot);
                        });
            }
            return;
        }
        this.list.getChildren().clear();
        for (Entry entry : this.entries) {
            RoundedButtonWidget row = new RoundedButtonWidget(entry::getTitle, FontManager.pf14bold);
            this.list.addChild(row);
            row.setRadius(SPlayerStyle.RADIUS_LG);
            row.setGlassRim(GlassLook.Surface.PLAYER);
            row.setOnClickCallback((x, y, button) -> {
                if (button != 0 || entry.action == null) return button == 0;
                entry.action.run();
                return true;
            });
            row.setBeforeRenderCallback(() -> {
                row.setBounds(Math.max(1.0, this.list.getWidth()), 28);
                // SPlayer 列表行：静止没有底色，悬停 bg-on-surface/6。
                row.setColor(SPlayerStyle.onSurface());
                row.setFillAlpha(row.isHovering() && entry.action != null ? .06f : 0f);
                row.setTextColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            });

            LabelWidget detail = new LabelWidget(entry::getSubtitle, FontManager.pf12);
            row.addChild(detail);
            detail.setClickable(false);
            detail.setBeforeRenderCallback(() -> detail
                    .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                    .setMaxWidth(Math.max(1.0, row.getWidth() - 14))
                    .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                    .setPosition(7, Math.max(14, row.getHeight() - detail.getHeight() - 3)));
        }
        this.list.invalidateLayout();
        this.contentSlot.showContent();
    }

    private void loadPage() {
        loading = true;
        failed = false;
        status = "正在获取…";
        MultiThreadingUtil.runAsync(() -> {
            try {
                if (platform == MusicPlatform.QQ) {
                    loadQQPage();
                    return;
                }
                if (platform == MusicPlatform.KUGOU) {
                    loadKuGouPage();
                    return;
                }
                // 这三页是"中转"：取完数据就把用户送到别处，自己不显示内容。导航栏现在走
                // NCMScreen#navigateAsync 直达，正常不会再进到这里；仍然保留是因为它们还能被
                // 历史记录、外部调用重新实例化。切页用 replaceCurrentPanel —— 用 setCurrentPanel
                // 会把这个中转页留在历史里，按返回退回来它又会重新加载再把人送走。
                if (page == Page.TOP_LISTS) {
                    NCMPanel target = loadTopListsPanel();
                    MultiThreadingUtil.runOnMainThread(() -> {
                        loading = false;
                        if (target == null) {
                            status = "排行榜暂无内容";
                            renderLayout();
                        } else {
                            NCMScreen.getInstance().replaceCurrentPanel(target);
                        }
                    });
                    return;
                }
                if (page == Page.DIGITAL_ALBUMS) {
                    NCMPanel target = loadDigitalAlbumsPanel();
                    MultiThreadingUtil.runOnMainThread(() -> {
                        loading = false;
                        if (target == null) {
                            status = "暂无已购买数字专辑或登录状态已失效";
                            renderLayout();
                        } else {
                            NCMScreen.getInstance().replaceCurrentPanel(target);
                        }
                    });
                    return;
                }
                if (page == Page.RECENT_SONGS) {
                    NCMPanel target = loadRecentSongsPanel();
                    MultiThreadingUtil.runOnMainThread(() -> {
                        loading = false;
                        if (target == null) {
                            status = "暂无最近播放记录或登录状态已失效";
                            renderLayout();
                        } else {
                            NCMScreen.getInstance().replaceCurrentPanel(target);
                        }
                    });
                    return;
                }

                // 网易云分支剩下的只有免费听，而那是酷狗概念版独有的，这里没有对应数据源。
                // 正常不会走到（侧栏只在酷狗下挂这一项）；留个明确的占位，别让它静默停在转圈。
                entries = Collections.emptyList();
                status = "该功能暂未由当前数据源提供";
                loading = false;
                MultiThreadingUtil.runOnMainThread(this::renderLayout);
            } catch (Throwable throwable) {
                entries = Collections.emptyList();
                // 只有抛异常才算「失败」：空列表是数据侧的正常结果，不该给重试入口。
                failed = true;
                status = "获取失败：" + safeMessage(throwable);
                loading = false;
                MultiThreadingUtil.runOnMainThread(this::renderLayout);
            }
        });
    }

    private void loadQQPage() {
        if (page != Page.TOP_LISTS) {
            entries = Collections.emptyList();
            status = "该 QQ 功能暂未由当前数据源提供";
            loading = false;
            MultiThreadingUtil.runOnMainThread(this::renderLayout);
            return;
        }

        // 走到这里说明是被历史记录/外部调用重新实例化的旧入口：导航栏现在直达卡片墙
        // （loadQQTopListsPanel），这条按歌曲行展示的兜底保留着，取的是默认热歌榜。
        final List<Music> tracks = MusicServices.QQ.getQQTopTracks(100);
        List<Entry> loaded = new ArrayList<>();
        for (int index = 0; index < tracks.size(); index++) {
            final int playIndex = index;
            final Music track = tracks.get(index);
            if (track == null) continue;
            String artist = track.getArtistsName() == null ? "" : track.getArtistsName();
            String album = track.getAlbum() == null || track.getAlbum().getName() == null ? "" : track.getAlbum().getName();
            String subtitle = artist + (artist.isEmpty() || album.isEmpty() ? "" : " · ") + album;
            loaded.add(new Entry((index + 1) + ". " + track.getName(), subtitle,
                    () -> CloudMusic.play(tracks, playIndex)));
        }
        entries = loaded;
        status = loaded.isEmpty() ? "QQ 音乐排行榜暂无内容" : "QQ 音乐巅峰榜 · " + loaded.size() + " 首";
        loading = false;
        MultiThreadingUtil.runOnMainThread(this::renderLayout);
    }

    /**
     * 酷狗分支。
     *
     * <p>四个栏目在这里都走「取完数据再去别处」：酷狗没有自己的条目列表页，每一项都是中转。
     * 返回 {@code null} 表示没有内容，那就留在本页给一条状态说明。</p>
     */
    private void loadKuGouPage() {
        if (page == Page.TOP_LISTS) {
            NCMPanel target = loadKuGouTopListsPanel();
            MultiThreadingUtil.runOnMainThread(() -> {
                loading = false;
                if (target == null) {
                    status = "酷狗排行榜暂无内容";
                    renderLayout();
                } else {
                    NCMScreen.getInstance().replaceCurrentPanel(target);
                }
            });
            return;
        }
        if (page == Page.RECENT_SONGS) {
            NCMPanel target = loadKuGouRecentSongsPanel();
            MultiThreadingUtil.runOnMainThread(() -> {
                loading = false;
                if (target == null) {
                    status = "暂无最近播放记录或登录状态已失效";
                    renderLayout();
                } else {
                    NCMScreen.getInstance().replaceCurrentPanel(target);
                }
            });
            return;
        }
        if (page == Page.DIGITAL_ALBUMS) {
            // 酷狗没有「数字专辑」这个概念，用每日推荐顶上——它同样是「平台替用户挑的内容」。
            NCMPanel target = loadKuGouDailyPanel();
            MultiThreadingUtil.runOnMainThread(() -> {
                loading = false;
                if (target == null) {
                    status = "酷狗每日推荐暂无内容";
                    renderLayout();
                } else {
                    NCMScreen.getInstance().replaceCurrentPanel(target);
                }
            });
            return;
        }
        if (page == Page.FREE_LISTEN) {
            NCMPanel target = loadKuGouFreeListenPanel();
            MultiThreadingUtil.runOnMainThread(() -> {
                loading = false;
                if (target == null) {
                    status = "酷狗概念版免费听暂无内容";
                    renderLayout();
                } else {
                    NCMScreen.getInstance().replaceCurrentPanel(target);
                }
            });
            return;
        }

        // 四个栏目上面都处理完了；走到这里只可能是以后新增栏目还没接，别让它静默停在转圈。
        entries = Collections.emptyList();
        status = "该酷狗功能暂未由当前数据源提供";
        loading = false;
        MultiThreadingUtil.runOnMainThread(this::renderLayout);
    }

    /** 酷狗排行榜卡片墙，与 {@link #loadQQTopListsPanel()} 同形。 */
    public static NCMPanel loadKuGouTopListsPanel() {
        List<PlayList> cards = KuGouMusicService.rankPlaylists();
        if (cards.isEmpty()) return null;
        return new HomePanel(cards, "酷狗排行榜 · " + cards.size());
    }

    /** 酷狗最近播放，与 {@link #loadRecentSongsPanel()} 同形。 */
    public static NCMPanel loadKuGouRecentSongsPanel() {
        List<Music> songs = KuGouMusicService.recentSongs(100);
        if (songs.isEmpty()) return null;
        return buildSongsPanel(songs, "最近播放");
    }

    /** 汽水最近播放，与 {@link #loadRecentSongsPanel()} 同形；条目与发现流同形，去重取最新。 */
    public static NCMPanel loadQishuiRecentSongsPanel() {
        List<Music> songs = QishuiMusicService.recentlyPlayedTracks(100);
        if (songs.isEmpty()) return null;
        return buildSongsPanel(songs, "最近播放");
    }

    /** 酷狗每日推荐。 */
    public static NCMPanel loadKuGouDailyPanel() {
        List<Music> songs = KuGouMusicService.dailyRecommend();
        if (songs.isEmpty()) return null;
        return buildSongsPanel(songs, "每日推荐");
    }

    /** 酷狗概念版免费听：只构造现有歌曲列表页，播放与缓存仍走统一链路。 */
    public static NCMPanel loadKuGouFreeListenPanel() {
        List<Music> songs = KuGouMusicService.conceptFreeListen(1, 30);
        if (songs.isEmpty()) return null;
        return buildSongsPanel(songs, "酷狗免费听");
    }

    /**
     * 这一页空状态配哪枚图标，按栏目语义选。SPlayer 没有对应这些栏目的页面，
     * 这里只对齐它空状态的<b>规格</b>（图标 + 一行字居中），图标是按栏目挑的。
     */
    private String emptyIcon() {
        switch (this.page) {
            case DIGITAL_ALBUMS: return SPlayerIcons.DISC;
            case TOP_LISTS: return SPlayerIcons.CHART_PIE;
            case RECENT_SONGS: return SPlayerIcons.HISTORY;
            case FREE_LISTEN: return SPlayerIcons.HEART;
            default: return SPlayerIcons.MUSIC;
        }
    }

    private String pageTitle() {
        if (platform == MusicPlatform.QQ && page == Page.TOP_LISTS) return "QQ 音乐排行榜";
        if (platform == MusicPlatform.KUGOU) {
            switch (page) {
                case TOP_LISTS: return "酷狗排行榜";
                case RECENT_SONGS: return "酷狗最近播放";
                case DIGITAL_ALBUMS: return "酷狗每日推荐";
                case FREE_LISTEN: return "酷狗免费听";
                default: break;
            }
            return page.title;
        }
        return page.title;
    }

    private String pageSubtitle() {
        if (platform == MusicPlatform.QQ && page == Page.TOP_LISTS) return "QQ 音乐巅峰榜 · 复用播放器现有列表与播放样式";
        if (platform == MusicPlatform.KUGOU) {
            switch (page) {
                case TOP_LISTS: return "酷狗榜单 · 数据来自酷狗官方排行";
                case RECENT_SONGS: return "酷狗听歌历史 · 需要登录";
                case DIGITAL_ALBUMS: return "酷狗每日推荐 · 每天更新";
                case FREE_LISTEN: return "概念版免费听推荐流 · 匿名可用";
                default: break;
            }
            return page.subtitle;
        }
        return page.subtitle;
    }

    private static CardPage digitalAlbumCards() {
        JsonObject root = CloudMusicApi.digitalAlbumPurchased(100, 0).toJsonObject();
        JsonArray data = nestedArray(root, "paidAlbums", "albums", "data");
        List<PlayList> cards = new ArrayList<>();
        Map<Long, Runnable> actions = new HashMap<>();
        if (data == null) return new CardPage(cards, actions);
        for (JsonElement element : data) {
            if (!element.isJsonObject()) continue;
            JsonObject product = element.getAsJsonObject();
            JsonObject album = object(product, "album");
            if (album == null) album = product;
            long id = number(album, "id");
            String name = text(album, "name", "albumName");
            String cover = text(album, "picUrl", "coverImgUrl", "coverUrl");
            if (id <= 0 || name.isEmpty()) continue;
            PlayList card = new PlayList(id, name, cover, (int) Math.min(Integer.MAX_VALUE, number(album, "size", "trackCount")),
                    0L, null, "数字专辑", 0L);
            card.setPlatform(com.muoniumplayer.core.ncm.music.MusicPlatform.NETEASE);
            cards.add(card);
            final long albumId = id;
            actions.put(id, () -> openAlbum(albumId, name));
        }
        return new CardPage(cards, actions);
    }

    private static CardPage topListCards() {
        JsonObject root = CloudMusicApi.topListDetail().toJsonObject();
        JsonArray data = nestedArray(root, "list", "data");
        if (data == null) data = nestedArray(CloudMusicApi.topListDetailV2().toJsonObject(), "list", "data");
        if (data == null) data = nestedArray(CloudMusicApi.topLists().toJsonObject(), "list", "data");
        List<PlayList> cards = new ArrayList<>();
        if (data == null) return new CardPage(cards, Collections.emptyMap());
        for (JsonElement element : data) {
            if (!element.isJsonObject()) continue;
            JsonObject list = element.getAsJsonObject();
            long id = number(list, "id");
            String name = text(list, "name");
            String cover = text(list, "coverImgUrl", "coverUrl", "picUrl");
            if (id <= 0 || name.isEmpty()) continue;
            cards.add(new PlayList(id, name, cover, (int) Math.min(Integer.MAX_VALUE, number(list, "trackCount")), 0L,
                    null, text(list, "description", "updateFrequency"), 0L));
        }
        return new CardPage(cards, Collections.emptyMap());
    }

    private static void openAlbum(long albumId, String albumName) {
        MultiThreadingUtil.runAsync(() -> {
            try {
                JsonObject root = CloudMusicApi.album(albumId).toJsonObject();
                JsonObject privilegeRoot = CloudMusicApi.albumPrivilege(albumId).toJsonObject();
                JsonArray songs = firstSongArray(root, "songs");
                JsonArray privileges = array(privilegeRoot, "privileges", "data");
                if (privileges == null) {
                    JsonObject data = object(privilegeRoot, "data");
                    privileges = array(data, "privileges", "songs", "data");
                }
                List<Music> parsed = parseSongs(songs, privileges);
                MultiThreadingUtil.runOnMainThread(() -> openSongs("专辑 · " + albumName, parsed));
            } catch (Throwable ignored) {
            }
        });
    }

    private static void openPlaylist(long playlistId, String name) {
        try {
            JsonObject item = new JsonObject();
            item.addProperty("id", playlistId);
            item.addProperty("name", name);
            item.addProperty("coverImgUrl", "");
            item.addProperty("trackCount", 0);
            NCMScreen.getInstance().setCurrentPanel(new PlaylistPanel(JsonUtils.parse(item, PlayList.class)));
        } catch (Throwable ignored) {
        }
    }

    public static void openSongs(String title, List<Music> songs) {
        // setCurrentPanel() 恰好只调用一次 onInit()。在此处再次调用它会
        // 每行都重复，导致最近播放页面渲染出重叠文字。
        NCMScreen.getInstance().setCurrentPanel(buildSongsPanel(songs, title));
    }

    /**
     * 只<b>构造</b>歌曲列表页而不切页。可以在工作线程调用（不碰 GL，{@code onInit} 由
     * {@code setCurrentPanel} 在主线程触发），所以导航栏那条"先取数据再一次切页"的路径能复用它。
     */
    private static PlaylistPanel buildSongsPanel(List<Music> songs, String title) {
        return new PlaylistPanel(buildSongsPlayList(songs), title);
    }

    private static PlayList buildSongsPlayList(List<Music> songs) {
        CloudMusic.currentPlaylistContext = null;
        PlayList playlist = JsonUtils.parse("{}", PlayList.class);
        playlist.setSearchMode(true);
        playlist.setMusics(new CopyOnWriteArrayList<>(songs == null ? Collections.<Music>emptyList() : songs));
        playlist.setMusicsQueried(true);
        playlist.setMusicsLoaded(true);
        return playlist;
    }

    public static PlayList loadKuGouRecentSongsPlaylist() {
        List<Music> songs = KuGouMusicService.recentSongs(100);
        return songs.isEmpty() ? null : buildSongsPlayList(songs);
    }

    public static PlayList loadQishuiRecentSongsPlaylist() {
        List<Music> songs = QishuiMusicService.recentlyPlayedTracks(100);
        return songs.isEmpty() ? null : buildSongsPlayList(songs);
    }

    public static PlayList loadKuGouDailyPlaylist() {
        List<Music> songs = KuGouMusicService.dailyRecommend();
        return songs.isEmpty() ? null : buildSongsPlayList(songs);
    }

    public static PlayList loadKuGouFreeListenPlaylist() {
        List<Music> songs = KuGouMusicService.conceptFreeListen(1, 30);
        return songs.isEmpty() ? null : buildSongsPlayList(songs);
    }

    public static PlayList loadCloudSongsPlaylist() {
        List<Music> songs = fetchCloudSongs();
        return songs.isEmpty() ? null : buildSongsPlayList(songs);
    }

    public static PlayList loadRecentSongsPlaylist() {
        JsonObject root = CloudMusicApi.recentSongs(100).toJsonObject();
        List<Music> songs = parseSongsFromRecentResponse(root);
        return songs.isEmpty() ? null : buildSongsPlayList(songs);
    }

    public static List<PlayList> loadTopListsCardItems() {
        return topListCards().items;
    }

    public static List<PlayList> loadQQTopListsCardItems() {
        List<com.muoniumplayer.core.ncm.qq.QQDiscoveryApi.TopList> lists =
                com.muoniumplayer.core.ncm.qq.QQDiscoveryApi.topLists();
        if (lists.isEmpty()) return Collections.emptyList();
        List<PlayList> cards = new ArrayList<>();
        for (com.muoniumplayer.core.ncm.qq.QQDiscoveryApi.TopList list : lists) {
            PlayList card = new PlayList(-3_000_000L - list.id, list.title, list.coverUrl, 0, 0L,
                    null, "QQ 音乐榜单", 0L);
            card.setPlatform(MusicPlatform.QQ);
            card.setPlatformPlaylistId("toplist:" + list.id);
            cards.add(card);
        }
        return cards;
    }

    public static List<PlayList> loadDigitalAlbumCardItems(Map<Long, Runnable> actionsOut) {
        CardPage page = digitalAlbumCards();
        if (actionsOut != null) {
            actionsOut.clear();
            actionsOut.putAll(page.actions);
        }
        return page.items;
    }

    /**
     * 以下三个工厂给 {@code NCMScreen#navigateAsync} 用：<b>在工作线程</b>取数据并直接返回目标页面，
     * 返回 {@code null} 表示没有内容可展示（调用方留在当前页面并给一条提示）。
     *
     * <p>它们存在的理由是这三个入口本来就不是"页面"，只是"取完数据去哪"的决策 ——
     * 原来靠一个空的中转面板承载这段等待，代价是两次页面切换加一条回不去的历史。</p>
     */
    public static NCMPanel loadTopListsPanel() {
        CardPage cards = topListCards();
        if (cards.items.isEmpty()) return null;
        return new HomePanel(cards.items, "排行榜 · " + cards.items.size());
    }

    /**
     * QQ 音乐榜单卡片墙。
     *
     * <p>原来 QQ 的"排行榜"只写死两个榜（26 / 4）并按歌曲行展示；这里改成把 QQ 自己那份榜单目录
     * （{@code fcg_myqq_toplist}，实测 25 个榜）铺成卡片，和网易云榜单页保持同一种形态。</p>
     *
     * <p>卡片不预取曲目：{@code platformPlaylistId} 写成 {@code toplist:<id>}，点进去由
     * {@code PlayList#queryMusics} 走 QQ 那条既有的懒加载路径，所以这一页只发一个请求。</p>
     */
    public static NCMPanel loadQQTopListsPanel() {
        List<com.muoniumplayer.core.ncm.qq.QQDiscoveryApi.TopList> lists =
                com.muoniumplayer.core.ncm.qq.QQDiscoveryApi.topLists();
        if (lists.isEmpty()) return null;
        List<PlayList> cards = new ArrayList<>();
        for (com.muoniumplayer.core.ncm.qq.QQDiscoveryApi.TopList list : lists) {
            PlayList card = new PlayList(-3_000_000L - list.id, list.title, list.coverUrl, 0, 0L,
                    null, "QQ 音乐榜单", 0L);
            card.setPlatform(MusicPlatform.QQ);
            card.setPlatformPlaylistId("toplist:" + list.id);
            cards.add(card);
        }
        return new HomePanel(cards, "QQ 音乐榜单 · " + cards.size());
    }

    public static NCMPanel loadDigitalAlbumsPanel() {
        CardPage cards = digitalAlbumCards();
        if (cards.items.isEmpty()) return null;
        return new HomePanel(cards.items, "我的数字专辑 · " + cards.items.size(), cards.actions);
    }

    /** Loads the first account cloud-drive page and exposes it through the existing playback queue. */
    public static NCMPanel loadCloudSongsPanel() {
        List<Music> songs = fetchCloudSongs();
        if (songs.isEmpty()) return null;
        return buildSongsPanel(songs, "音乐云盘");
    }

    private static List<Music> fetchCloudSongs() {
        JsonObject root = CloudMusicApi.userCloudSongs(200, 0).toJsonObject();
        JsonArray entries = cloudEntries(root);
        if (entries == null || entries.size() == 0) return Collections.emptyList();

        List<Music> songs = new ArrayList<>();
        List<Long> unresolvedIds = new ArrayList<>();
        for (JsonElement element : entries) {
            if (!element.isJsonObject()) continue;
            JsonObject cloudEntry = element.getAsJsonObject();
            JsonObject song = object(cloudEntry, "simpleSong");
            if (song == null) song = object(cloudEntry, "song");
            if (song == null && cloudEntry.has("name") && number(cloudEntry, "id") > 0L) song = cloudEntry;
            if (song == null) {
                long id = number(cloudEntry, "songId", "id");
                if (id > 0L) unresolvedIds.add(id);
                continue;
            }
            addCloudSong(song, songs);
        }

        if (!unresolvedIds.isEmpty()) {
            JsonObject details = CloudMusicApi.songDetail(unresolvedIds).toJsonObject();
            JsonArray detailSongs = array(details, "songs", "data");
            if (detailSongs == null) {
                JsonObject data = object(details, "data");
                detailSongs = array(data, "songs", "data");
            }
            if (detailSongs != null) {
                for (JsonElement element : detailSongs) {
                    if (element != null && element.isJsonObject()) addCloudSong(element.getAsJsonObject(), songs);
                }
            }
        }
        return songs;
    }

    private static JsonArray cloudEntries(JsonObject root) {
        JsonArray entries = array(root, "data", "songs");
        if (entries != null) return entries;
        JsonObject data = object(root, "data");
        entries = array(data, "songs", "data");
        return entries != null ? entries : array(root, "songs");
    }

    private static void addCloudSong(JsonObject song, List<Music> result) {
        try {
            Music music = JsonUtils.parse(song, Music.class);
            if (music == null || music.getId() <= 0L) return;
            music.applyNeteaseMetadata(song, null);
            result.add(music);
        } catch (Throwable ignored) {
        }
    }

    public static NCMPanel loadRecentSongsPanel() {
        JsonObject root = CloudMusicApi.recentSongs(100).toJsonObject();
        List<Music> songs = parseSongsFromRecentResponse(root);
        if (songs.isEmpty()) return null;
        return buildSongsPanel(songs, "最近播放");
    }


    /**
     * 最近播放的解析已经搬到 {@link NeteaseRecentPlaysService}：搜索结果起播也要用同一份数据，
     * 两处各写一份解析迟早会分叉。这里保留一层薄封装，本页的调用点不必关心它在哪。
     */
    private static List<Music> parseSongsFromRecentResponse(JsonObject root) {
        return NeteaseRecentPlaysService.parseRecentSongs(root, NeteaseRecentPlaysService.MAX_RECENT_SONGS);
    }

    private static List<Music> parseSongs(JsonArray songs) {
        return parseSongs(songs, null);
    }

    private static List<Music> parseSongs(JsonArray songs, JsonArray privileges) {
        if (songs == null) return Collections.emptyList();
        Map<Long, JsonObject> privilegesBySongId = new HashMap<>();
        if (privileges != null) {
            for (JsonElement privilegeElement : privileges) {
                if (!privilegeElement.isJsonObject()) continue;
                JsonObject privilege = privilegeElement.getAsJsonObject();
                long id = number(privilege, "id");
                if (id <= 0) id = number(privilege, "songId");
                if (id > 0) privilegesBySongId.put(id, privilege);
            }
        }

        List<Music> result = new ArrayList<>();
        for (int index = 0; index < songs.size(); index++) {
            JsonElement element = songs.get(index);
            if (!element.isJsonObject()) continue;
            JsonObject song = element.getAsJsonObject();
            JsonObject actual = object(song, "song");
            if (actual == null) actual = song;
            try {
                Music music = JsonUtils.parse(actual, Music.class);
                JsonObject privilege = privilegesBySongId.get(music.getId());
                if (privilege == null && privileges != null && index < privileges.size() && privileges.get(index).isJsonObject()) {
                    privilege = privileges.get(index).getAsJsonObject();
                }
                // 复用现有的最高音质 / VIP / 专辑徽章元数据路径。
                music.applyNeteaseMetadata(actual, privilege);
                result.add(music);
            } catch (Throwable ignored) {
            }
        }
        return result;
    }

    private static JsonArray nestedArray(JsonObject root, String... names) {
        JsonArray direct = array(root, names);
        if (direct != null) return direct;
        JsonObject data = object(root, "data");
        direct = array(data, names);
        if (direct != null) return direct;
        JsonObject result = object(root, "result");
        return array(result, names);
    }

    private static JsonArray firstSongArray(JsonObject root, String firstKey) {
        JsonArray direct = array(root, firstKey);
        if (direct != null) return direct;
        JsonObject result = object(root, "result");
        if (result != null) {
            direct = array(result, firstKey, "songs");
            if (direct != null) return direct;
        }
        return null;
    }

    private static JsonArray array(JsonObject object, String... names) {
        if (object == null) return null;
        for (String name : names) {
            try {
                if (object.has(name) && object.get(name).isJsonArray()) return object.getAsJsonArray(name);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static JsonObject object(JsonObject object, String name) {
        if (object == null || name == null || !object.has(name) || !object.get(name).isJsonObject()) return null;
        return object.getAsJsonObject(name);
    }

    private static long number(JsonObject object, String... names) {
        if (object == null || names == null) return 0L;
        for (String name : names) {
            try {
                if (name != null && object.has(name) && !object.get(name).isJsonNull()) {
                    return object.get(name).getAsLong();
                }
            } catch (Throwable ignored) {
            }
        }
        return 0L;
    }

    private static String text(JsonObject object, String... names) {
        if (object == null) return "";
        for (String name : names) {
            try {
                if (object.has(name) && !object.get(name).isJsonNull()) {
                    String value = object.get(name).getAsString();
                    if (value != null && !value.trim().isEmpty()) return value.trim();
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static String artistText(JsonObject album) {
        String artist = text(object(album, "artist"), "name");
        if (!artist.isEmpty()) return artist;
        JsonArray artists = array(album, "artists");
        if (artists == null || artists.size() == 0 || !artists.get(0).isJsonObject()) return "";
        return text(artists.get(0).getAsJsonObject(), "name");
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable == null ? "网络请求失败" : throwable.getMessage();
        return message == null || message.trim().isEmpty() ? "网络请求失败" : message.trim();
    }

    private static final class CardPage {
        private final List<PlayList> items;
        private final Map<Long, Runnable> actions;

        private CardPage(List<PlayList> items, Map<Long, Runnable> actions) {
            this.items = items == null ? Collections.emptyList() : items;
            this.actions = actions == null ? Collections.emptyMap() : actions;
        }
    }

    /** QQ 排行榜兜底路径的一行歌曲：整宽按钮行，标题 + 副标题。 */
    private static final class Entry {
        private final String title;
        private final String subtitle;
        private final Runnable action;

        private Entry(String title, String subtitle, Runnable action) {
            this.title = title == null || title.trim().isEmpty() ? "未命名" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.action = action;
        }

        private String getTitle() {
            return title;
        }

        private String getSubtitle() {
            return subtitle;
        }
    }
}

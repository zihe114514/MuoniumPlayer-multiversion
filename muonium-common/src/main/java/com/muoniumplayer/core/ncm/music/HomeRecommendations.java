package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.apple.AppleConfigStore;
import com.muoniumplayer.core.ncm.apple.AppleMusicService;
import com.muoniumplayer.core.ncm.apple.chart.AppleChartsService;
import com.muoniumplayer.core.ncm.bilibili.BilibiliFavoriteService;
import com.muoniumplayer.core.ncm.bilibili.BilibiliMusicService;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.qishui.QishuiBackend;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.spotify.SpotifyMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeSessionStore;
import com.muoniumplayer.core.utils.json.JsonUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Classic 和 SPlayer 共用的推荐数据。账号变化撤销旧请求的发布权。 */
public final class HomeRecommendations {
    private static final int NETEASE_HOME_TARGET = 240;
    private static final int NETEASE_PAGE_SIZE = 50;
    private static final HomeRequests REQUESTS = new HomeRequests(HomeRecommendations::load,
            MultiThreadingUtil::runAsync, 120_000L);

    private HomeRecommendations() {}

    public record Page(List<PlayList> playlists, String title, boolean complete, boolean failed, boolean cacheable, boolean placeholder) {
        Page(List<PlayList> playlists, String title, boolean complete, boolean failed, boolean cacheable) {
            this(playlists, title, complete, failed, cacheable, false);
        }

        public Page {
            playlists = Collections.unmodifiableList(new ArrayList<>(playlists));
        }
    }

    public static HomeRequests.Subscription subscribe(MusicPlatform platform, Consumer<Runnable> dispatch,
                                                      Consumer<Page> display) {
        return REQUESTS.subscribe(source(platform), dispatch, display);
    }

    /** Only a real cold open may start the request. It remains shared if that screen closes. */
    public static void beginOpening() {
        MusicPlatform platform = MusicServices.getCurrentPlatform();
        REQUESTS.subscribe(source(platform), Runnable::run, ignored -> {}).close();
    }

    public static void invalidate(MusicPlatform platform) {
        MusicSourceIdentity.invalidate(platform);
        com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.invalidateAccess();
        REQUESTS.invalidate(source(platform));
    }

    private static MusicPlatform source(MusicPlatform platform) {
        return switch (platform) {
            case QQ, BODIAN, KUGOU, YOUTUBE, SPOTIFY, BILIBILI, QISHUI, APPLE -> platform;
            default -> MusicPlatform.NETEASE;
        };
    }

    private static Page netease(Page previous, Consumer<Page> progress) {
        Map<Long, PlayList> merged = new LinkedHashMap<>();
        if (previous != null) {
            for (PlayList playlist : previous.playlists()) merged.put(playlist.getId(), playlist);
        }
        if (previous == null) {
            List<PlayList> preview = HomePreview.read();
            if (!preview.isEmpty()) progress.accept(batch(preview, "热门歌单"));
        }
        appendNeteasePlaylists(merged, CloudMusicApi.recommendResource(), "recommend");
        int sent = publishBatch(merged, previous == null ? 0 : previous.playlists().size(), progress);

        boolean personalizedLoaded = appendNeteasePlaylists(
                merged, CloudMusicApi.personalizedPlaylists(100), "result");

        sent = publishBatch(merged, sent, progress);
        boolean publicPagesLoaded = true;
        int offset = 0;
        int pagesWithoutNewItems = 0;
        while (merged.size() < NETEASE_HOME_TARGET && offset < NETEASE_HOME_TARGET * 3) {
            int previousSize = merged.size();
            Map<Long, PlayList> charts = new LinkedHashMap<>();
            boolean pageLoaded = appendNeteasePlaylists(
                    charts, CloudMusicApi.topPlaylists(NETEASE_PAGE_SIZE, offset), "playlists");
            charts.forEach(merged::putIfAbsent);
            if (offset == 0) {
                publishBatch(merged, sent, progress);
                HomePreview.save(charts.values());
            }
            if (!pageLoaded) {
                publicPagesLoaded = false;
                break;
            }

            offset += NETEASE_PAGE_SIZE;
            pagesWithoutNewItems = merged.size() == previousSize
                    ? pagesWithoutNewItems + 1 : 0;
            if (pagesWithoutNewItems >= 2) {
                break;
            }
        }

        List<PlayList> result = new ArrayList<>(merged.values());
        if (result.size() > NETEASE_HOME_TARGET) {
            result = new ArrayList<>(result.subList(0, NETEASE_HOME_TARGET));
        }

        if (result.isEmpty()) return failure(MusicPlatform.NETEASE);
        return new Page(result, "推荐歌单 · " + result.size(), personalizedLoaded && publicPagesLoaded, false, true);
    }

    private static int publishBatch(Map<Long, PlayList> cards, int sent, Consumer<Page> progress) {
        int size = Math.min(cards.size(), NETEASE_HOME_TARGET);
        if (size > sent) {
            progress.accept(batch(new ArrayList<>(cards.values()).subList(0, size), "推荐歌单 · " + size));
        }
        return size;
    }

    private static boolean appendNeteasePlaylists(Map<Long, PlayList> destination,
                                                   com.muoniumplayer.core.ncm.RequestUtil.RequestAnswer answer,
                                                   String arrayName) {
        try {
            if (answer == null || answer.getStatus() < 200 || answer.getStatus() >= 300) {
                return false;
            }

            JsonObject response = answer.toJsonObject();
            JsonElement code = response == null ? null : response.get("code");
            if (response == null || code == null || !code.isJsonPrimitive()
                    || code.getAsInt() != 200 || !response.has(arrayName)
                    || !response.get(arrayName).isJsonArray()) {
                return false;
            }

            JsonArray playlists = response.getAsJsonArray(arrayName);
            for (JsonElement element : playlists) {
                if (!element.isJsonObject()) continue;

                try {
                    JsonObject object = element.getAsJsonObject();
                    if (object.has("picUrl") && !object.get("picUrl").isJsonNull()) {
                        object.addProperty("coverImgUrl", object.get("picUrl").getAsString());
                    }
                    if (object.has("playcount") && !object.get("playcount").isJsonNull()) {
                        object.addProperty("playCount", object.get("playcount").getAsLong());
                    }

                    PlayList playList = JsonUtils.parse(object, PlayList.class);
                    if (playList == null || playList.getId() == 0 || playList.getName() == null
                            || playList.getName().trim().isEmpty() || playList.getCoverUrl() == null
                            || playList.getCoverUrl().trim().isEmpty()) {
                        continue;
                    }
                    destination.putIfAbsent(playList.getId(), playList);
                } catch (RuntimeException malformed) {
                    // 一条畸形推荐绝不能丢弃其后每个有效条目。
                }
            }
            return true;
        } catch (RuntimeException throwable) {
            System.err.println("[Music] Failed to parse Netease homepage page '"
                    + arrayName + "': " + throwable.getMessage());
            return false;
        }
    }

    private static void appendQQTrackShelf(List<PlayList> destination, long id, String name,
                                          String platformId, String description) {
        List<Music> tracks = "qq-daily".equals(platformId)
                ? MusicServices.QQ.getQQDailySongs()
                : MusicServices.QQ.getQQGuessYouLike();
        if (tracks == null || tracks.isEmpty()) return;
        Music first = tracks.get(0);
        PlayList shelf = new PlayList(id, name, first.getCoverUrl(256), tracks.size(), 0L,
                null, description, 0L);
        shelf.setPlatform(MusicPlatform.QQ);
        shelf.setPlatformPlaylistId(platformId);
        shelf.setSearchMode(true);
        shelf.setMusics(new CopyOnWriteArrayList<>(tracks));
        shelf.setMusicsQueried(true);
        shelf.setMusicsLoaded(true);
        destination.add(shelf);
    }

    private static void appendBodianPersonalizedTracks(List<PlayList> destination) {
        List<Music> tracks = BodianMusicService.personalizedTracks(50);
        if (tracks == null || tracks.isEmpty()) return;
        Music first = tracks.get(0);
        PlayList shelf = new PlayList(-260029L, "猜你喜欢", first.getCoverUrl(256), tracks.size(),
                0L, null, "波点音乐个性化推荐", 0L);
        shelf.setPlatform(MusicPlatform.BODIAN);
        shelf.setPlatformPlaylistId("home:personalized-tracks");
        shelf.setSearchMode(true);
        shelf.setMusics(new CopyOnWriteArrayList<>(tracks));
        shelf.setMusicsQueried(true);
        shelf.setMusicsLoaded(true);
        destination.add(shelf);
    }

    private static PlayList trackShelf(MusicPlatform platform, String key, String title, List<Music> songs) {
        if (songs == null || songs.isEmpty()) return null;
        PlayList shelf = new PlayList(stableHomeShelfId(key), title, songs.get(0).getCoverUrl(256),
                songs.size(), 0L, null, platform.getDisplayName(), 0L);
        shelf.setPlatform(platform);
        shelf.setPlatformPlaylistId(key);
        shelf.setSearchMode(true);
        shelf.setMusics(new CopyOnWriteArrayList<>(songs));
        shelf.setMusicsQueried(true);
        shelf.setMusicsLoaded(true);
        return shelf;
    }

    private static long stableHomeShelfId(String key) {
        long hash = 0xcbf29ce484222325L;
        for (byte value : key.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            hash ^= value & 0xff;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private static Page load(MusicPlatform platform, Page previous, Consumer<Page> progress) {
        return switch (platform) {
            case QQ -> qq(progress);
            case BODIAN -> bodian(progress);
            case KUGOU -> kugou();
            case YOUTUBE -> youtube();
            case SPOTIFY -> spotify();
            case BILIBILI -> bilibili();
            case APPLE -> apple();
            case QISHUI -> qishui(progress);
            default -> netease(previous, progress);
        };
    }

    static Page failure(MusicPlatform platform) {
        return switch (platform) {
            case YOUTUBE -> empty("YouTube Music · 使用搜索开始播放");
            case SPOTIFY -> empty("Spotify 推荐暂不可用 · 使用搜索开始播放");
            default -> {
                String message = switch (platform) {
                    case BILIBILI -> "B 站收藏夹";
                    case QISHUI -> "汽水推荐歌单";
                    case NETEASE -> "推荐歌单";
                    case KUGOU -> "酷狗推荐";
                    default -> platform.getDisplayName() + "推荐";
                };
                yield new Page(List.of(), message + "获取失败，请稍后重试", false, true, false);
            }
        };
    }

    private static Page empty(String title) {
        return new Page(List.of(), title, true, false, false);
    }

    private static Page ready(List<PlayList> playlists, String title) {
        return new Page(playlists, title, true, false, !playlists.isEmpty());
    }

    /** 中间页必须自带快照：后台随后还会往自己的累积列表追加，客户端线程只读拿到的这一份。 */
    private static Page batch(List<PlayList> cards, String title) {
        return new Page(new ArrayList<>(cards), title, false, false, true);
    }

    private static Page qq(Consumer<Page> progress) {
        List<PlayList> result = new ArrayList<>(MusicServices.QQ.getQQRecommendPlaylists(240));
        if (result.isEmpty()) {
            List<Music> tracks = MusicServices.QQ.getQQTopTracks(50);
            String cover = tracks.isEmpty() ? "" : tracks.get(0).getCoverUrl(256);
            PlayList top = new PlayList(-260026L,
                    tracks.isEmpty() ? "巅峰热歌榜（暂时无可用曲目）" : "巅峰榜 · 热歌",
                    cover, tracks.size(), 0L, null, "QQ 音乐热门歌曲", 0L);
            top.setPlatform(MusicPlatform.QQ);
            top.setPlatformPlaylistId("toplist:26");
            top.setSearchMode(true);
            top.setMusics(new CopyOnWriteArrayList<>(tracks));
            top.setMusicsQueried(true);
            top.setMusicsLoaded(true);
            result.add(top);
        }
        if (MusicServices.isLoggedIn(MusicPlatform.QQ)) {
            progress.accept(batch(result, "QQ 音乐 · 推荐歌单"));
            try {
                appendQQTrackShelf(result, -260027L, "每日歌曲", "qq-daily", "QQ 音乐每日推荐");
            } catch (RuntimeException unavailable) {
                System.err.println("[Music/QQ] Daily songs unavailable: " + unavailable.getMessage());
            }
            try {
                appendQQTrackShelf(result, -260028L, "猜你喜欢", "qq-guess", "QQ 音乐个性化推荐");
            } catch (RuntimeException unavailable) {
                System.err.println("[Music/QQ] Guess-you-like unavailable: " + unavailable.getMessage());
            }
        }
        return ready(result, result.size() > 1 ? "QQ 音乐 · 推荐歌单 · " + result.size() : "QQ 音乐 · 巅峰榜");
    }

    private static Page bodian(Consumer<Page> progress) {
        List<PlayList> result = new ArrayList<>(BodianMusicService.recommendPlaylists(120));
        if (!BodianMusicService.getAccountId().isEmpty()) {
            if (!result.isEmpty()) progress.accept(batch(result, "波点音乐 · 推荐歌单"));
            appendBodianPersonalizedTracks(result);
        }
        return result.isEmpty() ? failure(MusicPlatform.BODIAN) : ready(result, "波点音乐 · 推荐与个性化 · " + result.size());
    }

    private static Page kugou() {
        List<PlayList> result = KuGouMusicService.recommendPlaylists(240);
        if (result.isEmpty()) result = KuGouMusicService.rankPlaylists();
        return result.isEmpty() ? failure(MusicPlatform.KUGOU) : ready(result, "酷狗音乐 · 推荐歌单 · " + result.size());
    }

    private static Page youtube() {
        if (!YouTubeSessionStore.isLoggedIn()) return empty("YouTube Music · 使用搜索，登录后查看你的音乐");
        List<Music> songs = new ArrayList<>();
        for (YouTubeMusicService.Track track : YouTubeMusicService.accountRecommendations(60)) {
            Music song = Music.fromYouTubeMusicTrack(track);
            if (song != null) songs.add(song);
        }
        if (songs.isEmpty()) return empty("YouTube Music · 使用搜索开始播放");
        PlayList radio = trackShelf(MusicPlatform.YOUTUBE, "youtube-home-personal-fm", "为你推荐 · 个人电台", songs);
        return ready(List.of(radio), "YouTube Music · 为你推荐");
    }

    private static Page spotify() {
        if (!SpotifyMusicService.isLoggedIn()) return empty("Spotify · 登录后查看喜欢、热门与最近播放");
        List<PlayList> result = SpotifyMusicService.accountHomeShelves();
        return result.isEmpty() ? empty("Spotify · 使用搜索开始播放") : ready(result, "Spotify · 为你精选歌曲");
    }

    private static Page apple() {
        List<PlayList> result = AppleMusicService.recommendationSongShelves();
        if (!result.isEmpty()) return ready(result, "Apple Music · 为你推荐歌曲 · " + result.size());
        List<Music> tracks = AppleChartsService.chartTracks(AppleConfigStore.storefront());
        PlayList chart = trackShelf(MusicPlatform.APPLE, "apple-home-chart", "热门歌曲 · Top 100", tracks);
        return chart == null ? failure(MusicPlatform.APPLE) : ready(List.of(chart), "Apple Music · 热门歌曲 · 1");
    }

    private static Page bilibili() {
        if (!BilibiliMusicService.isLoggedIn()) return empty("哔哩哔哩 · 搜索、粘贴 BV号或视频链接");
        List<PlayList> result = BilibiliFavoriteService.userPlaylists();
        if (result.isEmpty()) return new Page(List.of(), "B 站收藏夹为空，或该账号还没建过收藏夹", true, false, false, true);
        return ready(result, "我的收藏夹 · " + result.size());
    }

    private static Page qishui(Consumer<Page> progress) {
        QishuiMusicService.awaitSessionLoaded();
        PlayList daily = QishuiMusicService.isLoggedIn() && QishuiBackend.isAvailable()
                ? QishuiMusicService.dailyFeedCard() : null;
        List<PlayList> sampled = QishuiMusicService.recommendPlaylists(160,
                partial -> progress.accept(qishuiPage(partial, daily, false)));
        if (sampled.isEmpty() && daily == null) return failure(MusicPlatform.QISHUI);
        return qishuiPage(sampled, daily, true);
    }

    private static Page qishuiPage(List<PlayList> sampled, PlayList daily, boolean complete) {
        List<PlayList> shown = new ArrayList<>(sampled.size() + 1);
        if (daily != null) shown.add(daily);
        shown.addAll(sampled);
        return new Page(shown, "汽水音乐 · 推荐歌单 · " + shown.size(), complete, false, !sampled.isEmpty());
    }
}

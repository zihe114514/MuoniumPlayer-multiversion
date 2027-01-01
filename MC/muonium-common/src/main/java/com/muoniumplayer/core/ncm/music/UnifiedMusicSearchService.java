package com.muoniumplayer.core.ncm.music;

import java.util.function.Supplier;
import java.util.concurrent.CompletableFuture;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.qq.MuQQApi;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.bilibili.BilibiliPlaylistService;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.utils.json.JsonUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** One paged search contract for the three built-in music providers. */
public final class UnifiedMusicSearchService {
    public static final int DEFAULT_PAGE_SIZE = 30;
    /** QQ 歌手搜索接口的单页上限；与 {@code MuQQApi.searchArtists} 的 clamp 保持一致。 */
    public static final int QQ_ARTIST_PAGE_SIZE = 30;

    public enum Category {
        SONG("单曲"), ALBUM("专辑"), ARTIST("歌手"), PLAYLIST("歌单");

        public final String label;

        Category(String label) {
            this.label = label;
        }
    }

    public static final class Item {
        public final Category category;
        public final String id;
        public final String title;
        public final String subtitle;
        public final String coverUrl;
        public final int itemCount;
        public final long playCount;
        public final Music song;
        public final ArtistCatalogService.ArtistRef artist;
        public final PlayList collection;

        private Item(Category category, String id, String title, String subtitle, String coverUrl,
                     int itemCount, long playCount, Music song,
                     ArtistCatalogService.ArtistRef artist, PlayList collection) {
            this.category = category;
            this.id = value(id);
            this.title = value(title);
            this.subtitle = value(subtitle);
            this.coverUrl = value(coverUrl);
            this.itemCount = Math.max(0, itemCount);
            this.playCount = Math.max(0L, playCount);
            this.song = song;
            this.artist = artist;
            this.collection = collection;
        }
    }

    public static final class Page {
        public final List<Item> items;
        public final int total;
        public final boolean hasMore;

        private Page(List<Item> items, int total, boolean hasMore) {
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.total = Math.max(total, items.size());
            this.hasMore = hasMore;
        }
    }

    private UnifiedMusicSearchService() {
    }

    public static boolean supports(MusicPlatform platform) {
        return platform == MusicPlatform.NETEASE || platform == MusicPlatform.QQ
                || platform == MusicPlatform.KUGOU;
    }

    public static boolean supportsPlaylistSearch(MusicPlatform platform) {
        return platform == MusicPlatform.NETEASE || platform == MusicPlatform.QQ
                || platform == MusicPlatform.KUGOU || platform == MusicPlatform.QISHUI
                || platform == MusicPlatform.BILIBILI || platform == MusicPlatform.BODIAN
                || platform == MusicPlatform.SPOTIFY || platform == MusicPlatform.APPLE;
    }

    /** 跨平台补充搜索：供非三大源平台在同一搜索结果页内按「单曲 / 歌单」切换音源后重搜使用。 */
    public static Page searchFallback(MusicPlatform platform, Category category, String keyword) {
        String query = keyword == null ? "" : keyword.trim();
        if (query.isEmpty() || platform == null) return emptyPage();
        if (category == Category.SONG) {
            List<Music> songs = CloudMusic.search(MusicSourceIdentity.capture(platform), query);
            if (songs == null) return emptyPage();
            for (Music song : songs) {
                if (song != null && song.getSource() == null) song.setSource(platform);
            }
            return new Page(songItems(songs), songs.size(), false);
        }
        if (category == Category.PLAYLIST && supportsPlaylistSearch(platform)) {
            List<PlayList> playlists = searchPlaylistsForPlatform(platform, query);
            List<Item> items = new ArrayList<>(playlists.size());
            for (PlayList playlist : playlists) {
                if (playlist != null) items.add(fromPlayList(platform, Category.PLAYLIST, playlist));
            }
            return new Page(items, items.size(), false);
        }
        return emptyPage();
    }

    /** 各平台公开歌单关键词搜索的统一分发入口。 */
    public static List<PlayList> searchPlaylistsForPlatform(MusicPlatform platform, String keyword) {
        String query = keyword == null ? "" : keyword.trim();
        if (query.isEmpty() || platform == null) return Collections.emptyList();
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.searchPlaylists(query, 50);
        if (platform == MusicPlatform.BILIBILI) return BilibiliPlaylistService.searchPlaylists(query, 30);
        if (platform == MusicPlatform.QISHUI) return QishuiMusicService.searchPlaylists(query, 50);
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.searchPlaylists(query, 50);
        if (platform == MusicPlatform.QQ) {
            MuQQApi.SearchCatalogPage page = MusicServices.QQ.searchQQPlaylists(query, 1, 50);
            List<PlayList> list = new ArrayList<>(page.items.size());
            for (MuQQApi.SearchCatalogItem item : page.items) {
                PlayList playlist = new PlayList(numericId(item.id), item.name, item.coverUrl,
                        item.itemCount, item.playCount, null, item.creator, 0L);
                playlist.setPlatform(MusicPlatform.QQ);
                playlist.setPlatformPlaylistId(item.id);
                list.add(playlist);
            }
            return list;
        }
        if (platform == MusicPlatform.SPOTIFY) {
            List<PlayList> list = new ArrayList<>();
            for (com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.Playlist p
                    : com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.searchPlaylists(query, 30)) {
                PlayList card = com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.toPlayListCard(p);
                if (card != null) list.add(card);
            }
            return list;
        }
        if (platform == MusicPlatform.APPLE) {
            List<PlayList> list = new ArrayList<>();
            for (com.muoniumplayer.core.ncm.apple.AppleMusicService.Playlist p
                    : com.muoniumplayer.core.ncm.apple.AppleMusicService.searchPlaylists(query, 25)) {
                PlayList card = com.muoniumplayer.core.ncm.apple.AppleMusicService.toPlayListCard(p);
                if (card != null) list.add(card);
            }
            return list;
        }
        if (platform == MusicPlatform.NETEASE) return searchNeteasePlaylistsPublic(query);
        return Collections.emptyList();
    }

    public static String playlistSearchTitle(MusicPlatform platform, String query, int count) {
        String prefix;
        if (platform == MusicPlatform.BODIAN) prefix = "波点歌单搜索";
        else if (platform == MusicPlatform.BILIBILI) prefix = "B 站合集 / 分P搜索";
        else if (platform == MusicPlatform.QISHUI) prefix = "汽水歌单搜索";
        else if (platform == MusicPlatform.KUGOU) prefix = "酷狗歌单搜索";
        else if (platform == MusicPlatform.QQ) prefix = "QQ 歌单搜索";
        else if (platform == MusicPlatform.SPOTIFY) prefix = "Spotify 歌单搜索";
        else if (platform == MusicPlatform.APPLE) prefix = "Apple 歌单搜索";
        else prefix = "歌单搜索";
        return prefix + " · " + query + " · " + count;
    }

    private static List<PlayList> searchNeteasePlaylistsPublic(String keyword) {
        List<PlayList> results = new ArrayList<>();
        try {
            MusicServices.initialize(OptionsUtil.getCookie());
            JsonObject response = CloudMusicApi.cloudSearch(keyword, CloudMusicApi.SearchType.Playlist).toJsonObject();
            JsonObject result = SearchResultJson.object(response, "result");
            JsonArray playlists = SearchResultJson.array(result, "playlists");
            if (playlists == null) return results;
            for (JsonElement element : playlists) {
                if (element == null || !element.isJsonObject()) continue;
                try {
                    JsonObject obj = element.getAsJsonObject();
                    if ((!obj.has("coverImgUrl") || obj.get("coverImgUrl").isJsonNull())
                            && obj.has("picUrl") && !obj.get("picUrl").isJsonNull()) {
                        obj.addProperty("coverImgUrl", obj.get("picUrl").getAsString());
                    }
                    if ((!obj.has("playCount") || obj.get("playCount").isJsonNull())
                            && obj.has("playcount") && !obj.get("playcount").isJsonNull()) {
                        obj.addProperty("playCount", obj.get("playcount").getAsLong());
                    }
                    PlayList playlist = JsonUtils.parse(obj, PlayList.class);
                    if (playlist == null || playlist.getId() == 0L || playlist.getName() == null
                            || playlist.getName().trim().isEmpty() || playlist.getCoverUrl() == null
                            || playlist.getCoverUrl().trim().isEmpty()) {
                        continue;
                    }
                    playlist.setPlatform(MusicPlatform.NETEASE);
                    results.add(playlist);
                } catch (Throwable ignored) {
                    // 单个畸形项不能使其余搜索结果失效。
                }
            }
        } catch (Throwable throwable) {
            System.err.println("[Music/Search] NetEase playlist search failed: " + throwable.getMessage());
        }
        return results;
    }

    /** 缓存保留多久。与 SPlayer 一致（2 分钟）：够覆盖来回切分类/平台的重复请求，又不会让结果明显过期。 */
    static final long CACHE_TTL_MILLIS = 2 * 60 * 1000L;
    /** 缓存条目上限（LRU）。与 SPlayer 一致。 */
    static final int CACHE_MAX_ENTRIES = 200;
    private static final java.util.LinkedHashMap<String, CacheEntry> CACHE =
            new java.util.LinkedHashMap<String, CacheEntry>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, CacheEntry> eldest) {
                    return size() > CACHE_MAX_ENTRIES;
                }
            };

    private static final class CacheEntry {
        final Page page;
        final long expiresAt;

        CacheEntry(Page page, long expiresAt) {
            this.page = page;
            this.expiresAt = expiresAt;
        }
    }

    /**
     * 清空搜索结果缓存。登录态变化（切账号、登出）后应调用，避免把旧账号可见的结果给新账号。
     * 测试也会用它来保证用例之间互不影响。
     */
    public static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
            FLIGHTS.clear();
            RAW.clear();
        }
    }

    /** 当前缓存里的条目数；仅供测试与诊断。 */
    static int cacheSize() {
        synchronized (CACHE) {
            return CACHE.size();
        }
    }

    public static Page search(MusicPlatform platform, Category category, String keyword, int offset, int limit) {
        if (!supports(platform) || category == null || keyword == null || keyword.trim().isEmpty()) {
            return emptyPage();
        }
        int start = Math.max(0, offset);
        int pageSize = Math.max(1, Math.min(50, limit));
        String query = keyword.trim();
        MusicSourceIdentity source = MusicSourceIdentity.capture(platform);
        String key = source + "|" + category.name() + "|" + start + "|" + pageSize + "|" + query;
        return cached(source, key, () -> searchUncached(platform, category, query, start, pageSize));
    }

    private static final java.util.Map<String, CompletableFuture<Page>> FLIGHTS = new java.util.HashMap<>();
    private static final java.util.Map<String, CompletableFuture<List<Music>>> RAW = new java.util.HashMap<>();

    // Scripts are configurable. Join simultaneous queries without retaining script results.
    static List<Music> songs(MusicSourceIdentity source, String query, Supplier<List<Music>> fetch) {
        String key = source + "|" + query;
        var mine = new CompletableFuture<List<Music>>();
        CompletableFuture<List<Music>> prior;
        synchronized (CACHE) { prior = RAW.putIfAbsent(key, mine); }
        if (prior != null) {
            PlaybackPerformance.Count.SEARCH_JOIN.mark();
            return new ArrayList<>(prior.join());
        }
        try {
            List<Music> results = fetch.get();
            mine.complete(results == null ? List.of() : new ArrayList<>(results));
            return results == null ? List.of() : results;
        } catch (RuntimeException | Error failure) {
            mine.completeExceptionally(failure);
            throw failure;
        } finally {
            synchronized (CACHE) { RAW.remove(key, mine); }
        }
    }

    static Page cached(MusicSourceIdentity source, String key, Supplier<Page> fetch) {
        PlaybackPerformance.Count.SEARCH_PROBE.mark();
        var mine = new CompletableFuture<Page>();
        CompletableFuture<Page> prior;
        synchronized (CACHE) {
            CacheEntry hit = CACHE.get(key);
            if (hit != null && hit.expiresAt > System.currentTimeMillis() && !source.invalidated()) {
                PlaybackPerformance.Count.SEARCH_HIT.mark();
                return hit.page;
            }
            CACHE.remove(key);
            prior = FLIGHTS.putIfAbsent(key, mine);
        }
        if (prior != null) {
            PlaybackPerformance.Count.SEARCH_JOIN.mark();
            return prior.join();
        }
        try {
            Page page = fetch.get();
            synchronized (CACHE) {
                if (FLIGHTS.get(key) == mine && !source.invalidated() && !page.items.isEmpty())
                    CACHE.put(key, new CacheEntry(page, System.currentTimeMillis() + CACHE_TTL_MILLIS));
            }
            mine.complete(page);
            return page;
        } catch (RuntimeException | Error failure) {
            mine.completeExceptionally(failure);
            throw failure;
        } finally {
            synchronized (CACHE) { FLIGHTS.remove(key, mine); }
        }
    }

    private static Page searchUncached(MusicPlatform platform, Category category, String query,
                                       int start, int pageSize) {
        int page = start / pageSize + 1;
        // QQ 歌手搜索接口单页上限 30；统一层若按更大的页取，适配层会按 30 换页造成重叠。
        // 这里只对 QQ 歌手把页大小夹到 30，其余分类平台的分页契约保持不变。
        int artistPageSize = platform == MusicPlatform.QQ ? Math.min(QQ_ARTIST_PAGE_SIZE, pageSize) : pageSize;
        if (category == Category.ARTIST) {
            ArtistCatalogService.SearchPage artistPage = ArtistCatalogService.searchPage(platform, query, start, artistPageSize);
            List<Item> items = new ArrayList<>(artistPage.items.size());
            for (ArtistCatalogService.ArtistRef artist : artistPage.items) {
                String subtitle = artist.songCount + " 首歌曲 · " + artist.albumCount + " 张专辑";
                if (!artist.description.isEmpty()) subtitle += " · " + artist.description;
                items.add(new Item(category, artist.id, artist.name, subtitle, artist.cover,
                        artist.songCount, 0L, null, artist, null));
            }
            int total = Math.max(artistPage.total, start + items.size());
            return new Page(items, total, start + items.size() < total || items.size() == artistPageSize);
        }
        if (category == Category.SONG) return searchSongs(platform, query, start, page, pageSize);
        if (category == Category.ALBUM) return searchAlbums(platform, query, start, page, pageSize);
        return searchPlaylists(platform, query, start, page, pageSize);
    }

    /** 一条热搜词。{@code score} 是上游给的热度值；上游不提供时为 0，界面不应显示。 */
    public static final class HotWord {
        public final String word;
        public final long score;

        public HotWord(String word, long score) {
            this.word = word == null ? "" : word;
            this.score = Math.max(0L, score);
        }
    }

    /** 带热度值的热搜词；顺序、平台分支与 {@link #hotSearch} 一致，score 仅在平台确实提供时填入。 */
    public static List<HotWord> hotWords(MusicPlatform platform, int limit) {
        List<HotWord> result = new ArrayList<>();
        if (platform != MusicPlatform.NETEASE) {
            for (String word : hotSearch(platform, limit)) result.add(new HotWord(word, 0L));
            return result;
        }
        int max = Math.max(1, Math.min(30, limit));
        try {
            JsonObject root = CloudMusicApi.searchHotDetail().toJsonObject();
            JsonArray data = SearchResultJson.array(root, "data");
            if (data == null) return result;
            for (JsonElement element : data) {
                if (result.size() >= max) break;
                if (element == null || !element.isJsonObject()) continue;
                JsonObject item = element.getAsJsonObject();
                String word = SearchResultJson.firstText(item, "searchWord", "first", "keyword");
                if (word.isEmpty()) continue;
                boolean duplicate = false;
                for (HotWord existing : result) {
                    if (existing.word.equals(word)) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) continue;
                long score = 0L;
                try {
                    if (item.has("score") && !item.get("score").isJsonNull()) score = item.get("score").getAsLong();
                } catch (Throwable ignored) {
                    // score 不是数值时按「上游未提供」处理，不显示热度。
                }
                result.add(new HotWord(word, score));
            }
        } catch (Throwable failure) {
            System.err.println("[Music/Search] NetEase hot search failed: " + failure.getMessage());
        }
        return result;
    }

    public static List<String> hotSearch(MusicPlatform platform, int limit) {
        int max = Math.max(1, Math.min(30, limit));
        if (platform == MusicPlatform.QQ) {
            return com.muoniumplayer.core.ncm.qq.QQDiscoveryApi.hotSearches(max);
        }
        if (platform == MusicPlatform.KUGOU) {
            List<String> words = KuGouMusicService.hotSearch();
            return words.size() <= max ? words : new ArrayList<>(words.subList(0, max));
        }
        if (platform != MusicPlatform.NETEASE) return Collections.emptyList();
        try {
            JsonObject root = CloudMusicApi.searchHotDetail().toJsonObject();
            JsonArray data = SearchResultJson.array(root, "data");
            List<String> words = new ArrayList<>();
            if (data == null) return words;
            for (JsonElement element : data) {
                if (words.size() >= max) break;
                if (element == null || !element.isJsonObject()) continue;
                String word = SearchResultJson.firstText(element.getAsJsonObject(), "searchWord", "first", "keyword");
                if (!word.isEmpty() && !words.contains(word)) words.add(word);
            }
            return words;
        } catch (Throwable failure) {
            System.err.println("[Music/Search] NetEase hot search failed: " + failure.getMessage());
            return Collections.emptyList();
        }
    }

    public static PlayList openCollection(Item item) {
        if (item == null || item.collection == null) return null;
        if (item.category == Category.PLAYLIST) {
            item.collection.setSearchCollection(true);
            return item.collection;
        }
        if (item.category != Category.ALBUM) return null;
        // 酷狗专辑曲目接口只取第 1 页且单页上限 300；按契约请求「全部」时不要把截断列表标成完整。
        PlayList album = item.collection;
        int wanted = album.getCount() > 0 ? album.getCount() : 500;
        List<Music> tracks = ArtistCatalogService.loadAlbumSongs(album.getPlatform(), item.id,
                album.getPlatform() == MusicPlatform.KUGOU ? Math.min(300, wanted) : wanted);
        album.setSearchMode(true);
        album.setSearchResultList(false);
        album.setSearchCollection(true);
        album.musics = new CopyOnWriteArrayList<>(tracks);
        album.musicsQueried = true;
        album.musicsLoaded = true;
        return album;
    }

    private static Page searchSongs(MusicPlatform platform, String query, int offset, int page, int limit) {
        if (platform == MusicPlatform.QQ) {
            // 用带总数的版本：总数来自上游 meta.sum，不再是「已取到的条数」这种估算值——
            // 估算值会让末尾多出一个永远点不出内容的「加载更多」。
            MuQQApi.SearchPage<Music> found = MusicServices.QQ.searchQQTracksPage(query, page, limit);
            return new Page(songItems(found.items), found.total, offset + found.items.size() < found.total);
        }
        if (platform == MusicPlatform.KUGOU) {
            List<Music> songs = KuGouMusicService.search(query, limit, page);
            return songPage(songs, offset, limit);
        }
        JsonObject result = cloudSearch(query, CloudMusicApi.SearchType.Single, offset, limit);
        JsonArray rows = SearchResultJson.array(result, "songs");
        List<Item> items = new ArrayList<>();
        if (rows != null) {
            for (JsonElement element : rows) {
                if (element == null || !element.isJsonObject()) continue;
                try {
                    JsonObject row = element.getAsJsonObject();
                    Music song = JsonUtils.parse(row, Music.class);
                    if (song == null) continue;
                    song.applyNeteaseMetadata(row, null);
                    items.add(new Item(Category.SONG, song.getSourceId(), song.getName(),
                            song.getArtistsName(), song.getCoverUrl(500), 0, 0L, song, null, null));
                } catch (RuntimeException ignored) {
                }
            }
        }
        int total = SearchResultJson.integer(result, "songCount", offset + items.size());
        return new Page(items, total, offset + items.size() < total);
    }

    private static Page searchAlbums(MusicPlatform platform, String query, int offset, int page, int limit) {
        List<Item> items = new ArrayList<>();
        int total = 0;
        if (platform == MusicPlatform.QQ) {
            MuQQApi.SearchCatalogPage result = MusicServices.QQ.searchQQAlbums(query, page, limit);
            total = result.total;
            for (MuQQApi.SearchCatalogItem album : result.items) {
                items.add(catalogItem(platform, Category.ALBUM, album.id, album.name, album.artist,
                        album.coverUrl, album.itemCount, album.playCount));
            }
        } else if (platform == MusicPlatform.KUGOU) {
            KuGouMusicService.SearchPage result = KuGouMusicService.searchAlbumsPage(query, limit, page);
            for (PlayList album : result.items) items.add(fromPlayList(platform, Category.ALBUM, album));
            total = result.total;
        } else {
            JsonObject result = cloudSearch(query, CloudMusicApi.SearchType.Album, offset, limit);
            JsonArray rows = SearchResultJson.array(result, "albums");
            if (rows != null) {
                for (JsonElement element : rows) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject album = element.getAsJsonObject();
                    String id = SearchResultJson.text(album, "id");
                    String name = SearchResultJson.text(album, "name");
                    if (id.isEmpty() || name.isEmpty()) continue;
                    JsonObject artist = SearchResultJson.object(album, "artist");
                    items.add(catalogItem(platform, Category.ALBUM, id, name,
                            SearchResultJson.artistName(album, artist), SearchResultJson.firstText(album, "picUrl", "blurPicUrl"),
                            SearchResultJson.integer(album, "size", 0), 0L));
                }
            }
            total = SearchResultJson.integer(result, "albumCount", offset + items.size());
        }
        if (total < offset + items.size()) total = offset + items.size();
        return new Page(items, total, items.size() == limit || offset + items.size() < total);
    }

    private static Page searchPlaylists(MusicPlatform platform, String query, int offset, int page, int limit) {
        List<Item> items = new ArrayList<>();
        int total = 0;
        if (platform == MusicPlatform.QQ) {
            MuQQApi.SearchCatalogPage result = MusicServices.QQ.searchQQPlaylists(query, page, limit);
            total = result.total;
            for (MuQQApi.SearchCatalogItem playlist : result.items) {
                items.add(catalogItem(platform, Category.PLAYLIST, playlist.id, playlist.name,
                        playlist.creator, playlist.coverUrl, playlist.itemCount, playlist.playCount));
            }
        } else if (platform == MusicPlatform.KUGOU) {
            KuGouMusicService.SearchPage result = KuGouMusicService.searchPlaylistsPage(query, limit, page);
            for (PlayList playlist : result.items) items.add(fromPlayList(platform, Category.PLAYLIST, playlist));
            total = result.total;
        } else {
            JsonObject result = cloudSearch(query, CloudMusicApi.SearchType.Playlist, offset, limit);
            JsonArray rows = SearchResultJson.array(result, "playlists");
            if (rows != null) {
                for (JsonElement element : rows) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject playlist = element.getAsJsonObject();
                    String id = SearchResultJson.text(playlist, "id");
                    String name = SearchResultJson.text(playlist, "name");
                    if (id.isEmpty() || name.isEmpty()) continue;
                    JsonObject creator = SearchResultJson.object(playlist, "creator");
                    items.add(catalogItem(platform, Category.PLAYLIST, id, name,
                            SearchResultJson.text(creator, "nickname"), SearchResultJson.firstText(playlist, "coverImgUrl", "picUrl"),
                            SearchResultJson.integer(playlist, "trackCount", 0), SearchResultJson.longValue(playlist, "playCount", 0L)));
                }
            }
            total = SearchResultJson.integer(result, "playlistCount", offset + items.size());
        }
        if (total < offset + items.size()) total = offset + items.size();
        return new Page(items, total, items.size() == limit || offset + items.size() < total);
    }

    private static List<Item> songItems(List<Music> songs) {
        List<Item> items = new ArrayList<>(songs.size());
        for (Music song : songs) {
            if (song == null) continue;
            items.add(new Item(Category.SONG, song.getSourceId(), song.getName(), song.getArtistsName(),
                    song.getCoverUrl(500), 0, 0L, song, null, null));
        }
        return items;
    }

    /** 上游不给总数的平台用这个：总数按「已取到的条数」估算，满页就认为可能还有。 */
    static Page songPage(List<Music> songs, int offset, int limit) {
        List<Item> items = songItems(songs);
        return new Page(items, offset + items.size(), items.size() == limit);
    }

    private static Item catalogItem(MusicPlatform platform, Category category, String id, String name,
                                    String subtitle, String cover, int itemCount, long playCount) {
        PlayList collection = new PlayList(numericId(id), name, cover, itemCount, playCount,
                null, subtitle, 0L);
        collection.setPlatform(platform);
        collection.setPlatformPlaylistId(id);
        return new Item(category, id, name, subtitle, cover, itemCount, playCount,
                null, null, collection);
    }

    private static Item fromPlayList(MusicPlatform platform, Category category, PlayList playlist) {
        String id = playlist.getPlatformPlaylistId();
        if (id.startsWith("album:")) id = id.substring("album:".length());
        String subtitle = playlist.getDescription();
        if (subtitle == null || subtitle.trim().isEmpty()) {
            subtitle = category == Category.ALBUM ? "专辑" : "歌单";
        }
        return new Item(category, id, playlist.getName(), subtitle,
                playlist.getCoverUrl(), playlist.getCount(), playlist.getPlayCount(),
                null, null, playlist);
    }

    private static long numericId(String id) {
        try {
            return Math.max(1L, Long.parseLong(id));
        } catch (RuntimeException ignored) {
            return ((long) id.hashCode() & 0xffffffffL) + 1L;
        }
    }

    private static JsonObject cloudSearch(String keyword, CloudMusicApi.SearchType type, int offset, int limit) {
        try {
            MusicServices.initialize(OptionsUtil.getCookie());
            JsonObject root = CloudMusicApi.cloudSearch(keyword, type, offset, limit).toJsonObject();
            return SearchResultJson.object(root, "result");
        } catch (Throwable failure) {
            System.err.println("[Music/Search] NetEase " + type + " search failed: " + failure.getMessage());
            return null;
        }
    }

    private static Page emptyPage() {
        return new Page(Collections.emptyList(), 0, false);
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }
}

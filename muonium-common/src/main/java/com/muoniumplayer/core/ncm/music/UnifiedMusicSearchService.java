package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.music.source.MuQQApi;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.api.CloudMusicApi;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.dto.User;
import com.muoniumplayer.core.screens.ncm.panels.PlaylistPanel;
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

    public static Page search(MusicPlatform platform, Category category, String keyword, int offset, int limit) {
        if (!supports(platform) || category == null || keyword == null || keyword.trim().isEmpty()) {
            return emptyPage();
        }
        int start = Math.max(0, offset);
        int pageSize = Math.max(1, Math.min(50, limit));
        int page = start / pageSize + 1;
        String query = keyword.trim();
        // QQ 歌手搜索接口单页上限 30；统一层若按更大的页取，适配层会按 30 换页造成重叠。
        // 这里只对 QQ 歌手把页大小夹到 30，其余分类/平台的分页契约保持不变。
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
            JsonArray data = array(root, "data");
            List<String> words = new ArrayList<>();
            if (data == null) return words;
            for (JsonElement element : data) {
                if (words.size() >= max) break;
                if (element == null || !element.isJsonObject()) continue;
                String word = firstText(element.getAsJsonObject(), "searchWord", "first", "keyword");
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
            List<Music> songs = NeteaseMusicService.searchQQTracks(query, page, limit);
            return songPage(songs, offset, limit);
        }
        if (platform == MusicPlatform.KUGOU) {
            List<Music> songs = KuGouMusicService.search(query, limit, page);
            return songPage(songs, offset, limit);
        }
        JsonObject result = cloudSearch(query, CloudMusicApi.SearchType.Single, offset, limit);
        JsonArray rows = array(result, "songs");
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
        int total = integer(result, "songCount", offset + items.size());
        return new Page(items, total, offset + items.size() < total);
    }

    private static Page searchAlbums(MusicPlatform platform, String query, int offset, int page, int limit) {
        List<Item> items = new ArrayList<>();
        int total = 0;
        if (platform == MusicPlatform.QQ) {
            MuQQApi.SearchCatalogPage result = NeteaseMusicService.searchQQAlbums(query, page, limit);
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
            JsonArray rows = array(result, "albums");
            if (rows != null) {
                for (JsonElement element : rows) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject album = element.getAsJsonObject();
                    String id = text(album, "id");
                    String name = text(album, "name");
                    if (id.isEmpty() || name.isEmpty()) continue;
                    JsonObject artist = object(album, "artist");
                    items.add(catalogItem(platform, Category.ALBUM, id, name,
                            artistName(album, artist), firstText(album, "picUrl", "blurPicUrl"),
                            integer(album, "size", 0), 0L));
                }
            }
            total = integer(result, "albumCount", offset + items.size());
        }
        if (total < offset + items.size()) total = offset + items.size();
        return new Page(items, total, items.size() == limit || offset + items.size() < total);
    }

    private static Page searchPlaylists(MusicPlatform platform, String query, int offset, int page, int limit) {
        List<Item> items = new ArrayList<>();
        int total = 0;
        if (platform == MusicPlatform.QQ) {
            MuQQApi.SearchCatalogPage result = NeteaseMusicService.searchQQPlaylists(query, page, limit);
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
            JsonArray rows = array(result, "playlists");
            if (rows != null) {
                for (JsonElement element : rows) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject playlist = element.getAsJsonObject();
                    String id = text(playlist, "id");
                    String name = text(playlist, "name");
                    if (id.isEmpty() || name.isEmpty()) continue;
                    JsonObject creator = object(playlist, "creator");
                    items.add(catalogItem(platform, Category.PLAYLIST, id, name,
                            text(creator, "nickname"), firstText(playlist, "coverImgUrl", "picUrl"),
                            integer(playlist, "trackCount", 0), longValue(playlist, "playCount", 0L)));
                }
            }
            total = integer(result, "playlistCount", offset + items.size());
        }
        if (total < offset + items.size()) total = offset + items.size();
        return new Page(items, total, items.size() == limit || offset + items.size() < total);
    }

    private static Page songPage(List<Music> songs, int offset, int limit) {
        List<Item> items = new ArrayList<>(songs.size());
        for (Music song : songs) {
            if (song == null) continue;
            items.add(new Item(Category.SONG, song.getSourceId(), song.getName(), song.getArtistsName(),
                    song.getCoverUrl(500), 0, 0L, song, null, null));
        }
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
            NeteaseMusicService.initialize(OptionsUtil.getCookie());
            JsonObject root = CloudMusicApi.cloudSearch(keyword, type, offset, limit).toJsonObject();
            return object(root, "result");
        } catch (Throwable failure) {
            System.err.println("[Music/Search] NetEase " + type + " search failed: " + failure.getMessage());
            return null;
        }
    }

    private static Page emptyPage() {
        return new Page(Collections.emptyList(), 0, false);
    }

    private static JsonObject object(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonObject()) return null;
        return parent.getAsJsonObject(key);
    }

    private static JsonArray array(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonArray()) return null;
        return parent.getAsJsonArray(key);
    }

    private static String text(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return "";
        try { return parent.get(key).getAsString(); } catch (RuntimeException ignored) { return ""; }
    }

    private static String artistName(JsonObject album, JsonObject artist) {
        String value = text(artist, "name");
        if (!value.isEmpty()) return value;
        JsonArray artists = array(album, "artists");
        if (artists != null) {
            for (JsonElement element : artists) {
                if (element != null && element.isJsonObject()) {
                    value = text(element.getAsJsonObject(), "name");
                    if (!value.isEmpty()) return value;
                }
            }
        }
        return "";
    }

    private static String firstText(JsonObject parent, String... keys) {
        for (String key : keys) {
            String value = text(parent, key).trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static int integer(JsonObject parent, String key, int fallback) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return fallback;
        try { return Math.max(0, parent.get(key).getAsInt()); } catch (RuntimeException ignored) { return fallback; }
    }

    private static long longValue(JsonObject parent, String key, long fallback) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return fallback;
        try { return Math.max(0L, parent.get(key).getAsLong()); } catch (RuntimeException ignored) { return fallback; }
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }
}

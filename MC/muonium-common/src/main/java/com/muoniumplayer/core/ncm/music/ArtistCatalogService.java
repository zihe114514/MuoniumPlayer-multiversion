package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.utils.json.JsonUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Platform artist search and detail adapters used by the SPlayer-style NCM UI. */
public final class ArtistCatalogService {
    private ArtistCatalogService() {
    }

    public static final class ArtistRef {
        public final MusicPlatform platform;
        public final String id;
        public final String name;
        public final String cover;
        public final int songCount;
        public final int albumCount;
        public final String description;

        public ArtistRef(MusicPlatform platform, String id, String name, String cover,
                         int songCount, int albumCount) {
            this(platform, id, name, cover, songCount, albumCount, "");
        }

        public ArtistRef(MusicPlatform platform, String id, String name, String cover,
                         int songCount, int albumCount, String description) {
            this.platform = platform;
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.cover = cover == null ? "" : cover;
            this.songCount = Math.max(0, songCount);
            this.albumCount = Math.max(0, albumCount);
            this.description = description == null ? "" : description;
        }
    }

    public static final class ArtistAlbum {
        public final String id;
        public final String name;
        public final String cover;
        public final int trackCount;
        /** 专辑的歌手名（SPlayer {@code toAlbum} 的 {@code artist}）；收藏页卡片拿它当副标题。 */
        public final String artist;

        public ArtistAlbum(String id, String name, String cover, int trackCount) {
            this(id, name, cover, trackCount, "");
        }

        public ArtistAlbum(String id, String name, String cover, int trackCount, String artist) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.cover = cover == null ? "" : cover;
            this.trackCount = Math.max(0, trackCount);
            this.artist = artist == null ? "" : artist;
        }
    }

    public static final class ArtistPage {
        public final ArtistRef artist;
        public final List<Music> songs;
        public final List<ArtistAlbum> albums;
        public final boolean moreSongs;

        public ArtistPage(ArtistRef artist, List<Music> songs, List<ArtistAlbum> albums, boolean moreSongs) {
            this.artist = artist;
            this.songs = Collections.unmodifiableList(new ArrayList<>(songs));
            this.albums = Collections.unmodifiableList(new ArrayList<>(albums));
            this.moreSongs = moreSongs;
        }
    }

    public static final class SearchPage {
        public final List<ArtistRef> items;
        public final int total;

        SearchPage(List<ArtistRef> items, int total) {
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.total = Math.max(0, total);
        }
    }

    public static List<ArtistRef> search(MusicPlatform platform, String keyword, int offset, int limit) {
        return searchPage(platform, keyword, offset, limit).items;
    }

    public static SearchPage searchPage(MusicPlatform platform, String keyword, int offset, int limit) {
        if (platform == null || keyword == null || keyword.trim().isEmpty()) {
            return new SearchPage(Collections.emptyList(), 0);
        }
        int start = Math.max(0, offset);
        int count = Math.max(1, Math.min(50, limit));
        if (platform == MusicPlatform.NETEASE) return searchNeteasePage(keyword.trim(), start, count);
        if (platform == MusicPlatform.QQ) {
            List<ArtistRef> items = MusicServices.QQ.searchQQArtists(keyword.trim(), start, count);
            return new SearchPage(items, start + items.size());
        }
        if (platform == MusicPlatform.KUGOU) return searchKugouPage(keyword.trim(), start, count);
        return new SearchPage(Collections.emptyList(), 0);
    }

    private static List<ArtistRef> searchNetease(String keyword, int offset, int limit) {
        return searchNeteasePage(keyword, offset, limit).items;
    }

    private static SearchPage searchNeteasePage(String keyword, int offset, int limit) {
        MusicServices.initialize(com.muoniumplayer.core.ncm.OptionsUtil.getCookie());
        JsonObject root = CloudMusicApi.searchArtists(keyword, offset, limit).toJsonObject();
        JsonObject result = object(root, "result");
        JsonArray artists = array(result, "artists");
        List<ArtistRef> output = new ArrayList<>();
        if (artists == null) return new SearchPage(output, integer(result, "artistCount"));
        for (JsonElement element : artists) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject artist = element.getAsJsonObject();
            String id = text(artist, "id");
            String name = text(artist, "name");
            if (id.isEmpty() || name.isEmpty()) continue;
            output.add(new ArtistRef(MusicPlatform.NETEASE, id, name,
                    firstText(artist, "img1v1Url", "picUrl"), integer(artist, "musicSize"), integer(artist, "albumSize")));
        }
        return new SearchPage(output, Math.max(integer(result, "artistCount"), output.size() + offset));
    }

    private static List<ArtistRef> searchKugou(String keyword, int offset, int limit) {
        return searchKugouPage(keyword, offset, limit).items;
    }

    private static SearchPage searchKugouPage(String keyword, int offset, int limit) {
        int page = Math.max(1, offset / Math.max(1, limit) + 1);
        KuGouMusicService.SearchPage search = KuGouMusicService.searchArtistsPage(keyword, limit, page);
        List<PlayList> results = search.items;
        List<ArtistRef> output = new ArrayList<>(results.size());
        for (PlayList result : results) {
            String id = result.getPlatformPlaylistId();
            if (id != null && id.startsWith("artist:")) id = id.substring("artist:".length());
            if (id == null || id.isEmpty() || result.getName() == null || result.getName().isEmpty()) continue;
            output.add(new ArtistRef(MusicPlatform.KUGOU, id, result.getName(), result.getCoverUrl(),
                    result.getSearchSongCount() > 0 ? result.getSearchSongCount() : result.getCount(),
                    result.getSearchAlbumCount(), result.getDescription()));
        }
        return new SearchPage(output, Math.max(search.total, offset + output.size()));
    }

    public static ArtistPage load(ArtistRef ref, int songOffset, int songLimit) {
        if (ref == null || ref.id.isEmpty()) return null;
        if (ref.platform == MusicPlatform.NETEASE) return loadNetease(ref, songOffset, songLimit);
        if (ref.platform == MusicPlatform.QQ) return MusicServices.QQ.loadQQArtist(ref, songOffset, songLimit);
        if (ref.platform == MusicPlatform.KUGOU) return loadKugou(ref, songOffset, songLimit);
        return null;
    }

    private static ArtistPage loadNetease(ArtistRef requested, int songOffset, int songLimit) {
        MusicServices.initialize(com.muoniumplayer.core.ncm.OptionsUtil.getCookie());
        JsonObject detail = CloudMusicApi.artistInfo(requested.id).toJsonObject();
        JsonObject artistObject = object(detail, "artist");
        if (artistObject == null) return null;
        String id = firstText(artistObject, "id");
        if (id.isEmpty()) id = requested.id;
        String name = firstText(artistObject, "name");
        if (name.isEmpty()) name = requested.name;
        String cover = firstText(artistObject, "img1v1Url", "picUrl");
        if (cover.isEmpty()) cover = requested.cover;
        int songCount = integer(artistObject, "musicSize");
        int albumCount = integer(artistObject, "albumSize");
        String description = firstText(artistObject, "briefDesc", "description");

        JsonObject albumResponse = CloudMusicApi.artistAlbums(id, 0, 100).toJsonObject();
        JsonArray rawAlbums = array(albumResponse, "hotAlbums");
        List<ArtistAlbum> albums = new ArrayList<>();
        if (rawAlbums != null) {
            for (JsonElement element : rawAlbums) {
                if (element == null || !element.isJsonObject()) continue;
                JsonObject album = element.getAsJsonObject();
                String albumId = firstText(album, "id");
                String albumName = firstText(album, "name");
                if (albumId.isEmpty() || albumName.isEmpty()) continue;
                albums.add(new ArtistAlbum(albumId, albumName, firstText(album, "picUrl"), integer(album, "size")));
            }
        }
        if (albumCount == 0) albumCount = albums.size();

        JsonObject songsResponse = CloudMusicApi.artistSongs(id, "hot", songOffset, songLimit).toJsonObject();
        JsonArray rawSongs = array(songsResponse, "songs");
        if (songOffset == 0 && (rawSongs == null || rawSongs.size() < Math.min(50, songLimit))) {
            JsonArray hotSongs = array(detail, "hotSongs");
            if (hotSongs != null && !hotSongs.isEmpty()) rawSongs = hotSongs;
        }
        List<Music> songs = parseNeteaseSongs(rawSongs);
        if (songCount == 0) songCount = integer(songsResponse, "total");
        boolean more = bool(songsResponse, "more") || songOffset + songs.size() < songCount;
        return new ArtistPage(new ArtistRef(MusicPlatform.NETEASE, id, name, cover, songCount, albumCount, description), songs, albums, more);
    }

    private static ArtistPage loadKugou(ArtistRef requested, int songOffset, int songLimit) {
        PlayList detail = KuGouMusicService.artistInfo(requested.id);
        if (detail == null) return null;
        int pageSize = Math.max(1, Math.min(300, songLimit));
        int pageNumber = Math.max(1, songOffset / pageSize + 1);
        List<Music> page = KuGouMusicService.artistSongs(requested.id, pageNumber, pageSize);
        List<PlayList> rawAlbums = KuGouMusicService.artistAlbums(requested.id, 100);
        List<ArtistAlbum> albums = new ArrayList<>(rawAlbums.size());
        for (PlayList album : rawAlbums) {
            String albumId = album.getPlatformPlaylistId();
            if (albumId != null && albumId.startsWith("album:")) albumId = albumId.substring("album:".length());
            albums.add(new ArtistAlbum(albumId, album.getName(), album.getCoverUrl(), album.getCount()));
        }
        String id = detail.getPlatformPlaylistId();
        if (id != null && id.startsWith("artist:")) id = id.substring("artist:".length());
        if (id == null || id.isEmpty()) id = requested.id;
        // 歌手专辑接口单次最多取 100 张；接口给了专辑总数就用它，避免把「已取到的」当成「一共有的」。
        ArtistRef artist = new ArtistRef(MusicPlatform.KUGOU, id, detail.getName(), detail.getCoverUrl(),
                detail.getCount(), Math.max(requested.albumCount, albums.size()), detail.getDescription());
        return new ArtistPage(artist, page, albums, songOffset + page.size() < detail.getCount());
    }

    public static List<Music> loadAlbumSongs(MusicPlatform platform, String albumId, int limit) {
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.albumSongs(albumId, limit);
        if (platform == MusicPlatform.QQ) return MusicServices.QQ.loadQQAlbum(albumId, limit);
        if (platform != MusicPlatform.NETEASE) return Collections.emptyList();
        MusicServices.initialize(com.muoniumplayer.core.ncm.OptionsUtil.getCookie());
        JsonObject root = CloudMusicApi.album(Long.parseLong(albumId)).toJsonObject();
        return parseNeteaseSongs(array(root, "songs"));
    }

    private static List<Music> parseNeteaseSongs(JsonArray songs) {
        List<Music> result = new ArrayList<>();
        if (songs == null) return result;
        for (JsonElement element : songs) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            try {
                Music music = JsonUtils.parse(object, Music.class);
                if (music == null) continue;
                music.applyNeteaseMetadata(object, null);
                result.add(music);
            } catch (RuntimeException ignored) {
            }
        }
        return result;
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

    private static String firstText(JsonObject parent, String... keys) {
        for (String key : keys) {
            String value = text(parent, key);
            if (!value.trim().isEmpty()) return value.trim();
        }
        return "";
    }

    private static int integer(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return 0;
        try { return Math.max(0, parent.get(key).getAsInt()); } catch (RuntimeException ignored) { return 0; }
    }

    private static boolean bool(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return false;
        try { return parent.get(key).getAsBoolean(); } catch (RuntimeException ignored) { return false; }
    }
}

package com.muoniumplayer.core.ncm.netease;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 网易云收藏、喜欢列表和自建歌单的查询及写入。 */
public final class NeteaseLibrary {
    private NeteaseLibrary() {}

    // ── 网易云自建歌单的写操作（阻塞；由调用方放到后台线程）────────────────────

    /**
     * 网易云的「我喜欢的音乐」歌单：账号歌单里<b>第一张自建歌单</b>就是它（{@code /api/user/playlist}
     * 按创建顺序返回，红心单是每个账号最早的一张）。账号歌单还没到手上、或第一张是收藏来的单子时
     * 返回 {@code null}。
     *
     * <p>这是全仓<b>唯一</b>的识别口径：侧栏的固定栏目、心动模式的种子歌单、歌单页判断「这张能不能
     * 改名 / 删除」都调它。以前这份判据抄在三个私有方法里，任何一处改了另两处就跟不上。</p>
     */
    public static PlayList likedNeteasePlaylist() {
        List<PlayList> playlists = CloudMusic.playLists;
        if (playlists == null || playlists.isEmpty()) return null;
        for (PlayList candidate : playlists) {
            if (candidate == null || candidate.isSubscribed()) continue;
            return candidate;
        }
        return null;
    }

    /** {@link #likedNeteasePlaylist()} 的 id；拿不到时为 0。 */
    public static long likedNeteasePlaylistId() {
        PlayList liked = likedNeteasePlaylist();
        return liked == null ? 0L : liked.getId();
    }

    /**
     * 我收藏的专辑（{@code /api/album/sublist}）。阻塞调用，放到工作线程；未登录返回空列表。
     *
     * <p>端点与字段对齐 SPlayer 的 {@code fetchUserAlbums}/{@code toAlbum}：响应 {@code data} 数组
     * 逐条取 {@code id} / {@code name} / {@code picUrl} / {@code artists[].name}（或 {@code artist.name}）
     * / {@code size}，按 {@code hasMore} 翻页（封顶 500 条）。字段缺失或类型不对的条目整条跳过，
     * 请求失败返回空列表而不是抛出。<b>未做线上实测</b>。</p>
     */
    public static List<ArtistCatalogService.ArtistAlbum> subscribedNeteaseAlbums() {
        if (CloudMusic.likeList == null) return Collections.emptyList();
        List<ArtistCatalogService.ArtistAlbum> albums = new ArrayList<>();
        try {
            int offset = 0;
            while (offset < 500) {
                JsonObject body = CloudMusicApi.albumSublist(100, offset).toJsonObject();
                JsonArray entries = body.has("data") && body.get("data").isJsonArray()
                        ? body.getAsJsonArray("data") : null;
                if (entries == null) break;
                for (JsonElement element : entries) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject entry = element.getAsJsonObject();
                    long id = jsonLong(entry, "id");
                    String name = jsonString(entry, "name");
                    if (id <= 0L || name == null || name.trim().isEmpty()) continue;
                    albums.add(new ArtistCatalogService.ArtistAlbum(String.valueOf(id), name,
                            jsonString(entry, "picUrl"), (int) Math.max(0L, jsonLong(entry, "size")),
                            albumArtistsOf(entry)));
                }
                if (entries.size() < 100 || !body.has("hasMore") || body.get("hasMore").isJsonNull()
                        || !body.get("hasMore").getAsBoolean()) break;
                offset += entries.size();
            }
        } catch (Throwable failure) {
            MultiThreadingUtil.LOGGER.catching(failure);
            return Collections.emptyList();
        }
        return albums;
    }

    /** 专辑条目的歌手名：{@code artists[].name} 用「 / 」连接，没有时退 {@code artist.name}。 */
    private static String albumArtistsOf(JsonObject entry) {
        if (entry.has("artists") && entry.get("artists").isJsonArray()) {
            StringBuilder joined = new StringBuilder();
            for (JsonElement element : entry.getAsJsonArray("artists")) {
                if (element == null || !element.isJsonObject()) continue;
                String name = jsonString(element.getAsJsonObject(), "name");
                if (name == null || name.trim().isEmpty()) continue;
                if (joined.length() > 0) joined.append(" / ");
                joined.append(name.trim());
            }
            if (joined.length() > 0) return joined.toString();
        }
        JsonObject artist = entry.has("artist") && entry.get("artist").isJsonObject()
                ? entry.getAsJsonObject("artist") : null;
        return artist == null ? "" : jsonString(artist, "name");
    }

    /**
     * 我收藏的歌手（{@code /api/artist/sublist}）。阻塞调用，放到工作线程；未登录返回空列表。
     * 字段对齐 SPlayer 的 {@code toArtist}：{@code id} / {@code name} / {@code img1v1Url ?? picUrl} /
     * {@code albumSize}，按 {@code hasMore} 翻页。<b>未做线上实测</b>。
     */
    public static List<ArtistCatalogService.ArtistRef> subscribedNeteaseArtists() {
        if (CloudMusic.likeList == null) return Collections.emptyList();
        List<ArtistCatalogService.ArtistRef> artists = new ArrayList<>();
        try {
            int offset = 0;
            while (offset < 500) {
                JsonObject body = CloudMusicApi.artistSublist(100, offset).toJsonObject();
                JsonArray entries = body.has("data") && body.get("data").isJsonArray()
                        ? body.getAsJsonArray("data") : null;
                if (entries == null) break;
                for (JsonElement element : entries) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject entry = element.getAsJsonObject();
                    long id = jsonLong(entry, "id");
                    String name = jsonString(entry, "name");
                    if (id <= 0L || name == null || name.trim().isEmpty()) continue;
                    String cover = jsonString(entry, "img1v1Url");
                    if (cover == null || cover.trim().isEmpty()) cover = jsonString(entry, "picUrl");
                    artists.add(new ArtistCatalogService.ArtistRef(MusicPlatform.NETEASE, String.valueOf(id),
                            name, cover, 0, (int) Math.max(0L, jsonLong(entry, "albumSize"))));
                }
                if (entries.size() < 100 || !body.has("hasMore") || body.get("hasMore").isJsonNull()
                        || !body.get("hasMore").getAsBoolean()) break;
                offset += entries.size();
            }
        } catch (Throwable failure) {
            MultiThreadingUtil.LOGGER.catching(failure);
            return Collections.emptyList();
        }
        return artists;
    }

    /** 容错读一个数值字段：缺键、null 或类型不对都返回 0。 */
    private static long jsonLong(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return 0L;
        try {
            return object.get(key).getAsLong();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /** 容错读一个字符串字段：缺键、null 或类型不对都返回 null。 */
    private static String jsonString(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return null;
        try {
            return object.get(key).getAsString();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 改网易云自建歌单的名字。{@code message} 为空表示成功，否则是给用户看的原因。 */
    public static String renameNeteasePlaylist(long playlistId, String name) {
        return CloudMusicApi.awaitNeteaseWrite(CloudMusicApi.playlistNameUpdate(playlistId, name));
    }

    /** 改网易云自建歌单的简介；空串即清空。 */
    public static String updateNeteasePlaylistDescription(long playlistId, String description) {
        return CloudMusicApi.awaitNeteaseWrite(CloudMusicApi.playlistDescUpdate(playlistId,
                description == null ? "" : description));
    }

    /** 删除网易云自建歌单（不可恢复；红心歌单由调用方拦住，不走到这里）。 */
    public static String deleteNeteasePlaylist(long playlistId) {
        return CloudMusicApi.awaitNeteaseWrite(CloudMusicApi.playlistDelete(playlistId));
    }

    /**
     * 批量加 / 删网易云歌单里的曲目。{@code message} 为空表示上游已确认每一首都生效；
     * 部分未确认时带上未生效的首数。
     */
    public static String manipulateNeteasePlaylistTracks(long playlistId, List<Long> trackIds, boolean add) {
        return CloudMusicApi.manipulateTracks(playlistId, trackIds, add).getMessage();
    }
}

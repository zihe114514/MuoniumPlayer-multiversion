package com.muoniumplayer.core.ncm.kugou;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 酷狗搜索解析的离线契约：喂进<b>真实响应结构</b>，断言解析结果。
 *
 * <p>用例里的 JSON 是 2026-11 对真实接口抓到的行（只留字段名与形状，值换成短样例）。
 * 搜索类故障几乎都是「上游回了数据、解析没对上」，而那种失败上游不报错、日志里也没痕迹，
 * 只能在这一层拦。</p>
 */
class KuGouSearchParseTest {

    /** 实测 {@code /v1/search/author} 的一行：键是首字母大写的。 */
    private static final String AUTHOR_ROW = "{\"AuthorId\":3520,\"AuthorName\":\"周杰伦\",\"IsSettledAuthor\":0,"
            + "\"Avatar\":\"http://singerimg.kugou.com/uploadpic/softhead/240/a.jpg\",\"Heat\":21099892,"
            + "\"AlbumCount\":49,\"AudioCount\":1885,\"VideoCount\":2844,\"FansNum\":25987526,\"UserId\":0,"
            + "\"FirstFrameImage\":\"http://singerimg.kugou.com/uploadpic/softhead/{size}/b.jpg\",\"IsReal\":1}";

    @Test
    @DisplayName("歌手搜索：按首字母大写的真实键解析，不再一条都对不上")
    void parsesArtistRowsWithCapitalisedKeys() {
        JsonObject root = new JsonParser().parse("{\"status\":1,\"error_code\":0,\"data\":{\"total\":35,\"lists\":["
                + AUTHOR_ROW + "]}}").getAsJsonObject();

        KuGouMusicApi.SearchPage<KuGouMusicApi.Playlist> page =
                KuGouMusicApi.parseSearchPage(root, KuGouMusicApi.SearchType.ARTIST);

        assertEquals(1, page.items.size(), "上游回了一行就必须解析出一行");
        assertEquals(35, page.total);
        KuGouMusicApi.Playlist artist = page.items.get(0);
        assertEquals("3520", artist.id);
        assertEquals("周杰伦", artist.name);
        assertEquals(KuGouMusicApi.KIND_ARTIST, artist.kind);
        assertEquals("http://singerimg.kugou.com/uploadpic/softhead/240/a.jpg", artist.coverTemplate);
        assertEquals(1885, artist.songCount, "歌曲数取 AudioCount");
        assertEquals(49, artist.albumCount, "专辑数取 AlbumCount");
        assertEquals(1885, artist.trackCount);
        assertEquals(25987526L, artist.fanCount);
    }

    @Test
    @DisplayName("歌手搜索：旧的全小写键仍然认（别的入口/旧缓存可能还是这种形状）")
    void stillParsesLowercaseArtistKeys() {
        JsonObject root = new JsonParser().parse("{\"data\":{\"lists\":[{\"authorid\":\"7\",\"authorname\":\"甲\","
                + "\"avatar\":\"http://x/a.jpg\",\"song_count\":3,\"album_count\":2}]}}").getAsJsonObject();

        KuGouMusicApi.SearchPage<KuGouMusicApi.Playlist> page =
                KuGouMusicApi.parseSearchPage(root, KuGouMusicApi.SearchType.ARTIST);

        assertEquals(1, page.items.size());
        assertEquals("7", page.items.get(0).id);
        assertEquals(3, page.items.get(0).songCount);
        assertEquals(2, page.items.get(0).albumCount);
    }

    @Test
    @DisplayName("专辑搜索：解析专辑，创建者取不到时留空而不是丢掉这一行")
    void parsesAlbumRows() {
        String row = "{\"albumid\":960399,\"albumname\":\"魔杰座\",\"singer\":\"周杰伦\",\"singerid\":\"0\","
                + "\"img\":\"http://imge.kugou.com/stdmusic/240/a.jpg\",\"songcount\":11,\"publish_time\":\"2008-10-15\","
                + "\"singers\":[{\"name\":\"周杰伦\",\"id\":3520}]}";
        JsonObject root = new JsonParser().parse("{\"status\":1,\"error_code\":0,\"data\":{\"total\":500,\"lists\":["
                + row + "]}}").getAsJsonObject();

        KuGouMusicApi.SearchPage<KuGouMusicApi.Playlist> page =
                KuGouMusicApi.parseSearchPage(root, KuGouMusicApi.SearchType.ALBUM);

        assertEquals(1, page.items.size());
        KuGouMusicApi.Playlist album = page.items.get(0);
        assertEquals("960399", album.id);
        assertEquals("魔杰座", album.name);
        assertEquals(KuGouMusicApi.KIND_ALBUM, album.kind);
        assertEquals(11, album.trackCount);
        assertEquals(500, page.total);
    }

    @Test
    @DisplayName("歌单搜索：gid 优先于 specialid 作主键（加载时据此走云端歌单端点）")
    void prefersGidAsPlaylistKey() {
        String row = "{\"specialid\":6409645,\"gid\":\"collection_3_2132029040_287_0\",\"specialname\":\"精选\","
                + "\"img\":\"http://imge.kugou.com/soft/collection/150/a.jpg\",\"nickname\":\"酷乐推荐\","
                + "\"song_count\":194,\"play_count\":\"237942\",\"total_play_count\":\"39335613\"}";
        JsonObject root = new JsonParser().parse("{\"status\":1,\"error_code\":0,\"data\":{\"total\":480,\"lists\":["
                + row + "]}}").getAsJsonObject();

        KuGouMusicApi.SearchPage<KuGouMusicApi.Playlist> page =
                KuGouMusicApi.parseSearchPage(root, KuGouMusicApi.SearchType.PLAYLIST);

        assertEquals(1, page.items.size());
        KuGouMusicApi.Playlist playlist = page.items.get(0);
        assertEquals("collection_3_2132029040_287_0", playlist.collectionId);
        assertEquals("collection_3_2132029040_287_0", playlist.id);
        assertEquals("酷乐推荐", playlist.creator);
        assertEquals(194, playlist.trackCount);
        assertEquals(237942L, playlist.playCount);
    }

    @Test
    @DisplayName("总数不应小于本页条数：total 缺失或偏小都不丢行")
    void totalIsNeverBelowRowCount() {
        JsonObject root = new JsonParser().parse("{\"data\":{\"total\":0,\"lists\":["
                + AUTHOR_ROW + "," + AUTHOR_ROW.replace("3520", "3521") + "]}}").getAsJsonObject();

        KuGouMusicApi.SearchPage<KuGouMusicApi.Playlist> page =
                KuGouMusicApi.parseSearchPage(root, KuGouMusicApi.SearchType.ARTIST);

        assertEquals(2, page.total);
    }

    @Test
    @DisplayName("空响应 / 非 JSON / 上游报错：返回空页，不抛异常")
    void emptyOrFailedResponsesGiveAnEmptyPage() {
        for (JsonObject root : new JsonObject[]{null, new JsonObject(),
                new JsonParser().parse("{\"status\":0,\"error_code\":20028,\"data\":\"本次请求需要验证\"}").getAsJsonObject(),
                new JsonParser().parse("{\"data\":{\"lists\":[]}}").getAsJsonObject()}) {
            KuGouMusicApi.SearchPage<KuGouMusicApi.Playlist> page =
                    KuGouMusicApi.parseSearchPage(root, KuGouMusicApi.SearchType.ARTIST);
            assertTrue(page.items.isEmpty(), "root=" + root);
        }
    }

    @Test
    @DisplayName("缺 id 或缺名字的行被跳过，不影响同一页里的其他行")
    void skipsRowsWithoutIdOrName() {
        JsonArray rows = new JsonArray();
        rows.add(new JsonParser().parse("{\"AuthorId\":\"\",\"AuthorName\":\"没 id\"}").getAsJsonObject());
        rows.add(new JsonParser().parse("{\"AuthorId\":\"9\"}").getAsJsonObject());
        rows.add(new JsonParser().parse(AUTHOR_ROW).getAsJsonObject());
        JsonObject data = new JsonObject();
        data.add("lists", rows);
        data.addProperty("total", 3);
        JsonObject root = new JsonObject();
        root.add("data", data);

        KuGouMusicApi.SearchPage<KuGouMusicApi.Playlist> page =
                KuGouMusicApi.parseSearchPage(root, KuGouMusicApi.SearchType.ARTIST);

        assertEquals(1, page.items.size());
        assertEquals("3520", page.items.get(0).id);
    }

    @Test
    @DisplayName("专辑曲目：页大小固定 50——传 300 上游回 20010 invalid param")
    void albumSongsRequestFiftyPerPage() throws java.io.IOException {
        // 这条只能锁源码：请求体由带网络调用的方法构造，离线断不了。实况见 albumSongs 的注释。
        String source = readSource();
        assertTrue(source.contains("private static final int ALBUM_SONG_PAGE_SIZE = 50;"),
                "专辑曲目每页必须是 50");
        assertTrue(source.contains("body.addProperty(\"pagesize\", ALBUM_SONG_PAGE_SIZE);"),
                "请求体应使用该常量，而不是 clampPageSize(limit)");
    }

    @Test
    @DisplayName("歌手歌曲保持 GET：POST 会被上游按风控拒绝，不能改")
    void artistSongsStaysGet() throws java.io.IOException {
        String source = readSource();
        assertTrue(source.contains("KuGouHttp.get(KuGouHttp.OPENAPI, \"/kmr/v1/audio_group/author\", params,"),
                "歌手歌曲接口应保持 GET");
    }

    private static String readSource() throws java.io.IOException {
        return new String(java.nio.file.Files.readAllBytes(com.muoniumplayer.testsupport.ProjectPaths.sourceFile(
                java.nio.file.Paths.get("com", "muoniumplayer", "core", "ncm", "kugou", "KuGouMusicApi.java"))),
                java.nio.charset.StandardCharsets.UTF_8);
    }
}

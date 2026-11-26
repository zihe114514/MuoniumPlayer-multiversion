package com.muoniumplayer.core.music.source;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MuQQApiSearchCatalogTest {
    @Test
    void parsesAlbumSearchResponseAndTotal() {
        JsonObject response = new JsonParser().parse("{\"meta\":{\"sum\":37},\"body\":{\"item_album\":[{"
                + "\"albummid\":\"A0001\",\"name\":\"Album\",\"pic\":\"//img.test/a.jpg\","
                + "\"singer\":\"Artist\",\"song_num\":12}]}}").getAsJsonObject();

        MuQQApi.SearchCatalogPage page = MuQQApi.parseSearchCatalog(response, 2);

        assertEquals(37, page.total);
        assertEquals(1, page.items.size());
        assertEquals("A0001", page.items.get(0).id);
        assertEquals("https://img.test/a.jpg", page.items.get(0).coverUrl);
        assertEquals("Artist", page.items.get(0).artist);
        assertEquals(12, page.items.get(0).itemCount);
    }

    @Test
    void stripsPlaylistHighlightAndReadsCreatorFields() {
        JsonObject response = new JsonParser().parse("{\"meta\":{\"sum\":1},\"body\":{\"item_songlist\":[{"
                + "\"dissid\":\"12345\",\"dissname\":\"<em>Mix</em> list\","
                + "\"logo\":\"https://img.test/list.jpg\",\"nickname\":\"Uploader\","
                + "\"songnum\":44,\"listennum\":9000}]}}").getAsJsonObject();

        MuQQApi.SearchCatalogPage page = MuQQApi.parseSearchCatalog(response, 3);

        assertEquals(1, page.total);
        assertEquals("Mix list", page.items.get(0).name);
        assertEquals("Uploader", page.items.get(0).creator);
        assertEquals(44, page.items.get(0).itemCount);
        assertEquals(9000L, page.items.get(0).playCount);
    }
}

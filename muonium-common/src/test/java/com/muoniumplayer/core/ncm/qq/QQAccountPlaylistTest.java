package com.muoniumplayer.core.ncm.qq;

import com.google.gson.JsonParser;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QQAccountPlaylistTest {
    @Test void resolvesAccountTidWithoutMatchingTitlesOrDirectoryNumberAsTid() {
        var rows = JsonParser.parseString("""
                [{"dirId":1,"dirName":"我喜欢","tid":201},{"dirId":"201","tid":"8765432101"}]
                """).getAsJsonArray();
        assertEquals(8765432101L, MuQQApi.likedPlaylistDirectory(rows).get("tid").getAsLong());
        rows.remove(1);
        org.junit.jupiter.api.Assertions.assertNull(MuQQApi.likedPlaylistDirectory(rows));
    }

    @Test void separatesSystemDirectoriesFromRealPlaylists() {
        var response = JsonParser.parseString("""
                {"data":{"disslist":[
                  {"dirid":201,"tid":71,"diss_name":"我喜欢"},
                  {"tid":72,"diss_name":"QZone背景音乐"},
                  {"dirid":2,"tid":73,"diss_name":"QZone背景音乐"},
                  {"dirid":3,"diss_name":"缺少歌单ID"},
                  {"dirid":4,"tid":74,"diss_name":"我喜欢"}]}}
                """).getAsJsonObject();
        var lists = new LinkedHashMap<String, PlayList>();
        new QQMusicService(new MuQQApi(), null, () -> {})
                .appendQQAccountPlaylists(lists, response, false, "disslist");
        assertEquals(List.of("73", "74"), List.copyOf(lists.keySet()));
    }
}

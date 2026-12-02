package com.muoniumplayer.core.music.source;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void totalFallsBackToPageSizeWhenMetaIsMissing() {
        // 上游某些响应不带 meta 节点：不能抛 NPE，总数退化为本页条数。
        JsonObject response = new JsonParser().parse("{\"body\":{\"item_album\":["
                + "{\"albummid\":\"A1\",\"name\":\"Album\"},{\"albummid\":\"A2\",\"name\":\"Album 2\"}]}}")
                .getAsJsonObject();

        MuQQApi.SearchCatalogPage page = MuQQApi.parseSearchCatalog(response, 2);

        assertEquals(2, page.total);
        assertEquals(2, page.items.size());
    }

    @Test
    void emptyBodyIsAnEmptyPageNotAnError() {
        // comm 配错时上游就是这样回的：code=0、数组全空。解析层必须安静地返回空页。
        JsonObject response = new JsonParser().parse("{\"body\":{\"singer\":[],\"item_album\":[],"
                + "\"item_songlist\":[]}}").getAsJsonObject();

        assertEquals(0, MuQQApi.parseSearchCatalog(response, 2).items.size());
        assertEquals(0, MuQQApi.parseSearchCatalog(response, 3).items.size());
    }

    @Test
    void searchRequestsUseTheSPlayerClientIdentity() throws IOException {
        // 2026-11 实测（游客态，对真实接口）：QQ 搜索类接口靠「User-Agent + comm」识别客户端。
        // - 桌面浏览器 UA + cv=12080008（旧实现）：目录搜索返回 code=0 但数组全空；单曲搜索被风控后持续 code=2001；
        //   专辑曲目 code=104403。游戏里表现为「QQ 搜索整个不可用」且不报任何错。
        // - SPlayer 同款身份（Android UA + cv=14090008 + 设备字段，搜索再叠加 qqmusiclight 并签名）：
        //   四类搜索、专辑曲目、歌手页全部正常。
        // 签名算法已对 SPlayer 黄金基准逐位核对一致，差异只在身份。离线测试断不了网络，这里锁住源码接线。
        String source = new String(Files.readAllBytes(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "music", "source", "MuQQApi.java"))), StandardCharsets.UTF_8);

        // 默认 comm：Android 客户端身份（SPlayer getCommonParams）。
        assertTrue(source.contains("comm.put(\"cv\", 14090008);"), "默认 comm 的 cv 必须是 14090008");
        assertFalse(source.contains("comm.put(\"cv\", \"12080008\")"),
                "旧的 cv=12080008 配浏览器 UA 会被上游静默拒绝");
        for (String device : new String[]{"chid", "os_ver", "phonetype", "nettype", "udid", "OpenUDID", "QIMEI36"}) {
            assertTrue(source.contains("comm.put(\"" + device + "\""), "默认 comm 缺少设备字段：" + device);
        }
        // 配套 UA。
        assertTrue(source.contains("\"QQMusic 14090008(android 15)\""), "必须使用与 cv 配套的 Android 客户端 UA");
        // 搜索：四类共用同一个签名接口与 comm 覆盖。
        assertTrue(source.contains("\"DoSearchForQQMusicLite\""), "搜索必须走 DoSearchForQQMusicLite");
        // 三个调用点：单曲、歌手、专辑/歌单（后两类共用 searchCatalog，仅 search_type 不同）。
        assertEquals(3, countOf(source, "true, searchComm(), SIGNED_REQ_KEY"),
                "单曲/歌手/专辑歌单三类调用都应走签名请求 + 搜索 comm 覆盖");
        assertTrue(source.contains("\"tmeAppID\", \"qqmusiclight\", \"cv\", \"1003006\", \"v\", \"1003006\""),
                "搜索 comm 覆盖应与 SPlayer 一致");
        // 签名请求：请求键与 SPlayer 一致，URL 只带 sign。
        assertTrue(source.contains("SIGNED_REQ_KEY = \"request\""), "签名请求的请求键应为 request（与 SPlayer 一致）");
        assertFalse(source.contains("\"DoSearchForQQMusicDesktop\""),
                "旧的 Desktop 搜索路径会被风控，不得再有调用（注释里说明来历不算）");
        // 两层返回码都要检查，被拒绝时要留日志（旧实现静默返回空，无从排查）。
        assertTrue(source.contains("int outerCode = intOr(json, \"code\", 0);"), "应检查外层 code");
        assertTrue(source.contains("MuLog.warn(\"QQ RPC 被拒绝"), "接口被拒绝时应记录日志");
    }

    @Test
    void vkeyRequestsCarryCommAndUseHexGuid() throws IOException {
        // 2026-12 实测：取流接口必须带 comm（含 qq/authst）且 guid 必须是 32 位十六进制。
        // 缺 comm 或 10 位数字 guid 时，已登录账号也会收到 104009 invalidq、purl 为空，
        // 表现为无损/高品质全部无法播放。离线断不了真实接口，这里锁住请求接线。
        String source = new String(Files.readAllBytes(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "music", "source", "MuQQApi.java"))),
                StandardCharsets.UTF_8);
        assertTrue(source.contains(
                        "private final String guid = UUID.randomUUID().toString().replace(\"-\", \"\");"),
                "vkey 的 guid 必须是 32 位十六进制（官方客户端同款）");
        int vkeyStart = source.indexOf("private JsonObject vkeyRequest");
        int buildCommStart = source.indexOf("private Map<String, Object> buildComm");
        assertTrue(vkeyStart >= 0 && buildCommStart > vkeyStart, "应能找到 vkeyRequest 与 buildComm");
        assertTrue(source.substring(vkeyStart, buildCommStart)
                        .contains("body.add(\"comm\", GSON.toJsonTree(buildComm(null)));"),
                "vkeyRequest 必须随请求发送 comm（uin/qq/authst），否则上游返回空 purl");
    }

    @Test
    void signerMatchesTheSPlayerGoldenVector() {
        // 请求体与期望签名取自 SPlayer request.spec.ts：对实际发送的那串字节签名。
        String body = "{\"comm\":{\"ct\":11,\"cv\":14090008,\"v\":14090008,\"chid\":\"10003505\",\"os_ver\":\"15\","
                + "\"phonetype\":\"24122RKC7C\",\"tmeAppID\":\"qqmusic\",\"nettype\":\"NETWORK_WIFI\",\"udid\":\"0\","
                + "\"OpenUDID\":\"0\",\"QIMEI36\":\"0\",\"uin\":\"0\"},\"request\":{\"module\":\"test.module\","
                + "\"method\":\"Test\",\"param\":{\"text\":\"中文 /+=\"}}}";
        assertEquals("zzc1e5fa52xvbbw2xnh0dllekgdd2hmt5j9ya7ea27b8", MuSign.sign(body));
    }

    @Test
    void songSearchKeepsTheUpstreamTotalInsteadOfEstimating() throws IOException {
        // 2026-11 实测单曲搜索的响应带 meta.sum。原先 search() 只返回列表、把总数丢了，
        // 统一层只好按「已取到的条数」估算，于是末尾会多出一个点不出内容的「加载更多」。
        // 请求本身离线断不了，这里锁住接线：search() 委托给带总数的 searchPage()，后者读 meta.sum。
        String source = new String(Files.readAllBytes(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "music", "source", "MuQQApi.java"))), StandardCharsets.UTF_8);

        assertTrue(source.contains("return searchPage(keyword, page, limit).items;"),
                "search() 应委托给 searchPage()，两个入口共用同一段请求");
        assertTrue(source.contains("public SearchPage<Track> searchPage(String keyword, int page, int limit)"),
                "应提供带总数的单曲搜索");
        assertTrue(source.contains("intOr(meta, \"sum\", out.size())"), "总数应取 meta.sum，缺失时退化为本页条数");
    }

    private static int countOf(String source, String needle) {
        int count = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + needle.length())) count++;
        return count;
    }
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

class StatisticsArtistUiStaticTest {
    private static final Path JAVA = ProjectPaths.sharedJava();

    @Test
    void statisticsPageAndGlobalSidebarKeyAreWiredOnlyToSplayerBranch() throws Exception {
        String screen = read("screens", "ncm", "NCMScreen.java");
        String navigate = read("screens", "ncm", "panels", "SidebarSections.java");
        String motion = read("screens", "ncm", "panels", "SidebarLayoutMotion.java");
        String panel = read("screens", "ncm", "panels", "StatisticsPanel.java");
        assertTrue(navigate.contains("addSidebarRow(\"nav:stats\""));
        assertTrue(navigate.contains("screen.openStatistics()"));
        assertTrue(screen.contains("public void openStatistics()") && screen.contains("new StatisticsPanel()"));
        assertTrue(screen.contains("this.keepAliveStats = stats;"));
        assertTrue(motion.contains("key.equals(\"nav:stats\")"));
        assertTrue(panel.contains("ListeningStats.requestLoad"));
        String charts = read("screens", "ncm", "panels", "StatisticsCharts.java");
        assertTrue(panel.contains("charts.update(next)") && charts.contains("近 90 天"));
        assertTrue(charts.contains("近 7 天收听") && charts.contains("data.daily.get(index).listenedSeconds"));
        assertTrue(!charts.contains("音频格式") && !charts.contains("getQuality("));
    }

    @Test
    void artistSearchIsLimitedToPlatformsWithVerifiedServiceAdapters() throws Exception {
        String navigate = read("screens", "ncm", "panels", "SidebarSearch.java");
        String catalog = read("ncm", "music", "ArtistCatalogService.java");
        String qq = read("ncm", "qq", "MuQQApi.java");
        assertTrue(navigate.contains("mode == 2 && !supportsArtistSearch(platform)"));
        assertTrue(navigate.contains("searchArtistMode && supportsArtistSearch(searchPlatform)"));
        assertTrue(catalog.contains("platform == MusicPlatform.NETEASE"));
        assertTrue(catalog.contains("platform == MusicPlatform.QQ"));
        assertTrue(catalog.contains("platform == MusicPlatform.KUGOU"));
        // 艺人搜索走 QQ 的搜索 RPC，并且 search_type 传的是 1（歌手实体）。参数表里那一格
        // 是 searchType 形参，真正的取值在 searchArtists 的调用实参上——两处都要在，
        // 少了后一处就只是「有一个叫 search_type 的字段」，不构成艺人搜索的契约。
        assertTrue(qq.contains("DoSearchForQQMusicLite") && qq.contains("\"search_type\", searchType"));
        int searchArtists = qq.indexOf("public List<ArtistSearchItem> searchArtists(");
        int nextMethod = qq.indexOf("public ", searchArtists + 1);
        assertTrue(searchArtists >= 0 && nextMethod > searchArtists, "找不到 searchArtists 方法体");
        String body = qq.substring(searchArtists, nextMethod);
        String arguments = callArguments(body, "searchParam(");
        assertTrue(arguments != null, "searchArtists 没有经过 searchParam 组请求参数");
        assertTrue(arguments.trim().endsWith(", 1"),
                "searchArtists 必须把 search_type=1 传给搜索 RPC，实际实参：" + arguments);
        assertTrue(read("ncm", "qq", "QQMusicService.java").contains("searchQQArtists"));
    }

    /**
     * 取 {@code name(} 之后、与之配对的闭括号之前的实参文本。括号要配平着数：
     * 实参里还有 {@code Math.max(1, page)} 这样的嵌套调用，按第一个 {@code "),"} 截会截在半路。
     */
    private static String callArguments(String source, String name) {
        int open = source.indexOf(name);
        if (open < 0) return null;
        int depth = 1;
        for (int index = open + name.length(); index < source.length(); index++) {
            char character = source.charAt(index);
            if (character == '(') depth++;
            else if (character == ')' && --depth == 0) {
                return source.substring(open + name.length(), index);
            }
        }
        return null;
    }

    @Test
    void artistRequestModulesMatchTheVerifiedProviderContracts() throws Exception {
        String ncm = read("ncm", "netease", "CloudMusicApi.java");
        String qq = read("ncm", "qq", "MuQQApi.java");
        String kugou = read("ncm", "kugou", "KuGouMusicApi.java");
        assertTrue(ncm.contains("/api/v1/artist/") && ncm.contains("/api/artist/albums/")
                && ncm.contains("/api/v1/artist/songs"));
        assertTrue(qq.contains("GetSingerSongList") && qq.contains("get_singer_album")
                && qq.contains("GetAlbumSongList"));
        assertTrue(kugou.contains("/v1/search/author") && kugou.contains("/kmr/v3/author")
                && kugou.contains("/kmr/v1/audio_group/author") && kugou.contains("/kmr/v1/author/albums"));
        String stats = read("ncm", "music", "ListeningStats.java");
        String cloud = read("ncm", "music", "CloudMusic.java");
        assertTrue(stats.contains("root.add(\"hours\", hours)"));
        assertTrue(stats.contains("PLAY_COUNTS_BY_HOUR[active.startedHour]++"));
        String handover = read("ncm", "music", "AutomixHandover.java");
        assertTrue(handover.contains("ListeningStats.finish(outgoing)"));
        int finish = cloud.indexOf("AutomixHandover.finishOutgoing(outgoing,");
        assertTrue(finish >= 0 && cloud.indexOf("ListeningStats.start(track.song, incoming)") > finish);
    }

    private static String read(String... parts) throws Exception {
        Path relative = Paths.get("com", "muoniumplayer", "core");
        for (String part : parts) relative = relative.resolve(part);
        return Files.readString(JAVA.resolve(relative), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}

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
        String navigate = read("screens", "ncm", "panels", "NavigateBar.java");
        String motion = read("screens", "ncm", "panels", "SidebarLayoutMotion.java");
        String panel = read("screens", "ncm", "panels", "StatisticsPanel.java");
        assertTrue(navigate.contains("addSidebarRow(\"nav:stats\""));
        assertTrue(navigate.contains("new StatisticsPanel()"));
        assertTrue(navigate.indexOf("this.classicDelegate = previous == null ? new ClassicNavigateBar()")
                < navigate.indexOf("addSidebarRow(\"nav:stats\""));
        assertTrue(motion.contains("key.equals(\"nav:stats\")"));
        assertTrue(panel.contains("ListeningStats.requestLoad"));
        assertTrue(panel.contains("近 90 天") && panel.contains("无可靠格式记录"));
    }

    @Test
    void artistSearchIsLimitedToPlatformsWithVerifiedServiceAdapters() throws Exception {
        String navigate = read("screens", "ncm", "panels", "NavigateBar.java");
        String catalog = read("ncm", "music", "ArtistCatalogService.java");
        String qq = read("music", "source", "MuQQApi.java");
        assertTrue(navigate.contains("new int[]{0, 1, 2}") || navigate.contains("new int[]{0, 2}"));
        assertTrue(navigate.contains("supportsArtistSearch"));
        assertTrue(catalog.contains("platform == MusicPlatform.NETEASE"));
        assertTrue(catalog.contains("platform == MusicPlatform.QQ"));
        assertTrue(catalog.contains("platform == MusicPlatform.KUGOU"));
        assertTrue(qq.contains("DoSearchForQQMusicLite") && qq.contains("search_type\", 1"));
        assertTrue(read("ncm", "music", "NeteaseMusicService.java").contains("searchQQArtists"));
    }

    @Test
    void artistRequestModulesMatchTheVerifiedProviderContracts() throws Exception {
        String ncm = read("ncm", "api", "CloudMusicApi.java");
        String qq = read("music", "source", "MuQQApi.java");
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
        assertTrue(cloud.contains("ListeningStats.finish(outgoing)"));
        assertTrue(cloud.contains("ListeningStats.start(track.song, incoming)"));
    }

    private static String read(String... parts) throws Exception {
        Path relative = Paths.get("com", "muoniumplayer", "core");
        for (String part : parts) relative = relative.resolve(part);
        return Files.readString(JAVA.resolve(relative), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}

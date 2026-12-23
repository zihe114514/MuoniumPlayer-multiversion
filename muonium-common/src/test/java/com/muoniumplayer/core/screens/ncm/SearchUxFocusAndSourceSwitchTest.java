package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 搜索体验与弹窗聚焦离线契约测试：
 * 1) 搜索浮窗打开即自动聚焦且首帧不被唤起鼠标按下误失焦，SPlayer 下 Ctrl+F 直达搜索浮窗；
 * 2) 切换音源时保留各类搜索结果页并按新音源自动重搜；
 * 3) UnifiedMusicSearchService 歌单搜索标题与平台分发合约一致。
 */
class SearchUxFocusAndSourceSwitchTest {

    @Test
    void dialogPointerMatchesPaintedLocationAtOffsetOriginsAndDifferentRefreshRates() {
        for (int fps : new int[]{30, 60, 120, 144, 240}) {
            for (int frame = 0; frame <= fps; frame++) {
                double progress = TransitionCurveCache.COVER.at(Math.min(1, frame / (fps * .240)));
                double scale = .96 + .04 * progress;
                double center = 117.5 + 356;
                for (double local : new double[]{-204, -64, 0, 43, 204}) {
                    double actual = ScaledDialogPanel.unscale(center + local * scale, center, scale);
                    org.junit.jupiter.api.Assertions.assertEquals(center + local, actual, 1e-8);
                }
            }
        }
    }
    private static final Path TEXT_FIELD = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "rendering", "entities", "impl", "TextField.java"));
    private static final Path SEARCH_OVERLAY = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "MusicSearchOverlay.java"));
    private static final Path SEARCH_RESULTS = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "MusicSearchResultsPanel.java"));
    private static final Path PLAYLIST_PANEL = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "PlaylistPanel.java"));
    private static final Path ARTIST_SEARCH = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "ArtistSearchPanel.java"));
    private static final Path HOME_PANEL = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "HomePanel.java"));
    private static final Path NCM_SCREEN = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "NCMScreen.java"));

    @Test
    void searchOverlayKeepsAutoFocusAcrossOpeningClick() throws Exception {
        String field = read(TEXT_FIELD);
        assertTrue(field.contains("ignoreMouseDownUntilRelease"),
                "TextField.setFocused(true) 必须吸收打开浮窗时的当次鼠标按下，防止首帧误失焦");
        assertTrue(field.contains("canLoseFocus && !ignoreMouseDownUntilRelease"),
                "TextField.updateStyles 失焦逻辑必须尊重 canLoseFocus 与 ignoreMouseDownUntilRelease");

        String overlay = read(SEARCH_OVERLAY);
        assertTrue(overlay.contains("this.searchField.getTextField().setCanLoseFocus(false);"),
                "MusicSearchOverlay 搜索栏必须禁用外部点击自动失焦");
        assertTrue(overlay.contains("if (!this.closing && !this.searchField.isFocused())"),
                "MusicSearchOverlay 打开期间应保持搜索框聚焦");

        String screen = read(NCM_SCREEN);
        assertTrue(screen.contains("if (this.musicLyricsPanel == null")
                        && screen.contains("isKeyComboCtrl(keyCode, Keyboard.KEY_F)")
                        && screen.contains("this.openMusicSearch();"),
                "SPlayer 模式下 Ctrl+F 应直接唤起并聚焦搜索浮窗");
    }

    @Test
    void searchPanelsReloadInPlaceWhenAudioSourceChanges() throws Exception {
        String results = read(SEARCH_RESULTS);
        assertTrue(results.contains("public void reloadForCurrentSource()"),
                "MusicSearchResultsPanel 必须支持换源原地重搜");
        assertTrue(results.contains("!currentSourceIdentity().equals(requestedSourceIdentity)"),
                "MusicSearchResultsPanel 异步回调必须校验当前音源与请求一致");
        assertTrue(results.contains("platformLabel()"),
                "搜索标题应实时展示当前搜索音源");

        String playlist = read(PLAYLIST_PANEL);
        assertTrue(playlist.contains("public boolean isSearchResultsPage()")
                        && playlist.contains("public void reloadSearchForCurrentSource()"),
                "歌曲搜索结果页（PlaylistPanel）必须支持换源原地重搜");

        String artist = read(ARTIST_SEARCH);
        assertTrue(artist.contains("public void reloadForCurrentSource()"),
                "ArtistSearchPanel 必须支持换源原地重搜或明确空态");

        String home = read(HOME_PANEL);
        assertTrue(home.contains("public boolean isPlaylistSearchPage()")
                        && home.contains("public void reloadPlaylistSearchForCurrentSource()"),
                "歌单搜索页（HomePanel）必须支持换源原地重搜");
    }

    @Test
    void playlistSearchTitleMatchesPlatforms() {
        assertEquals("网易云", MusicPlatform.NETEASE.getDisplayName());
        assertEquals("QQ 歌单搜索 · 周杰伦 · 12",
                UnifiedMusicSearchService.playlistSearchTitle(MusicPlatform.QQ, "周杰伦", 12));
        assertEquals("B 站合集 / 分P搜索 · 编程 · 5",
                UnifiedMusicSearchService.playlistSearchTitle(MusicPlatform.BILIBILI, "编程", 5));
        assertTrue(UnifiedMusicSearchService.supportsPlaylistSearch(MusicPlatform.SPOTIFY));
        assertTrue(UnifiedMusicSearchService.supportsPlaylistSearch(MusicPlatform.APPLE));
        assertFalse(UnifiedMusicSearchService.supportsPlaylistSearch(MusicPlatform.LOCAL));
    }

    private static String read(Path path) throws Exception {
        return Files.readString(path).replace("\r\n", "\n");
    }
}

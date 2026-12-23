package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Shared player shell and legacy preference compatibility. */
class PlayerUiStyleStaticTest {

    private static final Path JAVA = ProjectPaths.sharedJava();

    @Test
    @DisplayName("旧布局键不影响播放器尺寸、音源及音质的读写")
    void obsoleteLayoutKeysAreIgnored() throws IOException {
        String config = read("com", "muoniumplayer", "core", "screens", "ncm", "NCMPlayerConfig.java");
        assertFalse(config.contains("uiStyle"));
        assertFalse(config.contains("UiStyle"));
        for (String key : new String[]{"playerScale", "audioQuality", "musicSourcePlatform", "windowAdaptiveScale"}) {
            assertTrue(config.contains("object.get(\"" + key + "\")"), key);
            assertTrue(config.contains("object.addProperty(\"" + key + "\","), key);
        }
    }

    @Test
    @DisplayName("播放器仅装配 SPlayer，保留顶栏的大小调整与复位")
    void playerUsesOneLayout() throws IOException {
        Path dir = JAVA.resolve("com/muoniumplayer/core/screens/ncm");
        String screen = Files.readString(dir.resolve("NCMScreen.java"));
        String navigation = Files.readString(dir.resolve("panels/SidebarHeader.java"));
        for (String name : new String[]{"NavigateBar", "ControlsBar", "HomePanel"}) {
            assertFalse(Files.exists(dir.resolve("panels/Classic" + name + ".java")));
            assertFalse(Files.readString(dir.resolve("panels/" + name + ".java")).contains("classicDelegate"));
            assertTrue(screen.contains("new " + name + "("));
        }
        assertTrue(screen.contains("new QueuePopover()"));
        assertFalse(screen.contains("isSPlayerLayout"));
        assertFalse(navigation.contains("主界面布局"));
        String menu = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "HeaderMenu.java");
        assertTrue(navigation.contains("new HeaderMenu(this.settingsButton)"));
        assertFalse(menu.contains("主界面布局"));
        assertTrue(menu.contains("NCMPlayerConfig.cycleScale()"));
        assertTrue(navigation.contains("NCMPlayerConfig.resetScale()"));
    }

    @Test
    @DisplayName("歌单与单曲搜索使用相同的紧凑行首与对称列表边距")
    void playlistRowsUseCompactSharedInsets() throws IOException {
        String playlist = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "PlaylistPanel.java")
                .replace("\r\n", "\n");
        String row = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "MusicWidget.java");
        String search = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "MusicSearchResultsPanel.java");
        assertTrue(row.contains("TRACK_LIST_SIDE_INSET = 6.0"));
        assertTrue(playlist.contains("TRACK_LIST_SIDE_INSET = MusicWidget.TRACK_LIST_SIDE_INSET"));
        assertTrue(playlist.contains("this.getWidth() - TRACK_LIST_SIDE_INSET * 2"));
        assertTrue(playlist.contains("setPosition(TRACK_LIST_SIDE_INSET, offsetY)"));
        assertTrue(row.contains("TRACK_ROW_COVER_LEFT_INSET = 18.0"));
        assertTrue(playlist.contains("this.playList, index,\n                MusicWidget.RowLayout.COMPACT"));
        assertTrue(search.contains("this.catalogLayout ? MARGIN : MusicWidget.TRACK_LIST_SIDE_INSET"));
        assertTrue(search.contains("this.results.setMargin(inset, 0, inset, 0)"));
        assertTrue(search.contains("MusicWidget.RowLayout.COMPACT"));
        assertTrue(row.contains("DEFAULT_COVER_LEFT_INSET = 30.0"));
        assertTrue(row.contains("cover.setPosition(this.coverLeftInset, cover.getRelativeY())"));
    }

    private static String read(String... parts) throws IOException {
        Path relative = Paths.get(parts[0]);
        for (int index = 1; index < parts.length; index++) relative = relative.resolve(parts[index]);
        return Files.readString(JAVA.resolve(relative), StandardCharsets.UTF_8);
    }
}

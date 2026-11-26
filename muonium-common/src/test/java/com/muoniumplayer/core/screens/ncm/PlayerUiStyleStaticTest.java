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

/** Ensures the two player shells remain selectable without changing the shared lyric renderer. */
class PlayerUiStyleStaticTest {

    private static final Path JAVA = ProjectPaths.sharedJava();

    @Test
    @DisplayName("布局样式默认保留 Classic，并独立持久化")
    void classicIsTheCompatibilityDefault() throws IOException {
        String source = read("com", "muoniumplayer", "core", "screens", "ncm", "NCMPlayerConfig.java");
        assertTrue(source.contains("CLASSIC(\"classic\", \"当前布局\")"));
        assertTrue(source.contains("private static UiStyle uiStyle = UiStyle.CLASSIC;"));
        assertTrue(source.contains("object.addProperty(\"uiStyle\", getUiStyle().getId())"));
    }

    @Test
    @DisplayName("Classic 代理与 SPlayer 实现都接入主屏幕")
    void bothUiImplementationsAreWired() throws IOException {
        String screen = read("com", "muoniumplayer", "core", "screens", "ncm", "NCMScreen.java");
        String navigation = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "NavigateBar.java");
        String controls = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "ControlsBar.java");
        String home = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "HomePanel.java");
        assertTrue(screen.contains("reloadUiStyle()"));
        assertTrue(navigation.contains("ClassicNavigateBar") && navigation.contains("NCMPlayerConfig.isSPlayerUiEnabled()"));
        assertTrue(controls.contains("ClassicControlsBar") && controls.contains("NCMPlayerConfig.isSPlayerUiEnabled()"));
        assertTrue(home.contains("ClassicHomePanel") && home.contains("NCMPlayerConfig.isSPlayerUiEnabled()"));
        assertTrue(Files.exists(JAVA.resolve(Paths.get("com", "muoniumplayer", "core", "screens", "ncm", "panels", "ClassicNavigateBar.java"))));
        assertTrue(Files.exists(JAVA.resolve(Paths.get("com", "muoniumplayer", "core", "screens", "ncm", "panels", "ClassicControlsBar.java"))));
        assertTrue(Files.exists(JAVA.resolve(Paths.get("com", "muoniumplayer", "core", "screens", "ncm", "panels", "ClassicHomePanel.java"))));
    }

    @Test
    @DisplayName("两种主界面的歌单详情共用紧凑且对称的曲目列表边距")
    void playlistRowsUseCompactSharedInsets() throws IOException {
        String playlist = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "PlaylistPanel.java")
                .replace("\r\n", "\n");
        String row = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "MusicWidget.java");
        assertTrue(playlist.contains("TRACK_LIST_SIDE_INSET = 8.0"));
        assertTrue(playlist.contains("this.getWidth() - TRACK_LIST_SIDE_INSET * 2"));
        assertTrue(playlist.contains("setPosition(TRACK_LIST_SIDE_INSET, offsetY)"));
        assertTrue(playlist.contains("TRACK_ROW_COVER_LEFT_INSET = 20.0"));
        assertTrue(playlist.contains("this.playList, index,\n                        TRACK_ROW_COVER_LEFT_INSET"));
        assertTrue(row.contains("DEFAULT_COVER_LEFT_INSET = 30.0"));
        assertTrue(row.contains("cover.setPosition(this.coverLeftInset, cover.getRelativeY())"));
    }

    private static String read(String... parts) throws IOException {
        Path relative = Paths.get(parts[0]);
        for (int index = 1; index < parts.length; index++) relative = relative.resolve(parts[index]);
        return Files.readString(JAVA.resolve(relative), StandardCharsets.UTF_8);
    }
}

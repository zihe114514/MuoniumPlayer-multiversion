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

/** Ensures the two player shells remain selectable without changing the shared lyric renderer. */
class PlayerUiStyleStaticTest {

    private static final Path JAVA = ProjectPaths.sharedJava();

    @Test
    @DisplayName("新装与升级默认使用 Muonium Next，经典可切回，且只迁移一次")
    void muoniumNextIsTheDefaultAndClassicStaysReachable() throws IOException {
        String source = read("com", "muoniumplayer", "core", "screens", "ncm", "NCMPlayerConfig.java");
        assertTrue(source.contains("CLASSIC(\"classic\", \"经典\")"));
        assertTrue(source.contains("SPLAYER(\"splayer\", \"Muonium Next\")"));
        assertTrue(source.contains("private static UiStyle uiStyle = UiStyle.SPLAYER;"));
        assertTrue(source.contains("object.addProperty(\"uiStyle\", getUiStyle().getId())"));
        // 老存档显式写着 classic：第一次进新版本要切到 Muonium Next。
        assertTrue(source.contains("if (!uiStyleMigrated) {"));
        assertTrue(source.contains("uiStyle = UiStyle.SPLAYER;"));
        // 迁移标记必须落盘，否则玩家切回经典后每次启动都会被再次迁走。
        assertTrue(source.contains("object.addProperty(\"uiStyleMigrated\", uiStyleMigrated)"));
        assertTrue(source.contains("if (migratedThisLoad) save();"));
        // 存档里没有 / 认不出 uiStyle 时，也落到新样式而不是经典。
        assertTrue(source.contains("return SPLAYER;"));
        assertFalse(source.contains("\"当前布局\""), "旧显示名「当前布局」不应残留");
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

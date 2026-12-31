package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import static org.junit.jupiter.api.Assertions.*;

/** 音源切换的用户体验契约：搜索草稿保留、旧异步结果不串回、栏目变化可动画。 */
class SidebarSourceSwitchStaticTest {
    private static final Path NAV = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "NavigateBar.java"));
    private static final Path SOURCE = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "MusicSourceOverlay.java"));
    private static final Path SCREEN = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "NCMScreen.java"));
    private static final Path SHEET = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "NcmSheet.java"));
    private static final Path PLAYER_CARD = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "rendering", "MusicCapsuleCard.java"));
    private static final Path ONBOARDING = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "onboarding", "OnboardingUi.java"));
    private static final Path DEFERRED = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "DeferredPanel.java"));

    @Test
    void rebuildingSidebarReusesSearchWidgetAndKeepsSourceContext() throws Exception {
        String nav = read(NAV) + read(NAV.resolveSibling("SidebarSearch.java"));
        assertTrue(nav.contains("this.searchField = previous == null ? new TextFieldWidget"
                + "(FontManager.pf16) : previous.searchField"));
        assertTrue(nav.contains("this.playlistSearchMode = previous != null && previous.playlistSearchMode"));
        assertTrue(nav.contains("this.sourceChanged = previous != null"));
        assertTrue(nav.contains("this.indicatorTop = previous.indicatorTop"));
        assertTrue(nav.contains("this.indicatorOwner = null"));
        assertTrue(nav.contains("currentSourceIdentity()"));
        assertTrue(nav.contains("this.playlistPanel.actualScrollOffset = previous.playlistPanel.actualScrollOffset"));
    }

    @Test
    void sourceSwitchDoesNotClearDraftAndInvalidatesOldSearchResults() throws Exception {
        String nav = read(NAV.resolveSibling("SidebarSearch.java"));
        String source = read(SOURCE);
        String screen = read(SCREEN);
        // 换源保留当前搜索上下文（在搜索页则原位切换平台重搜），仅非搜索页才回到主页。
        assertTrue(source.contains("NCMScreen.getInstance().handleSourceChanged()"),
                "音源切换应交由 NCMScreen.handleSourceChanged 统一决定保留搜索还是回主页");
        assertTrue(screen.contains("public void handleSourceChanged()")
                        && screen.contains("reloadForCurrentSource()")
                        && screen.contains("reloadSearchForCurrentSource()")
                        && screen.contains("reloadPlaylistSearchForCurrentSource()")
                        && screen.contains("switchSourcePanel(new HomePanel())"),
                "NCMScreen.handleSourceChanged 未覆盖各类搜索页原位重搜与非搜索页回主页");
        assertTrue(screen.contains("this.navigationRequests.invalidate()"));
        assertTrue(nav.contains("screen.isContentRequestCurrent(ticket)"));
        // 换页加载不再由 NCMScreen 自己收结果（那是盖着旧页转圈的旧 navigateAsync），而是交给
        // DeferredPanel.deliver：它同样先判「这是不是最新那一次」再动界面。2026-11-27 改成
        // 「先切页后加载」后，过期判定搬到了那里。
        String deferred = read(DEFERRED);
        assertTrue(deferred.contains("if (ticket != this.attempt || this.released) return;"),
                "换页加载的过期结果没有先作废就去动界面");
        assertTrue(nav.contains("MusicServices.getCurrentPlatform() != searchPlatform"));
        assertTrue(screen.contains("new NavigateBar(this.playlistsPanel)"));
    }

    @Test
    void sourceChangeAnimatesRowsAndSectionsWithoutMovingClickGeometry() throws Exception {
        String nav = read(NAV.resolveSibling("SidebarTransitions.java"));
        assertTrue(nav.contains("SidebarLayoutMotion"));
        assertTrue(nav.contains("this.armRelocation(key, item, true)"));
        assertTrue(nav.contains("SidebarLayoutMotion.REFLOW_MAX_TRAVEL"));
        assertTrue(nav.contains("SidebarLayoutMotion.entranceStyleFor"));
        assertTrue(read(NAV.resolveSibling("SidebarSections.java")).contains("bar.transitions.addSidebarSection(\"section:discovery\""));
        assertTrue(nav.contains("this.retireSections()"));
        assertTrue(nav.contains("this.retireRows(leaving)"));
        assertTrue(nav.contains("motion.offsetX()"));
        assertTrue(nav.contains("motion.scale()"));
        assertTrue(nav.contains("ScissorClipManager.begin(getX(), getY(), getWidth(), getHeight())"));
        assertTrue(nav.contains("this.previousSections.clear()"));
        assertTrue(nav.contains("this.retirementLayer.getChildren().remove(section.widget)"));
        assertTrue(nav.contains("widget.setTransformations(null)"));
    }

    @Test
    void appStoreBrandIconsAreUsedAndBodianFollowsQq() throws Exception {
        String source = read(SOURCE);
        int start = source.indexOf("List<MusicPlatform> OFFICIAL = List.of(");
        assertTrue(start >= 0);
        String platforms = source.substring(start, source.indexOf(");", start)).replaceAll("\\s+", "");
        assertTrue(platforms.contains("MusicPlatform.QQ,MusicPlatform.BODIAN"), "波点入口应紧跟在 QQ 音乐后面");
        String settings = read(SOURCE.resolveSibling("SPlayerSettingsSheet.java"));
        String model = read(SOURCE.resolveSibling("../hud/PresetsHudSection.java"));
        assertTrue(model.contains("MusicSourceOverlay.OFFICIAL.stream()")
                && model.contains(".platform(MusicPlatform.GD)")
                && settings.contains("drawPlatform(left, hot, alpha)"));
        String appIcons = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "rendering", "AppStoreBrandIcons.java")));
        assertTrue(appIcons.contains("/muonium/textures/brands/qqmusic.jpg")
                        && appIcons.contains("/muonium/textures/brands/bodian.jpg")
                        && appIcons.contains("/muonium/textures/brands/gd.png")
                        && settings.contains("PlatformAppIcons.drawCentered(platform,")
                        && settings.contains("MusicPlatform platform = entry.platform();"),
                "QQ 与波点的 App Store 品牌图标必须接入音源选择格");
        assertTrue(read(SHEET).contains("PlatformAppIcons.widget(platform"),
                "账号与品牌底盘必须复用 App Store 图标组件");
        assertTrue(read(NAV.resolveSibling("SidebarHeader.java")).contains("PlatformAppIcons.widget(platform")
                        && !read(NAV).contains("class SourceButton"),
                "侧栏来源按钮必须使用 App Store 图标");
        assertTrue(read(PLAYER_CARD).contains("AppStoreBrandIcons.drawCentered(source"),
                "播放胶囊平台徽标必须使用 App Store 图标");
        assertTrue(read(ONBOARDING).contains("AppStoreBrandIcons.drawCentered(platform"),
                "引导界面平台标识必须使用 App Store 图标");
    }

    @Test
    void allBitmapSourceIconsCanBeDecodedOffline() throws Exception {
        var seen = new java.util.HashSet<String>();
        for (var platform : com.muoniumplayer.core.ncm.music.MusicPlatform.values()) {
            var location = com.muoniumplayer.core.screens.ncm.PlatformAppIcons.location(platform);
            if (location == null) continue;
            String file = location.getResourcePath();
            assertTrue(seen.add(file), file);
            try (var stream = location.getResourceStream()) {
                var image = javax.imageio.ImageIO.read(stream);
                assertNotNull(image, file);
                assertEquals(image.getWidth(), image.getHeight(), file);
                assertTrue(image.getWidth() >= 128, file);
            }
        }
        assertEquals(10, seen.size());
    }

    private static String read(Path path) throws Exception {
        return Files.readString(path).replace("\r\n", "\n");
    }
}

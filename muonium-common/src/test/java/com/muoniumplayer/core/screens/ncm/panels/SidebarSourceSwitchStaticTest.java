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
        String nav = read(NAV);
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
        String nav = read(NAV);
        String source = read(SOURCE);
        String screen = read(SCREEN);
        // 换源后回到主页，并且必须走「音源切换专场」：普通换页会做两页交叉淡入，
        // 于是另一个平台的内容会在新页淡入时还留在屏幕上 —— 那正是「上一层的残留」。
        assertTrue(source.contains("switchSourcePanel(new HomePanel())"),
                "换源没有回到主页，或没走音源切换专场（旧源内容会残留）");
        assertTrue(source.contains("NCMScreen.getInstance().switchSourcePanel"),
                "换源没有经过 NCMScreen 的专场入口");
        assertTrue(screen.contains("this.navigationRequests.invalidate()"));
        assertTrue(nav.contains("screen.isContentRequestCurrent(ticket)"));
        // 换页加载不再由 NCMScreen 自己收结果（那是盖着旧页转圈的旧 navigateAsync），而是交给
        // DeferredPanel.deliver：它同样先判「这是不是最新那一次」再动界面。2026-11-27 改成
        // 「先切页后加载」后，过期判定搬到了那里。
        String deferred = read(DEFERRED);
        assertTrue(deferred.contains("if (ticket != this.attempt || this.released) return;"),
                "换页加载的过期结果没有先作废就去动界面");
        assertTrue(nav.contains("NeteaseMusicService.getCurrentPlatform() != searchPlatform"));
        assertTrue(screen.contains("new NavigateBar(this.playlistsPanel)"));
    }

    @Test
    void sourceChangeAnimatesRowsAndSectionsWithoutMovingClickGeometry() throws Exception {
        String nav = read(NAV);
        assertTrue(nav.contains("SidebarLayoutMotion"));
        assertTrue(nav.contains("this.armRelocation(key, item, false)"));
        assertTrue(nav.contains("this.addSidebarSection(\"section:discovery\""));
        assertTrue(nav.contains("this.retireSections()"));
        assertTrue(nav.contains("sourceMotion.offset()"));
        assertTrue(nav.contains("ScissorClipManager.begin(getX(), getY(), getWidth(), getHeight())"));
        assertTrue(nav.contains("this.previousSections.clear()"));
        assertTrue(nav.contains("this.retirementLayer.getChildren().remove(section.widget)"));
        assertTrue(nav.contains("setTransformations(null)"));
    }

    @Test
    void appStoreBrandIconsAreUsedAndBodianFollowsQq() throws Exception {
        String source = read(SOURCE);
        int firstRow = source.indexOf("gridRow(feed, 0");
        int secondRow = source.indexOf("gridRow(feed, 1", firstRow);
        assertTrue(firstRow >= 0 && secondRow > firstRow);
        String row = source.substring(firstRow, secondRow);
        int qq = row.indexOf("MusicPlatform.QQ");
        int bodian = row.indexOf("MusicPlatform.BODIAN");
        assertTrue(qq >= 0 && bodian > qq, "波点入口应紧跟在 QQ 音乐后面");
        String appIcons = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "rendering", "AppStoreBrandIcons.java")));
        assertTrue(appIcons.contains("/muonium/textures/brands/qqmusic.jpg")
                        && appIcons.contains("/muonium/textures/brands/bodian.jpg")
                        && source.contains("brandMark(disc, platform"),
                "QQ 与波点的 App Store 品牌图标必须接入音源选择格");
        assertTrue(read(SHEET).contains("PlatformAppIcons.widget(platform"),
                "账号与品牌底盘必须复用 App Store 图标组件");
        assertTrue(read(NAV).contains("AppStoreBrandIcons.widget(this.platform"),
                "侧栏来源按钮必须使用 App Store 图标");
        assertTrue(read(PLAYER_CARD).contains("AppStoreBrandIcons.drawCentered(source"),
                "播放胶囊平台徽标必须使用 App Store 图标");
        assertTrue(read(ONBOARDING).contains("AppStoreBrandIcons.drawCentered(platform"),
                "引导界面平台标识必须使用 App Store 图标");
    }

    private static String read(Path path) throws Exception {
        return Files.readString(path).replace("\r\n", "\n");
    }
}


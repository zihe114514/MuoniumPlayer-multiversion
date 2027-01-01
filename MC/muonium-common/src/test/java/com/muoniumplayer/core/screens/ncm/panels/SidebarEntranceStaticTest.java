package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 侧栏进场的离线契约测试。
 *
 * <p>侧栏不是就地更新的：账号歌单异步落地、换音源，走的都是 {@code NCMScreen#markDirty} →
 * {@code NCMScreen#layout} → {@code new NavigateBar()}，整棵控件树重建。所以「没有入场动画」
 * 其实不是漏了动画，而是<b>新行天生第一帧就画满</b>。修法是把「哪些行是新的」记下来，
 * 只给新行装 {@link SidebarLayoutMotion}。这条链上任何一环被「顺手简化」都会退化成两种老毛病：
 * 整列重亮（看着像闪），或者干脆又不演了。</p>
 *
 * <p>全部读源码：侧栏一装配就要建 GL 上下文，跑不起来。</p>
 */
class SidebarEntranceStaticTest {

    private static final Path NAVIGATE = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "NavigateBar.java"));

    @Test
    @DisplayName("每一行都从 addSidebarRow 进侧栏，没有第二道后门")
    void everyRowGoesThroughTheSigningHelper() throws IOException {
        String body = read(NAVIGATE) + read(NAVIGATE.resolveSibling("SidebarSections.java"))
                + read(NAVIGATE.resolveSibling("SidebarTransitions.java"))
                + read(NAVIGATE.resolveSibling("PlaylistItem.java"));
        assertFalse(body.contains("playlistPanel.addChild(new PlaylistItem"),
                "还有一行是直接 addChild 的：它没被记签名，也就永远不会演进场");
        assertEquals(1, count(body, "playlistPanel.addChild("), "只能在发布时批量挂载");
        assertEquals(2, count(body, "pendingRows.add("), "行与栏目必须分别走登记入口");
        String transitions = read(NAVIGATE.resolveSibling("SidebarTransitions.java"));
        assertTrue(between(transitions, "void publish()", "private Map<String")
                .contains("playlistPanel.addChild(pendingRows)"));
        assertTrue(between(transitions, "PlaylistItem addSidebarRow", "private void retireRows")
                .contains("pendingRows.add(item)"));
        assertTrue(between(transitions, "void addSidebarSection", "private static final class RetiringSection")
                .contains("pendingRows.add(widget)"));
    }

    @Test
    @DisplayName("SPlayer 侧栏按分布式差量重排：不变项静止、缺位上滑、新增多种入场并清理退场")
    void rowsUseDistributedMotionAndCleanlyRetireLeavingItems() throws IOException {
        String body = read(NAVIGATE.resolveSibling("SidebarTransitions.java"));
        String helper = between(body, "PlaylistItem addSidebarRow", "private void retireRows");
        assertTrue(helper.contains("this.sidebarRows.put(key, item)"),
                "这一行没被记下来，选中状态与布局映射会失去键名");
        assertTrue(helper.contains("item.rowHeight()"),
                "新增行首帧必须带真实 rowHeight 参与布局，否则 FLIP 目标 Y 会慢一帧");
        assertTrue(helper.contains("this.armRelocation(key, item, true)"),
                "新增行应接入 SidebarLayoutMotion 分布式入场与 FLIP 重排");

        String ctor = between(read(NAVIGATE), "public NavigateBar(NavigateBar previous)", "private static String currentSourceIdentity");
        assertFalse(ctor.contains("this.handoffWholeColumn("),
                "音源切换不应整列强刷重绘，应保留不变栏目并做逐项差量重排");

        String arm = between(body, "private void armRelocation", "void addSidebarSection");
        assertTrue(arm.contains("SidebarLayoutMotion.REFLOW_MAX_TRAVEL")
                        && arm.contains("SidebarLayoutMotion.entranceStyleFor"),
                "重排需启用大跨度补位行程与多态分布式入场样式");

        String retire = between(body, "private void retireRows", "void advanceRetiringRows");
        assertTrue(retire.contains("this.retiringRows.add(row)")
                        && retire.contains("this.retirementLayer.addChild(row)")
                        && retire.contains("row.beginRetirement()")
                && between(read(NAVIGATE.resolveSibling("PlaylistItem.java")), "void beginRetirement()", "void retireAt(")
                        .contains("this.setClickable(false)"),
                "退场行必须挂入裁剪退场层并禁用点击");
    }

    @Test
    @DisplayName("歌单签名带上当前音源，换音源才认得出是换了一台")
    void rowKeysCarryThePlatform() throws IOException {
        String body = read(NAVIGATE);
        String key = between(body, "static String playlistRowKey", "private void layout()");
        assertTrue(key.contains("currentSourceIdentity()") || key.contains("MusicServices.getCurrentPlatform()"),
                "签名里没有当前音源：网易云和酷狗撞同一个数字 id 时换音源就演不出来");
        assertFalse(key.contains("playlist.getPlatform()") && !key.contains("local"),
                "用的是 playlist 自己那个 transient 平台字段，各家服务填得不一定齐");
        String sections = read(NAVIGATE.resolveSibling("SidebarSections.java"));
        for (String kind : new String[]{"\"account\"", "\"subscribed\""}) {
            assertTrue(sections.contains("playlistRowKey(" + kind), "少了一类歌单的签名：" + kind);
        }
        assertTrue(sections.contains("addSidebarRow(\"nav:library\""));
        assertFalse(sections.contains("playlistRowKey(\"local\""));
        assertFalse(sections.contains("playlistRowKey(\"imported\""));
        assertTrue(read(NAVIGATE.resolveSibling("SidebarLayoutMotion.java")).contains("key.equals(\"nav:library\")"));
    }

    @Test
    @DisplayName("签名在全部装配做完之后才交还")
    void keysArePublishedAfterTheWholeBuild() throws IOException {
        String body = read(NAVIGATE);
        String layout = between(body, "private void layout()", "private void buildSidebarFrame()");
        int populated = layout.indexOf("new SidebarSections(this).populate();");
        assertTrue(populated >= 0 && layout.indexOf("finishSidebar();") > populated);
        String sections = read(NAVIGATE.resolveSibling("SidebarSections.java"));
        assertTrue(between(sections, "void populate()", "private void addHomeAndStats()")
                .contains("addAccountPlaylists(platform);"));
        assertTrue(between(sections, "private void addAccountPlaylists(", "private void addAccountActions(")
                .contains("playlistRowKey(\"subscribed\""));
        String finish = between(body, "private void finishSidebar()", "public boolean onMouseClicked");
        int published = finish.indexOf("this.transitions.publish();");
        assertTrue(published >= 0 && finish.indexOf("this.search.buildSuggestionPanel();") > published);
        assertTrue(read(NAVIGATE.resolveSibling("SidebarTransitions.java"))
                .contains("announcedRows.publish(this.sidebarRows, this.silentBuild)"));
    }

    private static int count(final String source, final String needle) {
        int total = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + needle.length())) {
            total++;
        }
        return total;
    }

    private static String between(final String source, final String from, final String until) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "找不到起点 " + from);
        int end = source.indexOf(until, start);
        assertTrue(end > start, "找不到终点 " + until);
        return source.substring(start, end);
    }

    /** 读源码并<b>剥掉注释</b>：实现自己的注释里就写着被禁的写法，不剥会自己把自己钉红。 */
    private static String read(final Path path) throws IOException {
        String source = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//[^\n]*", "");
    }
}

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
 * 只给新行装 {@link PanelItemEntrance}。这条链上任何一环被「顺手简化」都会退化成两种老毛病：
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
        String body = read(NAVIGATE);
        assertFalse(body.contains("playlistPanel.addChild(new PlaylistItem"),
                "还有一行是直接 addChild 的：它没被记签名，也就永远不会演进场");
        // 行和栏目标题都经过统一的装配 helper；列表容器只在 helper 内接收控件。
        assertEquals(2, count(body, "this.playlistPanel.addChild("),
                "侧栏里出现了新的直接 addChild：新增一行必须走统一装配 helper");
        assertTrue(body.contains("this.playlistPanel.addChild(item)"), "行装配 helper 本身不见了");
        assertTrue(body.contains("this.playlistPanel.addChild(widget)"), "栏目装配 helper 本身不见了");
    }

    @Test
    @DisplayName("SPlayer 侧栏行保持静态落位，禁用条目缩放下拉与旧行左滑")
    void rowsStayStaticAndDropStaggeredEntrance() throws IOException {
        String body = read(NAVIGATE);
        String helper = between(body, "private PlaylistItem addSidebarRow", "private void retireRows");
        assertTrue(helper.contains("this.sidebarRows.put(key, item)"),
                "这一行没被记下来，选中状态与布局映射会失去键名");
        assertFalse(helper.contains("armEntrance("),
                "SPlayer 侧栏行不许再挂 PanelItemEntrance 逐行缩放下拉");

        String retire = between(body, "private void retireRows", "private void advanceRetiringRows");
        assertFalse(retire.contains("-RETIRE_SLIDE_X"),
                "SPlayer 侧栏退场不许左滑残影，切源走整列纯淡入淡出");
        assertFalse(retire.contains("PanelItemEntrance.applyTransform"),
                "SPlayer 侧栏退场不许应用条目缩放变换");
    }

    @Test
    @DisplayName("音源切换走纯透明度 out-in 整列交接，无缩放无下拉")
    void sourceSwitchColumnHandoffIsPureFade() throws IOException {
        String body = read(NAVIGATE);
        String handoff = between(body, "private void handoffWholeColumn", "private void renderColumnEnter");
        assertTrue(handoff.contains("this.retirementLayer.addChild(oldPanel)")
                        && handoff.contains("this.playlistPanel.setAlpha(0f)"),
                "整列交接没有先把旧列挂入退场层并把新列置为全透明");

        String enter = between(body, "private void renderColumnEnter", "private void advanceColumnHandoff");
        assertFalse(enter.contains("scale(") || enter.contains("COLUMN_HANDOFF_START_SCALE")
                        || enter.contains("COLUMN_HANDOFF_DROP_PX"),
                "SPlayer 侧栏切源新列入场应为纯透明度 out-in，禁止缩放或竖直下拉");
        assertTrue(enter.contains("this.playlistPanel.setAlpha((float) eased);"),
                "新列入场未驱动纯透明度缓入");
    }

    @Test
    @DisplayName("歌单签名带上当前音源，换音源才认得出是换了一台")
    void rowKeysCarryThePlatform() throws IOException {
        String body = read(NAVIGATE);
        String key = between(body, "private static String playlistRowKey", "private void layout()");
        assertTrue(key.contains("currentSourceIdentity()") || key.contains("NeteaseMusicService.getCurrentPlatform()"),
                "签名里没有当前音源：网易云和酷狗撞同一个数字 id 时换音源就演不出来");
        assertFalse(key.contains("playlist.getPlatform()") && !key.contains("local"),
                "用的是 playlist 自己那个 transient 平台字段，各家服务填得不一定齐");
        // 账号歌单、本地单、导入引用、收藏四类都要各归各的 kind，撞名才会互相顶掉签名。
        for (String kind : new String[]{"\"local\"", "\"imported\"", "\"account\"", "\"subscribed\""}) {
            assertTrue(body.contains("playlistRowKey(" + kind), "少了一类歌单的签名：" + kind);
        }
    }

    @Test
    @DisplayName("签名在全部装配做完之后才交还")
    void keysArePublishedAfterTheWholeBuild() throws IOException {
        String body = read(NAVIGATE);
        int published = body.indexOf("announcedRows = Collections.unmodifiableMap");
        assertTrue(published > body.indexOf("playlistRowKey(\"subscribed\""),
                "签名交还得太早：收藏歌单那批还没记上，下一次重建会把它们当新行重亮");
        assertTrue(published < body.indexOf("this.buildSuggestionPanel();"),
                "签名交还得太晚：联想面板也在同一次装配里，顺序倒了容易漏");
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

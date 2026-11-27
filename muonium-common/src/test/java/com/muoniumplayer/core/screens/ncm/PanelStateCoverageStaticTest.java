package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 「加载中 / 空状态 / 失败」三种整页状态的呈现只能有一份。
 *
 * <p>这些状态散在十几个页面里，原来每页各写一遍：有的只是一行不动的字，有的失败时整块可点、
 * 有的没有重试。这里钉住两件事：呈现只有 {@code PanelStateWidget} 一处；每页的加载、空、失败
 * 都从它走，不再各画各的。</p>
 *
 * <p>读源码的守卫：证明「仓库当前这样写」，不证明游戏里显示正确。</p>
 */
class PanelStateCoverageStaticTest {
    private static final Path JAVA = ProjectPaths.sharedJava();
    private static final Path PANELS = JAVA.resolve("com/muoniumplayer/core/screens/ncm/panels");
    private static final Path NCM = JAVA.resolve("com/muoniumplayer/core/screens/ncm");

    /** 每一个会等网络结果的页面，以及它各自必须调用的那一个入口。 */
    private static final String[][] WIRING = {
            {"RadioHubPanel.java", "PanelStateWidget.cover(this, list)", "state.loading(null)", "state.emptyOrFailed("},
            {"RadioDetailPanel.java", "PanelStateWidget.cover(this, panel)", "state.loading(null)", "state.emptyOrFailed("},
            {"BroadcastPanel.java", "PanelStateWidget.cover(this, list)", "state.loading(null)", "state.emptyOrFailed("},
            {"DifmPanel.java", "PanelStateWidget.cover(this, list)", "state.loading(null)", "state.emptyOrFailed("},
            {"NeteaseDiscoveryPanel.java", "PanelStateWidget.cover(this, list)", "state.loading(null)", "state.emptyOrFailed("},
            {"MusicSearchResultsPanel.java", "this.addChild(this.state)", "state.searchLoading()", "state.searchError("},
            {"MusicSearchResultsPanel.java", "this.addChild(this.state)", "state.searchLoading()", "state.searchEmpty()"},
            {"HomePanel.java", "state.error(message, this::onInit)", "state.loading(null)", "state.empty("},
            {"ClassicHomePanel.java", "state.error(message, this::onInit)", "state.loading(null)", "state.empty("},
            {"PlaylistPanel.java", "PanelStateWidget.cover(this, this.musicsPanel)", "PanelStateWidget.LOADING_LABEL", "empty.empty("},
            {"DeferredPanel.java", "new PanelStateWidget()", "this.state.loading(null)", "this.state.error(describe(error), this::retry)"},
            {"DeferredPanel.java", "new PanelStateWidget()", "this.state.loading(null)", "this.state.empty("},
    };

    @Test
    void everyPageShowsLoadingEmptyAndFailureThroughTheSharedStateWidget() throws IOException {
        List<String> missing = new ArrayList<>();
        for (String[] row : WIRING) {
            String source = Files.readString(PANELS.resolve(row[0])).replace("\r\n", "\n");
            for (int i = 1; i < row.length; i++) {
                if (!source.contains(row[i])) missing.add(row[0] + " 缺 " + row[i]);
            }
        }
        assertTrue(missing.isEmpty(), String.join("\n", missing));
    }

    @Test
    void failureIsRecordedExplicitlyNotGuessedFromTheMessage() throws IOException {
        // 首页原来靠「文案里有没有失败二字」区分不了失败和空；失败现在是数据上的一个标志。
        for (String file : new String[]{"HomePanel.java", "ClassicHomePanel.java"}) {
            String source = Files.readString(PANELS.resolve(file)).replace("\r\n", "\n");
            assertTrue(source.contains("private void requestFailure(String message)"), file + " 没有显式的失败入口");
            // 空状态那一句不是失败，必须还走 requestPlaceholder。
            assertTrue(source.contains("requestPlaceholder(\"B 站收藏夹为空，或该账号还没建过收藏夹\", false)"),
                    file + " 把真正的空状态当成失败了");
            assertTrue(source.contains("layoutPlaceholder(data.title, data.spinning, data.failed)"),
                    file + " 失败标志没有传到占位页");
        }
        // DeferredPanel：null 结果是空，抛异常才是失败，两者不能合并。
        String deferred = Files.readString(PANELS.resolve("DeferredPanel.java")).replace("\r\n", "\n");
        assertTrue(deferred.contains("if (error != null) {"));
        assertTrue(deferred.contains("this.state.error(describe(error), this::retry);"));
        assertTrue(deferred.contains("this.state.empty(this.emptyIcon, this.emptyMessage);"));
    }

    @Test
    void noPageShowsAStandaloneLineOfTextAsLoadingOrFailure() throws IOException {
        // 「关掉转子只留一行字」曾经是终态的唯一写法；它既不区分空和失败，也没有重试。
        // 只认加在 PanelLoadingWidget 实例上的那一种：侧栏刷新按钮的 btnRefresh.setSpinning(...)
        // 是按钮自己在转/停，不是文字终态。
        try (var stream = Files.list(PANELS)) {
            for (Path file : (Iterable<Path>) stream::iterator) {
                String name = file.getFileName().toString();
                if (!name.endsWith(".java") || name.equals("PanelLoadingWidget.java")) continue;
                String source = Files.readString(file).replace("\r\n", "\n");
                for (String[] stale : new String[][]{{"new PanelLoadingWidget(", "setSpinning(false)"}}) {
                    int at = source.indexOf(stale[0]);
                    while (at >= 0) {
                        // 同一条语句里（到分号为止）关掉转子 = 又用一行字当终态。
                        int end = source.indexOf(';', at);
                        assertTrue(end < 0 || !source.substring(at, end).contains(stale[1]),
                                name + " 又用一行不动的字当终态了");
                        at = source.indexOf(stale[0], at + 1);
                    }
                }
            }
        }
        // 列表底部的「加载中」与「没有更多了」走同一个行内页脚。
        String search = Files.readString(PANELS.resolve("MusicSearchResultsPanel.java")).replace("\r\n", "\n");
        assertFalse(search.contains("new MessageRow("), "搜索页又用一行字当加载提示");
        assertTrue(search.contains("new FooterRow(this.results, this.footerSpinner)"));
        assertTrue(search.contains("new FooterRow(this.results, \"没有更多了 ~\")"));
        assertFalse(search.contains("搜索失败，请重试"), "搜索失败不再是一句没有重试的提示");
    }

    @Test
    void stateWidgetPaintsTheSPlayerShapes() throws IOException {
        String widget = Files.readString(PANELS.resolve("PanelStateWidget.java")).replace("\r\n", "\n");
        // 搜索页的四种状态都是独立入口，并且用搜索页那一套外观。
        for (String entry : new String[]{"public PanelStateWidget searchLoading()", "public PanelStateWidget searchEmpty()",
                "public PanelStateWidget searchError(String detail, Runnable retry)"}) {
            assertTrue(widget.contains(entry), "缺搜索页入口 " + entry);
        }
        assertTrue(widget.contains("SPlayerIcons.SEARCH_X"));
        assertTrue(widget.contains("\"没有找到匹配内容\""));
        assertTrue(widget.contains("\"换个关键词或切换音源试试\""));
        // 重试按钮每条状态各一枚，且带图标。
        assertTrue(widget.contains("SPlayerButton.pill(style.retryIcon, RETRY_LABEL, SPlayerButton.Variant.SECONDARY)"));
        assertTrue(widget.contains("SPlayerIcons.ROTATE_CW"));
        // 按钮上方一律留缝：没有异常信息时按钮不能压到标题上。
        String draw = body(widget, "private void drawState(State state, float fade, boolean entering)");
        assertTrue(draw.contains("final double buttonGap = button == null ? 0.0 : ERROR_DETAIL_GAP;"));
        // 铺开用绝对坐标相减：area 可以嵌在任意深度，状态不挂成滚动区的子控件。
        String cover = body(widget, "public static PanelStateWidget cover(AbstractWidget<?> parent, AbstractWidget<?> area)");
        assertTrue(cover.contains("area.getX() - parent.getX(), area.getY() - parent.getY()"));
        assertTrue(cover.contains("parent.addChild(widget)"));
    }

    @Test
    void theTwoLucideIconsAddedForThisAreInTheTable() throws IOException {
        String data = Files.readString(JAVA.resolve("com/muoniumplayer/core/rendering/SPlayerIconData.java")).replace("\r\n", "\n");
        // lucide-static v1.81.0 icons/search-x.svg 与 icons/rotate-cw.svg 的路径，逐字。
        assertTrue(data.contains("STROKE.put(\"search-x\", new String[] {"));
        assertTrue(data.contains("\"m13.5 8.5l-5 5\""));
        assertTrue(data.contains("\"m21 21l-4.3-4.3\""));
        assertTrue(data.contains("STROKE.put(\"rotate-cw\", new String[] {"));
        assertTrue(data.contains("\"M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8\""));
        assertTrue(data.contains("\"M21 3v5h-5\""));
    }

    private static String body(String source, String signature) {
        int signatureAt = source.indexOf(signature);
        assertTrue(signatureAt >= 0, "missing " + signature);
        int start = source.indexOf('{', signatureAt), depth = 1;
        for (int i = start + 1; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            if (source.charAt(i) == '}' && --depth == 0) return source.substring(start + 1, i);
        }
        throw new AssertionError("unbalanced " + signature);
    }
}

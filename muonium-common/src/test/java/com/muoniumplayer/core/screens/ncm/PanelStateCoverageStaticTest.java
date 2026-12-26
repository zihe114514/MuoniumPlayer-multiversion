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
            {"SPlayerContentSlot.java", "new PanelStateWidget()", "this.stateWidget.loading(", "this.stateWidget.emptyOrFailed("},
            {"RadioHubPanel.java", "this.contentSlot.contentHost().addChild(list)", "this.contentSlot.showLoading(null)", "this.contentSlot.showEmptyOrFailed("},
            {"RadioDetailPanel.java", "this.contentSlot.contentHost().addChild(panel)", "this.contentSlot.showLoading(null)", "this.contentSlot.showEmptyOrFailed("},
            {"BroadcastPanel.java", "this.contentSlot.contentHost().addChild(list)", "this.contentSlot.showLoading(null)", "this.contentSlot.showEmptyOrFailed("},
            {"DifmPanel.java", "this.contentSlot.contentHost().addChild(list)", "this.contentSlot.showLoading(null)", "this.contentSlot.showEmptyOrFailed("},
            {"NeteaseDiscoveryPanel.java", "this.contentSlot.contentHost().addChild(this.list)", "this.contentSlot.showLoading(null)", "this.contentSlot.showEmptyOrFailed("},
            {"MusicSearchResultsPanel.java", "this.contentSlot.contentHost().addChild(this.results)", "this.contentSlot.showSearchLoading()", "this.contentSlot.showSearchError("},
            {"MusicSearchResultsPanel.java", "this.contentSlot.contentHost().addChild(this.results)", "this.contentSlot.showSearchLoading()", "this.contentSlot.showSearchEmpty()"},
            {"HomePanel.java", "state.error(message, this::onInit)", "state.loading(null)", "state.empty("},
            {"PlaylistPanel.java", "this.contentSlot.contentHost().addChild(musicsPanel)", "this.contentSlot.showLoading(null)", "this.contentSlot.showEmpty("},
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
        String file = "HomePanel.java";
        String source = Files.readString(PANELS.resolve(file)).replace("\r\n", "\n");
        assertTrue(source.contains("private void requestFailure(String message)"), file + " 没有显式的失败入口");
        String provider = Files.readString(JAVA.resolve("com/muoniumplayer/core/ncm/music/HomeRecommendations.java"));
        assertTrue(provider.contains("new Page(List.of(), \"B 站收藏夹为空，或该账号还没建过收藏夹\", true, false, false, true)"));
        assertTrue(source.contains("if (page.failed()) requestFailure(page.title())"));
        assertTrue(source.contains("if (page.placeholder()) requestPlaceholder(page.title(), false)"),
                file + " 把真正的空状态当成失败了");
        assertTrue(source.contains("layoutPlaceholder(data.title, data.spinning, data.failed)"),
                file + " 失败标志没有传到占位页");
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
    void everyStateLineIsCentredUnderItsIcon() throws IOException {
        // 2026-11-27 之前所有栏目的中心提示都是「图标居中、文字靠左」：SPlayerStyle.text 是左对齐的，
        // 而 PanelStateWidget 把区域的左边缘传给了它。这里钉住整组居中的每一行都走居中那一个。
        String widget = Files.readString(PANELS.resolve("PanelStateWidget.java")).replace("\r\n", "\n");
        String draw = body(widget, "private void drawState(State state, float fade, boolean entering)");
        assertFalse(draw.contains("SPlayerStyle.text("), "drawState 里又用了左对齐的 SPlayerStyle.text");
        // 加载文字、标题、提示小字、详情各一处。
        assertTrue(count(draw, "SPlayerStyle.textCentered(") >= 4, "整组居中的文字不足四处: " + count(draw, "SPlayerStyle.textCentered("));
        assertTrue(draw.contains("SPlayerIcons.draw(state.icon, centerX,"), "图标仍应按 centerX 画");
        // 居中那一个本身必须真的是居中：左缘 = 区域左缘 + (区域宽 - 文字宽) / 2。
        String style = Files.readString(NCM.resolve("SPlayerStyle.java")).replace("\r\n", "\n");
        String centred = body(style, "public static void textCentered(CFontRenderer font, String text, double x,");
        assertTrue(centred.contains("double textWidth = font.getStringWidthD(shown);"), "居中要先量文字宽");
        assertTrue(centred.contains("x + (width - textWidth) * .5"), "居中不是按 (区域宽 - 文字宽)/2 算的");
        assertTrue(centred.contains("centeredTextY(font, centerY)"), "垂直口径应与左对齐那一个相同");
        // 搜索页的页脚也居中（text-center）。
        String search = Files.readString(PANELS.resolve("MusicSearchResultsPanel.java")).replace("\r\n", "\n");
        String footer = body(search, "private static final class FooterRow extends Panel");
        assertTrue(footer.contains("SPlayerStyle.textCentered("), "搜索页脚的文字没有居中");
        assertFalse(footer.contains("SPlayerStyle.text("), "搜索页脚用了左对齐的 text");
    }

    @Test
    void searchLoadsTheNextPageWhenScrolledToTheBottomInsteadOfAButton() throws IOException {
        String search = Files.readString(PANELS.resolve("MusicSearchResultsPanel.java")).replace("\r\n", "\n");
        // 手动翻页按钮整个拿掉。
        assertFalse(search.contains("MoreRow"), "搜索又出现了手动「加载更多」按钮");
        assertFalse(search.contains("\"加载更多\""), "搜索又出现了手动「加载更多」按钮");
        // 每帧检查：到底了、还有下一页、没有请求在途，才发下一页 —— 三个条件缺一不可。
        String more = body(search, "private void maybeLoadMore()");
        assertTrue(more.contains("if (this.loading || !this.hasMore || this.items.isEmpty()) return;"), "自动加载缺去重或「还有下一页」判断");
        assertTrue(more.contains("if (!this.results.isScrolledToEnd()) {")
                && more.contains("this.retryOnReturn = true;")
                && more.contains("if (this.loadMoreFailed && !this.retryOnReturn) return;"), "失败重试必须重新滚到底");
        assertTrue(more.contains("this.load(false);"));
        String render = body(search, "protected void afterRenderChildren(double mouseX, double mouseY)");
        assertTrue(render.contains("if (this.results.isClickable()) this.maybeLoadMore();"),
                "滚动区完成本帧布局且可交互后才允许翻页");
        String load = body(search, "private void load(boolean replace)");
        assertFalse(load.contains("this.renderResults();"), "开始翻页或淡出时不能重建列表");
        assertTrue(load.contains("this.contentSlot.swapContent(this::renderResults)"));
        // 追加不整表重建，否则滚动位置会被弹回顶部。
        String append = body(search, "private void appendRows(int added)");
        assertFalse(append.contains("getChildren().clear()"), "追加时整表清空会把滚动位置弹回去");
        assertTrue(append.contains("removeIf(child -> child instanceof FooterRow)"));
        // 歌曲行的序号是它在共用歌单里的位置，不是在 items 里的下标。
        String add = body(search, "private void addRow(UnifiedMusicSearchService.Item item)");
        assertTrue(add.contains("if (item.song == null) return;") && add.contains("this.songList.musics.add(item.song);")
                && search.contains("this.songList.musics.get(songIndex), this.songList, songIndex")
                && search.contains("results.songs(songList, this::songRow"), "虚拟行序号必须取自剔除空行后的共用歌单");
        assertFalse(add.contains(", index,"), "歌曲行不应再拿 items 的下标当序号");
        // 往后翻失败不清掉已有结果，只换页脚。
        assertTrue(search.contains("this.loadMoreFailed = true;"));
        assertTrue(search.contains("new FooterRow(this.results, \"加载失败，点击或滚回底部重试\")"));
        assertTrue(search.contains("retry.setOnClickCallback("));
    }

    /** {@code needle} 在 {@code haystack} 里出现的次数。 */
    private static int count(String haystack, String needle) {
        int total = 0;
        for (int at = haystack.indexOf(needle); at >= 0; at = haystack.indexOf(needle, at + needle.length())) total++;
        return total;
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

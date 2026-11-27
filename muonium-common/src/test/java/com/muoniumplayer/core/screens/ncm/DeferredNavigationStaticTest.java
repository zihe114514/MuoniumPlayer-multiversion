package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 「先切页、后加载」这条行为的静态守卫。
 *
 * <p>原来 {@code NCMScreen#navigateAsync} 是盖着旧页转一枚转子、取到数据才切页，没有内容就在旧页上
 * 吐一行会自己消失的字。没有守卫钉住，它就一直那样放着。这里把 SPlayer 的次序钉住：
 * 点了侧栏入口<b>立刻</b>切到目标页，目标页自己呈现「加载中 / 空状态 / 错误态」。</p>
 *
 * <p>这是读源码的守卫，不是行为测试：它证明「仓库当前这样写」，不证明游戏里就是这样显示的。</p>
 */
class DeferredNavigationStaticTest {
    private static final Path JAVA = ProjectPaths.sharedJava();
    private static final Path NCM = JAVA.resolve("com/muoniumplayer/core/screens/ncm");

    @Test
    void sidebarEntrySwitchesPageImmediatelyInsteadOfOverlayingTheOldOne() throws IOException {
        String screen = Files.readString(NCM.resolve("NCMScreen.java"));

        // 盖在旧页上的导航等待遮罩已经整个拿掉，不许悄悄回来。
        assertFalse(screen.contains("NavigationLoadingOverlay"), "导航等待遮罩又回来了");
        assertFalse(screen.contains("navigationLoading."), "又在往旧页上盖加载遮罩");
        assertFalse(Files.exists(NCM.resolve("panels/NavigationLoadingOverlay.java")),
                "NavigationLoadingOverlay.java 应当已删除");

        // navigateAsync 的第一件事就是切页：把一张 DeferredPanel 设为当前页。
        String navigate = body(screen, "public void navigateAsync(String label, Supplier<NCMPanel> loader)");
        assertTrue(navigate.contains("new DeferredPanel("));
        assertTrue(navigate.contains("navigateDeferred("));
        // 里面不该再有「先发请求、回来再换页」的那套。
        assertFalse(navigate.contains("runAsync"), "navigateAsync 不该自己发请求，加载归 DeferredPanel");
        assertFalse(navigate.contains("runOnMainThread"), "navigateAsync 不该自己收结果，加载归 DeferredPanel");
        // 点完就切页，没有「同一入口加载中就忽略这次点击」那种按 label 的去重。
        assertFalse(screen.contains("pendingNavigationLabel"), "不该再按 label 记「正在加载哪个入口」");

        String deferred = body(screen, "private void navigateDeferred(DeferredPanel page)");
        assertTrue(deferred.contains("this.setCurrentPanel(page)"));
    }

    @Test
    void sidebarSemanticKeyIsHandedToTheLoadingPageThenToTheRealPage() throws IOException {
        String screen = Files.readString(NCM.resolve("NCMScreen.java"));
        String page = read("panels/DeferredPanel.java");

        // 切进来之前把语义键转交给加载页 —— 否则 innerSetCurrentPanel 会把它取走清空。
        String navigate = body(screen, "private void navigateDeferred(DeferredPanel page)");
        assertTrue(navigate.contains("page.setPendingNavigationKey("));

        // 等待期间这一页就「是」那个栏目，侧栏高亮的是用户点的那一行。
        assertTrue(body(page, "public String getNavigationKey()").contains("this.pendingNavigationKey"));

        // 数据回来换成真页面时再转交一次。
        String deliver = body(page, "private void deliver(long ticket, long hostGeneration, NCMPanel panel, Throwable error)");
        assertTrue(deliver.contains("panel.setNavigationKey(this.pendingNavigationKey)"));
    }

    @Test
    void deferredPageReplacesItselfSoBackDoesNotReturnToTheLoadingPage() throws IOException {
        String page = read("panels/DeferredPanel.java");
        String deliver = body(page, "private void deliver(long ticket, long hostGeneration, NCMPanel panel, Throwable error)");
        // 必须是 replace 而不是 set：加载页留在历史里的话按返回会退回它、再加载一遍。
        assertTrue(deliver.contains("screen.replaceCurrentPanel(panel)"));
        assertFalse(deliver.contains("screen.setCurrentPanel("));
    }

    @Test
    void staleResultsNeverMoveTheUserOffTheCurrentPage() throws IOException {
        String page = read("panels/DeferredPanel.java");
        String deliver = body(page, "private void deliver(long ticket, long hostGeneration, NCMPanel panel, Throwable error)");
        // 三道作废：不是最新那一次 / 已随宿主关闭 / 用户已经点了别处或宿主换代。
        assertTrue(deliver.contains("ticket != this.attempt"), "过期的那一次没被作废");
        assertTrue(deliver.contains("this.released"), "宿主关闭后没被作废");
        assertTrue(deliver.contains("hostGeneration != screen.getContentHostGeneration()"));
        assertTrue(deliver.contains("!screen.isContentPanelActive(this)"));

        // 作废判定必须排在任何界面动作之前。
        assertTrue(deliver.indexOf("ticket != this.attempt") < deliver.indexOf("screen.replaceCurrentPanel(panel)"));
        assertTrue(deliver.indexOf("!screen.isContentPanelActive(this)") < deliver.indexOf("screen.replaceCurrentPanel(panel)"));
        assertTrue(deliver.indexOf("!screen.isContentPanelActive(this)") < deliver.indexOf("this.state.error("));
        assertTrue(deliver.indexOf("!screen.isContentPanelActive(this)") < deliver.indexOf("this.state.empty("));
    }

    @Test
    void loaderRunsOffTheUiThreadAndResultsReturnToIt() throws IOException {
        String page = read("panels/DeferredPanel.java");
        String start = body(page, "private void startLoading()");
        assertTrue(start.contains("MultiThreadingUtil.runAsync("));
        assertTrue(start.contains("this.loader.get()"), "loader 应在工作线程里调用");
        String deliver = body(page, "private void deliver(long ticket, long hostGeneration, NCMPanel panel, Throwable error)");
        assertTrue(page.contains("MultiThreadingUtil.runOnMainThread(() -> this.deliver("));
        // 换页、改状态都只在 deliver（主线程）里发生，runAsync 的 lambda 里不碰界面。
        String async = body(page, "MultiThreadingUtil.runAsync(() -> {");
        assertFalse(async.contains("replaceCurrentPanel"), "工作线程里不该换页");
        assertFalse(async.contains("this.state."), "工作线程里不该动控件");
    }

    @Test
    void emptyResultShowsAnEmptyStateAndFailureShowsRetryableErrorState() throws IOException {
        String page = read("panels/DeferredPanel.java");
        String deliver = body(page, "private void deliver(long ticket, long hostGeneration, NCMPanel panel, Throwable error)");
        assertTrue(deliver.contains("this.state.error(describe(error), this::retry)"), "失败态要带重试");
        assertTrue(deliver.contains("this.state.empty(this.emptyIcon, this.emptyMessage)"));
        // 重试重新走 startLoading，并且加载期间去重。
        assertTrue(body(page, "private void retry()").contains("this.startLoading()"));
        assertTrue(body(page, "private void startLoading()").contains("if (this.loading) return;"));
        // onInit 是重新开始：要解除去重，否则上一次没回来时整页重建会被挡掉。
        assertTrue(body(page, "public void onInit()").contains("this.loading = false;"));
    }

    @Test
    void emptyStateTableOnlyContainsLabelsTheSidebarsActuallyPass() throws IOException {
        String page = read("panels/DeferredPanel.java");
        String table = body(page, "private static EmptyState emptyStateFor(String title)");
        // 每个栏目的图标常量都必须真实存在，不许写一个画不出来的名字。
        for (String icon : new String[]{"SPlayerIcons.HISTORY", "SPlayerIcons.CLOUD", "SPlayerIcons.CALENDAR_DAYS",
                "SPlayerIcons.STAR", "SPlayerIcons.CHART_PIE", "SPlayerIcons.DISC", "SPlayerIcons.RADIO"}) {
            assertTrue(table.contains(icon), "空状态表缺图标: " + icon);
        }
        // 表里的 case 必须是侧栏真实传进来的标题：写一个调用方根本不传的标题等于没有这一行
        // （2026-11-27 这张表第一版就凭命名习惯写了五个不存在的标题）。
        Set<String> passed = new HashSet<>();
        for (String sidebar : new String[]{"panels/NavigateBar.java", "panels/ClassicNavigateBar.java",
                "panels/HomeSections.java", "panels/MusicSearchResultsPanel.java"}) {
            passed.addAll(firstStringArguments(read(sidebar), "navigateAsync("));
        }
        for (String label : new String[]{"最近播放", "音乐云盘", "每日推荐", "我收藏的歌曲", "排行榜", "已购专辑",
                "QQ 电台", "汽水电台", "电台 · 播客", "酷狗免费听"}) {
            assertTrue(passed.contains(label), "没有哪个入口把标题「" + label + "」传给 navigateAsync");
            assertTrue(table.contains("case \"" + label + "\":"), "空状态表缺栏目: " + label);
        }
        // 反向：表里的每个 case 都必须是有人真的会传的标题。
        for (String entry : stringLiterals(table, "case ")) {
            assertTrue(passed.contains(entry), "空状态表里的「" + entry + "」没有任何入口会传");
        }
        // 落不到表里的（搜索结果那种带动态后缀的标题）要有通用兜底。
        assertTrue(table.contains("default:"));
        assertTrue(page.contains("new EmptyState(SPlayerIcons.MUSIC, \"暂无数据\")"));
    }

    @Test
    void loadingIndicatorIsTheSPlayerArcAndIsPaintedInOnePlace() throws IOException {
        String widget = read("panels/PanelLoadingWidget.java");
        // SLoading：24 网格、半径 10、线宽 3、四分之一弧、底环 20%、1s 一圈。
        assertTrue(widget.contains("VIEW_BOX = 24.0"));
        assertTrue(widget.contains("RADIUS = 10.0"));
        assertTrue(widget.contains("STROKE = 3.0"));
        assertTrue(widget.contains("SWEEP_DEGREES = 90f"));
        assertTrue(widget.contains("TRACK_ALPHA = .2"));
        assertTrue(widget.contains("PERIOD_MILLIS = 1000.0"));
        // 全播放器唯一一份转子的画法：两个公开入口（颜色不带 / 自带透明度）都转发到同一个私有方法，
        // 真正描边的只有它。锚点认参数表的最后一行，避免撞上前面同名的转发入口。
        String rotor = body(widget, "int track, int arc) {");
        assertTrue(rotor.contains("PaintStrokeCap.ROUND"));
        // 描边画具是共享的：改过端点必须复位，也不许 close()。
        assertTrue(rotor.indexOf("setStrokeCap(PaintStrokeCap.ROUND)") < rotor.indexOf("setStrokeCap(PaintStrokeCap.BUTT)"));
        assertFalse(rotor.contains(".close()"), "SkijaGfx.stroke() 返回的是共享画笔，不能 close()");
        // Canvas.drawArc 的椭圆是「左上角 + 右下角」四条边，不是「左上角 + 宽高」。两种写法参数
        // 个数、类型完全一样，传错了照样编译通过，只是圆心偏到 (cx + r, cy + r)、椭圆放大一倍
        // —— 2026-11-27 第一版就是这么错的，而当时只比对字符串的守卫没抓到。
        assertTrue(rotor.contains("final float right = (float) (centerX + radius);"));
        assertTrue(rotor.contains("final float bottom = (float) (centerY + radius);"));
        assertEquals(2, count(rotor, "canvas.drawArc(left, top, right, bottom,"),
                "两笔描边都必须传 left/top/right/bottom");
        assertFalse(rotor.contains("drawArc(left, top, diameter"), "椭圆又按宽高传了");
        // 转子必须画在调用方给的圆心上：外接矩形的四条边都由 centerX / centerY ± radius 得出。
        assertTrue(rotor.contains("final float left = (float) (centerX - radius);"));
        assertTrue(rotor.contains("final float top = (float) (centerY - radius);"));
        // 旧的 12 段 iOS 转子已经拿掉。
        assertFalse(widget.contains("SEGMENT_COUNT"), "12 段转子又回来了");
        assertFalse(widget.contains("rotate("));
    }

    /** {@code needle} 在 {@code haystack} 里出现的次数。 */
    private static int count(String haystack, String needle) {
        int total = 0;
        for (int at = haystack.indexOf(needle); at >= 0; at = haystack.indexOf(needle, at + needle.length())) total++;
        return total;
    }

    private static String read(String file) throws IOException { return Files.readString(NCM.resolve(file)); }

    /**
     * 源码里每一处 {@code call} 的<b>第一个字符串字面量实参</b>。跨行写的调用也算；
     * 第一个实参不是字符串的（动态标题）跳过。方法定义本身不算调用。
     */
    private static Set<String> firstStringArguments(String source, String call) {
        Set<String> result = new HashSet<>();
        int from = 0;
        while (true) {
            int at = source.indexOf(call, from);
            if (at < 0) return result;
            from = at + call.length();
            int lineStart = source.lastIndexOf('\n', at) + 1;
            if (source.substring(lineStart, at).trim().endsWith("void")) continue;   // 定义
            int cursor = from;
            while (cursor < source.length() && Character.isWhitespace(source.charAt(cursor))) cursor++;
            if (cursor >= source.length() || source.charAt(cursor) != '"') continue;   // 动态实参
            int end = source.indexOf('"', cursor + 1);
            if (end > cursor) result.add(source.substring(cursor + 1, end));
        }
    }

    /** 源码里紧跟着 {@code keyword} 的字符串字面量。 */
    private static Set<String> stringLiterals(String source, String keyword) {
        Set<String> result = new HashSet<>();
        int from = 0;
        while (true) {
            int at = source.indexOf(keyword, from);
            if (at < 0) return result;
            from = at + keyword.length();
            int cursor = from;
            while (cursor < source.length() && Character.isWhitespace(source.charAt(cursor))) cursor++;
            if (cursor >= source.length() || source.charAt(cursor) != '"') continue;
            int end = source.indexOf('"', cursor + 1);
            if (end > cursor) result.add(source.substring(cursor + 1, end));
        }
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

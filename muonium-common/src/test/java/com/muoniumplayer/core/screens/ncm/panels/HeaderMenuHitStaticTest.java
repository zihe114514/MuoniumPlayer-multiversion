package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 顶栏设置菜单（齿轮下拉）的「画在哪 = 点在哪」不变量。
 *
 * <p>这个菜单不是控件树里的子控件：它由 {@code HeaderLayer.afterRenderChildren} 自绘，
 * 命中由 {@code menuEntryAt} 自己算。于是「绘制用一套 y、命中用另一套 y」这种缝不会有
 * 编译器兜底，只会在真机上表现为「菜单开着、条目全点不动」。本测试把两条纪律钉死：</p>
 *
 * <ul>
 *   <li>菜单的视觉顶边只有 {@code menuTop()} 一个来源，绘制与命中都读它；</li>
 *   <li>菜单开着时它的模态消费必须排在联想收起层之前——联想收起层铺满顶栏以下的整个面板，
 *       排在它后面的模态消费永远拿不到点击。</li>
 * </ul>
 */
class HeaderMenuHitStaticTest {

    private static final Path NAVIGATE = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "SidebarHeader.java"));
    private static final Path SCREEN = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "NCMScreen.java"));

    @Test
    @DisplayName("菜单绘制与命中共用 menuTop()，没有第二套纵向基准")
    void drawAndHitShareOneVerticalOrigin() throws IOException {
        String bar = read(NAVIGATE);
        assertTrue(bar.contains("private double menuTop()"),
                "HeaderLayer 必须提供 menuTop()：入场动画的 px(6) 位移只能有一个折算点");
        assertTrue(bar.contains("return this.menuY() + SPlayerStyle.px(6) * (1f - this.menuReveal);"),
                "menuTop() 的补偿量必须与入场动画位移一致（px(6) × (1 - reveal)）");

        String entryAt = body(bar, "private int menuEntryAt(");
        assertTrue(entryAt.contains("double y = this.menuTop() + SPlayerStyle.px(4);"),
                "命中矩形必须从 menuTop() 起算，否则菜单刚展开时命中行比可见行高出一段");

        String render = body(bar, "protected void afterRenderChildren(double mouseX, double mouseY)");
        assertTrue(render.contains("double y = this.menuTop();"),
                "绘制必须读 menuTop()，不能自己再算一遍 px(6) 位移");
        assertTrue(!render.contains("this.menuY() + SPlayerStyle.px(6)"),
                "绘制里又出现了手算的入场位移：绘制与命中会重新分叉");
        assertTrue(render.contains("this.menuEntryAt(this.lastMouseX, this.lastMouseY)"),
                "悬停高亮必须用与命中同一口径的坐标（不要在外面再补一次位移）");
    }

    @Test
    @DisplayName("菜单开着时它先于联想收起层消费点击")
    void openMenuConsumesBeforeSuggestionLayer() throws IOException {
        String screen = read(SCREEN);
        String dispatch = body(screen, "private void dispatchClick(");
        int menu = dispatch.indexOf("getHeaderLayer().consumeOpenMenuClick(mouseX, mouseY, mouseButton)");
        int suggestion = dispatch.indexOf("consumeSuggestionClick(mouseX, mouseY, mouseButton");
        int base = dispatch.indexOf("this.basePanel.onMouseClickReceived(mouseX, mouseY, mouseButton)");
        assertTrue(menu >= 0, "派发链里没有顶栏设置菜单的模态前置消费");
        assertTrue(suggestion >= 0, "找不到联想收起层的前置消费，锚点失效");
        assertTrue(menu < suggestion,
                "顶栏设置菜单必须排在联想收起层之前消费：联想收起层覆盖顶栏以下整个面板，"
                        + "排在它后面的菜单点击会被吃成「关掉联想」，表现为菜单开着却点不动");
        assertTrue(menu < base, "菜单的模态消费必须在面板树派发之前");

        // 反过来：header 的组件树派发（按钮、搜索框、联想行）必须留在联想前置消费之后，
        // 否则选中联想词会被派发成「收起联想」。
        int headerTree = dispatch.indexOf("getHeaderLayer().onMouseClickReceived(mouseX, mouseY, mouseButton)");
        assertTrue(headerTree >= 0, "顶栏组件树的派发不见了");
        assertTrue(suggestion < headerTree,
                "顶栏组件树派发必须在联想前置消费之后：联想行是 header 的子控件");
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String body(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "找不到方法: " + signature);
        int open = source.indexOf('{', start);
        int depth = 0;
        for (int index = open; index < source.length(); index++) {
            char c = source.charAt(index);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return source.substring(open, index + 1);
            }
        }
        throw new AssertionError("方法体没有闭合: " + signature);
    }
}

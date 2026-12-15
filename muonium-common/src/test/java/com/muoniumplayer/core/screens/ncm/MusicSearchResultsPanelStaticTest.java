package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 搜索结果页（专辑/歌手/歌单封面网格）的离线接线守卫。
 *
 * <p>按 {@code IslandSearchStaticTest} 的惯例读源码：网格布局模式、入场动画生命周期、
 * 文字用绝对坐标绘制。这几处回归过的症状分别是「封面网格退化成列表行」
 * 「标题被视口裁掉」「滚动中入场动画抖动」，都要进游戏才看得出来，
 * 所以在这里先用源码约定拦一道。</p>
 */
class MusicSearchResultsPanelStaticTest {

    private static final Path PANEL = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "MusicSearchResultsPanel.java"));

    private static String body() throws IOException {
        return new String(Files.readAllBytes(PANEL), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("目录分类走自动换行网格 + 虚拟化，歌曲仍是列表行")
    void catalogCategoriesUseWrapGrid() throws IOException {
        String source = body();
        assertTrue(source.contains("ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL"),
                "专辑/歌手/歌单必须按封面网格自动换行");
        assertTrue(source.contains("this.results.setIndexedVerticalLayout()"),
                "网格模式要开启虚拟化，视口外的卡片才会结束入场动画");
        assertTrue(source.contains("this.results.clearIndexedVerticalLayout()"),
                "切回歌曲时要退出虚拟化网格");
        assertTrue(source.contains("new MusicWidget("), "歌曲分类保留列表行控件");
    }

    @Test
    @DisplayName("网格间距在两种布局间切换时都被显式设置")
    void spacingIsSetForBothLayouts() throws IOException {
        String source = body();
        String catalogBranch = between(source,
                "this.results.setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);",
                "} else {");
        assertTrue(catalogBranch.contains("this.results.setSpacing(GRID_GAP)"),
                "从歌曲切回目录分类时必须恢复网格间距，否则卡片会贴在一起");
    }

    @Test
    @DisplayName("卡片文字用绝对屏幕坐标，避免被滚动视口裁掉")
    void cardTextUsesAbsoluteCoordinates() throws IOException {
        String source = body();
        String card = source.substring(source.indexOf("private final class CatalogCard extends Panel"));
        assertTrue(card.contains("double textX = this.getX() + SPlayerStyle.px(10);"),
                "标题 X 必须来自绝对坐标");
        assertTrue(card.contains("double textTop = this.getY() + coverSize + TEXT_GAP;"),
                "标题 Y 必须来自绝对坐标");
        assertTrue(card.contains("wrapTitle(this.item.title, titleFont, maxWidth)"),
                "标题应按卡片宽度换行");
        assertTrue(card.contains("SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha())"),
                "标题颜色跟随主题前景色与控件透明度");
    }

    @Test
    @DisplayName("入场动画：错峰开始、滚动中抑制、离屏与收尾时立即结束")
    void entranceAnimationLifecycle() throws IOException {
        String source = body();
        assertTrue(source.contains("this.revealQueue.restart();"), "重新渲染结果时要重置错峰队列");
        assertTrue(source.contains("row.setEntranceAnimation(this.revealQueue);")
                && source.contains("card.setEntranceAnimation(this.revealQueue);"), "卡片要挂到错峰队列");
        assertTrue(source.contains("this.revealQueue.setAnimationsSuppressed(this.results.isScrollActive());"),
                "滚动进行中不应播放入场动画");
        String card = source.substring(source.indexOf("private final class CatalogCard extends Panel"));
        assertTrue(card.contains("this.entrance.begin(this.entranceQueue, this.entranceQueue.nextDelayMillis());"),
                "卡片被看到后才按错峰延迟开始");
        assertTrue(card.contains("PanelItemEntrance.applyTransform(this.entranceEased,"), "入场要有位移/缩放变换");
        assertTrue(card.contains("public void onViewportExit()"), "离屏卡片要结束入场，避免回到视口时重播");
        assertTrue(card.contains("public void finishTransientAnimations()"), "关屏/切页时要收干净动画");
    }

    @Test
    @DisplayName("视口宽度变化时重排列数并失效布局")
    void resizeInvalidatesGridLayout() throws IOException {
        String source = body();
        assertTrue(source.contains("if (this.catalogLayout) this.updateCatalogGeometry();"),
                "每帧同步网格几何");
        assertTrue(source.contains("if (changed) this.results.invalidateLayout();"),
                "视口宽度变化后必须让滚动面板重排");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        assertTrue(from >= 0, "源码中找不到: " + start);
        int to = source.indexOf(end, from + start.length());
        assertTrue(to > from, "源码中找不到: " + end);
        return source.substring(from, to);
    }
}

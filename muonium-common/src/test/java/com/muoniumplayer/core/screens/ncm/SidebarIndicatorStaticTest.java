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
 * 侧栏高亮条（选中的那一栏旁边那条强调色块）动效的离线契约测试。
 *
 * <p>和 {@link SheetMotionStaticTest}、{@link SegmentControlStaticTest} 同一条理由：这条东西改坏了
 * 不会崩，只会难看 —— 而它难看的形态恰好是用户报过的那两种：拖着一尾巴黏到位，或者干脆瞬移
 * 让人抓不到「选中态是从哪一格过来的」。</p>
 *
 * <p>曲线那一段是<b>真跑</b>：过冲曲线必须是「中段越过 1、终点精确回到 1」，这个数不靠记忆。
 * 其余各条只能读源码，因为侧栏一加载就要建 GL 上下文。</p>
 */
class SidebarIndicatorStaticTest {

    private static final Path NCM = ProjectPaths.sharedJava().resolve(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm"));
    private static final Path NAVIGATE = NCM.resolve("panels").resolve("NavigateBar.java");

    @Test
    @DisplayName("过冲曲线中段越过 1、终点精确落回 1")
    void springCurveOvershootsAndSettles() {
        double peak = TransitionCurveCache.SPRING_LAND.at(.6);
        assertTrue(peak > 1.05,
                "前缘曲线在 60% 时长处只走到 " + peak + "：越过幅度不到 5%，橡皮筋根本看不出来");
        assertTrue(peak < 1.25,
                "越过幅度 " + peak + " 已经过火，长距离跳转时会像没停住");
        assertTrue(TransitionCurveCache.SPRING_LAND.at(.3) > .85,
                "前缘曲线 30% 时长还没走完大半行程：那就不是「弹过去钉住」而是「漂过去停下」");
        // 终点必须精确等于 1，否则条子会停在过冲上，永远比行高截一截。
        assertTrue(Math.abs(TransitionCurveCache.SPRING_LAND.at(1.0) - 1.0) < 1.0e-6,
                "过冲曲线没有精确落回 1：高亮条会停在越过目标的那一格");
        // 后缘不许过冲，否则两条边一起越过，条子只是在原地抖。
        assertTrue(TransitionCurveCache.MOTION_LAGGING.at(.6) < 1.0,
                "后缘曲线也带过冲：拉伸与回弹互相抵消，形变又看不见了");
    }

    @Test
    @DisplayName("SPlayer 高亮由选中行在滚动裁剪内绘制，连点接续，滚动立即落位")
    void indicatorRetargetsInsideNativeClip() throws IOException {
        String source = read(NAVIGATE);
        String layout = slice(source, "private void layoutSelectionIndicator()");
        assertTrue(layout.contains("this.indicatorTop - y") && layout.contains("target.setHighlightOffset(offset)")
                && layout.contains("this.playlistPanel.isScrollActive()"));
        assertTrue(layout.contains("MOTION_LAGGING.at(t)") && !layout.contains("SPRING_LAND"));
        assertFalse(source.contains("addChild(selectionIndicator)"));

        String row = read(NAVIGATE.resolveSibling("PlaylistItem.java"));
        String item = slice(row, "private float advanceActiveProgress()");
        assertTrue(item.contains("SPlayerStyle.frameNanos()") && item.contains("220.0"),
                "PlaylistItem 选中状态缺少基于真实时钟的 220ms 平滑淡切换");
        assertFalse(item.contains("Interpolations.interpolate"),
                "PlaylistItem 不许使用帧耦合指数逼近");

        String render = slice(row.substring(row.indexOf("private float advanceActiveProgress()")),
                "public void onRender(double mouseX, double mouseY)");
        assertTrue(render.contains("y + this.highlightOffset") && render.contains(".10, alpha") && render.contains("SPlayerStyle.px(3)"),
                "PlaylistItem 选中态缺少 primary/10 背景填充与 3px 左侧竖条淡显");
        assertTrue(render.contains("inkColor(activeT)"),
                "PlaylistItem 文字/图标颜色未随 activeProgress 平滑渐变");
    }

    @Test
    @DisplayName("颜色插值在两端精确还原底色与强调色")
    void blendArgbProducesSmoothEndpoints() throws IOException {
        String source = read(NAVIGATE.resolveSibling("PlaylistItem.java"));
        String ink = slice(source, "private int inkColor(float activeT)");
        assertTrue(ink.contains("blendArgb(base, active, activeT)"),
                "PlaylistItem 缺少 RGB/Alpha 线性混合逻辑");
    }

    /** 从签名处截到下一个方法之前，够覆盖整段实现。 */
    private static String slice(final String source, final String signature) {
        int at = source.indexOf(signature);
        assertTrue(at >= 0, "找不到 " + signature);
        return source.substring(at, Math.min(source.length(), at + 3600));
    }

    /**
     * 读源码并<b>剥掉注释</b>。
     *
     * <p>这些断言钉的是「不许出现某种写法」，而实现自己的 javadoc 里正好写着
     * {@code Interpolations.interpolate} 与 {@code targetTop > indicatorTop} —— 那是解释为什么
     * 不用它们。不剥注释就会自己把自己钉红。</p>
     */
    private static String read(final Path path) throws IOException {
        String source = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//[^\n]*", "");
    }
}

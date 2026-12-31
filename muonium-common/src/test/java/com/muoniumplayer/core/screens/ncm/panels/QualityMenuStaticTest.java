package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.Quality;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 播放条音质菜单的离线契约测试。
 *
 * <p>这一层改坏了不会崩，只会退回用户报过的那几件事上：横幅盖住半条进度条、选中态靠文字里塞一个
 * 「✓」（占宽、和中文基线对不齐、未选中的行还得补空格才不跳字）、展开动画是帧耦合的指数逼近
 * （默认 3x 倍率下两三帧吃掉九成，剩下半透明的一截拖好几帧）。</p>
 *
 * <p>外观以 SPlayer 的 {@code SPopselect} + {@code QualityControl} 为准：单列、每项只有文字、
 * 选中项主色文字加右侧一枚对勾、顶上一块「音质切换」标题区。档位与文字那一条是<b>真跑</b>。</p>
 */
class QualityMenuStaticTest {

    private static final Path CONTROLS = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "ControlsBar.java"));

    @Test
    @DisplayName("菜单里正好是 SPlayer 的五档，文字与它 settings.songLevel.* 一致：中文名 + 等级短码")
    void menuShowsTheFiveSPlayerTiersWithTheirLabels() {
        assertEquals(List.of(Quality.STANDARD, Quality.HIGHER, Quality.EXHIGH, Quality.LOSSLESS, Quality.HIRES),
                List.of(ControlsBar.MENU_QUALITIES),
                "常用页保留五档");
        assertEquals(List.of(Quality.LOSSLESS, Quality.HIRES, Quality.JYEFFECT, Quality.SKY, Quality.JYMASTER),
                List.of(ControlsBar.MORE_QUALITIES));
        var available = java.util.EnumSet.copyOf(List.of(ControlsBar.MENU_QUALITIES));
        available.addAll(List.of(ControlsBar.MORE_QUALITIES));
        assertEquals(java.util.EnumSet.allOf(Quality.class), available);
        assertEquals("标准 (LQ)", ControlsBar.menuQualityLabel(Quality.STANDARD));
        assertEquals("较高 (SQ)", ControlsBar.menuQualityLabel(Quality.HIGHER));
        assertEquals("极高 (HQ)", ControlsBar.menuQualityLabel(Quality.EXHIGH));
        assertEquals("无损 (Lossless)", ControlsBar.menuQualityLabel(Quality.LOSSLESS));
        assertEquals("高解析度无损 (Hi-Res)", ControlsBar.menuQualityLabel(Quality.HIRES));
    }

    @Test
    void readableTierLabelsAndReversiblePageTransition() {
        for (Quality q : Quality.values()) {
            var tier = QualityMenuStyle.tier(q);
            assertFalse(tier.name().isBlank());
            assertFalse(tier.code().isBlank());
            if (ControlsBar.menuQualityLabel(q).contains(" (")) {
                assertEquals(ControlsBar.menuQualityLabel(q), tier.name() + " (" + tier.code() + ")");
            }
        }
        assertEquals(1, QualityMenuStyle.pageAmount(0));
        assertEquals(0, QualityMenuStyle.pageAmount(.5));
        assertEquals(1, QualityMenuStyle.pageAmount(1));
        assertEquals(QualityMenuStyle.pageAmount(.3), QualityMenuStyle.pageAmount(.7), 1e-6);
        assertEquals(24, QualityMenuStyle.rowHeight(300, 36, 4, 24, 5));
        assertEquals(16, QualityMenuStyle.rowHeight(124, 36, 4, 24, 5));
    }

    @Test
    @DisplayName("菜单顶上有 SPlayer 的标题区：「音质切换」、提示与下边一条分隔线")
    void menuHasTheSPlayerHeader() throws IOException {
        String body = read(CONTROLS);
        assertTrue(body.contains("private void drawQualityHeader()"),
                "音质菜单的标题区被拿掉了：面板上直接就是档位，看不出这是一张什么菜单");
        assertTrue(body.contains("\"音质切换\""), "标题区的标题不再是 SPlayer 的「音质切换」");
        // 面板高度要把标题区算进去，否则选项会压在标题上。
        assertTrue(flat(body).contains("double menuHeight = QUALITY_HEADER_HEIGHT + QUALITY_MENU_PADDING * 2.0"),
                "面板高度没算标题区：选项会压在标题上");
    }

    @Test
    @DisplayName("菜单是 SPlayer SPopselect 的单列纯文字选项：没有档位图标，右边缘贴按钮")
    void menuIsOneColumnWithoutTierIconsAnchoredToTheButtonRight() throws IOException {
        String body = read(CONTROLS);
        // SPopselect 是一列选项，每项只有文字。早先的两列是为八档横幅加的，五档之后不再需要。
        assertFalse(body.contains("QUALITY_COLUMNS"),
                "音质菜单又排成了多列：SPlayer 的 SPopselect 是单列");
        assertFalse(body.contains("qualityTierIcon"),
                "选项里又画上了档位图标：SPlayer 的选项只有文字");
        assertEquals(1, count(body, "buildQualityOption(qualitySelector, menuWidth, hover, index);"),
                "选项不再是自上而下一列：读的顺序应当就是档位从低到高");
        // 菜单比那颗按钮宽，所以对齐的是右边缘（按钮贴在页脚右侧），只有放不下才顶回去。
        assertTrue(flat(body).contains("qualitySelector.getRelativeX() + qualitySelector.getWidth() - menuWidth"),
                "菜单还在按按钮的宽度自己收缩");
        assertTrue(body.contains("Math.max(4.0,"),
                "右对齐之后没有左边界兜底：窄面板上菜单会伸出播放器外面");
        // 整块菜单一个宽度，取最宽的一行，且不窄于 SPopselect 的 minWidth 120。
        assertTrue(body.contains("Math.max(QUALITY_MENU_MIN_WIDTH, QUALITY_MENU_PADDING * 2.0 + widestRow)"),
                "菜单宽度不再按最宽的一行定，或者丢了 minWidth 兜底");
    }

    @Test
    @DisplayName("勾选位常驻留白，选中态是主色文字加一枚矢量对勾，而不是塞进文字里的符号")
    void selectionIsAVectorWithAReservedGutter() throws IOException {
        String body = read(CONTROLS);
        // 行宽要把对勾位算进去（SPopselect 给选项写的是 pr-7），否则勾会压住最后一个字、切档时宽度会跳。
        assertTrue(body.contains("+ QUALITY_CHECK_RIGHT + SPlayerStyle.px(8) + QUALITY_ROW_INSET"),
                "行宽不再包含对勾位：切档时菜单宽度会跳一下");
        // 对勾是矢量、只在选中时画，而且是 SPopselect 的 text-primary。
        assertTrue(flat(body).contains("if (selected) { SPlayerIcons.draw(SPlayerIcons.CHECK,"),
                "对勾不再随选中态开关，或者又换回了字符");
        // 选项文字是 text-sm 常规字重（SPopselect 的 SelectItem 没有 font-medium），内容就是档位名本身。
        assertTrue(flat(body).contains("SPlayerStyle.text(SPlayerStyle.textSm(false), menuQualityLabel(option),"),
                "选项文字不再是 SPlayer 的写法：字重不对，或者文字里拼了别的东西");
        // 勾与箭头都是矢量：文字里一枚都不许留，留着就是画在界面上的杂字。
        assertEquals(0, count(body, "\u2713"), "勾选符号又回到了文字里");
        assertEquals(0, count(body, "\uFE3F"), "全角上箭头又回到了按钮文字里");
        assertEquals(0, count(body, "\uFE40"), "全角下箭头又回到了按钮文字里");
    }

    @Test
    @DisplayName("展开动画走真毫秒时钟，进场比退场长")
    void menuRunsOnARealClock() throws IOException {
        String body = read(CONTROLS);
        // 推进挂在播放栏自己的每帧回调上（音质标签窄面板下会被隐藏，挂在它身上动画会停在半路）。
        String ticking = between(body, "private void advanceQualityMenu()", "private void buildQualityMenu(");
        assertFalse(ticking.contains("Interpolations.interpolate"),
                "展开动画又回到帧耦合指数：没有时长也没有终点，读起来是「先窜一下再慢慢糊住」");
        assertTrue(ticking.contains("qualityMenuAnimation.update(qualityMenuOpen, SPlayerStyle.frameNanos(), SheetClock.speed())"));
        assertTrue(body.contains("QUALITY_OPEN_MS, QUALITY_CLOSE_MS, QUALITY_MAX_FRAME_MS"));
        // 倍率只该有一份，第二份迟早和 HUD 编辑器里那一档对不上。
        assertTrue(ticking.contains("SheetClock.speed()"), "时长没有过「界面切换动画速度」倍率");
        assertFalse(ticking.contains("playerUiSwitchSpeed"),
                "播放条自己写了一份 playerUiSwitchSpeed：该复用 SheetClock.speed()");
        // 反向、同帧与长帧的行为由 ReversibleProgressTest 覆盖。
        String constants = between(body, "QUALITY_OPEN_MS", "QUALITY_MAX_FRAME_MS");
        assertTrue(constants.contains("QUALITY_OPEN_MS = ") && constants.contains("QUALITY_CLOSE_MS = "),
                "进退场时长常量被拆走了");
        assertTrue(openMillis() > closeMillis(), "退场比进场还磨蹭：关闭应当比打开果断");
    }

    @Test
    @DisplayName("揭示仍然跟着上边沿扫，收起途中不再吃点击")
    void revealStillTracksTheSweepingEdge() throws IOException {
        String body = read(CONTROLS);
        assertTrue(body.contains("qualityMenuBackground.getRelativeY()"),
                "选项不再等背景的上边沿扫过才显形：展开途中会有行浮在面板之外");
        assertTrue(body.contains("qualityMenuOpen && reveal > .35"),
                "收起动画期间还在收点击：已经看不清的一行能被误点中");
    }

    @Test
    @DisplayName("响度均衡归入独立专栏，音质菜单只管理音质")
    void loudnessNormalizationLivesInTheEffectsWorkbench() throws IOException {
        String controls = read(CONTROLS);
        String workbench = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "screens", "ncm", "effects", "EffectsWorkbench.java")));
        String config = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "screens", "ncm", "NCMPlayerConfig.java")));
        assertFalse(controls.contains("响度均衡"),
                "响度均衡入口应从播放条音质菜单完全移出");
        assertFalse(controls.contains("setTrackLoudnessNormalizationEnabled"),
                "响度均衡不应再放在音质菜单中");
        assertTrue(workbench.contains("LOUDNESS(\"响度均衡\""),
                "音效工作台应提供独立的响度均衡专栏");
        assertTrue(workbench.contains("NCMPlayerConfig.setTrackLoudnessNormalizationEnabled(next)"),
                "工作台总开关必须更新播放器响度设置");
        assertTrue(config.contains("trackLoudnessNormalizationEnabled"),
                "响度设置必须继续持久化");
    }

    private static double openMillis() throws IOException {
        return constant(read(CONTROLS), "QUALITY_OPEN_MS");
    }

    private static double closeMillis() throws IOException {
        return constant(read(CONTROLS), "QUALITY_CLOSE_MS");
    }

    private static double constant(final String source, final String name) {
        int at = source.indexOf(name + " = ");
        assertTrue(at >= 0, "找不到常量 " + name);
        int end = source.indexOf(';', at);
        return Double.parseDouble(source.substring(at + name.length() + 3, end).trim());
    }

    private static int count(final String source, final String needle) {
        int total = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + needle.length())) {
            total++;
        }
        return total;
    }

    /** 折行只影响排版不影响语义：把空白压成单个空格再比，免得改个换行就把测试钉红。 */
    private static String flat(final String source) {
        return source.replaceAll("\\s+", " ");
    }

    /** 截到下一个标记之前：只钉某一段回调里的写法，免得被同文件别处的合法用法干扰。 */
    private static String between(final String source, final String from, final String until) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "找不到起点 " + from);
        int end = source.indexOf(until, start);
        assertTrue(end > start, "找不到终点 " + until);
        return source.substring(start, end);
    }

    /**
     * 读源码并<b>剥掉注释</b>。
     *
     * <p>这些断言钉的是「不许出现某种写法」，而实现自己的 javadoc 里正好写着
     * {@code Interpolations.interpolate} —— 那是解释为什么不用它。不剥注释就会自己把自己钉红。</p>
     */
    private static String read(final Path path) throws IOException {
        String source = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//[^\n]*", "");
    }
}

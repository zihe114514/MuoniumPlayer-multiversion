package com.muoniumplayer.core.screens.ncm;

import static com.muoniumplayer.testsupport.PlayerLayerWiring.assertLayer;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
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
 * SPlayer 全局设置弹层的静态守卫。
 *
 * <p>它必须是<b>主界面里的一层</b>，不是独立 Screen：和字体选择器一样挂在 {@code NCMScreen} 上，
 * 共用 {@link SPlayerStyle} 的语义色与尺寸口径，条目全部来自 {@code HudSettingsModel}。</p>
 */
class SPlayerSettingsSheetStaticTest {

    private static final Path JAVA = ProjectPaths.sharedJava();

    @Test
    @DisplayName("弹层是主界面的一层：由 NCMScreen 持有并分发绘制、点击、按键、滚轮")
    void sheetIsHostedInsideThePlayerScreen() throws IOException {
        String screen = read("com", "muoniumplayer", "core", "screens", "ncm", "NCMScreen.java");
        String sheet = read("com", "muoniumplayer", "core", "screens", "ncm", "SPlayerSettingsSheet.java");

        assertTrue(screen.contains("public SPlayerSettingsSheet settingsSheet"));
        assertLayer("SETTINGS", "settingsSheet", "SPlayerSettingsSheet", "TEXT", "handleEscape",
                ".release(SPlayerSettingsSheet::dispose)", ".onHostClose(SPlayerSettingsSheet::flush)");
        assertTrue(screen.contains("return layers.owner() != null;"), "底层滚轮及拖动必须查询统一输入拥有者");
        assertTrue(screen.contains("public void openSettings()"));

        // 不走独立 Screen：弹层继承 NcmSheet，和其它二级浮层同一条生命周期。
        assertTrue(sheet.contains("public final class SPlayerSettingsSheet extends NcmSheet"));
        assertFalse(sheet.contains("displayScreen"), "设置层不能把自己挂成独立 Screen");
    }

    @Test
    @DisplayName("条目来自 HudSettingsModel，弹层不另存一份设置")
    void entriesComeFromTheSharedSettingsModel() throws IOException {
        String sheet = read("com", "muoniumplayer", "core", "screens", "ncm", "SPlayerSettingsSheet.java");
        assertTrue(sheet.contains("HudSettingsModel.categories()"));
        assertTrue(sheet.contains("entry.getLabel()"));
        assertTrue(sheet.contains("entry.description"));
        assertTrue(sheet.contains("entry.getChoices()"));
        assertTrue(sheet.contains("HudSettingsModel.formatValue(setting, setting.getValue())"));
        // 五种条目类型各有一个控件。
        for (String control : new String[] {"ToggleControl", "SliderControl", "ChoiceControl",
                "ColorControl", "ButtonControl"}) {
            assertTrue(sheet.contains("class " + control), "缺少控件：" + control);
        }
    }

    @Test
    @DisplayName("顶栏设置菜单第一项打开全局设置，并与原有快捷项分隔")
    void headerMenuOpensTheSheet() throws IOException {
        String navigation = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "SidebarHeader.java");
        assertTrue(navigation.contains("new HeaderMenu(this.settingsButton)"));
        navigation = read("com", "muoniumplayer", "core", "screens", "ncm", "panels", "HeaderMenu.java");
        int open = navigation.indexOf("NCMScreen.getInstance().openSettings()");
        assertTrue(open > 0, "顶栏设置菜单里没有全局设置入口");
        int build = navigation.indexOf("private void buildMenu()");
        assertTrue(build > 0 && build < open, "入口必须在 buildMenu 里");
        // 紧跟其后的那一项带分隔线（separatorBefore = true）。
        // 窗口要盖住下一项（「切换主题」）整条 lambda，它比其余几项长。
        String after = navigation.substring(open, Math.min(navigation.length(), open + 1400));
        // 两个右括号：MenuEntry 构造的 + menuEntries.add 的。
        assertTrue(after.contains("}, true));"), "全局设置下面应有一条分隔线隔开快捷项");
    }

    @Test
    @DisplayName("弹层引用的 lucide 图标都在图标表里")
    void referencedIconsExist() throws IOException {
        String icons = read("com", "muoniumplayer", "core", "rendering", "SPlayerIcons.java");
        for (String constant : new String[] {"COG", "KEYBOARD", "MONITOR", "IMAGE", "TYPE",
                "DATABASE", "PARTY_POPPER", "GAMEPAD", "LAYOUT_GRID"}) {
            assertTrue(icons.contains("public static final String " + constant + " = \""),
                    "SPlayerIcons 缺少常量：" + constant);
        }
        for (String name : new String[] {SPlayerIcons.COG, SPlayerIcons.KEYBOARD, SPlayerIcons.MONITOR,
                SPlayerIcons.IMAGE, SPlayerIcons.TYPE, SPlayerIcons.DATABASE, SPlayerIcons.PARTY_POPPER,
                SPlayerIcons.GAMEPAD, SPlayerIcons.LAYOUT_GRID, SPlayerIcons.STAR, SPlayerIcons.CAPTIONS,
                SPlayerIcons.AUDIO_LINES, SPlayerIcons.SPARKLES, SPlayerIcons.PLAY, SPlayerIcons.PALETTE,
                SPlayerIcons.ALBUM, SPlayerIcons.LIBRARY, SPlayerIcons.GLOBE, SPlayerIcons.CHECK,
                SPlayerIcons.CHEVRON_DOWN, SPlayerIcons.SEARCH, SPlayerIcons.CLOSE}) {
            assertTrue(SPlayerIcons.has(name), "图标表里没有：" + name);
        }
    }

    @Test
    void rowPaddingScalesWithBothLabelAndControl() {
        for (double unit : new double[]{.21, .45, .6, 1}) {
            double pad = SettingsMetrics.ROW_PAD_Y * unit;
            assertEquals(74 * unit, SPlayerSettingsGeometry.rowHeight(46 * unit, 24 * unit, pad), 1e-6);
            assertEquals(62 * unit, SPlayerSettingsGeometry.rowHeight(24 * unit, 34 * unit, pad), 1e-6);
        }
    }

    @Test
    @DisplayName("说明文字换行不带省略号，且每行不超宽")
    void descriptionWrapsWithoutEllipsis() throws Exception {
        CFontRenderer font = com.muoniumplayer.core.management.FontManager.pf16;
        // 这个断言要真实字体度量：没有字体渲染器时明确跳过，不假装通过。
        org.junit.jupiter.api.Assumptions.assumeTrue(font != null, "单测环境没有字体渲染器");
        String text = "按所处环境给音乐加混响，关掉后输出直通，不付任何数字信号处理成本，雨天与洞穴各自不同。";
        List<String> lines = SPlayerSettingsSheet.wrap(font, text, 120.0);
        assertTrue(lines.size() >= 2, "这段说明应当折成多行：" + lines);
        StringBuilder joined = new StringBuilder();
        for (String line : lines) {
            assertFalse(line.contains("...") || line.contains("…"), "换行结果带了省略号：" + line);
            assertTrue(font.getStringWidthD(line) <= 120.0 + .01, "超宽：" + line);
            joined.append(line);
        }
        assertEquals(text.replace(" ", ""), joined.toString().replace(" ", ""), "换行不能丢字");
    }

    @Test
    @DisplayName("滑块数值框能真的输入：焦点由滑块管，ESC 回滚，点到别处和关闭时提交")
    void sliderValueFieldKeepsFocusWhileEditing() throws IOException {
        String sheet = read("com", "muoniumplayer", "core", "screens", "ncm", "SPlayerSettingsSheet.java");
        // 输入框自己的「点到框外就失焦」会误判：它是在被点中的那一帧才显示出来的，位置还没写进去，
        // 那一帧量出来的悬停是假的，于是刚聚焦就失焦，数值框点进去什么都打不了。
        assertTrue(sheet.contains("field.getTextField().setCanLoseFocus(false)"),
                "数值框必须关掉 TextField 自己的失焦逻辑，焦点交给滑块控件管");
        // 旧的失焦判定「编辑中 && 没焦点 就提交」必须删掉：它和上一条配合，正是点进去立刻退出的原因。
        assertFalse(sheet.contains("editing && !field.isFocused()"),
                "不能再靠「编辑中却失去焦点」来提交，那会让数值框刚点进去就退出编辑");
        // 三条出口：ESC 回滚、点到别处提交、整层关闭时提交。
        // handleEscape 里先认「正在输入数值」再谈关掉整层：否则输到一半按 ESC 会把设置整个关掉。
        int escape = sheet.indexOf("public void handleEscape()");
        int cancel = sheet.indexOf("editingSlider.cancelEdit();", escape);
        int dispose = sheet.indexOf("dispose();", escape);
        assertTrue(escape >= 0 && cancel > escape && dispose > cancel,
                "handleEscape 里 ESC 应先回滚正在输入的数值，再考虑关闭整层");
        int flush = sheet.indexOf("public void flush()");
        assertTrue(sheet.indexOf("editingSlider.commitEdit();", flush) > flush, "关闭整层时应提交正在输入的数值");
        int click = sheet.indexOf("public void onMouseClickReceived(");
        assertTrue(sheet.indexOf("editingSlider.commitEdit();", click) > click, "点到别处时应提交正在输入的数值");
        // 数值框里的字始终由同一个控件画：以前非编辑态另画一份，一进编辑数字会左右跳。
        assertFalse(sheet.contains("field.setHidden(!editing)"), "数值框在非编辑态也要显示（显示带后缀的值）");
    }

    @Test
    @DisplayName("搜索结果把标签和说明里的命中都点亮，说明命中靠后时从命中处开始显示")
    void searchHighlightsLabelAndDescription() throws IOException {
        String sheet = read("com", "muoniumplayer", "core", "screens", "ncm", "SPlayerSettingsSheet.java");
        assertTrue(sheet.contains("SettingsSearch.Document.withPinyin("),
                "搜索文档要用带拼音的构造：标签和说明都能按拼音搜到并点亮");
        assertTrue(sheet.contains("hit.highlightsDescription()"), "说明里的命中要判断并点亮");
        assertTrue(sheet.contains("hit.descriptionSegments("), "说明的高亮区间来自命中信息");
        assertTrue(sheet.contains("hit.firstDescriptionHit()"), "命中在说明后半段时要从命中处开始显示");
    }

    private static String read(String... parts) throws IOException {
        Path relative = Paths.get(parts[0]);
        for (int index = 1; index < parts.length; index++) relative = relative.resolve(parts[index]);
        return Files.readString(JAVA.resolve(relative), StandardCharsets.UTF_8);
    }
}

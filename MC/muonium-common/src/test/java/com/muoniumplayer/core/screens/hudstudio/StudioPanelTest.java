package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Entry;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Kind;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.hudstudio.StudioEdit.KeyResult;
import com.muoniumplayer.core.screens.hudstudio.StudioPanel.Layout;
import com.muoniumplayer.core.screens.hudstudio.StudioPanel.Row;
import com.muoniumplayer.core.settings.HudConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.awt.Color;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设置栏的布局与交互：选中哪个组件就摆哪一页的设置项，与设置页同源、同一条置灰口径；
 * 滑条 / 开关 / 下拉 / 取色器 / 数值框的改动都真的写到条目上。
 *
 * <p>不起字体：布局用的字宽换成「一个字符算一个字号」的估算，几何关系与真实字体下一致。</p>
 */
class StudioPanelTest {

    /** 比任何一页的内容都高：所有行都在视野里。 */
    private static final Rect BODY = new Rect(0, 0, 372, 4000);

    @BeforeEach
    void estimateText() {
        StudioSkin.unit(1);
        StudioPanel.metrics((text, size, bold) -> text.length() * size);
    }

    @AfterEach
    void restoreText() {
        StudioPanel.metrics(null);
    }

    /** 这一页里第一个可操作的、指定类型的条目所在行。 */
    private static Row firstRow(Layout layout, Kind kind) {
        for (Row row : layout.rows) {
            if (row.entry != null && row.entry.kind == kind && row.interactive) return row;
        }
        return null;
    }

    /** 这一页里第一个可操作的、至少有两档的下拉所在行。 */
    private static Row choiceRow(Layout layout) {
        for (Row row : layout.rows) {
            if (row.entry != null && row.entry.kind == Kind.CHOICE && row.interactive
                    && row.entry.getChoices().length >= 2) return row;
        }
        return null;
    }

    private static double mid(double at, double size) {
        return at + size * .5;
    }

    // ──────────────────────────── 布局 ────────────────────────────

    @Test
    void everyComponentMapsToItsPageOfSettings() {
        StudioPanel panel = new StudioPanel();
        // 每块组件都要有内容可调 —— 空的设置栏会让人以为这里坏了。
        for (HudItem item : HudItem.values()) {
            Layout layout = panel.layout(item, BODY);
            assertTrue(layout.rows.size() >= 5, item + " 的设置项只有 " + layout.rows.size() + " 条，太少了");
            assertTrue(layout.contentHeight > 0, item + " 没有内容高");
        }
    }

    @Test
    void colourRowsAreOfferedButTheThemeGridStaysInTheSettingsPage() {
        StudioPanel panel = new StudioPanel();
        int colours = 0;
        for (HudItem item : HudItem.values()) {
            for (Row row : panel.layout(item, BODY).rows) {
                if (row.entry == null) continue;   // 分节标题
                // 取色器在工作室里有位置了：颜色项要摆出来，控件占满整列。
                if (row.entry.kind == Kind.COLOR) {
                    colours++;
                    assertEquals(StudioSkin.CONTROL_WIDTH, row.control.width, 1e-9, "色块控件应当占满控件列");
                }
                assertFalse(row.entry.kind == HudSettingsModel.Kind.THEME_GRID,
                        "主题色卡网格是跨整行的预设墙，留在设置页");
                assertTrue(row.entry.isVisible(), "不可见的条目不该摆出来：" + row.entry.getLabel());
            }
        }
        assertTrue(colours >= 5, "工作室里应当看得到颜色项，实际 " + colours + " 条");
    }

    @Test
    void lockedEntriesAreShownButNotEditable() {
        StudioPanel panel = new StudioPanel();
        // 把灵动岛总开关关掉：它下面那一批参数应当全部置灰、仍留在列表里，只是不接点击。
        // 这同时证明了工作室复用的是设置模型那套依赖规则，而不是另写一份。
        boolean island = HudConfig.dynamicIslandEnabled;
        try {
            HudConfig.dynamicIslandEnabled = false;
            Layout layout = panel.layout(HudItem.ISLAND, BODY);
            int locked = 0;
            for (Row row : layout.rows) {
                if (row.entry == null) continue;   // 分节标题
                if (!row.entry.isLocked()) {
                    assertTrue(row.interactive, "没被锁死的条目应当可编辑：" + row.entry.getLabel());
                    continue;
                }
                locked++;
                assertFalse(row.interactive, "锁死的条目不该接点击：" + row.entry.getLabel());
            }
            assertTrue(locked > 5, "总开关关掉后灵动岛页应当有一批置灰项，实际 " + locked + " 条");
        } finally {
            HudConfig.dynamicIslandEnabled = island;
        }
    }

    @Test
    void rowsNeverOverlapAndSitInsideThePanel() {
        StudioPanel panel = new StudioPanel();
        Layout layout = panel.layout(HudItem.INFO, new Rect(100, 50, 372, 4000));
        Row previous = null;
        for (Row row : layout.rows) {
            assertTrue(row.box.x >= 100, "行跑出了设置栏左沿");
            assertTrue(row.box.right() <= 472 + .001, "行跑出了设置栏右沿");
            if (row.entry == null) continue;   // 分节标题
            assertTrue(row.control.right() <= row.box.right() + .001, "控件跑出了行");
            assertTrue(row.control.x >= row.label.right(), "控件压到了标签");
            if (row.track != null) {
                // 滑条：轨道在左、数值框在右，互不相交且都在控件列里。
                assertTrue(row.track.right() <= row.field.x, "数值框压到了轨道");
                assertTrue(row.field.right() <= row.control.right() + .001, "数值框跑出了控件列");
                assertEquals(72, row.field.width, 1e-9, "数值框宽 72");
            }
            if (previous != null) {
                assertTrue(row.box.y >= previous.box.bottom(), "上下两行重叠了");
            }
            previous = row;
        }
    }

    @Test
    void wheelScrollsButNeverPastTheContent() {
        StudioPanel panel = new StudioPanel();
        Rect viewport = new Rect(0, 0, 372, 200);
        Layout layout = panel.layout(HudItem.LYRICS, viewport);
        assertTrue(layout.contentHeight > 200, "这一页应当比视口高，才谈得上滚动");
        // 滚轮往上：本该回到顶上；已经在顶时下一帧的 layout 会把偏移夹回 0。
        panel.scrollBy(1);
        assertEquals(0, panel.layout(HudItem.LYRICS, viewport).scroll, 0.0, "已经在顶上，再往上滚不该出现负偏移");
        panel.scrollBy(-100); // 滚轮往下：滚过头，夹到内容尽头
        Layout scrolled = panel.layout(HudItem.LYRICS, viewport);
        assertTrue(scrolled.scroll > 0, "往下滚之后应当不在顶上");
        assertEquals(Math.max(0, scrolled.contentHeight - 200), scrolled.scroll, .5,
                "滚到底应当刚好停在「内容高 - 视口高」");
        panel.scrollBy(-30);
        assertEquals(scrolled.scroll, panel.layout(HudItem.LYRICS, viewport).scroll, .5, "到底之后再滚应当停住");
    }

    // ──────────────────────────── 交互 ────────────────────────────

    @Test
    void draggingASliderWritesThroughToTheModel() {
        Layout layout = new StudioPanel().layout(HudItem.LYRICS, BODY);
        StudioEdit edit = new StudioEdit();
        Row slider = firstRow(layout, Kind.SLIDER);
        assertNotNull(slider, "歌词页应当有可调的滑条");
        Entry entry = slider.entry;
        float before = entry.setting.getValue();
        try {
            double x = mid(slider.track.x, slider.track.width), y = mid(slider.track.y, slider.track.height);
            assertFalse(edit.step(layout, true, x, y), "拖动途中只改内存，不落盘");
            assertTrue(edit.dragging());
            float expected = (entry.setting.getMin() + entry.setting.getMax()) * .5f;
            assertEquals(expected, entry.setting.getValue(), Math.abs(expected - before) / 2 + 1e-3f,
                    "拖到轨道中点应当接近区间中值");
            assertTrue(edit.step(layout, false, x, y), "松手要落盘");
            assertFalse(edit.dragging());
        } finally {
            entry.setting.setValue(before);
        }
    }

    @Test
    void rawWheelTracksOneNotchReversesAndStopsOnPress() {
        StudioPanel panel = new StudioPanel();
        Layout page = panel.layout(HudItem.LYRICS, new Rect(0, 0, 372, 200));
        panel.advanceWheel(page, -120, 16, false);
        double first = panel.scroll();
        assertTrue(first > 0 && first < StudioSkin.u(48));
        panel.advanceWheel(page, 120, 16, false);
        assertTrue(panel.scroll() < first);
        panel.resetScroll();
        panel.advanceWheel(page, -120, 16, false);
        for (int i = 0; i < 40; i++) panel.advanceWheel(page, 0, 16, false);
        assertEquals(StudioSkin.u(48), panel.scroll(), .01);
        panel.advanceWheel(page, -120, 16, true);
        panel.advanceWheel(page, 0, 16, false);
        assertEquals(StudioSkin.u(48), panel.scroll(), .01);
    }

    @Test
    void aTapOnAToggleFlipsItOnce() {
        Layout layout = new StudioPanel().layout(HudItem.SPECTRUM, BODY);
        StudioEdit edit = new StudioEdit();
        Row toggle = firstRow(layout, Kind.TOGGLE);
        assertNotNull(toggle, "频谱页应当有开关");
        Entry entry = toggle.entry;
        boolean before = entry.isOn();
        try {
            double x = mid(toggle.control.x, toggle.control.width), y = mid(toggle.control.y, toggle.control.height);
            assertTrue(edit.step(layout, true, x, y), "开关是瞬时动作：按下的那一帧就写值并落盘");
            assertFalse(edit.step(layout, false, x, y), "松手不该再触发一次");
            assertEquals(!before, entry.isOn(), "点一下应当只翻一次");
            double labelX = mid(toggle.label.x, toggle.label.width);
            assertTrue(edit.step(layout, true, labelX, y));
            assertFalse(edit.step(layout, false, labelX, y));
            assertEquals(before, entry.isOn(), "点开关标题也应只翻一次");
        } finally {
            if (entry.isOn() != before) entry.activate();
        }
    }

    @Test
    void aChoiceOpensARealMenuAndSelectsTheClickedOption() {
        Layout layout = new StudioPanel().layout(HudItem.LYRICS, BODY);
        StudioEdit edit = new StudioEdit();
        Row row = choiceRow(layout);
        assertNotNull(row, "歌词页应当有带可选档位的下拉");
        Entry entry = row.entry;
        String before = entry.getValueText();
        String target = null;
        for (String option : entry.getChoices()) {
            if (!option.equals(before)) {
                target = option;
                break;
            }
        }
        assertNotNull(target, "这一项至少要有两个不同的档位才谈得上选");
        try {
            // 点触发器：打开菜单，不改值。
            double x = mid(row.control.x, row.control.width), y = mid(row.control.y, row.control.height);
            assertFalse(edit.step(layout, true, x, y));
            assertFalse(edit.step(layout, false, x, y));
            assertSame(entry, edit.openChoice());
            assertEquals(before, entry.getValueText());
            // 点在某一档上：值变成那一档（不是「循环到下一档」）。
            String[] options = entry.getChoices();
            int index = -1;
            for (int i = 0; i < options.length; i++) if (options[i].equals(target)) index = i;
            var menu = StudioPopup.menu(options.length, row.control, layout.body);
            assertTrue(edit.step(layout, true, mid(menu.itemX(), menu.itemWidth()),
                    mid(menu.itemY(index), menu.rowHeight())), "选档要落盘");
            assertEquals(target, entry.getValueText());
            assertNull(edit.openChoice(), "选完菜单要关");
        } finally {
            entry.setChoice(before);
        }
    }

    @Test
    void clickingOutsideAnOpenMenuClosesItWithoutChangingTheValue() {
        Layout layout = new StudioPanel().layout(HudItem.LYRICS, BODY);
        StudioEdit edit = new StudioEdit();
        Row row = choiceRow(layout);
        assertNotNull(row);
        String before = row.entry.getValueText();
        edit.step(layout, true, mid(row.control.x, row.control.width), mid(row.control.y, row.control.height));
        edit.step(layout, false, row.control.x, row.control.y);
        assertNotNull(edit.openChoice());
        // 点在很远的地方（舞台那侧）：菜单关掉，值不动，这一按被吃掉。
        assertFalse(edit.step(layout, true, -5000, -5000));
        edit.step(layout, false, -5000, -5000);
        assertNull(edit.openChoice());
        assertEquals(before, row.entry.getValueText());
    }

    @Test
    void escapeClosesTheTopmostOverlayFirst() {
        Layout layout = new StudioPanel().layout(HudItem.LYRICS, BODY);
        StudioEdit edit = new StudioEdit();
        Row row = choiceRow(layout);
        assertNotNull(row);
        assertFalse(edit.hasOverlay());
        // 没有浮层时 ESC 不归设置栏：界面层据此走「先退选择、再退出工作室」。
        assertFalse(edit.key(Keyboard.KEY_ESCAPE, '\0', false, "").consumed());
        edit.step(layout, true, mid(row.control.x, row.control.width), mid(row.control.y, row.control.height));
        edit.step(layout, false, row.control.x, row.control.y);
        assertTrue(edit.hasOverlay());
        KeyResult result = edit.key(Keyboard.KEY_ESCAPE, '\0', false, "");
        assertTrue(result.consumed(), "浮层开着时 ESC 归浮层，不能漏成「退出工作室」");
        assertNull(edit.openChoice());
        assertFalse(edit.hasOverlay());
    }

    @Test
    void theColourPickerDragWritesThePickedColourBack() {
        // 3D 歌词页的颜色项直写 HudConfig，不依赖歌词控件 —— 单测里也写得进去。
        Layout layout = new StudioPanel().layout(HudItem.WORLD_LYRICS, BODY);
        StudioEdit edit = new StudioEdit();
        Row row = firstRow(layout, Kind.COLOR);
        assertNotNull(row, "3D 歌词页应当有颜色项");
        Entry entry = row.entry;
        int before = entry.getColor().getRGB() & 0xFFFFFF;
        // setColor 对「文字颜色」会顺手置「改过色」的旗标，还原时一并还原，不留给后面的用例。
        boolean customBefore = HudConfig.worldLyricsColorCustom;
        try {
            edit.step(layout, true, mid(row.control.x, row.control.width), mid(row.control.y, row.control.height));
            edit.step(layout, false, row.control.x, row.control.y);
            assertSame(entry, edit.openColor());
            // 拖到 SV 面板的左上角那一点：饱和度 0、明度 1 —— 一定是白色。
            StudioPopup.ColorPicker picker = StudioPopup.picker(entry, row.control, layout.body);
            double x = picker.sv.x, y = picker.sv.y;
            edit.step(layout, true, x, y);
            assertEquals(0xFFFFFF, edit.color().rgb(), "左上角是纯白");
            assertEquals(0xFFFFFF, entry.getColor().getRGB() & 0xFFFFFF, "拖色板要把颜色写回条目");
            assertTrue(edit.step(layout, false, x, y), "松手要落盘");
            assertFalse(edit.dragging());
        } finally {
            entry.setColor(new Color(before));
            HudConfig.worldLyricsColorCustom = customBefore;
        }
    }

    @Test
    void typingANumberIntoTheFieldCommitsIt() {
        Layout layout = new StudioPanel().layout(HudItem.LYRICS, BODY);
        StudioEdit edit = new StudioEdit();
        Row slider = firstRow(layout, Kind.SLIDER);
        assertNotNull(slider);
        Entry entry = slider.entry;
        float before = entry.setting.getValue();
        try {
            // 点数值框：进入编辑。
            edit.step(layout, true, slider.field.x + 5, mid(slider.field.y, slider.field.height));
            edit.step(layout, false, slider.field.x + 5, mid(slider.field.y, slider.field.height));
            assertNotNull(edit.field(), "点数值框应当进入编辑");
            // 聚焦即全选：敲一串数字替换掉旧值。
            String digits = Integer.toString(Math.round(entry.setting.getMin()));
            for (int i = 0; i < digits.length(); i++) {
                assertTrue(edit.key(0, digits.charAt(i), false, "").consumed());
            }
            assertEquals(digits, edit.field().draft(), "打出来的草稿");
            // 非法字符进不来。
            edit.key(0, 'x', false, "");
            assertEquals(digits, edit.field().draft(), "数值框不该收字母");
            assertTrue(edit.key(Keyboard.KEY_RETURN, '\0', false, "").consumed());
            assertNull(edit.field(), "回车后输入框要关");
            assertEquals(Float.parseFloat(digits), entry.setting.getValue(), 1e-3f, "输入的数应当写进滑条");
        } finally {
            entry.setting.setValue(before);
        }
    }

    @Test
    void aFieldThatCannotBeParsedLeavesTheValueAlone() {
        Layout layout = new StudioPanel().layout(HudItem.LYRICS, BODY);
        StudioEdit edit = new StudioEdit();
        Row slider = firstRow(layout, Kind.SLIDER);
        assertNotNull(slider);
        Entry entry = slider.entry;
        float before = entry.setting.getValue();
        edit.step(layout, true, slider.field.x + 5, mid(slider.field.y, slider.field.height));
        edit.step(layout, false, slider.field.x + 5, mid(slider.field.y, slider.field.height));
        // 全选状态下删光再只留一个小数点：解析不了。
        edit.key(Keyboard.KEY_BACK, '\0', false, "");
        edit.key(0, '.', false, "");
        assertFalse(edit.key(Keyboard.KEY_RETURN, '\0', false, "").save(), "解析不了不落盘");
        assertEquals(before, entry.setting.getValue(), "解析不了的输入保持原值");
    }

    @Test
    void dragRailAndWidthChangesKeepTheRowsInsideTheViewport() {
        StudioPanel panel = new StudioPanel();
        var layout = panel.layout(HudItem.LYRICS, new Rect(25, 50, 344, 230));
        var rail = new StudioScroll();
        assertTrue(rail.hit(layout, layout.body.right() + 6, 58));
        rail.start(panel, layout, 58);
        rail.move(panel, layout, 999);
        assertEquals(layout.contentHeight - layout.body.height, panel.scroll(), .001);
        rail.move(panel, layout, -200);
        assertEquals(0, panel.scroll(), .001);
        var narrow = panel.layout(HudItem.LYRICS, new Rect(25, 50, 316, 230));
        assertTrue(narrow.contentHeight >= layout.contentHeight);
        var wide = panel.layout(HudItem.LYRICS, layout.body);
        assertEquals(layout.contentHeight, wide.contentHeight, .001);
        assertFalse(rail.hit(wide, wide.body.x + 15, wide.body.y + 50));
    }

    @Test
    void englishNamesRemainIntactWhenTheyFit() {
        var lines = StudioText.wrap("经典用描边文字，Blossom 用毛玻璃卡片", 10, String::length);
        assertTrue(lines.stream().anyMatch(line -> line.contains("Blossom")));
        assertFalse(lines.stream().anyMatch(line -> line.startsWith("，")));
    }

    @Test
    void toolbarAndSettingsShareVisibilityEvenWithoutLoadedWidgets() {
        for (HudItem item : new HudItem[]{HudItem.INFO, HudItem.LYRICS}) {
            var row = firstRow(new StudioPanel().layout(item, BODY), Kind.TOGGLE);
            assertNotNull(row);
            boolean initial = item.visible();
            try {
                item.setVisible(!initial);
                assertEquals(!initial, row.entry.isOn());
                item.setVisible(initial);
                assertEquals(initial, row.entry.isOn());
            } finally {
                item.setVisible(initial);
            }
        }
    }

    @Test
    void compactPopupsBorrowSpaceAboveTheInspectorAndKeepEveryTargetReachable() {
        var body = new Rect(150, 170, 344, 92);
        var anchor = new Rect(306, 204, 176, 34);
        var menu = StudioPopup.menu(6, anchor, body);
        assertTrue(menu.y() >= 0 && menu.y() + menu.height() <= body.bottom());
        for (int i = 0; i < 6; i++)
            assertEquals(i, menu.itemAt(menu.itemX() + 2, menu.itemY(i) + menu.rowHeight() / 2));
        var picker = StudioPopup.picker(null, anchor, body);
        assertTrue(picker.box.y >= 0);
        assertTrue(picker.hex.bottom() <= body.bottom());
        assertTrue(picker.box.contains(picker.hex.x + 2, picker.hex.y + 2));
    }
}

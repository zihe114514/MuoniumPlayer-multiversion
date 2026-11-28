package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.settings.HudConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置栏的内容：选中哪个组件就摆哪一页的设置项，且与设置页同源、同一条置灰口径。
 */
class StudioPanelTest {

    @Test
    void everyComponentMapsToItsPageOfSettings() {
        StudioPanel panel = new StudioPanel();
        // 每块组件都要有内容可调 —— 空的设置栏会让人以为这里坏了。
        for (HudItem item : HudItem.values()) {
            StudioPanel.Layout layout = panel.layout(item, 0, 0, 320, 600, 1.0);
            assertTrue(layout.rows.size() >= 5, item + " 的设置项只有 " + layout.rows.size() + " 条，太少了");
            assertTrue(layout.contentHeight > 0, item + " 没有内容高");
        }
    }

    @Test
    void colourAndThemeGridRowsStayInTheSettingsPage() {
        StudioPanel panel = new StudioPanel();
        StudioPanel.Layout layout = panel.layout(HudItem.LYRICS, 0, 0, 320, 2000, 1.0);
        for (StudioPanel.Row row : layout.rows) {
            assertFalse(row.entry.kind == HudSettingsModel.Kind.COLOR,
                    "取色器要带 HSV 面板，留在设置页：" + row.entry.getLabel());
            assertFalse(row.entry.kind == HudSettingsModel.Kind.THEME_GRID,
                    "主题色卡网格留在设置页");
            assertTrue(row.entry.isVisible(), "不可见的条目不该摆出来：" + row.entry.getLabel());
        }
    }

    @Test
    void lockedEntriesAreShownButNotEditable() {
        StudioPanel panel = new StudioPanel();
        // 把灵动岛总开关关掉：它下面那一批参数应当全部置灰、仍留在列表里，只是不接点击。
        // 这同时证明了工作室复用的是设置模型那套依赖规则，而不是另写一份。
        boolean island = HudConfig.dynamicIslandEnabled;
        try {
            HudConfig.dynamicIslandEnabled = false;
            StudioPanel.Layout layout = panel.layout(HudItem.ISLAND, 0, 0, 320, 4000, 1.0);
            int locked = 0;
            for (StudioPanel.Row row : layout.rows) {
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
        StudioPanel.Layout layout = panel.layout(HudItem.INFO, 100, 50, 320, 2000, 1.0);
        StudioPanel.Row previous = null;
        for (StudioPanel.Row row : layout.rows) {
            assertTrue(row.box.x >= 100, "行跑出了设置栏左沿");
            assertTrue(row.box.right() <= 420 + .001, "行跑出了设置栏右沿");
            assertTrue(row.control.right() <= row.box.right() + .001, "控件跑出了行");
            assertTrue(row.control.x >= row.label.right(), "控件压到了标签");
            if (previous != null) {
                assertTrue(row.box.y >= previous.box.bottom(), "上下两行重叠了");
            }
            previous = row;
        }
    }

    @Test
    void draggingASliderWritesThroughToTheModel() {
        StudioPanel panel = new StudioPanel();
        StudioPanel.Layout layout = panel.layout(HudItem.LYRICS, 0, 0, 320, 4000, 1.0);
        StudioPanel.Row slider = null;
        for (StudioPanel.Row row : layout.rows) {
            if (row.entry.kind == HudSettingsModel.Kind.SLIDER && row.interactive) {
                slider = row;
                break;
            }
        }
        assertNotNull(slider, "歌词页应当有可调的滑条");
        float before = slider.entry.setting.getValue();
        // 按在轨道中点：值应当落在区间正中附近。
        double mid = slider.control.x + slider.control.width * .5;
        assertTrue(panel.press(layout, mid, slider.control.y + slider.control.height * .5, 1.0));
        assertTrue(panel.isDraggingSlider());
        assertTrue(panel.release(layout, mid, slider.control.y + slider.control.height * .5, 1.0),
                "松手应当报告「有改动，要落盘」");
        assertFalse(panel.isDraggingSlider());
        float after = slider.entry.setting.getValue();
        float expected = (slider.entry.setting.getMin() + slider.entry.setting.getMax()) * .5f;
        assertEquals(expected, after, .01f, "拖到轨道中点应当接近区间中值");
        // 原值与此无关：只要中点不等于原值，就说明真的写进去了。
        assertTrue(Math.abs(after - before) > 1e-6 || Math.abs(expected - before) <= 1e-6);
    }

    @Test
    void aTapOnAToggleFlipsItOnce() {
        StudioPanel panel = new StudioPanel();
        StudioPanel.Layout layout = panel.layout(HudItem.SPECTRUM, 0, 0, 320, 4000, 1.0);
        StudioPanel.Row toggle = null;
        for (StudioPanel.Row row : layout.rows) {
            if (row.entry.kind == HudSettingsModel.Kind.TOGGLE) {
                toggle = row;
                break;
            }
        }
        assertNotNull(toggle);
        boolean before = toggle.entry.isOn();
        double x = toggle.control.x + toggle.control.width * .5;
        double y = toggle.control.y + toggle.control.height * .5;
        assertTrue(panel.press(layout, x, y, 1.0));
        assertTrue(panel.release(layout, x, y, 1.0));
        assertEquals(!before, toggle.entry.isOn(), "点一下应当只翻一次");
    }

    @Test
    void wheelScrollsButNeverPastTheContent() {
        StudioPanel panel = new StudioPanel();
        StudioPanel.Layout layout = panel.layout(HudItem.LYRICS, 0, 0, 320, 200, 1.0);
        assertTrue(layout.contentHeight > 200, "这一页应当比视口高，才谈得上滚动");
        // 滚轮往上：本该回到顶上；已经在顶时下一帧的 layout 会把偏移夹回 0（夹取要知道视口高，
        // 所以放在 layout 里，scrollBy 只负责累加）。
        panel.scrollBy(1, 1.0);
        panel.layout(HudItem.LYRICS, 0, 0, 320, 200, 1.0);
        assertEquals(0, panel.scroll(), 0.0, "已经在顶上，再往上滚不该出现负偏移");
        panel.scrollBy(-100, 1.0); // 滚轮往下：滚过头，夹到内容尽头
        StudioPanel.Layout scrolled = panel.layout(HudItem.LYRICS, 0, 0, 320, 200, 1.0);
        assertTrue(scrolled.scroll > 0, "往下滚之后应当不在顶上");
        assertEquals(Math.max(0, scrolled.contentHeight - 200), scrolled.scroll, .5,
                "滚到底应当刚好停在「内容高 - 视口高」");
        // 再滚一次：已经到底，偏移不该继续长。
        panel.scrollBy(-30, 1.0);
        StudioPanel.Layout again = panel.layout(HudItem.LYRICS, 0, 0, 320, 200, 1.0);
        assertEquals(scrolled.scroll, again.scroll, .5, "到底之后再滚应当停住");
    }
}

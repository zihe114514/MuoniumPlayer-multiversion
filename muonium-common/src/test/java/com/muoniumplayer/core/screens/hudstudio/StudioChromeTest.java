package com.muoniumplayer.core.screens.hudstudio;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作室界面层的布局：顶栏每一格、眼睛开关、按钮、设置栏都落在它该在的地方，且命中矩形与绘制矩形是同一份。
 *
 * <p>这些数字没有一个是「看着差不多就行」：顶栏与设置栏是叠在真实 HUD 上的，位置错了就直接挡住歌词或
 * 点不中。所以用 1024×600、1920×1080 两个窗口把几何按死。</p>
 */
class StudioChromeTest {

    @Test
    void barHoldsEveryComponentInsideItsOwnBounds() {
        StudioChrome chrome = new StudioChrome(320);
        StudioChrome.Frame frame = chrome.layout(1920, 1080, 1.0, 1.0);
        assertEquals(HudItem.values().length, frame.slots.size(), "顶栏应当每个组件一格");
        for (StudioChrome.Slot slot : frame.slots) {
            assertTrue(slot.box.x >= frame.bar.x, slot.item + " 的左沿跑出了顶栏");
            assertTrue(slot.box.right() <= frame.bar.right() + .001, slot.item + " 的右沿跑出了顶栏");
            assertTrue(slot.box.y >= frame.bar.y && slot.box.bottom() <= frame.bar.bottom() + .001,
                    slot.item + " 的上下沿跑出了顶栏");
            assertTrue(slot.eye.x >= slot.box.x && slot.eye.right() <= slot.box.right() + .001,
                    slot.item + " 的眼睛开关应当在格子里");
            assertTrue(slot.label.right() <= slot.eye.x, slot.item + " 的名字不该压到眼睛上");
            assertTrue(slot.label.width > 0 && slot.eye.width > 0);
        }
        assertEquals(2, frame.buttons.size(), "顶栏右侧应有「恢复默认」与「完成」两枚按钮");
        for (StudioChrome.Button button : frame.buttons) {
            assertTrue(button.box.x >= frame.bar.x && button.box.right() <= frame.bar.right() + .001,
                    button.text + " 跑出了顶栏");
        }
        assertTrue(frame.buttons.get(frame.buttons.size() - 1).box.right() <= frame.bar.right(),
                "最后一枚按钮不该压到顶栏右沿");
    }

    @Test
    void barIsCentredAndScalesWithTheWindow() {
        StudioChrome small = new StudioChrome(320);
        StudioChrome.Frame a = small.layout(1024, 600, 1.0, 1.0);
        StudioChrome big = new StudioChrome(320);
        StudioChrome.Frame b = big.layout(2048, 1200, 2.0, 1.0);
        // 等比放大：单位翻倍，整条顶栏的宽也应当翻倍（误差来自字体估宽之外的取整）。
        assertEquals(a.bar.width * 2, b.bar.width, 2.0, "顶栏宽应当随单位等比");
        assertEquals(a.bar.y * 2, b.bar.y, 2.0, "顶栏的顶距应当随单位等比");
        // 居中：左右留白相等。
        assertEquals(a.bar.x, 1024 - a.bar.right(), 0.5, "顶栏应当在屏幕上居中");
        assertEquals(b.bar.x, 2048 - b.bar.right(), 0.5, "顶栏应当在屏幕上居中");
    }

    @Test
    void panelStartsOnTheRightAndCanBeDraggedWithinTheScreen() {
        StudioChrome chrome = new StudioChrome(320);
        StudioChrome.Frame frame = chrome.layout(1920, 1080, 1.0, 1.0);
        assertNotNull(frame.panelBody, "默认应当是展开的");
        assertTrue(frame.panel.right() <= 1920, "设置栏默认不该出屏");
        assertTrue(frame.panel.x > 1920 * .6, "设置栏默认贴在右侧");
        // 拖到左上角外：夹回屏幕内。
        chrome.beginGrip(frame.panel.x + 10, frame.panel.y + 10);
        chrome.dragTo(-500, -500, 1920, 1080, 1.0);
        chrome.endGrip();
        StudioChrome.Frame moved = chrome.layout(1920, 1080, 1.0, 1.0);
        assertTrue(moved.panel.x >= 0 && moved.panel.y >= 0, "拖出屏幕后应当夹回可见区");
        assertTrue(moved.panel.right() <= 1920 && moved.panel.bottom() <= 1080, "拖出屏幕后应当夹回可见区");
    }

    @Test
    void collapsedPanelHasNoBodyAndAToggleThatFlipsIt() {
        StudioChrome chrome = new StudioChrome(320);
        StudioChrome.Frame expanded = chrome.layout(1920, 1080, 1.0, 1.0);
        assertTrue(expanded.panelBody.height > 0);
        assertNotNull(expanded.panelToggle);
        chrome.setPanelCollapsed(true);
        StudioChrome.Frame collapsed = chrome.layout(1920, 1080, 1.0, 1.0);
        assertEquals(0, collapsed.panelBody.height, "折叠后不该留出正文区");
        assertEquals(expanded.panelToggle.width, collapsed.panelToggle.width, .001, "折叠按钮自己还在");
        assertTrue(collapsed.panel.height < expanded.panel.height, "折叠后面板变矮");
    }

    @Test
    void chromeDoesNotSwallowClicksOutsideItsOwnRects() {
        StudioChrome chrome = new StudioChrome(320);
        StudioChrome.Frame frame = chrome.layout(1920, 1080, 1.0, 1.0);
        // 正中偏下（HUD 通常在的地方）不该被界面层挡住。
        assertFalse(frame.overChrome(960, 700), "屏幕中下部是舞台，界面层不该盖在上面");
        assertNull(frame.buttonAt(960, 700));
        assertNull(frame.eyeAt(960, 700));
        // 顶栏正中一定要挡住（那里是组件格）。
        assertTrue(frame.overChrome(frame.bar.x + frame.bar.width * .5, frame.bar.y + frame.bar.height * .5));
    }

    @Test
    void entranceTimelineSplitsTheBarAndThePanel() {
        StudioChrome chrome = new StudioChrome(320);
        // 刚进场（progress = 0）：两者都还没出现，也不该接点击。
        StudioChrome.Frame atZero = chrome.layout(1920, 1080, 1.0, 0.0);
        assertEquals(0f, atZero.barAlpha, 1e-9);
        assertEquals(0f, atZero.panelAlpha, 1e-9);
        assertFalse(atZero.overChrome(960, 40));
        // 进场到一半：顶栏已经出来，设置栏还没轮到 —— 时间线是错开的。
        StudioChrome.Frame middle = chrome.layout(1920, 1080, 1.0, .5);
        assertTrue(middle.barAlpha > .05, "顶栏应当先出现");
        assertTrue(middle.panelAlpha < middle.barAlpha, "设置栏应当后出现");
        // 走完：两者都完全呈现。
        StudioChrome.Frame done = chrome.layout(1920, 1080, 1.0, 1.0);
        assertEquals(1f, done.barAlpha, 1e-9);
        assertEquals(1f, done.panelAlpha, 1e-9);
    }

    @Test
    void worldLyricsControlCardStaysOnScreenAndClearOfTheCards() {
        // 3D 歌词没有屏幕矩形，编辑器给它一张控制卡当把手（上下拖距离、滚轮改缩放）。
        // 两块卡片的默认位置按出厂值钉住：测试环境的配置可能来自玩家自己的存档，不能拿它当基准。
        float infoX = com.muoniumplayer.core.settings.HudConfig.infoX;
        float infoY = com.muoniumplayer.core.settings.HudConfig.infoY;
        float lyricX = com.muoniumplayer.core.settings.HudConfig.lyricX;
        float lyricY = com.muoniumplayer.core.settings.HudConfig.lyricY;
        try {
            com.muoniumplayer.core.settings.HudConfig.infoX = .02f;
            com.muoniumplayer.core.settings.HudConfig.infoY = .02f;
            com.muoniumplayer.core.settings.HudConfig.lyricX = .5f;
            com.muoniumplayer.core.settings.HudConfig.lyricY = .85f;
            for (int[] screen : new int[][] {{1024, 600}, {1920, 1080}, {854, 480}}) {
            HudItem.Rect card = HudItem.WORLD_LYRICS.controlCardBounds(screen[0], screen[1]);
            assertTrue(card.x >= 0 && card.y >= 0, "控制卡跑出屏幕左上");
            assertTrue(card.right() <= screen[0] && card.bottom() <= screen[1],
                    "控制卡跑出屏幕右下（" + screen[0] + "×" + screen[1] + "）");
            // 别压住两块卡片的默认位置：信息卡在左上、歌词在底部中间。
            HudItem.Rect info = HudItem.INFO.bounds(screen[0], screen[1], null);
            HudItem.Rect lyrics = HudItem.LYRICS.bounds(screen[0], screen[1], null);
            assertFalse(overlap(card, info), "控制卡压住了信息卡的默认位置");
            assertFalse(overlap(card, lyrics), "控制卡压住了桌面歌词的默认位置");
            }
        } finally {
            com.muoniumplayer.core.settings.HudConfig.infoX = infoX;
            com.muoniumplayer.core.settings.HudConfig.infoY = infoY;
            com.muoniumplayer.core.settings.HudConfig.lyricX = lyricX;
            com.muoniumplayer.core.settings.HudConfig.lyricY = lyricY;
        }
    }

    private static boolean overlap(HudItem.Rect a, HudItem.Rect b) {
        return a.x < b.right() && b.x < a.right() && a.y < b.bottom() && b.y < a.bottom();
    }

    @Test
    void everyComponentGetsADistinctSlot() {
        StudioChrome chrome = new StudioChrome(320);
        StudioChrome.Frame frame = chrome.layout(1920, 1080, 1.0, 1.0);
        List<HudItem> items = java.util.Arrays.asList(HudItem.values());
        for (int i = 0; i < frame.slots.size(); i++) {
            assertEquals(items.get(i), frame.slots.get(i).item, "格子顺序应当与枚举一致");
            if (i > 0) {
                assertTrue(frame.slots.get(i).box.x >= frame.slots.get(i - 1).box.right(),
                        "相邻两格不该重叠");
            }
        }
    }
}

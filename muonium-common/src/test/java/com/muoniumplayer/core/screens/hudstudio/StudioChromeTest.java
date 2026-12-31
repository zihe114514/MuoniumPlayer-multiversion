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
 * 点不中。所以用几种窗口尺寸把几何按死；缩放系数取生产端那一个（{@code HudStudioScreen.scale}），
 * 设置栏宽也取生产端的 —— 测的才是真的布局。</p>
 */
class StudioChromeTest {

    /**
     * 估算用的字体度量：一个字符按 12 设计像素算。几何测试只关心「字宽会不会把格子撑爆」，
     * 用线性估算就够了；真实字体度量由界面在运行时注入。
     */
    private static final StudioChrome.TextMetrics TEXT = text -> text.length() * 12.0;
    /** 生产端的设置栏宽：顶栏要给它让位，测的必须是真宽度。 */
    private static final double PANEL_W = StudioSkin.PANEL_WIDTH;

    @Test
    void barHoldsEveryComponentInsideItsOwnBounds() {
        StudioChrome chrome = new StudioChrome(PANEL_W, TEXT);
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
    void barNeverOverlapsTheSettingsPanel() {
        // 上一版把顶栏按整屏居中，右端钻到设置栏下面、「恢复默认」被压掉半截。
        for (int[] screen : new int[][] {{854, 480}, {1024, 600}, {1920, 1080}, {2560, 1440}}) {
            double unit = HudStudioScreen.scale(screen[0], screen[1]);
            StudioChrome chrome = new StudioChrome(PANEL_W, TEXT);
            StudioChrome.Frame frame = chrome.layout(screen[0], screen[1], unit, 1.0);
            assertTrue(frame.bar.right() <= frame.panel.x + .5,
                    "顶栏右端钻进了设置栏（" + screen[0] + "×" + screen[1] + "）");
            assertTrue(frame.bar.x >= 0);
            assertEverythingInsideTheBar(frame, screen);
        }
        // 设置栏折叠后顶栏可以用整条屏幕，仍然不许与那条矮条重叠之外还留空：只要求不越界。
        StudioChrome collapsed = new StudioChrome(PANEL_W, TEXT);
        collapsed.setPanelCollapsed(true);
        StudioChrome.Frame f = collapsed.layout(1920, 1080, HudStudioScreen.scale(1920, 1080), 1.0);
        assertTrue(f.bar.right() <= 1920);
    }

    /**
     * 顶栏里的每一格、每一枚按钮都完整落在顶栏矩形里。
     *
     * <p>这是「窗口窄了顶栏被裁短、里面的东西却没跟着收」的回归：那时最右边的「完成」有一截在顶栏外面，
     * 看着像被切掉了。窄窗口下顶栏应当先收内边距、再去图标，而不是把内容挤出边界。</p>
     */
    private static void assertEverythingInsideTheBar(StudioChrome.Frame frame, int[] screen) {
        String size = screen[0] + "×" + screen[1];
        for (StudioChrome.Slot slot : frame.slots) {
            assertTrue(slot.box.x >= frame.bar.x - .001 && slot.box.right() <= frame.bar.right() + .5,
                    slot.item + " 这一半格跑出顶栏（" + size + "）");
            assertTrue(slot.label.width > 0 && slot.label.right() <= slot.eye.x + .001,
                    slot.item + " 的名字被挤没了或压到了眼睛上（" + size + "）");
            assertTrue(slot.eye.width > 0, "眼睛开关不能被挤没（" + size + "）");
        }
        for (StudioChrome.Button button : frame.buttons) {
            assertTrue(button.box.x >= frame.bar.x - .001 && button.box.right() <= frame.bar.right() + .5,
                    button.text + " 跑出顶栏（" + size + "）");
            assertTrue(button.label.width > 0, button.text + " 的文字被挤没了（" + size + "）");
        }
    }

    @Test
    void everyCommonWindowFitsTheWholeBarWithoutShrinking() {
        // 顶栏与设置弹层同一把尺子之后，从笔记本小窗到 4K，顶栏在正常档就放得下：
        // 五个组件格（名字 + 眼睛）和两枚按钮（图标 + 文字）一样不少。
        for (int[] screen : new int[][] {{854, 480}, {1024, 576}, {1280, 720}, {1366, 768}, {1600, 900},
                {1920, 1080}, {2560, 1440}, {3840, 2160}}) {
            double unit = HudStudioScreen.scale(screen[0], screen[1]);
            StudioChrome.Frame frame = new StudioChrome(PANEL_W, TEXT).layout(screen[0], screen[1], unit, 1.0);
            assertEverythingInsideTheBar(frame, screen);
            assertTrue(frame.bar.right() <= frame.panel.x + .5,
                    "顶栏右端钻进了设置栏（" + screen[0] + "×" + screen[1] + "）");
            for (StudioChrome.Slot slot : frame.slots) {
                assertTrue(slot.icon.width > 0, slot.item + " 的图标不该被去掉（" + screen[0] + "×" + screen[1] + "）");
            }
            for (StudioChrome.Button button : frame.buttons) {
                assertTrue(button.icon.width > 0, button.text + " 的图标不该被去掉（" + screen[0] + "×" + screen[1] + "）");
            }
        }
    }

    @Test
    void aWindowTooNarrowForBothMovesTheBarBelowThePanelInsteadOfCroppingIt() {
        // 400 宽、缩放被下限托在 .6：设置栏自己就占 223，左边只剩 158 —— 连「去图标」的顶栏
        // （334）都塞不下。这种窗口里顶栏和设置栏并排站不开，于是顶栏换到设置栏下方，用整条屏宽。
        // 那里放得下完整的顶栏，所以一格不少、图标也在，不会被裁掉。
        int w = 400, h = 300;
        double unit = HudStudioScreen.scale(w, h);
        StudioChrome.Frame frame = new StudioChrome(PANEL_W, TEXT).layout(w, h, unit, 1.0);
        assertEverythingInsideTheBar(frame, new int[] {w, h});
        assertNotNull(frame.panel);
        assertTrue(frame.bar.y >= frame.panel.bottom(),
                "顶栏应当在设置栏下方（顶栏顶 " + frame.bar.y + "，设置栏底 " + frame.panel.bottom() + "）");
        // 换到下方后可用的是整条屏宽（400 − 两侧留白 ≈ 390）。完整顶栏要 448，所以这里仍然得去图标；
        // 要紧的是：没有东西被挤出边界，而且名字、眼睛、按钮文字全都在（assertEverythingInsideTheBar 已验）。
        assertTrue(frame.bar.right() <= w + .5, "顶栏不该超出屏幕");
    }

    @Test
    void aMerelyTightWindowDropsIconsBeforeItMovesTheBar() {
        // 640 宽：左边放得下「去图标」的顶栏（334 < 398），所以不用换地方 —— 仍在设置栏左边、贴顶，
        // 只是去掉了图标；名字、眼睛、按钮文字都在。
        int w = 640, h = 360;
        double unit = HudStudioScreen.scale(w, h);
        StudioChrome.Frame frame = new StudioChrome(PANEL_W, TEXT).layout(w, h, unit, 1.0);
        assertEverythingInsideTheBar(frame, new int[] {w, h});
        assertTrue(frame.bar.right() <= frame.panel.x + .5, "顶栏仍应在设置栏左边");
        assertTrue(frame.bar.x >= 0);
        boolean anyIconDropped = false;
        for (StudioChrome.Slot slot : frame.slots) anyIconDropped |= slot.icon.width == 0;
        assertTrue(anyIconDropped, "这么紧的窗口应当已经去掉了图标");
    }

    @Test
    void barIsCentredAndScalesWithTheWindow() {
        StudioChrome small = new StudioChrome(PANEL_W, TEXT);
        StudioChrome.Frame a = small.layout(1024, 600, 1.0, 1.0);
        StudioChrome big = new StudioChrome(PANEL_W, TEXT);
        StudioChrome.Frame b = big.layout(2048, 1200, 2.0, 1.0);
        // 等比放大：单位翻倍，整条顶栏的宽也应当翻倍（误差来自字体估宽之外的取整）。
        assertEquals(a.bar.width * 2, b.bar.width, 2.0, "顶栏宽应当随单位等比");
        assertEquals(a.bar.y * 2, b.bar.y, 2.0, "顶栏的顶距应当随单位等比");
        // 顶栏在「设置栏左侧」那块区域里居中：左边留白与右边（到设置栏的距离）相等。
        double marginA = 8;
        assertEquals(a.bar.x - marginA, a.panel.x - marginA - a.bar.right(), 1.0,
                "顶栏应当在设置栏左侧的区域里居中");
        assertEquals(b.bar.x - marginA * 2, b.panel.x - marginA * 2 - b.bar.right(), 2.0,
                "顶栏应当在设置栏左侧的区域里居中");
    }

    @Test
    void panelStartsOnTheRightAndCanBeDraggedWithinTheScreen() {
        StudioChrome chrome = new StudioChrome(PANEL_W, TEXT);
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
        StudioChrome chrome = new StudioChrome(PANEL_W, TEXT);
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
        StudioChrome chrome = new StudioChrome(PANEL_W, TEXT);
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
        StudioChrome chrome = new StudioChrome(PANEL_W, TEXT);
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
    void everyComponentGetsADistinctSlot() {
        StudioChrome chrome = new StudioChrome(PANEL_W, TEXT);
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

    @Test
    void animatedHeightReversesAtPaintedPositionAndRestoresTheViewport() {
        var chrome = new StudioChrome(PANEL_W, TEXT);
        var start = chrome.animate(960, 540, .6, 1, 0, null);
        chrome.setPanelCollapsed(true);
        var pressed = chrome.animate(960, 540, .6, 1, 1, null);
        assertEquals(start.panelBody.height, pressed.panelBody.height, .001);
        var middle = chrome.animate(960, 540, .6, 1, 80_000_000L, null);
        assertTrue(middle.panel.height > middle.panelGrip.height && middle.panel.height < start.panel.height);
        assertFalse(middle.overChrome(middle.panel.x + 10, start.panel.bottom() - 1));
        chrome.setPanelCollapsed(false);
        var reverse = chrome.animate(960, 540, .6, 1, 80_000_000L, null);
        assertEquals(middle.panel.height, reverse.panel.height, .001);
        var open = chrome.animate(960, 540, .6, 1, 400_000_000L, null);
        assertEquals(start.panel.height, open.panel.height, .001);
    }

    @Test
    void compactToolbarAndBottomActionStayOnScreenIncludingPanelDrag() {
        for (int[] size : new int[][]{{320,180},{400,300},{427,240},{530,265},{960,540}}) {
            var chrome = new StudioChrome(PANEL_W, TEXT);
            int w = size[0], h = size[1];
            double unit = HudStudioScreen.scale(w,h);
            var initial = chrome.layout(w,h,unit,1);
            chrome.beginGrip(initial.panel.x + 3, initial.panel.y + 3);
            chrome.dragTo(15, h + 50, w, h, unit);
            chrome.endGrip();
            var layout = chrome.layout(w,h,unit,1);
            for (var frame : new StudioChrome.Frame[]{initial,layout}) {
                assertTrue(frame.bar.y >= 0 && frame.bar.bottom() <= h + .01);
                assertTrue(frame.panel.bottom() <= h + .01);
                assertTrue(frame.bar.right() <= frame.panel.x || frame.bar.y >= frame.panel.bottom());
                assertEverythingInsideTheBar(frame, size);
            }
        }
    }
}

package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.hudstudio.StudioDrag.Bounds;
import com.muoniumplayer.core.screens.hudstudio.StudioGeometry.Zone;
import com.muoniumplayer.core.settings.HudConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 逐帧驱动 {@link StudioDrag}：没有窗口、没有鼠标，每一帧直接喂「左键/滚轮/指针位置」。
 *
 * <p>断言的是<b>写回 {@code HudConfig} 的结果</b>，而不是内部状态 —— 用户看到的是 HUD 挪到了
 * 哪里，状态机内部怎么记不重要。</p>
 */
class StudioDragTest {

    private static final double W = 1000, H = 600;

    private float infoX, infoY, infoScale, lyricX, lyricY, lyricScale, lyricWidth, lyricHeight,
            islandScale, islandY, spectrumHeight, worldScale;
    private boolean infoOn, lyricsOn;

    private final StudioDrag drag = new StudioDrag();
    private final Bounds bounds = item -> item.bounds(W, H, null);

    @BeforeEach
    void snapshotAndReset() {
        infoX = HudConfig.infoX; infoY = HudConfig.infoY; infoScale = HudConfig.infoScale;
        lyricX = HudConfig.lyricX; lyricY = HudConfig.lyricY; lyricScale = HudConfig.lyricScale;
        lyricWidth = HudConfig.lyricWidth; lyricHeight = HudConfig.lyricHeight;
        islandScale = HudConfig.dynamicIslandScale; islandY = HudConfig.dynamicIslandY;
        spectrumHeight = HudConfig.spectrumHeight; worldScale = HudConfig.worldLyricsScale;
        infoOn = HudConfig.musicInfoEnabled; lyricsOn = HudConfig.musicLyricsEnabled;
        // 固定起点：信息卡在左上，歌词卡在屏幕中部偏下，这样各用例互不干扰、期望值可手算。
        // 歌词卡不能贴底：频谱带占屏幕底部 48 像素，贴底会让两者重叠、点击落到歌词卡上。
        HudConfig.infoX = 0f; HudConfig.infoY = 0f; HudConfig.infoScale = 1f;
        HudConfig.lyricX = .5f; HudConfig.lyricY = .6f; HudConfig.lyricScale = 1f;
        HudConfig.lyricWidth = 300f; HudConfig.lyricHeight = 100f;
        HudConfig.dynamicIslandScale = 1f; HudConfig.dynamicIslandY = 0f;
        HudConfig.spectrumHeight = 1f; HudConfig.worldLyricsScale = 1f;
        HudConfig.musicInfoEnabled = true; HudConfig.musicLyricsEnabled = true;
        drag.viewport(W, H);
    }

    @AfterEach
    void restore() {
        HudConfig.infoX = infoX; HudConfig.infoY = infoY; HudConfig.infoScale = infoScale;
        HudConfig.lyricX = lyricX; HudConfig.lyricY = lyricY; HudConfig.lyricScale = lyricScale;
        HudConfig.lyricWidth = lyricWidth; HudConfig.lyricHeight = lyricHeight;
        HudConfig.dynamicIslandScale = islandScale; HudConfig.dynamicIslandY = islandY;
        HudConfig.spectrumHeight = spectrumHeight; HudConfig.worldLyricsScale = worldScale;
        HudConfig.musicInfoEnabled = infoOn; HudConfig.musicLyricsEnabled = lyricsOn;
    }

    /** 依次喂若干帧，返回其中是否有任何一帧报告「松手且有改动」。 */
    private boolean frames(boolean lmb, int wheel, double... xy) {
        boolean dirty = false;
        for (int i = 0; i + 1 < xy.length; i += 2) {
            dirty |= drag.update(lmb, wheel, xy[i], xy[i + 1], bounds);
        }
        return dirty;
    }

    /** 某块的左沿像素（由归一化坐标反推，用来验证「拖了多远」）。 */
    private static double left(float nx, double width) {
        return nx * (W - width);
    }

    private static double top(float ny, double height) {
        return ny * (H - height);
    }

    // ──────────────────────────── 点选 ────────────────────────────

    @Test
    @DisplayName("按下不动再松开 = 选中，不改变位置")
    void clickSelectsWithoutMoving() {
        Rect info = bounds.of(HudItem.INFO);
        assertFalse(frames(true, 0, 50, 20));
        assertNull(drag.selected(), "按下的那一帧还不该选中，要等松开确认是点选");
        assertFalse(frames(false, 0, 50, 20));
        assertEquals(HudItem.INFO, drag.selected());
        assertEquals(0f, HudConfig.infoX, 0f);
    }

    @Test
    @DisplayName("再点同一块 = 取消选中")
    void clickAgainDeselects() {
        frames(true, 0, 50, 20);
        frames(false, 0, 50, 20);
        assertEquals(HudItem.INFO, drag.selected());
        frames(true, 0, 60, 25);
        frames(false, 0, 60, 25);
        assertNull(drag.selected());
    }

    @Test
    @DisplayName("位移在阈值内松开仍算点选，不拖动也不落盘")
    void smallJitterIsStillAClick() {
        // 必须是「按下 → 按住并微动 → 松开」三帧：按下那一帧不比较位移，
        // 阈值是在「已按住」的后续帧里才被读到的。少了中间那帧，阈值改成 0 也测不出来。
        frames(true, 0, 50, 20);
        frames(true, 0, 53, 23);          // 按住并抖 3 像素（阈值 4）
        assertFalse(drag.isDragging(), "阈值内的位移不算拖动");
        assertEquals(0f, HudConfig.infoX, 0f, "抖动途中组件不动");
        assertFalse(frames(false, 0, 53, 23), "点选不落盘");
        assertEquals(HudItem.INFO, drag.selected(), "仍是点选：选中");
    }

    @Test
    @DisplayName("阈值边界：恰好 4 像素仍是点选，5 像素就是拖动")
    void selectThresholdBoundary() {
        // 放在 (100, 150)：离所有吸附线都远，位移期望才是纯位移（贴边会被弱磁吸吃掉一部分）。
        double startX = 100, startY = 150;
        placeInfo(startX, startY);
        frames(true, 0, startX + 50, startY + 20);
        frames(true, 0, startX + 54, startY + 20);      // 恰好 = 阈值
        frames(false, 0, startX + 54, startY + 20);
        assertEquals(HudItem.INFO, drag.selected(), "恰好 4：点选");
        assertEquals(startX, left(HudConfig.infoX, 230), .5, "恰好 4：没移动");

        drag.select(null);
        placeInfo(startX, startY);
        frames(true, 0, startX + 50, startY + 20);
        frames(true, 0, startX + 55, startY + 20);      // 阈值 + 1
        assertTrue(drag.isDragging(), "5 像素：拖动");
        frames(false, 0, startX + 55, startY + 20);
        assertEquals(startX + 5, left(HudConfig.infoX, 230), .5, "5 像素：移动了");
    }

    /** 把信息卡摆到指定的像素左上角。 */
    private void placeInfo(double x, double y) {
        HudConfig.infoX = (float) (x / (W - 230));
        HudConfig.infoY = (float) (y / (H - 56));
    }

    @Test
    @DisplayName("在角把手上按住不动再松开：不拉伸，按点选处理（已选中的块 → 取消选中）")
    void holdOnHandleWithoutMovingIsAClick() {
        drag.select(HudItem.LYRICS);
        Rect r = bounds.of(HudItem.LYRICS);
        float width = HudConfig.lyricWidth;
        frames(true, 0, r.right(), r.bottom());
        assertFalse(drag.isDragging());
        frames(true, 0, r.right() + 1, r.bottom() + 1);   // 按在角把手上微动 1 像素
        assertFalse(drag.isDragging(), "没过阈值不算拖把手");
        frames(false, 0, r.right() + 1, r.bottom() + 1);
        assertEquals(width, HudConfig.lyricWidth, 0f, "没过阈值不该改尺寸");
        assertEquals(100f, HudConfig.lyricHeight, 0f);
        // 纯点按落在已选中的块上 = 取消选中，与点在本体上同一规则。
        assertNull(drag.selected());
    }

    @Test
    @DisplayName("点在空白处 = 取消选中")
    void clickEmptySpaceDeselects() {
        frames(true, 0, 50, 20);
        frames(false, 0, 50, 20);
        assertEquals(HudItem.INFO, drag.selected());
        // (100, 150)：离信息卡下沿（56 + 7 把手带）、歌词卡左沿（350 − 7）都够远，是真正的空白。
        frames(true, 0, 100, 150);
        assertNull(drag.selected());
        frames(false, 0, 100, 150);
        assertNull(drag.selected());
    }

    // ──────────────────────────── 拖动 ────────────────────────────

    @Test
    @DisplayName("拖动按像素增量移动，并顺带选中")
    void dragMovesByPixelDelta() {
        double before = left(HudConfig.infoX, 230);
        frames(true, 0, 50, 20);
        // 拖动途中不报告落盘（见 dirtyOnlyOnRelease），但位置已经实时写回 —— 所见即所得。
        assertFalse(frames(true, 0, 150, 120), "拖动途中不落盘");
        assertEquals(HudItem.INFO, drag.selected(), "拖动应顺带选中，不需要先点一下");
        assertTrue(drag.isDragging());
        assertEquals(before + 100, left(HudConfig.infoX, 230), .5, "按住的当下就已经挪过去");
        frames(false, 0, 150, 120);
        // 增量 (100, 100)。
        assertEquals(before + 100, left(HudConfig.infoX, 230), .5);
        assertEquals(top(HudConfig.infoY, 56), 100, .5);
    }

    @Test
    @DisplayName("拖动夹在屏幕内：拖出右边界后停在右沿")
    void dragIsClampedToScreen() {
        frames(true, 0, 50, 20);
        frames(true, 0, 5000, 20);
        frames(false, 0, 5000, 20);
        assertEquals(1f, HudConfig.infoX, 1e-6, "拖出右边界应停在 x=1");
        assertEquals(0f, HudConfig.infoY, 1e-6);
        assertEquals(W - 230, left(HudConfig.infoX, 230), .5, "右沿应贴住屏幕右缘");
    }

    @Test
    @DisplayName("增量是「从按下那一刻」算的，不逐帧累加")
    void deltaIsFromPressNotAccumulated() {
        frames(true, 0, 50, 20);
        // 中间经过几个点再到终点，结果应与一步到位相同。
        frames(true, 0, 80, 30, 120, 60, 150, 90);
        frames(false, 0, 150, 90);
        assertEquals(100, left(HudConfig.infoX, 230), .5);
        assertEquals(70, top(HudConfig.infoY, 56), .5);
    }

    @Test
    @DisplayName("只有松手的那一帧报告落盘；拖动途中的帧不报告")
    void dirtyOnlyOnRelease() {
        assertFalse(frames(true, 0, 50, 20), "按下不算改动");
        assertFalse(frames(true, 0, 150, 120), "拖动途中不落盘");
        for (int i = 0; i < 120; i++) assertFalse(frames(true, 0, 150 + i, 120 + i));
        assertFalse(frames(true, 0, 150, 120));
        assertTrue(frames(false, 0, 150, 120), "松手落一次盘");
        // 之后再松着的帧不再重复报告。
        assertFalse(frames(false, 0, 150, 120));
    }

    @Test
    void wheelBurstsUndoOnceAndNewEditDiscardsRedo() {
        StudioLayoutHistory history = new StudioLayoutHistory();
        for (int i = 1; i <= 4; i++) {
            assertTrue(frames(false, 1, 50, 20));
            assertTrue(history.record(HudItem.INFO, i * 80_000_000L));
            assertFalse(frames(false, 0, 50, 20));
        }
        float scale = HudConfig.infoScale;
        assertTrue(history.restore(false));
        assertEquals(1f, HudConfig.infoScale);
        assertFalse(history.restore(false));
        assertTrue(history.restore(true));
        assertEquals(scale, HudConfig.infoScale);
        assertTrue(history.restore(false));
        HudConfig.dynamicIslandY = 60;
        assertTrue(history.record(null, 0));
        assertFalse(history.restore(true));
        assertTrue(history.restore(false));
        assertEquals(0f, HudConfig.dynamicIslandY);
    }

    @Test
    @DisplayName("靠近水平中心线时吸附：拖到中心附近会朝中心靠拢")
    void snapsToHorizontalCenter() {
        frames(true, 0, 50, 20);
        // 居中时左沿 = (1000−230)/2 = 385。故意停在 390（离中心 5 像素，阈值 8 以内）。
        drag.update(true, 0, 390 + 50, 120, bounds);
        double after = left(HudConfig.infoX, 230);
        // 弱磁吸：朝 385 走 35% → 388.25，没一步贴满。
        assertEquals(390 - 5 * .35, after, .5);
        // 吸附发生的那一帧要给出一条竖直参考线（横跨整个屏幕高）。
        assertEquals(1, drag.guides().size());
        assertEquals(W / 2, drag.guides().get(0)[0], .01, "参考线穿过屏幕中心，不能画在卡片左沿");
        assertEquals(H, drag.guides().get(0)[3], .01);
        frames(false, 0, 390 + 50, 120);
        // 松手后的下一帧不再画参考线。
        drag.update(false, 0, 390 + 50, 120, bounds);
        assertTrue(drag.guides().isEmpty());
    }

    @Test
    @DisplayName("离其它块很近时吸附到它的边：歌词卡靠向信息卡的左沿")
    void snapsToOtherItemEdge() {
        // 信息卡左沿 = 0。把歌词卡拖到左沿 ≈ 5 的地方，应朝 0 靠拢。
        Rect r = bounds.of(HudItem.LYRICS);
        frames(true, 0, r.x + 150, r.y + 50);
        drag.update(true, 0, 5 + 150, r.y + 50, bounds);
        // 竖直方向同时离屏幕底沿很近，但不离顶/中心，所以只该有 1 条竖线。
        assertEquals(5 - 5 * .35, left(HudConfig.lyricX, 300), .5);
        assertEquals(0, drag.guides().get(0)[0], .01);
    }

    // ──────────────────────────── 灵动岛 ────────────────────────────

    @Test
    @DisplayName("灵动岛只能上下拖：横向位移被忽略")
    void islandOnlyMovesVertically() {
        Rect island = bounds.of(HudItem.ISLAND);
        assertEquals(W * .5, island.x + island.width * .5, 1e-9, "岛应恒定居中");
        double cx = island.x + island.width * .5, cy = island.y + 10;
        frames(true, 0, cx, cy);
        frames(true, 0, cx + 300, cy + 80);
        frames(false, 0, cx + 300, cy + 80);
        assertEquals(80f, HudConfig.dynamicIslandY, 1e-6, "挂高增加 80");
        Rect moved = bounds.of(HudItem.ISLAND);
        assertEquals(W * .5, moved.x + moved.width * .5, 1e-9, "横向必须仍居中");
    }

    @Test
    @DisplayName("灵动岛挂高夹在渲染器认可的区间内")
    void islandOffsetIsClamped() {
        Rect island = bounds.of(HudItem.ISLAND);
        double cx = island.x + island.width * .5, cy = island.y + 10;
        frames(true, 0, cx, cy);
        frames(true, 0, cx, cy + 5000);
        frames(false, 0, cx, cy + 5000);
        assertEquals(HudItem.ISLAND_Y_MAX, HudConfig.dynamicIslandY, 1e-6);
    }

    // ──────────────────────────── 频谱 / 世界歌词 ────────────────────────────

    @Test
    @DisplayName("频谱没有位置：可以选中，但拖不动")
    void spectrumCannotBeDragged() {
        Rect bar = bounds.of(HudItem.SPECTRUM);
        assertNotNull(bar);
        frames(true, 0, 500, H - 5);
        frames(true, 0, 700, H - 60);
        frames(false, 0, 700, H - 60);
        assertEquals(HudItem.SPECTRUM, drag.selected(), "拖动应顺带选中");
        assertFalse(drag.isDragging());
        // 没有任何位置字段被改动；这里用信息卡/歌词卡未被牵连来代表「什么都没动」。
        assertEquals(0f, HudConfig.infoX, 0f);
        assertEquals(.5f, HudConfig.lyricX, 0f);
    }

    @Test
    @DisplayName("世界歌词没有屏幕矩形：屏幕上任何一点都命不中它")
    void worldLyricsAreNotOnScreen() {
        assertFalse(HudItem.WORLD_LYRICS.onScreen());
        assertNull(bounds.of(HudItem.WORLD_LYRICS));
        // 网格扫描整块屏幕，没有任何一点会命中世界歌词。
        for (double x = 0; x < W; x += 37) {
            for (double y = 0; y < H; y += 23) {
                assertTrue(drag.hit(x, y, bounds) != HudItem.WORLD_LYRICS, "命中的不该是世界歌词 @" + x + "," + y);
            }
        }
    }

    // ──────────────────────────── 滚轮 ────────────────────────────

    @Test
    @DisplayName("滚轮以指针为锚：指针指着的点缩放后不动（组件不贴边时）")
    void wheelScalesAroundPointer() {
        // 把信息卡挪到屏幕中间，四周都有余量，缩放不会被屏幕边夹到。
        HudConfig.infoX = .5f; HudConfig.infoY = .5f;
        Rect info = bounds.of(HudItem.INFO);
        double px = info.x + 115, py = info.y + 28;   // 中心
        assertTrue(frames(false, 1, px, py), "滚轮缩放应报告有改动");
        assertEquals(1.05f, HudConfig.infoScale, 1e-6);
        Rect after = bounds.of(HudItem.INFO);
        assertEquals(241.5, after.width, .5, "230 × 1.05");
        assertEquals(px, after.x + after.width * .5, .5, "中心仍停在指针上");
        assertEquals(py, after.y + after.height * .5, .5);
    }

    @Test
    @DisplayName("锚点不在中心也成立：指着左上四分之一处缩放，那一点不动")
    void wheelPivotOffCenter() {
        HudConfig.infoX = .5f; HudConfig.infoY = .5f;
        Rect info = bounds.of(HudItem.INFO);
        double px = info.x + 57.5, py = info.y + 14;   // 宽高的 1/4 处
        frames(false, 1, px, py);
        Rect after = bounds.of(HudItem.INFO);
        assertEquals(px, after.x + after.width * .25, .5);
        assertEquals(py, after.y + after.height * .25, .5);
    }

    @Test
    @DisplayName("组件贴着屏幕边时，缩放不会把它推出屏幕：锚点让位给边界钳制")
    void wheelNeverPushesOffScreen() {
        // 信息卡在原点：放大后若仍以中心为锚，左沿会变成负数。必须被夹回 0。
        Rect info = bounds.of(HudItem.INFO);
        frames(false, 1, info.x + 115, info.y + 28);
        assertEquals(1.05f, HudConfig.infoScale, 1e-6, "缩放照常生效");
        Rect after = bounds.of(HudItem.INFO);
        assertEquals(0, after.x, .5, "左沿被夹在屏幕内");
        assertEquals(0, after.y, .5);
        assertEquals(241.5, after.width, .5);
        // 代价是锚点没能保持不动（中心从 115 挪到 120.75），这是有意的取舍：不出屏优先。
        assertEquals(120.75, after.x + after.width * .5, .5);
    }

    @Test
    @DisplayName("滚轮缩放夹在本组件的区间内")
    void wheelIsClamped() {
        Rect info = bounds.of(HudItem.INFO);
        for (int i = 0; i < 40; i++) frames(false, 1, info.x + 10, info.y + 10);
        assertEquals(HudConfig.SCALE_MAX, HudConfig.infoScale, 1e-6);
        for (int i = 0; i < 80; i++) frames(false, -1, info.x + 10, info.y + 10);
        assertEquals(HudConfig.SCALE_MIN, HudConfig.infoScale, 1e-6);
    }

    @Test
    @DisplayName("指针不在任何块上时滚轮什么都不做")
    void wheelOnEmptySpaceDoesNothing() {
        assertFalse(frames(false, 1, 100, 150));
        assertEquals(1f, HudConfig.infoScale, 0f);
        assertEquals(1f, HudConfig.dynamicIslandScale, 0f);
    }

    @Test
    @DisplayName("频谱的滚轮调高度，不是整体缩放")
    void wheelOnSpectrumAdjustsHeight() {
        assertTrue(frames(false, 1, 500, H - 5));
        assertEquals(1.05f, HudConfig.spectrumHeight, 1e-6);
        assertEquals(1f, HudConfig.infoScale, 0f, "不该动别的组件");
    }

    // ──────────────────────────── 拖把手 ────────────────────────────

    @Test
    @DisplayName("选中后右下角出现可拖的把手，拖它同时改宽高且左上角不动")
    void dragCornerHandleResizes() {
        drag.select(HudItem.LYRICS);
        Rect r = bounds.of(HudItem.LYRICS);
        // 按在右下角上。
        frames(true, 0, r.right(), r.bottom());
        assertEquals(Zone.SE, drag.hoverZone(r.right(), r.bottom(), bounds));
        frames(true, 0, r.right() + 100, r.bottom() + 50);
        frames(false, 0, r.right() + 100, r.bottom() + 50);
        assertEquals(400f, HudConfig.lyricWidth, .5f, "宽 +100");
        assertEquals(150f, HudConfig.lyricHeight, .5f, "高 +50");
        // 左上角不动。
        assertEquals(r.x, left(HudConfig.lyricX, 400), .5);
        assertEquals(r.y, top(HudConfig.lyricY, 150), .5);
    }

    @Test
    @DisplayName("拖左边缘把手：右沿不动，左沿跟着指针")
    void dragWestHandleKeepsRightEdge() {
        drag.select(HudItem.LYRICS);
        Rect r = bounds.of(HudItem.LYRICS);
        frames(true, 0, r.x, r.y + 50);
        frames(true, 0, r.x - 60, r.y + 50);
        frames(false, 0, r.x - 60, r.y + 50);
        assertEquals(360f, HudConfig.lyricWidth, .5f, "宽 +60");
        assertEquals(r.right(), left(HudConfig.lyricX, 360) + 360, .5, "右沿不动");
        assertEquals(100f, HudConfig.lyricHeight, .5f, "拖左右边不改高");
    }

    @Test
    @DisplayName("宽高钳制走滑条声明：拖不出 OSD_WIDTH/OSD_HEIGHT 的范围")
    void resizeClampsToSliderRange() {
        drag.select(HudItem.LYRICS);
        Rect r = bounds.of(HudItem.LYRICS);
        frames(true, 0, r.right(), r.bottom());
        frames(true, 0, r.right() + 5000, r.bottom() + 5000);
        frames(false, 0, r.right() + 5000, r.bottom() + 5000);
        assertEquals(com.muoniumplayer.core.settings.HudSetting.OSD_WIDTH.getMax(), HudConfig.lyricWidth, .5f);
        assertEquals(com.muoniumplayer.core.settings.HudSetting.OSD_HEIGHT.getMax(), HudConfig.lyricHeight, .5f);
    }

    @Test
    @DisplayName("向上拖并超过上限：高度被钳制，对边（下沿）仍然不动")
    void clampedNorthResizeKeepsBottomEdge() {
        // 「拖上沿」与「触发钳制」的组合。宽度被钳到上限后，上沿必须按钳制后的真实高度重算，
        // 否则下沿会跟着错位；两个条件缺一，都走不到那段重算。
        // 全程不撞屏幕边：下沿 500，高钳到 480 → 上沿 20，仍在屏幕内，所以「下沿不动」能被严格验证。
        // lyricY 决定的是<b>上沿</b>：上沿 = lyricY × (屏高 − 高)。要下沿 500，上沿得是 400。
        HudConfig.lyricX = .5f;
        HudConfig.lyricY = 400f / (float) (H - 100);
        drag.select(HudItem.LYRICS);
        Rect r = bounds.of(HudItem.LYRICS);
        // 容差用半像素：位置以 float 归一化存储，反推回来有 ~1e-5 的误差，1e-9 对它没有意义。
        assertEquals(400, r.y, .5, "夹具前提：上沿在 400");
        assertEquals(500, r.bottom(), .5, "夹具前提：下沿在 500");
        frames(true, 0, r.x + 150, r.y);
        frames(true, 0, r.x + 150, r.y - 5000);      // 远远拖过上限
        frames(false, 0, r.x + 150, r.y - 5000);
        float max = com.muoniumplayer.core.settings.HudSetting.OSD_HEIGHT.getMax();
        assertEquals(max, HudConfig.lyricHeight, .5f, "高被钳到上限");
        double top = top(HudConfig.lyricY, max);
        assertEquals(500, top + max, .5, "下沿必须仍是 500 —— 对边不因钳制而错位");
        assertEquals(20, top, .5, "上沿 = 下沿 − 钳制后的高");
        assertEquals(300f, HudConfig.lyricWidth, .5f, "拖上下边不改宽");
    }

    @Test
    @DisplayName("信息卡只在四角等比缩放，边上的其余位置仍是移动")
    void infoCornersScaleButEdgesStillMove() {
        drag.select(HudItem.INFO);
        placeInfo(100, 150);
        Rect r = bounds.of(HudItem.INFO);
        assertEquals(Zone.SE, drag.hoverZone(r.right(), r.bottom(), bounds));
        assertEquals(Zone.MOVE, drag.hoverZone(r.x, r.y + r.height * .5, bounds));
        frames(true, 0, r.x, r.y + 28);
        frames(true, 0, r.x + 40, r.y + 48);
        frames(false, 0, r.x + 40, r.y + 48);
        assertEquals(1f, HudConfig.infoScale, 0f);
        assertEquals(140, left(HudConfig.infoX, 230), .5);
        assertEquals(170, top(HudConfig.infoY, 56), .5);

        Rect moved = bounds.of(HudItem.INFO);
        frames(true, 0, moved.right() - 3, moved.bottom() + 2);
        frames(true, 0, moved.right() + 112, moved.bottom() + 30);
        assertEquals(1.5, HudConfig.infoScale, .0001);
        assertEquals(140, bounds.of(HudItem.INFO).x, .001);
        assertEquals(170, bounds.of(HudItem.INFO).y, .001);
        assertTrue(frames(false, 0, moved.right() + 112, moved.bottom() + 30));
    }

    @Test
    void scaleFromNorthWestKeepsOppositeCornerAndEscapeRestoresSnapshot() {
        placeInfo(230, 120);
        drag.select(HudItem.INFO);
        Rect origin = bounds.of(HudItem.INFO);
        frames(true, 0, origin.x, origin.y, origin.x - 115, origin.y - 28);
        var changed = bounds.of(HudItem.INFO);
        assertEquals(origin.right(), changed.right(), .001);
        assertEquals(origin.bottom(), changed.bottom(), .001);
        assertTrue(drag.cancel());
        assertFalse(drag.isPressed());
        assertEquals(1, HudConfig.infoScale);
        assertEquals(origin.x, bounds.of(HudItem.INFO).x, .001);
        assertEquals(origin.y, bounds.of(HudItem.INFO).y, .001);
        assertFalse(frames(false, 0, 0, 0));
    }

    @Test
    void rightAndBottomEdgesSnapAlongWithTheContactLine() {
        // 歌词卡右沿 650、下沿 400。信息卡接近这两条线时应匹配尾端而非起点。
        frames(true, 0, 50, 20, 471, 365);
        assertTrue(drag.lockedX() && drag.lockedY());
        assertEquals(650, bounds.of(HudItem.INFO).right(), .001);
        assertEquals(400, bounds.of(HudItem.INFO).bottom(), .001);
        assertEquals(650, drag.guides().get(0)[0], .001);
        assertEquals(400, drag.guides().get(1)[1], .001);
        frames(true, 0, 474, 368);
        assertTrue(drag.lockedX() && drag.lockedY(), "已吸附后微小手抖不脱离");
        drag.freeMove(true);
        frames(true, 0, 474, 368);
        assertEquals(654, bounds.of(HudItem.INFO).right(), .001);
        assertEquals(404, bounds.of(HudItem.INFO).bottom(), .001);
        assertTrue(drag.guides().isEmpty());
        assertFalse(drag.lockedX() || drag.lockedY());
    }

    @Test
    void preciseAlignmentNudgeAndHistoryUseTheSameGeometry() {
        var history = new StudioLayoutHistory();
        drag.select(HudItem.INFO);
        assertTrue(drag.align(1, bounds));
        assertTrue(drag.align(4, bounds));
        assertEquals(.5f, HudConfig.infoX);
        assertEquals(.5f, HudConfig.infoY);
        assertTrue(history.record(null, 0));
        assertTrue(drag.nudge(1, -1, bounds));
        assertEquals(386, bounds.of(HudItem.INFO).x, .001);
        assertEquals(271, bounds.of(HudItem.INFO).y, .001);
        assertTrue(history.record(HudItem.INFO, 100));
        assertTrue(history.restore(false));
        assertTrue(history.available(true));
        assertEquals(.5f, HudConfig.infoX);
        assertTrue(history.restore(true));
        assertEquals(386, bounds.of(HudItem.INFO).x, .001);
        drag.select(HudItem.SPECTRUM);
        assertFalse(drag.nudge(3, 3, bounds));
        assertFalse(drag.align(1, bounds));
    }

    @Test
    void islandKeepsItsRealTopMarginDuringAWheelBurst() {
        HudConfig.dynamicIslandY = 42;
        var island = bounds.of(HudItem.ISLAND);
        double y = island.y + island.height / 2;
        assertTrue(frames(false, 2, 500, y));
        assertEquals(1.1, HudConfig.dynamicIslandScale, .001);
        assertEquals(y, bounds.of(HudItem.ISLAND).y + bounds.of(HudItem.ISLAND).height / 2, .001);
        assertTrue(frames(false, -2, 500, y));
        assertEquals(42, HudConfig.dynamicIslandY, .001);
        assertEquals(0, StudioGeometry.handleRects(bounds.of(HudItem.SPECTRUM), 10, HudItem.SPECTRUM).size());
    }

    @Test
    @DisplayName("靠近另一块的中心线时会吸过去：弱磁吸，不是硬跳")
    void snapsToOtherItemCenterLine() {
        HudConfig.dynamicIslandY = 150;
        Rect island = bounds.of(HudItem.ISLAND);
        double islandCenterY = island.y + island.height / 2;
        double target = islandCenterY - 28 + 4;
        assertEquals(4, target + 28 - islandCenterY, .001);
        frames(true, 0, 50, 20);
        drag.update(true, 0, 50 + 300, 20 + target, bounds);
        double after = top(HudConfig.infoY, 56);
        assertEquals(target + (islandCenterY - target - 28) * .35, after, .01);
        // 吸附发生在纵向，所以画的是一条横跨屏幕的横线：{0, y, 屏宽, 线宽}。
        // 横向拖了 300，离中心线（385）和任何块的边都远，不该同时出现竖线。
        assertEquals(1, drag.guides().size(), "只该有一条参考线");
        double[] guide = drag.guides().get(0);
        assertEquals(0, guide[0], .01, "横线从 x=0 起");
        assertEquals(W, guide[2], .01, "横跨整个屏宽");
        assertEquals(1, guide[3], .01, "线宽");
        assertEquals(islandCenterY, guide[1], .01, "线画在吸附目标上");
    }

    @Test
    @DisplayName("歌词卡缩放不是 1 时拖把手，写回的宽高仍是未缩放单位")
    void resizeDividesOutScale() {
        HudConfig.lyricScale = .5f;
        drag.select(HudItem.LYRICS);
        Rect r = bounds.of(HudItem.LYRICS);
        assertEquals(150, r.width, 1e-9, "屏幕上的宽 = 300 × 0.5");
        frames(true, 0, r.right(), r.bottom());
        // 屏幕上拖宽 50 像素 = 未缩放单位 100。
        frames(true, 0, r.right() + 50, r.bottom());
        frames(false, 0, r.right() + 50, r.bottom());
        assertEquals(400f, HudConfig.lyricWidth, .5f, "未缩放宽度 300 → 400");
        assertEquals(.5f, HudConfig.lyricScale, 0f, "拖把手不改缩放");
    }

    @Test
    void releaseBetweenFramesPreservesTheFinalDelta() {
        frames(true, 0, 50, 20);
        assertTrue(frames(false, 0, 150, 120));
        assertEquals(100, bounds.of(HudItem.INFO).x, .001);
        assertEquals(100, bounds.of(HudItem.INFO).y, .001);
        assertFalse(frames(false, 0, 155, 120));
    }

    @Test
    void fractionalWheelTicksScaleProportionallyWithoutBreakingThePivot() {
        placeInfo(250, 180);
        for (int i = 0; i < 4; i++) assertTrue(drag.update(false, .25, 310, 200, bounds));
        assertEquals(1.05f, HudConfig.infoScale, .00001f);
        assertEquals(310, bounds.of(HudItem.INFO).x + 60 * HudConfig.infoScale, .001);
        assertEquals(200, bounds.of(HudItem.INFO).y + 20 * HudConfig.infoScale, .001);
    }
}

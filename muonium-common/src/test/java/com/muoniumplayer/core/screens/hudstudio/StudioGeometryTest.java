package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.hudstudio.StudioGeometry.Zone;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HUD 工作室纯几何的不变量。全部不依赖 {@code HudConfig}，也不需要窗口。
 */
class StudioGeometryTest {

    private static final Rect R = new Rect(100, 200, 300, 120);

    @Test
    @DisplayName("把手判定先角后边：角落不会被判成边")
    void cornersWinOverEdges() {
        assertEquals(Zone.NW, StudioGeometry.zoneAt(R, 100, 200));
        assertEquals(Zone.NE, StudioGeometry.zoneAt(R, 400, 200));
        assertEquals(Zone.SW, StudioGeometry.zoneAt(R, 100, 320));
        assertEquals(Zone.SE, StudioGeometry.zoneAt(R, 400, 320));
        // 角落外扩的命中带里仍然是角，不是边。
        assertEquals(Zone.NW, StudioGeometry.zoneAt(R, 96, 196));
    }

    @Test
    @DisplayName("四边中点判成对应边，矩形内部判成移动")
    void edgesAndInterior() {
        assertEquals(Zone.N, StudioGeometry.zoneAt(R, 250, 203));
        assertEquals(Zone.S, StudioGeometry.zoneAt(R, 250, 318));
        assertEquals(Zone.W, StudioGeometry.zoneAt(R, 103, 260));
        assertEquals(Zone.E, StudioGeometry.zoneAt(R, 397, 260));
        assertEquals(Zone.MOVE, StudioGeometry.zoneAt(R, 250, 260));
    }

    @Test
    @DisplayName("离矩形超过命中带就不再是把手")
    void outsideBandIsMove() {
        assertEquals(Zone.MOVE, StudioGeometry.zoneAt(R, 250, 200 - StudioGeometry.HANDLE_BAND - 1));
        assertEquals(Zone.MOVE, StudioGeometry.zoneAt(R, 100 - StudioGeometry.HANDLE_BAND - 1, 260));
        assertEquals(Zone.MOVE, StudioGeometry.zoneAt(R, 900, 900));
    }

    @Test
    @DisplayName("方向到轴的映射：对边固定的那侧左/上沿要跟着收拢")
    void zoneAxisMapping() {
        for (Zone z : new Zone[] {Zone.W, Zone.E, Zone.NW, Zone.NE, Zone.SW, Zone.SE}) {
            assertTrue(StudioGeometry.stretchesWidth(z), z.name());
        }
        for (Zone z : new Zone[] {Zone.N, Zone.S, Zone.NW, Zone.NE, Zone.SW, Zone.SE}) {
            assertTrue(StudioGeometry.stretchesHeight(z), z.name());
        }
        assertFalse(StudioGeometry.stretchesWidth(Zone.N));
        assertFalse(StudioGeometry.stretchesHeight(Zone.E));
        assertFalse(StudioGeometry.stretchesWidth(Zone.MOVE));

        // 拖西/北：对边在东/南，所以左/上沿要动。
        assertTrue(StudioGeometry.anchorMovesLeft(Zone.W));
        assertTrue(StudioGeometry.anchorMovesLeft(Zone.NW));
        assertFalse(StudioGeometry.anchorMovesLeft(Zone.E));
        assertFalse(StudioGeometry.anchorMovesLeft(Zone.SE));
        assertTrue(StudioGeometry.anchorMovesTop(Zone.N));
        assertTrue(StudioGeometry.anchorMovesTop(Zone.NW));
        assertTrue(StudioGeometry.anchorMovesTop(Zone.NE));
        assertFalse(StudioGeometry.anchorMovesTop(Zone.SE));
        assertFalse(StudioGeometry.anchorMovesTop(Zone.S));
        assertFalse(StudioGeometry.anchorMovesTop(Zone.MOVE));
    }

    @Test
    @DisplayName("滚轮缩放以指针为锚：指针所指的相对位置缩放后不动")
    void scaledAroundKeepsPivot() {
        // 指针在矩形正中：等价于围绕中心缩放。
        Rect center = StudioGeometry.scaledAround(R, 250, 260, 1.5);
        assertEquals(250, center.x + center.width * .5, 1e-9);
        assertEquals(260, center.y + center.height * .5, 1e-9);
        assertEquals(450, center.width, 1e-9);

        // 指针在左上角：左上角不动，矩形往右下长。
        // 左沿不动 = 100，宽 300×2 = 600，于是右沿 = 100 + 600 = 700。
        Rect corner = StudioGeometry.scaledAround(R, 100, 200, 2);
        assertEquals(100, corner.x, 1e-9);
        assertEquals(200, corner.y, 1e-9);
        assertEquals(600, corner.width, 1e-9);
        assertEquals(240, corner.height, 1e-9);
        assertEquals(700, corner.right(), 1e-9);
        assertEquals(440, corner.bottom(), 1e-9);

        // 指针在右下角：右下角不动，矩形往左上长。
        // 右沿仍是 400（不动的是角，不是边往外推）；左沿 = 400 − 600。
        Rect far = StudioGeometry.scaledAround(R, 400, 320, 2);
        assertEquals(400, far.right(), 1e-9);
        assertEquals(320, far.bottom(), 1e-9);
        assertEquals(-200, far.x, 1e-9);
        assertEquals(80, far.y, 1e-9);

        // 指针在四分之一处：那个归一化点缩放后仍落在指针上。
        Rect quarter = StudioGeometry.scaledAround(R, 175, 230, .5);
        assertEquals(175, quarter.x + quarter.width * .25, 1e-9);
        assertEquals(230, quarter.y + quarter.height * .25, 1e-9);
    }

    @Test
    @DisplayName("缩放 1 倍是恒等变换")
    void scaledAroundIdentity() {
        Rect same = StudioGeometry.scaledAround(R, 333, 444, 1);
        assertEquals(R.x, same.x, 1e-9);
        assertEquals(R.y, same.y, 1e-9);
        assertEquals(R.width, same.width, 1e-9);
        assertEquals(R.height, same.height, 1e-9);
    }

    @Test
    @DisplayName("吸附是弱磁吸：贴近时朝目标走一部分但走不满，离开阈值后完全不干扰")
    void snapIsSoft() {
        // 距离 3：从 103 朝 100 走 35%，即 103 − 3×0.35 = 101.95，还差 1.95 没走到 —— 没有硬跳。
        // 这个比例与既有 HudOverlayStage.SNAP_STRENGTH 同值（value + delta × 0.35），口径一致。
        double[] near = StudioGeometry.snap(103, new double[] {100}, 8, Double.NaN);
        assertEquals(100, near[1], 0);
        assertEquals(103 - 3 * .35, near[0], 1e-9);

        // 验证的确实是「朝目标走一部分」：结果必须落在原值和目标之间，两侧都不贴。
        assertTrue(near[0] > 100 && near[0] < 103);

        // 反方向同理：从下方朝上方走 35%。
        assertEquals(97 + 3 * .35, StudioGeometry.snap(97, new double[] {100}, 8, Double.NaN)[0], 1e-9);

        // 贴到 1 像素以内才完全吸附。
        assertEquals(100, StudioGeometry.snap(100.5, new double[] {100}, 8, Double.NaN)[0], 0);
        assertEquals(100, StudioGeometry.snap(99.4, new double[] {100}, 8, Double.NaN)[0], 0);
        // 刚好 1 像素：按 <= 1 算，完全吸附。
        assertEquals(100, StudioGeometry.snap(101, new double[] {100}, 8, Double.NaN)[0], 0);

        // 超过阈值：原值返回，且不报告命中。
        double[] far = StudioGeometry.snap(109, new double[] {100}, 8, Double.NaN);
        assertEquals(109, far[0], 0);
        assertTrue(Double.isNaN(far[1]));

        // 排除项不参与：用来跳过「自己刚对齐的那条线」。
        double[] excluded = StudioGeometry.snap(103, new double[] {100, 104}, 8, 100);
        assertEquals(104, excluded[1], 0);
    }

    @Test
    @DisplayName("吸附候选里的 NaN 被跳过，不会把结果带成 NaN")
    void snapIgnoresNaN() {
        double[] result = StudioGeometry.snap(500, new double[] {Double.NaN, 502, Double.NaN}, 8, Double.NaN);
        assertEquals(502, result[1], 0);
        assertFalse(Double.isNaN(result[0]));
    }

    @Test
    @DisplayName("把手矩形：能改宽高的块 8 个，只能整体缩放的块 4 个角")
    void handleCountFollowsCapability() {
        List<double[]> lyrics = StudioGeometry.handleRects(R, 10, HudItem.LYRICS);
        List<double[]> info = StudioGeometry.handleRects(R, 10, HudItem.INFO);
        assertEquals(8, lyrics.size());
        assertEquals(4, info.size());
        // 四角把手的中心正好落在矩形的四个角上。
        assertEquals(100, lyrics.get(0)[0] + 5, 1e-9);
        assertEquals(200, lyrics.get(0)[1] + 5, 1e-9);
        assertEquals(400, lyrics.get(3)[0] + 5, 1e-9);
        assertEquals(320, lyrics.get(3)[1] + 5, 1e-9);
    }

    @Test
    @DisplayName("把手边长随缩放变化但夹在 8..14")
    void handleSizeIsClamped() {
        assertEquals(8, StudioGeometry.handleSize(.2), 0);
        assertEquals(10, StudioGeometry.handleSize(1), 0);
        assertEquals(12, StudioGeometry.handleSize(1.2), 0);
        assertEquals(14, StudioGeometry.handleSize(5), 0);
    }
}

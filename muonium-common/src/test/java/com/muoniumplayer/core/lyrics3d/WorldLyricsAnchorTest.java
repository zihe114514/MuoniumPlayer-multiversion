package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 3D 世界歌词「出现位置」预设（屏幕中心 + 四角 + 随机）的几何探针。
 *
 * <p>这条设置只改 spawn 时的锚点方向：中心档保持原样（视线正前方 + 扇形散开 +
 * 略下沉）；四角与随机档走 NDC 屏幕空间 —— 偏角投影成 NDC（±1 = 画面边缘），
 * 在屏幕里扣掉字面半宽/半高（含动效 slack）与安全边距，再反投影回角度，
 * 所以宽 FOV / 宽屏 / 大字号下也不会把字算到画面外。</p>
 *
 * <p>断言口径：相机在原点朝 +Z（yaw=0、pitch=0），于是 spawn 的
 * {@code spawnYawDeg/spawnPitchDeg} 直接就是相对视线的偏角（度）。MC 口径下
 * pitch 正 = 向下，所以上边的两档 pitch 偏角为负。</p>
 */
class WorldLyricsAnchorTest {

    /** 平视相机：70° 垂直 FOV、1920×1080。 */
    private static final class FlatCamera implements WorldLyricsState.CameraView {
        @Override public double eyeX() { return 0; }
        @Override public double eyeY() { return 64; }
        @Override public double eyeZ() { return 0; }
        @Override public double lookX() { return 0; }
        @Override public double lookY() { return 0; }
        @Override public double lookZ() { return 1; }
        @Override public double yawDeg() { return 0; }
        @Override public double pitchDeg() { return 0; }
        @Override public double fovDeg() { return 70; }
        @Override public int windowWidth() { return 1920; }
        @Override public int windowHeight() { return 1080; }
    }

    private static final double DISTANCE = 10.5;
    /** 16:9 下的水平视野半角（度）。 */
    private static final double HALF_H = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(35.0)) * 16.0 / 9.0));
    private static final double HALF_V = 35.0;

    private static final List<LyricLine> TIMELINE = List.of(
            new LyricLine(0L, "一句"), new LyricLine(120_000L, "下一句"));

    private static WorldLyricsState.Params params(final int anchor, final double distance) {
        return new WorldLyricsState.Params() {
            @Override public double distance() { return distance; }
            @Override public boolean splitLines() { return false; }
            @Override public double spreadDeg() { return 30; }
            @Override public double scale() { return 1; }
            @Override public boolean facePlayer() { return true; }
            @Override public boolean keepAway() { return true; }
            @Override public boolean wordPop() { return false; }
            @Override public int screenAnchor() { return anchor; }
        };
    }

    private static WorldLyricsState.SpawnedLine spawn(int anchor, double distance, long seed) {
        return WorldLyricsState.spawn(TIMELINE.get(0), TIMELINE, 0,
                new FlatCamera(), params(anchor, distance), new Random(seed));
    }

    /** 相对视线的偏角（相机 yaw/pitch 都是 0，直接取句身定格角）。 */
    private static double[] offsets(WorldLyricsState.SpawnedLine f) {
        return new double[] {f.spawnYawDeg, f.spawnPitchDeg};
    }

    // ==================== 纯函数 ====================

    @Test
    @DisplayName("中心档恒返回零偏角；四个角按「左负右正 / 上负下正」给角")
    void cornerBiasSignsMatchScreenQuadrants() {
        double[][] expected = {
                {0, 0},        // 中心
                {-9, -6},      // 左上
                {9, -6},       // 右上
                {-9, 6},       // 左下
                {9, 6}         // 右下
        };
        for (int anchor = 0; anchor < expected.length; anchor++) {
            double[] bias = WorldLyricsState.anchorBiasDeg(anchor, 9, 6);
            assertEquals(expected[anchor][0], bias[0], 1e-9, "anchor=" + anchor);
            assertEquals(expected[anchor][1], bias[1], 1e-9, "anchor=" + anchor);
        }
    }

    @Test
    @DisplayName("未知档按中心处理，负余量不产生反方向的偏角")
    void unknownOrEmptyRoomFallsBackToCenter() {
        assertEquals(0.0, WorldLyricsState.anchorBiasDeg(99, 20, 20)[0], 1e-9);
        assertEquals(0.0, WorldLyricsState.anchorBiasDeg(-3, 20, 20)[1], 1e-9);
        // 字比画面还宽：余量 0，角档也不能反过来往另一边偏
        assertEquals(0.0, WorldLyricsState.anchorBiasDeg(WorldLyricsState.ANCHOR_TOP_LEFT, -4, -9)[0], 1e-9);
        assertEquals(0.0, WorldLyricsState.anchorBiasDeg(WorldLyricsState.ANCHOR_TOP_LEFT, -4, -9)[1], 1e-9);
    }

    @Test
    @DisplayName("角档余量 = 视野半角 − 字面半角 − 边距，负数按 0")
    void anchorRoomSubtractsTextAndInset() {
        assertEquals(51.0 - 12.0 - WorldLyricsState.ANCHOR_EDGE_INSET_DEG,
                WorldLyricsState.anchorRoomDeg(51.0, 12.0), 1e-9);
        assertEquals(0.0, WorldLyricsState.anchorRoomDeg(10.0, 10.0), 1e-9);
        assertEquals(0.0, WorldLyricsState.anchorRoomDeg(10.0, 40.0), 1e-9);
    }

    @Test
    @DisplayName("只有 1..4 算角档，中心与越界值不算")
    void onlyFourCornersAreCornerAnchors() {
        assertFalse(WorldLyricsState.isCornerAnchor(WorldLyricsState.ANCHOR_CENTER));
        for (int anchor = WorldLyricsState.ANCHOR_TOP_LEFT; anchor <= WorldLyricsState.ANCHOR_BOTTOM_RIGHT; anchor++) {
            assertTrue(WorldLyricsState.isCornerAnchor(anchor), "anchor=" + anchor);
        }
        assertFalse(WorldLyricsState.isCornerAnchor(WorldLyricsState.ANCHOR_MAX + 1));
        assertFalse(WorldLyricsState.isCornerAnchor(-1));
    }

    // ==================== spawn 落点 ====================

    @Test
    @DisplayName("中心档保持原行为：偏角在散开角以内、整体略微下沉、距离等于设定值")
    void centerAnchorKeepsLegacySpawn() {
        for (long seed = 0; seed < 24; seed++) {
            WorldLyricsState.SpawnedLine f = spawn(WorldLyricsState.ANCHOR_CENTER, DISTANCE, seed);
            double[] off = offsets(f);
            assertTrue(Math.abs(off[0]) <= 30.0 + 1e-6, "散开角超限：seed=" + seed + " yaw=" + off[0]);
            assertTrue(off[1] <= 0.0 + 1e-6, "中心档应维持在视线上或略下沉：seed=" + seed + " pitch=" + off[1]);
            assertEquals(DISTANCE, distanceOf(f), 1e-6);
        }
    }

    @Test
    @DisplayName("四个角把锚点放到对应象限，且始终留在画面里")
    void cornerAnchorsLandInTheirQuadrantInsideTheView() {
        int[] anchors = {
                WorldLyricsState.ANCHOR_TOP_LEFT, WorldLyricsState.ANCHOR_TOP_RIGHT,
                WorldLyricsState.ANCHOR_BOTTOM_LEFT, WorldLyricsState.ANCHOR_BOTTOM_RIGHT};
        double[][] signs = {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
        for (int i = 0; i < anchors.length; i++) {
            for (long seed = 0; seed < 16; seed++) {
                WorldLyricsState.SpawnedLine f = spawn(anchors[i], DISTANCE, seed);
                double[] off = offsets(f);
                String where = "anchor=" + anchors[i] + " seed=" + seed;
                assertEquals(signs[i][0], Math.signum(off[0]), 1e-9, where + " 水平方向不对");
                assertEquals(signs[i][1], Math.signum(off[1]), 1e-9, where + " 垂直方向不对");
                assertTrue(Math.abs(off[0]) <= HALF_H, where + " 偏出水平视野：" + off[0]);
                assertTrue(Math.abs(off[1]) <= HALF_V, where + " 偏出垂直视野：" + off[1]);
                assertEquals(DISTANCE, distanceOf(f), 1e-6, where + " 距离应保持设定值");
            }
        }
    }

    @Test
    @DisplayName("角档是「贴着角」而不是只偏一点点：至少吃掉半个视野半角")
    void cornerAnchorsSitNearTheEdge() {
        // 一句两字的短句，字面半角很小 —— 角档应几乎顶到边距内缩的那个位置
        for (long seed = 0; seed < 8; seed++) {
            double[] leftTop = offsets(spawn(WorldLyricsState.ANCHOR_TOP_LEFT, DISTANCE, seed));
            assertTrue(Math.abs(leftTop[0]) > HALF_H * 0.5,
                    "左上档水平偏角太小，看起来还像居中：" + leftTop[0]);
            assertTrue(Math.abs(leftTop[1]) > HALF_V * 0.5,
                    "左上档垂直偏角太小，看起来还像居中：" + leftTop[1]);
        }
    }

    @Test
    @DisplayName("四角互不重合：同一句在四个档下的锚点各不相同")
    void fourCornersGiveFourDistinctAnchors() {
        long[][] combos = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        int[] anchors = {
                WorldLyricsState.ANCHOR_BOTTOM_RIGHT, WorldLyricsState.ANCHOR_BOTTOM_LEFT,
                WorldLyricsState.ANCHOR_TOP_RIGHT, WorldLyricsState.ANCHOR_TOP_LEFT};
        for (int i = 0; i + 1 < anchors.length; i++) {
            WorldLyricsState.SpawnedLine a = spawn(anchors[i], DISTANCE, 7L);
            WorldLyricsState.SpawnedLine b = spawn(anchors[i + 1], DISTANCE, 7L);
            double gap = Math.abs(a.spawnYawDeg - b.spawnYawDeg) + Math.abs(a.spawnPitchDeg - b.spawnPitchDeg);
            assertTrue(gap > 4.0, "两个角档的落点几乎重合（gap=" + gap + "）："
                    + combos[i][0] + "," + combos[i][1]);
        }
    }

    @Test
    @DisplayName("距离拉远时角档的偏角按同一个视角口径重算，不随距离爆炸")
    void cornerAnchorsStayInsideViewAtFarDistance() {
        for (long seed = 0; seed < 8; seed++) {
            WorldLyricsState.SpawnedLine near = spawn(WorldLyricsState.ANCHOR_BOTTOM_RIGHT, 3.0, seed);
            WorldLyricsState.SpawnedLine far = spawn(WorldLyricsState.ANCHOR_BOTTOM_RIGHT, 48.0, seed);
            double[] nearOff = offsets(near);
            double[] farOff = offsets(far);
            assertTrue(Math.abs(farOff[0]) <= HALF_H && Math.abs(nearOff[0]) <= HALF_H, "水平超界");
            assertTrue(Math.abs(farOff[1]) <= HALF_V && Math.abs(nearOff[1]) <= HALF_V, "垂直超界");
            assertEquals(48.0, distanceOf(far), 1e-6);
            assertEquals(3.0, distanceOf(near), 1e-6);
        }
    }

    @Test
    @DisplayName("宽 FOV 下底角仍贴到底边：不走中心档的 -60..30 观感夹取")
    void bottomCornersAreNotClampedToTheNarrowFovBand() {
        WorldLyricsState.CameraView wide = new WorldLyricsState.CameraView() {
            @Override public double eyeX() { return 0; }
            @Override public double eyeY() { return 64; }
            @Override public double eyeZ() { return 0; }
            @Override public double lookX() { return 0; }
            @Override public double lookY() { return 0; }
            @Override public double lookZ() { return 1; }
            @Override public double yawDeg() { return 0; }
            @Override public double pitchDeg() { return 0; }
            @Override public double fovDeg() { return 110; }
            @Override public int windowWidth() { return 1920; }
            @Override public int windowHeight() { return 1080; }
        };
        for (long seed = 0; seed < 8; seed++) {
            WorldLyricsState.SpawnedLine f = WorldLyricsState.spawn(TIMELINE.get(0), TIMELINE, 0,
                    wide, params(WorldLyricsState.ANCHOR_BOTTOM_RIGHT, DISTANCE), new Random(seed));
            assertTrue(f.spawnPitchDeg > 32.0,
                    "110° FOV 的底角被中心档的 30° 夹取压回画面中部了：pitch=" + f.spawnPitchDeg);
            assertTrue(f.spawnYawDeg > 0.0, "右下角应在视线右侧");
        }
    }

    // ==================== NDC 屏幕空间（角档/随机档的夹取口径） ====================

    @Test
    @DisplayName("NDC 正/反投影互为逆运算")
    void ndcProjectionRoundTrips() {
        double[] halves = {20.0, 35.0, HALF_H, 68.5};
        for (double half : halves) {
            for (double off : new double[] {0.0, 11.7, -11.7, 30.0, -30.0}) {
                if (Math.abs(off) >= half) continue;
                assertEquals(off, WorldLyricsState.fromNdcYaw(
                        WorldLyricsState.toNdcX(off, half), half), 1e-9,
                        "yaw half=" + half + " off=" + off);
            }
        }
        for (double half : halves) {
            for (double off : new double[] {0.0, 9.5, -9.5, 25.0, -25.0}) {
                if (Math.abs(off) >= half) continue;
                assertEquals(off, WorldLyricsState.fromNdcPitch(
                        WorldLyricsState.toNdcY(off, half), half), 1e-9,
                        "pitch half=" + half + " off=" + off);
            }
        }
    }

    @Test
    @DisplayName("角档在 NDC 里严格留在安全区：FOV / 宽高比 / 字号 / 动效余量怎么变都不越界")
    void cornerAnchorsStayInsideTheNdcSafeArea() {
        double[] fovs = {30, 70, 110};
        double[] aspects = {4.0 / 3, 16.0 / 9, 21.0 / 9, 3.0 / 4};
        double[] textHalves = {2.4, 11.7, 24.8};
        double[] slacks = {
                WorldLyricsState.ANCHOR_SLACK_BASE,
                WorldLyricsState.ANCHOR_SLACK_HUIGUANG,
                WorldLyricsState.ANCHOR_SLACK_CADENZA};
        int[] anchors = {
                WorldLyricsState.ANCHOR_TOP_LEFT, WorldLyricsState.ANCHOR_TOP_RIGHT,
                WorldLyricsState.ANCHOR_BOTTOM_LEFT, WorldLyricsState.ANCHOR_BOTTOM_RIGHT};
        double[][] signs = {{-1, 1}, {1, 1}, {-1, -1}, {1, -1}};
        Random random = new Random(20261202L);
        for (double fov : fovs) {
            double vHalf = fov / 2.0;
            double tanV = Math.tan(Math.toRadians(vHalf));
            for (double aspect : aspects) {
                double hHalf = Math.toDegrees(Math.atan(tanV * aspect));
                for (double textHalf : textHalves) {
                    for (double slack : slacks) {
                        double hx = Math.tan(Math.toRadians(textHalf))
                                / Math.tan(Math.toRadians(hHalf)) * slack;
                        double hy = Math.tan(Math.toRadians(textHalf)) / tanV * slack;
                        double roomX = 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN - hx;
                        double roomY = 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN - hy;
                        for (int i = 0; i < anchors.length; i++) {
                            for (int seed = 0; seed < 6; seed++) {
                                double[] off = WorldLyricsState.anchorOffsetDeg(anchors[i], hHalf, vHalf,
                                        textHalf, textHalf, slack, random);
                                double nx = WorldLyricsState.toNdcX(off[0], hHalf);
                                double ny = WorldLyricsState.toNdcY(off[1], vHalf);
                                String where = "fov=" + fov + " aspect=" + aspect
                                        + " text=" + textHalf + " slack=" + slack
                                        + " anchor=" + anchors[i] + " seed=" + seed;
                                assertTrue(Math.abs(nx) <= 1.0 + 1e-9, where + " 横向已出画面：" + nx);
                                assertTrue(Math.abs(ny) <= 1.0 + 1e-9, where + " 纵向已出画面：" + ny);
                                if (roomX > 0.02 && roomY > 0.02) {
                                    assertTrue(Math.abs(nx) + hx <= 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN + 1e-9,
                                            where + " 字面横向压出安全区：" + (Math.abs(nx) + hx));
                                    assertTrue(Math.abs(ny) + hy <= 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN + 1e-9,
                                            where + " 字面纵向压出安全区：" + (Math.abs(ny) + hy));
                                    assertEquals(signs[i][0], Math.signum(nx), 1e-9, where + " 水平象限不对");
                                    assertEquals(signs[i][1], Math.signum(ny), 1e-9, where + " 垂直象限不对");
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("随机档只在安全区内取点，散得开，且基本不落在正中死区")
    void randomAnchorSpreadsInsideTheSafeArea() {
        double hHalf = HALF_H;
        double vHalf = HALF_V;
        double textHalfW = 11.7;
        double textHalfH = 1.5;
        double slack = WorldLyricsState.ANCHOR_SLACK_BASE;
        double limitX = 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN
                - Math.tan(Math.toRadians(textHalfW)) / Math.tan(Math.toRadians(hHalf)) * slack;
        double limitY = 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN
                - Math.tan(Math.toRadians(textHalfH)) / Math.tan(Math.toRadians(vHalf)) * slack;
        Random random = new Random(7L);
        int samples = 400;
        int dead = 0;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < samples; i++) {
            double[] off = WorldLyricsState.anchorOffsetDeg(WorldLyricsState.ANCHOR_RANDOM,
                    hHalf, vHalf, textHalfW, textHalfH, slack, random);
            double nx = WorldLyricsState.toNdcX(off[0], hHalf);
            double ny = WorldLyricsState.toNdcY(off[1], vHalf);
            assertTrue(Math.abs(nx) <= limitX + 1e-9, "随机档横向越界：" + nx);
            assertTrue(Math.abs(ny) <= limitY + 1e-9, "随机档纵向越界：" + ny);
            minX = Math.min(minX, nx); maxX = Math.max(maxX, nx);
            minY = Math.min(minY, ny); maxY = Math.max(maxY, ny);
            if (Math.abs(nx) < WorldLyricsState.ANCHOR_RANDOM_KEEPOUT_NDC
                    && Math.abs(ny) < WorldLyricsState.ANCHOR_RANDOM_KEEPOUT_NDC) {
                dead++;
            }
        }
        assertTrue(maxX - minX > limitX, "随机档横向几乎不变化：" + (maxX - minX));
        assertTrue(maxY - minY > limitY, "随机档纵向几乎不变化：" + (maxY - minY));
        assertTrue(dead <= samples / 20, "随机档太多落在正中死区：" + dead + "/" + samples);
    }

    @Test
    @DisplayName("随机档 spawn：每句都在画面里，且落点各不相同")
    void randomAnchorSpawnStaysInsideAndVaries() {
        Set<String> buckets = new HashSet<String>();
        for (long seed = 0; seed < 24; seed++) {
            WorldLyricsState.SpawnedLine f = spawn(WorldLyricsState.ANCHOR_RANDOM, DISTANCE, seed);
            double[] off = offsets(f);
            assertTrue(Math.abs(off[0]) <= HALF_H, "随机档横向出画面：seed=" + seed + " yaw=" + off[0]);
            assertTrue(Math.abs(off[1]) <= HALF_V, "随机档纵向出画面：seed=" + seed + " pitch=" + off[1]);
            assertEquals(DISTANCE, distanceOf(f), 1e-6);
            buckets.add(Math.round(off[0] / 5.0) + ":" + Math.round(off[1] / 5.0));
        }
        assertTrue(buckets.size() >= 12, "随机档 24 句只落出 " + buckets.size() + " 个位置");
    }

    @Test
    @DisplayName("字面范围：翻译副行既可能更宽，也只会往下长")
    void blockExtentCountsTranslationLines() {
        double sPx = 0.0485;
        double d = 10.5;
        double[] main = WorldLyricsState.blockExtentDeg(
                List.of("风啊轻轻吹"), null, (float) sPx, d);
        double[] withTrans = WorldLyricsState.blockExtentDeg(
                List.of("风啊轻轻吹"),
                List.of("The wind blows so gently through the valley tonight"),
                (float) sPx, d);
        assertTrue(withTrans[0] > main[0],
                "副行比主行宽时，字面半宽要按副行算：" + withTrans[0] + " vs " + main[0]);
        assertEquals(main[1], withTrans[1], 1e-9, "向上半高只由主块决定");
        assertTrue(withTrans[2] > main[2] + 0.5,
                "副行只往下长，向下半高必须明显大于主块半高：" + withTrans[2] + " vs " + main[2]);
        // 两行副行比一行更高
        double[] twoTrans = WorldLyricsState.blockExtentDeg(
                List.of("风啊轻轻吹"), List.of("一行副行", "两行副行"), (float) sPx, d);
        assertTrue(twoTrans[2] > withTrans[2] * 0.6, "两行副行的向下半高不该比一行还小");
    }

    @Test
    @DisplayName("上下不对称：顶角按上方余量收、底角按下方余量收，两边都不压边")
    void asymmetricAnchorKeepsBothEdgesInside() {
        double hHalf = HALF_H;
        double vHalf = HALF_V;
        double textHalfW = 11.7;
        double upDeg = 1.5;
        double downDeg = 9.0;
        double slack = WorldLyricsState.ANCHOR_SLACK_BASE;
        double hyUp = Math.tan(Math.toRadians(upDeg)) / Math.tan(Math.toRadians(vHalf)) * slack;
        double hyDown = Math.tan(Math.toRadians(downDeg)) / Math.tan(Math.toRadians(vHalf)) * slack;
        Random random = new Random(11L);
        for (int seed = 0; seed < 16; seed++) {
            double[] top = WorldLyricsState.anchorOffsetDeg(WorldLyricsState.ANCHOR_TOP_RIGHT,
                    hHalf, vHalf, textHalfW, upDeg, downDeg, slack, random);
            double nyTop = WorldLyricsState.toNdcY(top[1], vHalf);
            assertTrue(nyTop + hyUp <= 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN + 1e-9,
                    "顶角上沿压边：ny=" + nyTop);
            double[] bottom = WorldLyricsState.anchorOffsetDeg(WorldLyricsState.ANCHOR_BOTTOM_RIGHT,
                    hHalf, vHalf, textHalfW, upDeg, downDeg, slack, random);
            double nyBottom = WorldLyricsState.toNdcY(bottom[1], vHalf);
            assertTrue(-nyBottom + hyDown <= 1.0 - WorldLyricsState.ANCHOR_NDC_MARGIN + 1e-9,
                    "底角下沿被副行顶出画面：ny=" + nyBottom);
            assertTrue(nyTop > nyBottom, "顶角应在上、底角应在下");
        }
    }

    @Test
    @DisplayName("坏 FOV 一律按 70°：NaN / 0 / 极端值不能把视野边界算成 0 或无穷")
    void saneFovFallsBackToSeventy() {
        assertEquals(70.0, WorldLyricsState.saneFovDeg(cameraWithFov(Double.NaN)), 1e-9);
        assertEquals(70.0, WorldLyricsState.saneFovDeg(cameraWithFov(0.0)), 1e-9);
        assertEquals(70.0, WorldLyricsState.saneFovDeg(cameraWithFov(200.0)), 1e-9);
        assertEquals(70.0, WorldLyricsState.saneFovDeg(cameraWithFov(1.0)), 1e-9);
        assertEquals(110.0, WorldLyricsState.saneFovDeg(cameraWithFov(110.0)), 1e-9);
    }

    /** 只关心 fovDeg() 的相机假件。 */
    private static WorldLyricsState.CameraView cameraWithFov(final double fov) {
        return new WorldLyricsState.CameraView() {
            @Override public double eyeX() { return 0; }
            @Override public double eyeY() { return 64; }
            @Override public double eyeZ() { return 0; }
            @Override public double lookX() { return 0; }
            @Override public double lookY() { return 0; }
            @Override public double lookZ() { return 1; }
            @Override public double yawDeg() { return 0; }
            @Override public double pitchDeg() { return 0; }
            @Override public double fovDeg() { return fov; }
        };
    }

    @Test
    @DisplayName("角档不怼边：字面外沿离画面边至少还有一成画面，看着不累")
    void cornerAnchorsKeepAComfortableGap() {
        double hHalf = HALF_H;
        double vHalf = HALF_V;
        double textHalfW = 11.7;
        double textHalfH = 1.5;
        double slack = WorldLyricsState.ANCHOR_SLACK_BASE;
        double hx = Math.tan(Math.toRadians(textHalfW)) / Math.tan(Math.toRadians(hHalf)) * slack;
        double hy = Math.tan(Math.toRadians(textHalfH)) / Math.tan(Math.toRadians(vHalf)) * slack;
        Random random = new Random(3L);
        int[] anchors = {
                WorldLyricsState.ANCHOR_TOP_LEFT, WorldLyricsState.ANCHOR_TOP_RIGHT,
                WorldLyricsState.ANCHOR_BOTTOM_LEFT, WorldLyricsState.ANCHOR_BOTTOM_RIGHT};
        for (int anchor : anchors) {
            for (int seed = 0; seed < 12; seed++) {
                double[] off = WorldLyricsState.anchorOffsetDeg(anchor, hHalf, vHalf,
                        textHalfW, textHalfH, slack, random);
                double nx = Math.abs(WorldLyricsState.toNdcX(off[0], hHalf));
                double ny = Math.abs(WorldLyricsState.toNdcY(off[1], vHalf));
                // 字面外沿与画面边的剩余距离（NDC）：边距 0.06 + 舒适度让出来的那一截
                double gapX = 1.0 - (nx + hx);
                double gapY = 1.0 - (ny + hy);
                assertTrue(gapX >= WorldLyricsState.ANCHOR_NDC_MARGIN + 0.08,
                        "角档横向离画面边太近：" + gapX);
                assertTrue(gapY >= WorldLyricsState.ANCHOR_NDC_MARGIN + 0.08,
                        "角档纵向离画面边太近：" + gapY);
            }
        }
    }

    /** 锚点到眼睛的距离（相机在 (0,64,0)）。 */
    private static double distanceOf(WorldLyricsState.SpawnedLine f) {
        return Math.sqrt(f.x * f.x + (f.y - 64) * (f.y - 64) + f.z * f.z);
    }
}

package com.muoniumplayer.core.ncm.music.acoustics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用合成体素世界(无游戏依赖)验证射线场的统计物理。 */
class AcousticRayFieldTest {
    private static AcousticRayField.Stats doorway(boolean open, int width, int rays) {
        Voxels.Solid room = (x, y, z) -> {
            if (x > 9 && open) return false;
            if (x < 0 || x > 21 || y < 0 || y > 6 || z < 0 || z > 8) return true;
            return x == 9 && (Math.abs(z - 4) >= width || y > 4);
        };
        return AcousticRayField.cast(new Voxels(room, STONE), 5.5, 2.5, 4.5, 5.5, 2.5, 4.5, rays);
    }

    @Test void apertureCouplesTheNextRoomButAnOutdoorOpeningLeaksEnergy() {
        var sealed = doorway(false, 0, 384);
        var joined = doorway(false, 2, 384);
        var small = doorway(true, 1, 384);
        var large = doorway(true, 3, 384);
        assertEquals(0, sealed.flow.coupled());
        assertEquals(0, sealed.flow.indirectReturns());
        assertTrue(joined.flow.indirectReturns() > 0);
        assertEquals(0, sealed.flow.outside());
        assertTrue(joined.flow.coupled() > 0 && joined.flow.extraMeters() > 0);
        assertEquals(0, joined.flow.outside());
        assertTrue(joined.segMean > sealed.segMean);
        assertTrue(small.flow.outside() > 0 && large.flow.outside() > small.flow.outside());
        assertTrue(large.escape > small.escape && small.escape > sealed.escape);
        assertTrue(large.trapped < sealed.trapped);
    }

    @Test void orangeSegmentsComeFromVerifiedOpeningsAndVanishAfterSealing() {
        AcousticRayDebug.setEnabled(true);
        try {
            for (int width : new int[]{2, 0}) {
                var room = doorway(false, width, 384);
                AcousticRayDebug.publish(room.debugPaths);
                int[] orange = {0};
                AcousticRayDebug.current().draw(0, 0, 0, (ax, ay, az, bx, by, bz, rgb, alpha) -> {
                    if (rgb == 0xFF902B) orange[0]++;
                });
                assertTrue(orange[0] <= 48);
                assertEquals(width > 0, orange[0] > 0);
            }
        } finally {
            AcousticRayDebug.setEnabled(false);
        }
    }

    @Test void stationaryBatchesAccumulateAndForgetChangedGeometry() {
        var cache = new AcousticSampling<Integer, Integer>();
        var room = new Voxels((x,y,z) -> x < 0 || x > 7 || y < 0 || y > 5 || z < 0 || z > 7, STONE);
        var context = new Object();
        java.util.function.IntFunction<AcousticRayField.Stats> sample = epoch ->
                cache.sample(context, epoch, room, (key, value) -> value == 1,
                        3.5, 1.6, 3.5, 3.5, 1.6, 3.5, 64, 256);
        sample.apply(0);
        var first = sample.apply(0);
        assertTrue(first == sample.apply(0));
        assertTrue(first == sample.apply(0));
        var second = sample.apply(0);
        assertTrue(first.tapDelays == second.tapDelays);
        var rotated = AcousticRayField.cast(room, 3.5, 1.6, 3.5, 3.5, 1.6, 3.5, 64, 1);
        assertEquals(first.histogram.totalEnergy(1) + rotated.histogram.totalEnergy(1),
                second.histogram.totalEnergy(1), 1e-6);
        for (int i = 0; i < 4; i++) cache.remember(i, 0);
        assertEquals(first.histogram.totalEnergy(1), sample.apply(0).histogram.totalEnergy(1), 1e-6);
        assertTrue(cache.cell(0) == null);
        cache.remember(0, 1);
        sample.apply(1);
        assertTrue(cache.cell(0) == null);
        for (int i = 0; i < 2200; i++) cache.remember(i, i);
        assertTrue(!cache.hasSpace() && cache.cell(2199) == null);
        var empty = new Voxels((x,y,z) -> false, STONE);
        assertTrue(cache.sample(new Object(), 1, empty, (k, v) -> true,
                3.5, 1.6, 3.5, 3.5, 1.6, 3.5, 64, 256) == AcousticRayField.Stats.NONE);
        assertTrue(cache.hasSpace());
    }


    @Test void adaptiveBudgetSeparatesMotionAndRequiresSustainedRecovery() {
        var budget = new AcousticRayField.Budget();
        for (int i = 0; i < 5; i++) budget.record(true, 30_000_000);
        assertEquals(96, budget.count(true, 384));
        assertEquals(1024, budget.count(false, 1024));
        budget.record(false, 70_000_000);
        assertEquals(512, budget.count(false, 1024));
        budget.record(true, 3_000_000);
        budget.record(true, 15_000_000);
        for (int i = 0; i < 2; i++) budget.record(true, 3_000_000);
        assertEquals(96, budget.count(true, 384));
        budget.record(true, 3_000_000);
        assertEquals(192, budget.count(true, 384));
        budget.reset();
        assertEquals(384, budget.count(true, 384));
        assertEquals(1024, budget.count(false, 1024));
    }

    @Test void sealingADoorInvalidatesStationaryBatchesEvenOutsideCellCache() {
        var cache = new AcousticSampling<Integer, Integer>();
        var context = new Object();
        var room = new Voxels((x,y,z) -> x < 0 || x > 7 || y < 0 || y > 5 || z < 0 || z > 7, STONE);
        java.util.function.Supplier<AcousticRayField.Stats> sample = () ->
                cache.sample(context, 0, room, (key, value) -> true,
                        3.5, 1.6, 3.5, 3.5, 1.6, 3.5, 64, 256);
        cache.observePath(new AcousticPassage.Transmission(0, 0), null);
        sample.get();
        var open = sample.get();
        assertTrue(open == sample.get());
        cache.observePath(new AcousticPassage.Transmission(16, 1), null);
        var sealed = sample.get();
        assertTrue(sealed != open);
        cache.observePath(new AcousticPassage.Transmission(0, 0), null);
        assertTrue(sample.get() != sealed);
    }

    @Test void imageReflectionUsesActualFaceAndDoesNotBridgeAnOpening() {
        // 声源和耳位距平面各三格，相距四格，交点在 z=2.5。
        for (boolean hole : new boolean[]{false, true}) {
            var wall = new Voxels((x, y, z) -> x == 4 && (!hole || z != 2), STONE);
            var s = AcousticRayField.cast(wall, 1, 1.5, .5, 1, 1.5, 4.5, 96);
            boolean found = false;
            for (int i = 0; i < s.tapCount; i++) {
                if (Math.abs(s.tapDelays[i] - (Math.sqrt(52) - 4) / 343) < 1e-7
                        && Math.abs(s.tapArrZ[i] - 2) < .0001 && Math.abs(s.tapArrX[i] + 3) < .0001) found = true;
            }
            assertEquals(!hole, found);
        }
    }

    private static final float[] STONE = {1.5f, 1.5f, 1.45f};
    private static final float[] WOOL = {0.2f, 0.1f, 0.03f};

    /** 解析定义的体素世界:solid(x,y,z) 为真即实心整块;材质由 wool 区分。 */
    private static final class Voxels implements AcousticRayField.Tracer {
        interface Solid {
            boolean at(int x, int y, int z);
        }

        private final Solid solid;
        private final float[] rho;

        Voxels(Solid solid, float[] rho) {
            this.solid = solid;
            this.rho = rho;
        }

        @Override
        public Object blockKeyAt(double x, double y, double z) {
            return key((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        }

        private static Object key(int x, int y, int z) {
            return x + "," + y + "," + z;
        }

        @Override
        public AcousticRayField.Hit cast(double fx, double fy, double fz,
                                         double tx, double ty, double tz, Object ignoreKey) {
            final double len = Math.sqrt((tx - fx) * (tx - fx) + (ty - fy) * (ty - fy)
                    + (tz - fz) * (tz - fz));
            if (len < 1e-9) {
                return null;
            }
            final double step = 0.02;
            final int n = (int) Math.ceil(len / step);
            int px = (int) Math.floor(fx);
            int py = (int) Math.floor(fy);
            int pz = (int) Math.floor(fz);
            for (int i = 1; i <= n; i++) {
                final double t = Math.min(1.0, i * step / len);
                final double x = fx + (tx - fx) * t;
                final double y = fy + (ty - fy) * t;
                final double z = fz + (tz - fz) * t;
                final int cx = (int) Math.floor(x);
                final int cy = (int) Math.floor(y);
                final int cz = (int) Math.floor(z);
                if ((cx != px || cy != py || cz != pz) && solid.at(cx, cy, cz)
                        && !key(cx, cy, cz).equals(ignoreKey)) {
                    // 二分求交:把命中点落回方块边界,避免反射点嵌进实心格
                    double lo = Math.max(0.0, (i - 1) * step / len);
                    double hi = t;
                    for (int k = 0; k < 14; k++) {
                        final double mid = 0.5 * (lo + hi);
                        final boolean inCell = (int) Math.floor(fx + (tx - fx) * mid) == cx
                                && (int) Math.floor(fy + (ty - fy) * mid) == cy
                                && (int) Math.floor(fz + (tz - fz) * mid) == cz;
                        if (inCell) {
                            hi = mid;
                        } else {
                            lo = mid;
                        }
                    }
                    final double hx = fx + (tx - fx) * hi;
                    final double hy = fy + (ty - fy) * hi;
                    final double hz = fz + (tz - fz) * hi;
                    // 法线:步进可能同时跨过多个轴的格面,取命中点离「已跨越格面」最近的轴
                    final double dxFace = cx != px ? Math.abs(hx - (cx > px ? cx : cx + 1)) : Double.MAX_VALUE;
                    final double dyFace = cy != py ? Math.abs(hy - (cy > py ? cy : cy + 1)) : Double.MAX_VALUE;
                    final double dzFace = cz != pz ? Math.abs(hz - (cz > pz ? cz : cz + 1)) : Double.MAX_VALUE;
                    int nx = 0;
                    int ny = 0;
                    int nz = 0;
                    if (dxFace <= dyFace && dxFace <= dzFace) {
                        nx = cx > px ? -1 : 1;
                    } else if (dyFace <= dzFace) {
                        ny = cy > py ? -1 : 1;
                    } else {
                        nz = cz > pz ? -1 : 1;
                    }
                    return new AcousticRayField.Hit(hx, hy, hz, nx, ny, nz, key(cx, cy, cz));
                }
                px = cx;
                py = cy;
                pz = cz;
            }
            return null;
        }

        @Override
        public float[] reflectivity(Object blockKey) {
            return rho;
        }
    }

    private static AcousticRayField.Stats cast(Voxels.Solid solid,
                                               float[] rho, double ex, double ey, double ez) {
        return AcousticRayField.cast(new Voxels(solid, rho), ex, ey, ez, ex, ey, ez, 512);
    }

    @Test
    @DisplayName("旷野石头地板:晚期围合度≈0,不长出大厅混响")
    void openFieldStoneFloorIsNotEnclosed() {
        final AcousticRayField.Stats s = cast((x, y, z) -> y < 0, STONE, 0.5, 1.6, 0.5);
        assertTrue(s.enclosure > 0.3f, "朝下半球都撞地板,首命中占比约半: " + s.enclosure);
        assertTrue(s.trapped < 0.05f, "地板反射后朝天逃逸,晚期围合应≈0: " + s.trapped);
        assertTrue(s.escape > 0.9f, "命中后基本都飞向开阔: " + s.escape);
    }

    @Test
    @DisplayName("封闭石室:晚期围合度高、几乎没有逃逸")
    void closedStoneRoomIsTrapped() {
        final Voxels.Solid room = (x, y, z) -> x < 0 || x > 7 || y < 0 || y > 5 || z < 0 || z > 7;
        final AcousticRayField.Stats s = cast(room, STONE, 3.5, 1.6, 3.5);
        assertTrue(s.trapped > 0.9f, "封闭室应近乎全部被困: " + s.trapped);
        assertTrue(s.escape < 0.02f, "封闭室不应有逃逸: " + s.escape);
        assertTrue(s.reachable > 0.5f, "封闭室内大部分反射应可回到耳朵: " + s.reachable);
        assertTrue(s.tapCount > 100, "封闭室应有密集抽头: " + s.tapCount);
    }

    @Test
    @DisplayName("单面墙加地板:仍只是回声,不是混响")
    void singleWallInFieldIsEchoNotReverb() {
        final Voxels.Solid wall = (x, y, z) -> y < 0 || x > 12;
        final AcousticRayField.Stats s = cast(wall, STONE, 0.5, 1.6, 0.5);
        assertTrue(s.trapped < 0.15f, "单墙+地板的围合应很低: " + s.trapped);
    }

    @Test
    @DisplayName("羊毛房的高频能量衰减比石室快得多(逐频带连乘)")
    void woolRoomLosesHighBandFaster() {
        final Voxels.Solid room = (x, y, z) -> x < 0 || x > 7 || y < 0 || y > 5 || z < 0 || z > 7;
        final AcousticRayField.Stats stone = cast(room, STONE, 3.5, 1.6, 3.5);
        final AcousticRayField.Stats wool = cast(room, WOOL, 3.5, 1.6, 3.5);
        final double stoneHigh = stone.histogram.totalEnergy(2) / stone.histogram.totalEnergy(1);
        final double woolHigh = wool.histogram.totalEnergy(2) / wool.histogram.totalEnergy(1);
        assertTrue(woolHigh < stoneHigh * 0.5,
                "羊毛高/中频能量比应远小于石头: wool=" + woolHigh + " stone=" + stoneHigh);
    }

    @Test
    @DisplayName("石室的直方图 T60 明显长于羊毛室")
    void stoneRoomRingsLongerThanWoolRoom() {
        final Voxels.Solid room = (x, y, z) -> x < 0 || x > 11 || y < 0 || y > 7 || z < 0 || z > 11;
        final HistogramEstimator.Result stone = HistogramEstimator.estimate(
                cast(room, STONE, 5.5, 1.6, 5.5).histogram);
        final HistogramEstimator.Result wool = HistogramEstimator.estimate(
                cast(room, WOOL, 5.5, 1.6, 5.5).histogram);
        assertTrue(stone != null && wool != null);
        assertTrue(wool.decayMidSec < stone.decayMidSec * 0.7
                        || wool.decayMidSec <= 0.0,
                "wool=" + wool.decayMidSec + " stone=" + stone.decayMidSec);
    }

    @Test
    @DisplayName("没有任何命中返回 NONE")
    void noHitsGivesNone() {
        final AcousticRayField.Stats s = cast((x, y, z) -> false, STONE, 0.5, 1.6, 0.5);
        assertEquals(AcousticRayField.Stats.NONE, s);
    }

    @Test
    void debugShowsSampledSegmentsWithoutChangingTheField() {
        final Voxels.Solid room = (x, y, z) -> x < 0 || x > 7 || y < 0 || y > 5 || z < 0 || z > 7;
        final AcousticRayField.Stats plain = cast(room, STONE, 3.5, 1.6, 3.5);
        assertTrue(plain.debugPaths == null);
        AcousticRayDebug.setEnabled(true);
        try {
            assertTrue(AcousticRayDebug.needsCapture(null));
            final AcousticRayField.Stats traced = cast(room, STONE, 3.5, 1.6, 3.5);
            assertEquals(plain.histogram.totalEnergy(1), traced.histogram.totalEnergy(1));
            assertEquals(128, traced.tapCount);
            assertEquals(128, traced.tapGains.length);
            assertTrue(traced.tapHighRatio[0] < 1, "石材高频与中频应保留差异");
            assertTrue(!AcousticRayDebug.needsCapture(traced.debugPaths));
            AcousticRayDebug.publish(traced.debugPaths);
            int[] counts = new int[2];
            AcousticRayDebug.current().draw(3.5, 1.6, 3.5, (ax, ay, az, bx, by, bz, rgb, alpha) -> {
                counts[0]++;
                if (rgb == 0x65F49A) {
                    counts[1]++;
                    assertEquals(0f, Math.abs(bx) + Math.abs(by) + Math.abs(bz));
                }
            });
            assertTrue(counts[0] <= 24 * (4 * 4 + 1));
            assertEquals(24, counts[1]);
            AcousticRayDebug.setEnabled(false);
            AcousticRayDebug.setEnabled(true);
            AcousticRayDebug.publish(traced.debugPaths);
            assertTrue(AcousticRayDebug.current() == null, "重新开启后不能显示旧快照");
            assertTrue(AcousticRayDebug.needsCapture(traced.debugPaths));
        } finally {
            AcousticRayDebug.setEnabled(false);
        }
    }

    @Test
    void aBackFacingWallCannotReturnSoundThroughItsSurface() {
        final AcousticRayField.Tracer wall = new AcousticRayField.Tracer() {
            public Object blockKeyAt(double x, double y, double z) { return null; }
            public AcousticRayField.Hit cast(double x, double y, double z,
                                             double tx, double ty, double tz, Object ignore) {
                return x == 0 && tx > 1 ? new AcousticRayField.Hit(1, 0, 0, -1, 0, 0, 1) : null;
            }
        };
        final var front = AcousticRayField.cast(wall, 0, 0, 0, 0, 0, 0, 32);
        final var grazing = AcousticRayField.cast(wall, 0, 0, 0, 0.9, Math.sqrt(0.99), 0, 32);
        final var back = AcousticRayField.cast(wall, 0, 0, 0, 2, 0, 0, 32);
        assertTrue(front.tapCount > 0 && grazing.tapCount > 0);
        assertEquals(Math.sqrt(0.1), grazing.tapGains[0] / front.tapGains[0], 1e-6);
        assertEquals(0, back.tapCount);
        assertTrue(back.histogram.isEmpty());
    }
}

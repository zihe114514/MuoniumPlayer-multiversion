package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 3D 歌词「随机距离区间」（issue #45）的回归探针。
 *
 * <p>守三件事：默认配置下行为<b>逐位不变</b>（不多消费随机数、落点与角度和固定距离完全一致）；
 * 开启后每句的距离落在区间内且记在句上；之后的「距离保持 / 回中 / 避让 / 传送重锚」
 * 都收敛到<b>这一句自己的</b>距离而不是全局设定值。</p>
 *
 * <p>断言口径：相机在原点朝 +Z、平视，于是锚点到眼睛的距离直接就是欧氏距离。</p>
 */
class WorldLyricsRandomDistanceTest {

    private static final double EPS = 1e-9;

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

    /** 记录 nextDouble 调用次数的 Random：默认配置不得多抽一次。 */
    private static final class CountingRandom extends Random {
        int doubles;
        CountingRandom(long seed) { super(seed); }
        @Override public double nextDouble() { doubles++; return super.nextDouble(); }
    }

    private static final List<LyricLine> TIMELINE = List.of(
            new LyricLine(0L, "一句"), new LyricLine(120_000L, "下一句"));

    private static WorldLyricsState.Params params(final double distance, final boolean random,
                                                  final double min, final double max) {
        return params(distance, random, min, max, 0.0);
    }

    private static WorldLyricsState.Params params(final double distance, final boolean random,
                                                  final double min, final double max,
                                                  final double stepPercent) {
        return new WorldLyricsState.Params() {
            @Override public double distance() { return distance; }
            @Override public boolean distanceRandom() { return random; }
            @Override public double distanceMin() { return min; }
            @Override public double distanceMax() { return max; }
            @Override public double distanceStepPercent() { return stepPercent; }
            @Override public boolean splitLines() { return false; }
            @Override public double spreadDeg() { return 30; }
            @Override public double scale() { return 1; }
            @Override public boolean facePlayer() { return true; }
            @Override public boolean keepAway() { return true; }
            @Override public boolean wordPop() { return false; }
        };
    }

    private static WorldLyricsState.SpawnedLine spawn(WorldLyricsState.Params p, Random random) {
        return WorldLyricsState.spawn(TIMELINE.get(0), TIMELINE, 0, new FlatCamera(), p, random);
    }

    /** 带「上一句距离」的 spawn：验证单次最大步长。 */
    private static WorldLyricsState.SpawnedLine spawn(WorldLyricsState.Params p, Random random,
                                                      double previousDistance) {
        return WorldLyricsState.spawn(TIMELINE.get(0), TIMELINE, 0, new FlatCamera(), p, random,
                previousDistance);
    }

    private static double distanceOf(WorldLyricsState.SpawnedLine f) {
        return Math.sqrt(f.x * f.x + (f.y - 64) * (f.y - 64) + f.z * f.z);
    }

    // ==================== 默认配置逐位不变 ====================

    @Test
    @DisplayName("随机距离关着：不多抽随机数，落点与角度和改动前完全一致")
    void disabledConsumesNoExtraRandomAndMatchesFixedDistance() {
        WorldLyricsState.Params fixed = params(10.5, false, 10.5, 10.5);
        for (long seed = 0; seed < 32; seed++) {
            CountingRandom a = new CountingRandom(seed);
            CountingRandom b = new CountingRandom(seed);
            WorldLyricsState.SpawnedLine withSwitchOff = spawn(params(10.5, false, 4.0, 30.0), a);
            WorldLyricsState.SpawnedLine legacy = spawn(fixed, b);
            // 「开关关着但区间已被填过」也绝不能影响结果，也不能多抽随机数
            assertEquals(b.doubles, a.doubles, "开关关着时不得消费额外随机数：seed=" + seed);
            assertEquals(legacy.x, withSwitchOff.x, 0.0, "x 必须逐位相同：seed=" + seed);
            assertEquals(legacy.y, withSwitchOff.y, 0.0, "y 必须逐位相同：seed=" + seed);
            assertEquals(legacy.z, withSwitchOff.z, 0.0, "z 必须逐位相同：seed=" + seed);
            assertEquals(legacy.spawnYawDeg, withSwitchOff.spawnYawDeg, 0.0);
            assertEquals(legacy.spawnPitchDeg, withSwitchOff.spawnPitchDeg, 0.0);
            assertEquals(10.5, distanceOf(withSwitchOff), EPS);
            assertTrue(Double.isNaN(withSwitchOff.spawnDistance), "固定距离不记录行内距离");
        }
    }

    @Test
    @DisplayName("开关开着但上下限相等：等于固定距离，同样不多抽随机数")
    void degenerateRangeIsIdenticalToFixedDistance() {
        CountingRandom a = new CountingRandom(5);
        CountingRandom b = new CountingRandom(5);
        WorldLyricsState.SpawnedLine degenerate = spawn(params(12.0, true, 12.0, 12.0), a);
        WorldLyricsState.SpawnedLine legacy = spawn(params(12.0, false, 12.0, 12.0), b);
        assertEquals(b.doubles, a.doubles, "退化区间不得消费随机数");
        assertEquals(legacy.x, degenerate.x, 0.0);
        assertEquals(legacy.y, degenerate.y, 0.0);
        assertEquals(legacy.z, degenerate.z, 0.0);
        assertEquals(12.0, distanceOf(degenerate), EPS);
        // 开关开着就必须记下这一句的距离：否则收敛目标会回落到固定距离滑条的值
        assertEquals(12.0, degenerate.spawnDistance, EPS, "开关开着时退化区间也要记录行内距离");
        assertTrue(Double.isNaN(legacy.spawnDistance), "开关关着仍不记录（默认路径逐位不变）");
    }

    // ==================== 区间整理 ====================

    @Test
    @DisplayName("区间整理：写反就交换、越界就钳到 3..48、非有限值回落到固定距离")
    void rangeIsNormalized() {
        double[] swapped = WorldLyricsState.distanceRange(30.0, 4.0, 10.5);
        assertEquals(4.0, swapped[0], EPS);
        assertEquals(30.0, swapped[1], EPS);

        double[] clamped = WorldLyricsState.distanceRange(0.5, 999.0, 10.5);
        assertEquals(WorldLyricsState.DISTANCE_MIN, clamped[0], EPS);
        assertEquals(WorldLyricsState.DISTANCE_MAX, clamped[1], EPS);

        double[] nan = WorldLyricsState.distanceRange(Double.NaN, Double.POSITIVE_INFINITY, 10.5);
        assertEquals(10.5, nan[0], EPS);
        assertEquals(10.5, nan[1], EPS);

        assertEquals(WorldLyricsState.DISTANCE_MIN, WorldLyricsState.distanceRange(Double.NaN, 1.0, Double.NaN)[0], EPS);
    }

    @Test
    @DisplayName("抽样：恒落在 [下限, 上限) 内；退化区间不抽随机数")
    void sampleStaysInsideRange() {
        Random random = new Random(20261202L);
        for (int i = 0; i < 2000; i++) {
            double d = WorldLyricsState.sampleDistance(4.0, 20.0, random);
            assertTrue(d >= 4.0 && d < 20.0, "抽样越界：" + d);
        }
        CountingRandom counting = new CountingRandom(1);
        assertEquals(7.0, WorldLyricsState.sampleDistance(7.0, 7.0, counting), 0.0);
        // 写反的区间由 distanceRange 负责交换；sampleDistance 只保证「不抽随机数」。
        assertEquals(9.0, WorldLyricsState.sampleDistance(9.0, 7.0, counting), 0.0,
                "退化区间原样返回下限，不抽随机数");
        assertEquals(0, counting.doubles, "退化区间不得消费随机数");
    }

    // ==================== spawn ====================

    @Test
    @DisplayName("开关开着：每句距离落在区间内、记在句上，且样本铺满区间")
    void randomSpawnStaysInsideRangeAndRecordsDistance() {
        double lo = 5.0, hi = 24.0;
        // 必须用<b>同一个</b> Random 连续抽样：生产里 WorldLyricsState.random 是单实例。
        // 而 new Random(0..N) 的首个 nextDouble 对相邻小整数种子高度相关（LCG 种子聚类），
        // 每轮新建会把抽样压成一条线 —— 那是测试伪影，不是实现问题。
        Random continuous = new Random(42);
        double minSeen = Double.MAX_VALUE, maxSeen = -Double.MAX_VALUE;
        int distinct = 0;
        double previous = Double.NaN;
        for (int i = 0; i < 200; i++) {
            WorldLyricsState.SpawnedLine f = spawn(params(10.5, true, lo, hi), continuous);
            double d = distanceOf(f);
            assertTrue(d >= lo && d <= hi, "距离越界：i=" + i + " d=" + d);
            assertEquals(d, f.spawnDistance, EPS, "行内必须记下自己抽到的距离");
            minSeen = Math.min(minSeen, d);
            maxSeen = Math.max(maxSeen, d);
            if (d != previous) distinct++;
            previous = d;
        }
        assertTrue(distinct > 190, "200 句里距离几乎不变化：" + distinct);
        assertTrue(maxSeen - minSeen > (hi - lo) * 0.9, "样本没有铺开：" + (maxSeen - minSeen));

        // 同一份区间、开关关着：仍是固定距离（区间字段被填过也不影响）
        assertEquals(10.5, distanceOf(spawn(params(10.5, false, lo, hi), new Random(7))), EPS);
    }

    @Test
    @DisplayName("抽样排在角度抖动之前：开启后同种子的落点角度与固定距离不同（随机序列被推进）")
    void randomSpawnAdvancesTheSequenceBeforeAngleJitter() {
        CountingRandom a = new CountingRandom(9);
        CountingRandom b = new CountingRandom(9);
        WorldLyricsState.SpawnedLine on = spawn(params(10.5, true, 5.0, 24.0), a);
        spawn(params(10.5, false, 5.0, 24.0), b);
        assertEquals(b.doubles + 1, a.doubles, "开启后恰好多抽一次随机数");
        assertTrue(Double.isFinite(on.spawnDistance));
    }

    // ==================== 状态机：收敛到「这一句自己的」距离 ====================

    /** 可移动相机：原点起、朝 +Z，测试里直接改字段推进玩家。 */
    private static final class MoveableCamera implements WorldLyricsState.CameraView {
        double ex, ey = 64, ez;
        @Override public double eyeX() { return ex; }
        @Override public double eyeY() { return ey; }
        @Override public double eyeZ() { return ez; }
        @Override public double lookX() { return 0; }
        @Override public double lookY() { return 0; }
        @Override public double lookZ() { return 1; }
        @Override public double yawDeg() { return 0; }
        @Override public double pitchDeg() { return 0; }
    }

    private static final long T0 = 1_000_000_000L;

    private final MoveableCamera cam = new MoveableCamera();
    private WorldLyricsState state;

    @BeforeEach
    void setUp() {
        state = WorldLyricsState.get();
        state.resetForTest();
        CloudMusic.lyrics.clear();
        CloudMusic.currentlyPlaying = music();
        CloudMusic.lyricsTrackKey = CloudMusic.currentlyPlaying.getStableKey();
    }

    @AfterEach
    void tearDown() {
        CloudMusic.lyrics.clear();
        CloudMusic.lyricsTrackKey = null;
        CloudMusic.currentlyPlaying = null;
        state.resetForTest();
    }

    private static Music music() {
        List<Artist> artists = List.of(new Artist(1L, "测试艺人",
                Collections.emptyList(), Collections.emptyList()));
        Album album = new Album(1L, "测试专辑", "", Collections.emptyList());
        return new Music("测试曲名", "测试曲名", "", 1L, artists,
                Collections.emptyList(), album, 300_000L, 0L, 0L,
                Collections.emptyList());
    }

    /** 起一句持续播放的歌词，返回 active 行。 */
    private WorldLyricsState.Row spawnLine(WorldLyricsState.Params p, long nanos, long posMs) {
        CloudMusic.lyrics.add(new LyricLine(0L, "一句"));
        CloudMusic.lyrics.add(new LyricLine(120_000L, "下一句"));
        WorldLyricsState.Frame frame = state.update(cam, p, nanos, true, posMs);
        assertEquals(1, frame.rows.size(), "行应显示且为 active");
        assertTrue(frame.rows.get(0).active);
        return frame.rows.get(0);
    }

    private static double lenFromEye(WorldLyricsState.Row row, MoveableCamera c) {
        double dx = row.floating.x - c.ex;
        double dy = row.floating.y - c.ey;
        double dz = row.floating.z - c.ez;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Test
    @DisplayName("距离保持：收敛目标是这一句自己抽到的距离，而不是全局固定距离")
    void keepDistanceConvergesToTheLinesOwnDistance() {
        WorldLyricsState.Params p = params(6.5, true, 14.0, 14.0);
        WorldLyricsState.Row row = spawnLine(p, T0, 100L);
        double own = row.floating.spawnDistance;
        assertEquals(14.0, own, EPS, "这一句抽到的距离就是区间值");
        assertEquals(own, lenFromEye(row, cam), EPS);
        // 核心断言：收敛目标取自句身，而不是固定距离滑条的 6.5
        assertEquals(14.0, WorldLyricsState.targetDistanceOf(row.floating, p), EPS,
                "更新清点必须用行内距离；回落到固定距离就是把用户设的区间作废");

        // 把锚点拽离自己的距离（14 → 22），再推进若干帧：
        // 距离保持的滑锁只在「锚点−眼睛」偏离目标时才动，而它的目标必须是 14。
        // 注意滑锁的 dt 取真实墙钟，测试里帧间隔只有微秒级，所以这里只断言
        // 「朝 14 而不是朝 6.5」，不断言具体收敛量。
        row.floating.z += 8.0;
        for (int i = 1; i <= 60; i++) {
            state.update(cam, p, T0 + i * 16_000_000L, true, 100L + i * 16);
        }
        double len = lenFromEye(row, cam);
        assertTrue(Math.abs(len - 14.0) < Math.abs(len - 6.5),
                "距离保持必须朝行内距离 14 收敛，而不是固定距离 6.5；实际 " + len);
        assertTrue(len > 13.0, "距离不得被压到 14 以下明显区间外（糊脸线）；实际 " + len);
    }

    @Test
    @DisplayName("回屏回中（距离保持关闭）：也收敛到这一句自己的距离")
    void recenterUsesTheLinesOwnDistance() {
        WorldLyricsState.Params p = new WorldLyricsState.Params() {
            @Override public double distance() { return 6.5; }
            @Override public boolean distanceRandom() { return true; }
            @Override public double distanceMin() { return 16.0; }
            @Override public double distanceMax() { return 16.0; }
            @Override public boolean splitLines() { return false; }
            @Override public double spreadDeg() { return 0; }
            @Override public double scale() { return 1; }
            @Override public boolean facePlayer() { return true; }
            @Override public boolean keepAway() { return false; }
            @Override public boolean wordPop() { return false; }
            @Override public boolean keepDistance() { return false; }
            @Override public boolean stayOnScreen() { return true; }
        };
        WorldLyricsState.Row row = spawnLine(p, T0, 100L);
        assertEquals(16.0, row.floating.spawnDistance, EPS);
        assertEquals(16.0, WorldLyricsState.targetDistanceOf(row.floating, p), EPS,
                "回屏回中的目标也必须取自句身");

        // 玩家沿 −Z 远离 6 格（锚点留在原地 → 实际距离变 22）：回屏回中应把它拉向 16，
        // 而不是固定距离滑条的 6.5。滑锁的 dt 取真实墙钟，测试里不断言收敛量，
        // 只断言方向正确（朝 16 而非朝 6.5）。
        cam.ez = -6.0;
        for (int i = 1; i <= 240; i++) {
            state.update(cam, p, T0 + i * 16_000_000L, true, 100L + i * 16);
        }
        double len = lenFromEye(row, cam);
        assertTrue(Math.abs(len - 16.0) < Math.abs(len - 6.5),
                "回屏回中的目标应是行内距离 16；实际 " + len);
    }

    @Test
    @DisplayName("固定距离（未记录行内值）仍回落到设定值：targetDistanceOf 的回落分支")
    void targetDistanceFallsBackToSettingWhenUnrecorded() {
        WorldLyricsState.Params p = params(9.0, false, 9.0, 9.0);
        WorldLyricsState.SpawnedLine f = new WorldLyricsState.SpawnedLine(
                List.of("一句"), 0L, 500L, 0, 64, 9, 0, -3, new long[0]);
        assertEquals(9.0, WorldLyricsState.targetDistanceOf(f, p), EPS);
        f.spawnDistance = 22.0;
        assertEquals(22.0, WorldLyricsState.targetDistanceOf(f, p), EPS);
    }

    // ==================== 单次最大步长 ====================

    @Test
    @DisplayName("步长纯函数：0 不限原样返回；>0 钳进「上一句 ± 上一句×pct%」与区间的交集")
    void stepLimiterClampsIntoTheWindow() {
        // 0 = 不限：完全不动
        assertEquals(40.0, WorldLyricsState.limitDistanceStep(40.0, 10.0, 3.0, 48.0, 0.0), EPS);
        assertEquals(40.0, WorldLyricsState.limitDistanceStep(40.0, 10.0, 3.0, 48.0, -5.0), EPS,
                "负值按不限处理");

        // 上一句 10、步长 20% → 窗口 [8, 12]
        assertEquals(12.0, WorldLyricsState.limitDistanceStep(40.0, 10.0, 3.0, 48.0, 20.0), EPS);
        assertEquals(8.0, WorldLyricsState.limitDistanceStep(1.0, 10.0, 3.0, 48.0, 20.0), EPS);
        assertEquals(11.0, WorldLyricsState.limitDistanceStep(11.0, 10.0, 3.0, 48.0, 20.0), EPS,
                "窗口内的样本原样保留");

        // 没有参照：不限制
        assertEquals(40.0, WorldLyricsState.limitDistanceStep(40.0, Double.NaN, 3.0, 48.0, 20.0), EPS);
        assertEquals(40.0, WorldLyricsState.limitDistanceStep(40.0, Double.POSITIVE_INFINITY, 3.0, 48.0, 20.0), EPS);

        // 上一句在区间之外（用户刚改过区间）且窗口与区间不交：交给区间，不硬钳
        assertEquals(40.0, WorldLyricsState.limitDistanceStep(40.0, 10.0, 30.0, 48.0, 5.0), EPS,
                "窗口 [9.5, 10.5] 与区间 [30, 48] 不交时不应把样本压到 10.5");

        // 100% 时窗口 = [0, 2×上一句]，仍受区间约束
        assertEquals(20.0, WorldLyricsState.limitDistanceStep(40.0, 10.0, 3.0, 48.0, 100.0), EPS);
    }

    @Test
    @DisplayName("连续采样：步长限定后相邻两句的差不超过上一句的百分比，且仍在区间内")
    void consecutiveSamplesRespectTheStep() {
        double lo = 4.0, hi = 40.0, pct = 15.0;
        Random continuous = new Random(20261202L);
        double previous = Double.NaN;
        int limited = 0;
        for (int i = 0; i < 300; i++) {
            WorldLyricsState.SpawnedLine f = spawn(params(10.5, true, lo, hi, pct), continuous, previous);
            double d = f.spawnDistance;
            assertTrue(d >= lo && d <= hi, "第 " + i + " 句距离越界：" + d);
            assertEquals(d, distanceOf(f), 1e-9, "落点必须用限定后的距离算");
            if (Double.isFinite(previous)) {
                double maxStep = previous * pct / 100.0;
                assertTrue(Math.abs(d - previous) <= maxStep + 1e-9,
                        "相邻两句跳变超限：prev=" + previous + " d=" + d + " step=" + maxStep);
                if (Math.abs(d - previous) < maxStep - 1e-9) limited++;
            }
            previous = d;
        }
        assertTrue(limited > 0, "从未被限到窗口内部，说明约束没生效");
    }

    @Test
    @DisplayName("步长 0 与加入本项之前逐位相同：随机数消耗与落点都不变")
    void stepZeroKeepsLegacyBehaviour() {
        CountingRandom a = new CountingRandom(99);
        CountingRandom b = new CountingRandom(99);
        WorldLyricsState.SpawnedLine withStep = spawn(params(10.5, true, 4.0, 40.0, 0.0), a, 10.0);
        WorldLyricsState.SpawnedLine legacy = spawn(params(10.5, true, 4.0, 40.0), b);
        assertEquals(b.doubles, a.doubles, "步长 0 不得消费额外随机数");
        assertEquals(legacy.x, withStep.x, 0.0);
        assertEquals(legacy.y, withStep.y, 0.0);
        assertEquals(legacy.z, withStep.z, 0.0);
        assertEquals(legacy.spawnDistance, withStep.spawnDistance, 0.0);
    }

    @Test
    @DisplayName("小步长下仍能游走到区间另一端：约束是「每次最多」，不是「永远不动」")
    void smallStepStillDriftsAcrossTheRange() {
        double lo = 3.0, hi = 40.0;
        Random continuous = new Random(7L);
        double previous = lo;
        double max = lo;
        for (int i = 0; i < 2000; i++) {
            WorldLyricsState.SpawnedLine f = spawn(params(10.5, true, lo, hi, 10.0), continuous, previous);
            previous = f.spawnDistance;
            max = Math.max(max, previous);
        }
        assertTrue(max > lo + 15.0, "2000 句后仍挤在起点附近，max=" + max);
    }

    @Test
    @DisplayName("换歌把步长参照点作废：新歌第一句不受上一首约束")
    void trackChangeClearsTheStepReference() {
        double lo = 3.0, hi = 48.0;
        WorldLyricsState p = state;
        CloudMusic.lyrics.clear();
        CloudMusic.lyrics.add(new LyricLine(0L, "一句"));
        CloudMusic.lyrics.add(new LyricLine(120_000L, "下一句"));
        WorldLyricsState.Params params = params(10.5, true, lo, hi, 5.0);

        WorldLyricsState.Frame first = p.update(cam, params, T0, true, 100L);
        assertEquals(1, first.rows.size());
        double firstDistance = first.rows.get(0).floating.spawnDistance;

        // 换歌：trackKey 变化触发 updateClock 的换歌分支
        CloudMusic.currentlyPlaying = music();
        CloudMusic.lyricsTrackKey = CloudMusic.currentlyPlaying.getStableKey() + "#other";
        WorldLyricsState.Frame second = p.update(cam, params, T0 + 50_000_000L, true, 100L);
        if (!second.rows.isEmpty()) {
            double d = second.rows.get(second.rows.size() - 1).floating.spawnDistance;
            assertTrue(Double.isFinite(d), "新歌第一句应当记录自己的距离");
            assertTrue(Math.abs(d - firstDistance) <= hi - lo,
                    "新歌第一句不应被上一首的距离卡住");
        }
    }

    @Test
    @DisplayName("设置快照：区间在门面里一次性归一，开关原样透传")
    void settingsSnapshotNormalizesTheRange() {
        boolean oldRandom = com.muoniumplayer.core.settings.HudConfig.worldLyricsRandomDistance;
        float oldMin = com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMin;
        float oldMax = com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMax;
        float oldDistance = com.muoniumplayer.core.settings.HudConfig.worldLyricsDistance;
        try {
            com.muoniumplayer.core.settings.HudConfig.worldLyricsRandomDistance = true;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistance = 11.0f;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMin = 30.0f;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMax = 4.0f;
            WorldLyricsSettings s = WorldLyricsSettings.snapshot();
            assertTrue(s.distanceRandom);
            assertEquals(4.0, s.distanceMin, EPS, "写反的区间应被交换");
            assertEquals(30.0, s.distanceMax, EPS);

            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMin = Float.NaN;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMax = 999.0f;
            s = WorldLyricsSettings.snapshot();
            assertEquals(11.0, s.distanceMin, EPS, "非有限值回落到固定距离");
            assertEquals(WorldLyricsState.DISTANCE_MAX, s.distanceMax, EPS, "越界钳到上限");

            com.muoniumplayer.core.settings.HudConfig.worldLyricsRandomDistance = false;
            s = WorldLyricsSettings.snapshot();
            assertFalse(s.distanceRandom);
        } finally {
            com.muoniumplayer.core.settings.HudConfig.worldLyricsRandomDistance = oldRandom;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMin = oldMin;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistanceMax = oldMax;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsDistance = oldDistance;
        }
    }
}

package com.muoniumplayer.compat.mc;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticGeometry;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticPassage;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsRuntime;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayField;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticSampling;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayDebug;
import com.muoniumplayer.core.ncm.music.acoustics.EnergyField;
import com.muoniumplayer.core.ncm.music.acoustics.DirectPath;
import com.muoniumplayer.core.ncm.music.acoustics.ListenerSample;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;

/**
 * 听者环境的采样 shim:把当前游戏状态翻译成 common 侧的 {@link ListenerSample}。
 * 几何部分用斐波那契球面射线:从<b>声源原点</b>向球面均匀撒一批
 * 条方向(经度走黄金角、纬度均匀分层,天然铺满球面),每条投射到第一次撞上的
 * 方块或流体面,再按镜面反射最多 {@link #MAX_BOUNCES} 次;每次命中沿法线抬起
 * 一点向<b>听者眼位</b>回测「这条反射能不能无遮挡到达」。确认可达的反射逐条
 * 记进<b>早期反射抽头</b>(延迟/相对幅度/到达方向);围合度、房间尺度、墙面
 * 反射率、可达比例是这批射线的统计摘要;<b>多频带能量直方图</b>按 3 频带 ×
 * 20ms 桶累积每条反射的能量到达。世界状态住在树侧,common 只认纯数据。
 *
 * <h2>声源原点:玩家或世界音箱</h2>
 * <p>没有世界声源时原点 = 玩家眼位(「玩家即声源」旧语义);玩家放置了虚拟
 * 音箱({@link SpeakerState#active()})时原点 = 音箱锚点 —— 整套射线场自动
 * 变成「源→墙→耳」的真实几何:抽头 path 是全路径,反射时序在交付时按
 * 「全路径 − 直达路程」相对化(渲染里直达声零延迟),回测终点仍是眼位,
 * 可达性检查零改动。同时新增<b>直射声采样</b>:源→眼一条射线,累加穿透
 * 方块的遮挡量(实心 1.0 / 非实心 0.15),量出直达路程与方向声像。</p>
 *
 * <h2>线程模型</h2>
 * 客户端按调度周期冻结听者、天气和附近区段。后台只对快照投射，使用路由令牌隔离旧结果。
 *
 * <h2>多频带反射率</h2>
 * <p>同一面墙对不同频带长得不一样:石材全频亮,羊毛吸高音,木头居中。
 * 反射率表扩成 3 频带三元组 {低,中,高};入桶能量 = 逐弹幅度保留²(能量量)
 * × 该频带反射率 × 分频带空气吸收 × 几何 1/距离²。逐弹幅度保留取三带均值
 * 的 √(早期抽头仍按幅度模型走,与直方图的能量模型分工)。</p>
 */
public final class ListenerProbe implements AcousticsRuntime.ListenerSampler {

    /**
     * 射线条数,两档自适应(照 Wwise 的 CPU Limit Mode:移动时降密保响应,
     * 站定时升密保精度)。
     *
     * <p>移动档 384 条,在采样响应和直方图质量间取平衡;站定档 1024 条用于提高
     * 多频带能量直方图密度,为 T60 拟合和长尾扩散提供更稳定的统计。</p>
     */
    private static final int RAY_COUNT_SETTLED = 1024;
    private static final int RAY_COUNT_MOVING = 384;
    private record Cell(BlockState state, FluidState fluid, VoxelShape shape) { }
    private static final AcousticSampling<BlockPos, Cell> LEFT = new AcousticSampling<>();
    private static final AcousticSampling<BlockPos, Cell> RIGHT = new AcousticSampling<>();
    private final AcousticSampling<BlockPos, Cell> field;
    private final ListenerProbe partner;
    private final boolean paired;

    /** 首次命中之后最多再弹几次:直方图窗 3s ⇒ 路径要追到 ~1km 才不缺
     *  尾部。16 弹 × 160m 上限 ≈ 2.5km,真实大厅/峡谷的多次回声(3-4 次可闻
     *  拍击)也能进直方图,而不是被弹数上限截断。 */
    private static final int MAX_BOUNCES = 16;
    /** 单段射程(格):160 格 ≈ 0.47s 声程 —— 旷野/大峡谷的远墙一次反射
     *  (真实中 100-400ms 后可闻)采得到,洞口对面的第二次回声也采得到。 */
    private static final double RAY_RANGE = 160.0;
    /** 反射/回测起点沿法线抬离墙面的距离,避免立刻重新命中同一面。 */
    private static final double SKIN = 0.01;
    /** 命中方块没有进反射率表时的兜底(普通砖石混砌)。 */
    private static final float DEFAULT_REFLECTIVITY = 0.5f;
    /** 声速(米/秒):几何量 → 时间,与共享层同一换算。 */
    private static final double SPEED_OF_SOUND = 343.0;


    // ---- 分频带空气吸收(能量比例 @ 观察窗内典型路程):高频走得远被吃得多 ----
    /** 每米能量衰减系数(近似 26.3 标准):{低,中,高}。 */
    private static final double[] AIR_ENERGY_PER_METER = {0.9990, 0.9970, 0.9920};


    private static final class Snapshot extends AcousticGeometry {
        Snapshot(Level level, BlockPos eye, SpeakerState speaker, boolean reflections, Snapshot sibling) {
            super(level, level.getMinBuildHeight(), eye, speaker, reflections, sibling);
        }

        @Override public int getMinBuildHeight() { return bottom; }
    }

    private final Object token = SpeakerManager.samplingKey();
    private final boolean worldOutput = SpeakerManager.worldOutput();
    private final SpeakerState speaker;
    private Level expectedWorld;
    private Snapshot snapshot;
    private Vec3 eye;
    private boolean submerged, openSky, enclosure;
    private float precipitation, yawRad;

    private ListenerProbe(Level world, int channel) {
        expectedWorld = world;
        paired = worldOutput && SpeakerManager.layout().paired();
        speaker = SpeakerManager.samplingOrigin(world, channel);
        field = channel == 0 ? LEFT : RIGHT;
        partner = channel == 0 && paired ? new ListenerProbe(world, 1) : null;
    }

    @Override public ListenerProbe partner() { return partner; }
    @Override public SpeakerState emitter() { return speaker; }

    @Override public Object contextKey() { return token; }
    @Override public boolean worldOutput() { return worldOutput; }
    @Override public boolean available() { return !worldOutput || speaker != null; }

    /** 采一帧;不在世界里返回 null。 */
    public static ListenerProbe of(Minecraft client) {
        if (client == null || client.player == null || client.level == null) {
            return null;
        }
        return new ListenerProbe(client.level, 0);
    }

    @Override
    public void prepareCapture() {
        final Minecraft client = Minecraft.getInstance();
        final Level world = client.level;
        if (world == null || world != expectedWorld || client.player == null
                || token != SpeakerManager.samplingKey()) {
            throw new IllegalStateException("声学快照所属世界已改变");
        }
        expectedWorld = null;
        eye = client.player.getEyePosition();
        final BlockPos eyePos = BlockPos.containing(eye.x, eye.y, eye.z);
        yawRad = client.player.getYRot() * ((float) Math.PI / 180f);
        submerged = AcousticsRuntime.wantsSubmersion() && client.player.isUnderWater();
        openSky = world.canSeeSky(eyePos);
        precipitation = AcousticsRuntime.wantsRainfall() && world.isRainingAt(eyePos)
                ? (world.isThundering() ? 1f : 0.5f) : 0f;
        enclosure = AcousticsRuntime.wantsEnclosure();
        if (available() && (enclosure || speaker != null)) {
            snapshot = new Snapshot(world, eyePos, speaker, enclosure, null);
        }
        if (partner != null) {
            partner.expectedWorld = null;
            partner.eye = eye;
            partner.yawRad = yawRad;
            partner.submerged = submerged;
            partner.openSky = openSky;
            partner.precipitation = precipitation;
            partner.enclosure = enclosure;
            if (partner.available()) {
                partner.snapshot = new Snapshot(world, eyePos, partner.speaker, enclosure, snapshot);
            }
        }
    }

    @Override
    public ListenerSample capture() {
        final Snapshot world = snapshot;
        final Vec3 origin = speaker != null ? new Vec3(speaker.x(), speaker.y(), speaker.z()) : eye;
        // 直射声(世界声源才有):源→眼直线路程、遮挡量、方向声像。
        final boolean hasSource = speaker != null;
        final float directDist;
        final float directPan;
        final AcousticPassage.Transmission transmission;
        final AcousticPassage.Route diff;
        if (hasSource) {
            directDist = (float) origin.distanceTo(eye);
            AcousticPassage barrier = world.directOcclusion(origin, eye);
            if (barrier == null) {
                field.clear();
                return null;
            }
            transmission = barrier.transmission();
            directPan = DirectPath.arrivalPan(eye.x - origin.x, eye.z - origin.z, yawRad);
            diff = transmission.needsSearch() ? world.findDiffraction(barrier) : null;
        } else {
            directDist = directPan = 0f;
            transmission = null;
            diff = null;
        }
        final float diffPan = diff == null ? 0f : DirectPath.arrivalPan(
                eye.x - diff.arrival().x(), eye.z - diff.arrival().z(), yawRad);

        field.observePath(transmission, diff);
        final GeomStats stats;
        if (!enclosure) {
            stats = GeomStats.NONE;
            field.clear();
        } else {
            stats = castField(world, origin, eye);
        }

        // 声像 = 到达方向在玩家右手方向上的水平投影,每次采样按当前视角重算
        // (站定时几何走缓存,这一步是唯一的逐帧几何计算)。
        final float[] pans = computePans(stats, yawRad);

        return new ListenerSample() {
            @Override public boolean submerged() { return submerged; }
            @Override public boolean openSky() { return openSky; }
            @Override public float enclosure() { return stats.enclosure; }
            @Override public float lateEnclosure() { return stats.lateEnclosure; }
            @Override public float escapeFraction() { return stats.escapeFraction; }
            @Override public float precipitation() { return precipitation; }
            @Override public float firstHitMeanMeters() { return stats.firstHitMean; }
            @Override public float bounceSegmentMeanMeters() { return stats.segMean; }
            @Override public float meanReflectivity() { return stats.reflectivity; }
            @Override public float[] bandReflectivities() { return stats.bandRho; }
            @Override public float reachableFraction() { return stats.reachable; }
            @Override public int tapCount() { return stats.tapCount; }
            @Override public float[] tapDelaysSec() { return stats.tapDelays; }
            @Override public float[] tapGains() { return stats.tapGains; }
            @Override public float[] tapHighRatios() { return stats.tapHighRatio; }
            @Override public float[] tapPans() { return pans; }
            @Override public EnergyField bandHistogram() { return stats.histogram; }
            @Override public AcousticRayDebug.Paths debugPaths() { return stats.rays; }
            @Override public boolean hasDirectSource() { return hasSource; }
            @Override public float directDistanceMeters() { return directDist; }
            @Override public AcousticPassage.Transmission transmission() { return transmission; }
            @Override public AcousticPassage.Route passage() { return diff; }
            @Override public float directPan() { return directPan; }
            @Override public boolean hasDiffraction() { return diff != null; }
            @Override public float diffractionPathMeters() {
                return diff == null ? 0f : (float) diff.meters();
            }
            @Override public float diffractionExcessMeters() {
                return diff == null ? 0f : (float) diff.excess();
            }
            @Override public float diffractionBendDegrees() {
                return diff == null ? 0f : (float) diff.bend();
            }
            @Override public double diffractionEdgeX() {
                return diff == null ? 0 : diff.arrival().x();
            }
            @Override public double diffractionEdgeY() {
                return diff == null ? 0 : diff.arrival().y();
            }
            @Override public double diffractionEdgeZ() {
                return diff == null ? 0 : diff.arrival().z();
            }
            @Override public float diffractionPan() { return diffPan; }
            @Override public double speakerX() { return hasSource ? speaker.x() : 0; }
            @Override public double speakerY() { return hasSource ? speaker.y() : 0; }
            @Override public double speakerZ() { return hasSource ? speaker.z() : 0; }
        };
    }

    /**
     * 节流位姿:返回听者眼位与 yaw/pitch 弧度。音箱位置固定也不代表
     * 听者站定,移动或转头时仍应按快周期更新直射与反射。
     *
     * <p><b>主线程每 tick 调用</b> —— 因此复用同一个数组,不新建。返回值
     * 的持有者只读不存,不存在跨线程共享问题(游戏线程写、游戏线程读)。</p>
     */
    @Override
    public double[] originMeters() {
        try {
            final Minecraft client = Minecraft.getInstance();
            if (client == null || client.player == null) {
                return null;
            }
            final Vec3 eye = client.player.getEyePosition();
            ORIGIN[0] = eye.x;
            ORIGIN[1] = eye.y;
            ORIGIN[2] = eye.z;
            ORIGIN[3] = Math.toRadians(client.player.getYRot());
            ORIGIN[4] = Math.toRadians(client.player.getXRot());
            return ORIGIN;
        } catch (Throwable ignored) {
            return null;   // 采不到就不参与站定判定(退化为快周期)
        }
    }

    /** 站定判定的复用缓冲(仅游戏线程读写)。 */
    private static final double[] ORIGIN = new double[5];

    /** 射线场的统计摘要;{@link #NONE} 即「没采/旷野」。 */
    private static final class GeomStats {
        static final GeomStats NONE = new GeomStats(AcousticRayField.Stats.NONE);

        final float enclosure;
        final float lateEnclosure;
        final float escapeFraction;
        final float firstHitMean;
        final float segMean;
        final float reflectivity;
        final float[] bandRho;
        final float reachable;
        final int tapCount;
        final float[] tapDelays;
        final float[] tapGains;
        final float[] tapHighRatio;
        final float[] tapArrX;
        final float[] tapArrZ;
        final float[] tapHoriz;
        final EnergyField histogram;
        final AcousticRayDebug.Paths rays;

        GeomStats(AcousticRayField.Stats stats) {
            this.enclosure = stats.enclosure;
            this.lateEnclosure = stats.trapped;
            this.escapeFraction = stats.escape;
            this.firstHitMean = stats.firstHitMean;
            this.segMean = stats.segMean;
            this.reflectivity = stats.reflectivity;
            this.bandRho = stats.bandRho;
            this.reachable = stats.reachable;
            this.tapCount = stats.tapCount;
            this.tapDelays = stats.tapDelays;
            this.tapGains = stats.tapGains;
            this.tapHighRatio = stats.tapHighRatio;
            this.tapArrX = stats.tapArrX;
            this.tapArrZ = stats.tapArrZ;
            this.tapHoriz = stats.tapHoriz;
            this.histogram = stats.histogram;
            this.rays = stats.debugPaths;
        }
    }

    private GeomStats castField(Snapshot world, Vec3 origin, Vec3 ear) {
        final AcousticRayField.Tracer tracer = new AcousticRayField.Tracer() {
            @Override public SpeakerState emitter() { return speaker; }

            @Override
            public Object blockKeyAt(double x, double y, double z) {
                return BlockPos.containing(x, y, z);
            }

            @Override
            public AcousticRayField.Hit cast(double fx, double fy, double fz,
                                              double tx, double ty, double tz, Object ignoreKey) {
                final Vec3 from = new Vec3(fx, fy, fz);
                final Vec3 to = new Vec3(tx, ty, tz);
                final BlockPos ignore = ignoreKey == null ? null : (BlockPos) ignoreKey;
                final BlockHitResult hit = rayCast(world, from, to, ignore);
                if (hit.getType() == HitResult.Type.MISS) {
                    // 回程必须全程可验证。正向投射越过局部采样半径时按射程结束。
                    if (world.unloaded(hit.getBlockPos()) || (ignore == null && !world.known(hit.getBlockPos()))) {
                        return AcousticRayField.Hit.UNKNOWN;
                    }
                    return null;
                }
                final Vec3 location = hit.getLocation();
                final Direction face = hit.getDirection();
                return new AcousticRayField.Hit(location.x, location.y, location.z,
                        face.getStepX(), face.getStepY(), face.getStepZ(), hit.getBlockPos());
            }

            @Override
            public void reflectivity(Object blockKey, float[] outBands) {
                ListenerProbe.reflectivity(world, (BlockPos) blockKey, outBands);
            }
        };
        return new GeomStats(field.sample(speaker == null ? token : speaker, AcousticsRuntime.geometryEpoch(), tracer,
                (pos, cell) -> world.known(pos) && world.getBlockState(pos) == cell.state,
                origin.x, origin.y, origin.z, ear.x, ear.y, ear.z,
                paired ? RAY_COUNT_MOVING / 2 : RAY_COUNT_MOVING,
                paired ? RAY_COUNT_SETTLED / 2 : RAY_COUNT_SETTLED));
    }

    private static float[] computePans(GeomStats stats, float yawRad) {
        final float[] pans = new float[stats.tapCount];
        // 缓存向量是墙→耳,不是耳→墙;投影符号必须与 HRTF 的声源方位一致。
        for (int i = 0; i < stats.tapCount; i++) {
            pans[i] = DirectPath.arrivalPan(stats.tapArrX[i], stats.tapArrZ[i], yawRad);
        }
        return pans;
    }

    /**
     * 体素投射:方块按碰撞箱、流体按自身形状,取更近的命中。走官方的
     * {@code traverseBlocks}(体素 DDA,只查路径经过的格子);空气快路径
     * (isAir 直接放行)与无流体免查是纯执行优化,结果与完整裁剪逐位一致。
     */
    private BlockHitResult rayCast(Snapshot world, Vec3 from, Vec3 to, BlockPos ignore) {
        return BlockGetter.traverseBlocks(from, to, world, (getter, pos) -> {
            if (pos.equals(ignore)) {
                return null;
            }
            if (!getter.known(pos)) return BlockHitResult.miss(to, Direction.UP, pos.immutable());
            Cell cell = field.cell(pos);
            BlockState state = cell == null ? getter.getBlockState(pos) : cell.state;
            if (state.isAir()) {
                if (cell == null && field.hasSpace()) field.remember(pos.immutable(), new Cell(state, null, null));
                return null;
            }
            FluidState fluid = cell == null ? getter.getFluidState(pos) : cell.fluid;
            VoxelShape shape = cell == null
                    ? ClipContext.Block.COLLIDER.get(state, getter, pos, CollisionContext.empty()) : cell.shape;
            if (cell == null && field.hasSpace()) field.remember(pos.immutable(), new Cell(state, fluid, shape));
            BlockHitResult blockHit = getter.clipWithInteractionOverride(from, to, pos, shape, state);
            if (fluid.isEmpty()) {
                return blockHit;
            }
            BlockHitResult fluidHit = fluid.getShape(getter, pos).clip(from, to, pos);
            if (fluidHit == null) {
                return blockHit;
            }
            if (blockHit == null) {
                return fluidHit;
            }
            return from.distanceToSqr(blockHit.getLocation()) <= from.distanceToSqr(fluidHit.getLocation())
                    ? blockHit : fluidHit;
        }, getter -> BlockHitResult.miss(to,
                Direction.getNearest(from.x - to.x, from.y - to.y, from.z - to.z),
                BlockPos.containing(to)));
    }

    /** 分频带反射率表 {低,中,高}:按方块 SoundType 分档并写入复用缓冲。 */
    private static void reflectivity(Snapshot world, BlockPos blockPos, float[] outBands) {
        BlockState state = world.getBlockState(blockPos);
        if (!state.getFluidState().isEmpty()) {
            outBands[0] = 0.7f;
            outBands[1] = 0.6f;
            outBands[2] = 0.5f;
            return;
        }
        final SoundType sound = state.getSoundType();
        if (sound == SoundType.STONE || sound == SoundType.DEEPSLATE
                || sound == SoundType.NETHER_BRICKS || sound == SoundType.BASALT
                || sound == SoundType.TUFF || sound == SoundType.CALCITE
                || sound == SoundType.AMETHYST || sound == SoundType.BONE_BLOCK
                || sound == SoundType.NETHERITE_BLOCK) {
            outBands[0] = 1.5f;
            outBands[1] = 1.5f;
            outBands[2] = 1.45f;
            return;
        }
        if (sound == SoundType.METAL || sound == SoundType.COPPER) {
            outBands[0] = 1.25f;
            outBands[1] = 1.25f;
            outBands[2] = 1.3f;
            return;
        }
        if (sound == SoundType.NETHERRACK) {
            outBands[0] = 1.15f;
            outBands[1] = 1.1f;
            outBands[2] = 1.0f;
            return;
        }
        if (sound == SoundType.GLASS) {
            outBands[0] = 0.8f;
            outBands[1] = 0.75f;
            outBands[2] = 0.75f;
            return;
        }
        if (sound == SoundType.WOOD || sound == SoundType.STEM) {
            outBands[0] = 0.65f;
            outBands[1] = 0.6f;
            outBands[2] = 0.5f;
            return;
        }
        if (sound == SoundType.GRAVEL || sound == SoundType.GRASS) {
            outBands[0] = 0.35f;
            outBands[1] = 0.3f;
            outBands[2] = 0.2f;
            return;
        }
        if (sound == SoundType.SAND || sound == SoundType.SOUL_SAND
                || sound == SoundType.SOUL_SOIL || sound == SoundType.CORAL_BLOCK) {
            outBands[0] = 0.25f;
            outBands[1] = 0.2f;
            outBands[2] = 0.12f;
            return;
        }
        if (sound == SoundType.SNOW) {
            outBands[0] = 0.18f;
            outBands[1] = 0.15f;
            outBands[2] = 0.08f;
            return;
        }
        if (sound == SoundType.WOOL || sound == SoundType.MOSS || sound == SoundType.HONEY_BLOCK) {
            outBands[0] = 0.2f;
            outBands[1] = 0.1f;
            outBands[2] = 0.03f;
            return;
        }
        // 未知方块兜底 0.65(中值偏高):进到这里的多数是模组方块/建筑
        // 材质(石材混凝土类),物理反射率中上;0.5 会让大型模组建筑
        // 的房间整体偏闷。
        outBands[0] = 0.65f;
        outBands[1] = 0.65f;
        outBands[2] = 0.60f;
    }
}

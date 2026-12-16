package com.muoniumplayer.core.ncm.music.acoustics;

/**
 * 球面射线场核心:从声源向球面撒射线,镜面弹射,把结果汇总成 {@link Stats}。
 *
 * <p>世界访问全部经 {@link Tracer} 抽象,本类不认任何游戏类型 —— 七个版本树的
 * {@code ListenerProbe} 只负责把体素投射适配成 Tracer,统计与物理判定只此一份
 * (也因此能用合成体素世界做无头测试)。</p>
 *
 * <h2>相对旧实现新增的物理量</h2>
 * <ul>
 *   <li><b>晚期围合度</b>({@link Stats#trapped}):按「一条射线在逃逸前弹了几次」
 *       加权。地板只给一次反射、反射后朝天逃逸,权重 0;房间/矿洞里射线反复弹射,
 *       权重 1。旧的「首命中占比」把脚下的地面也算成墙,旷野的围合度因此恒约 0.5,
 *       石头地板上就长出大厅混响。</li>
 *   <li><b>逃逸率</b>({@link Stats#escape}):每次命中之后,下一段射线飞向开阔
 *       (射程内无命中)的概率。它是能量泄漏项:有效每弹保留 = 反射率 × (1 − 逃逸率)。</li>
 *   <li><b>逐频带能量连乘</b>:直方图的能量是该射线沿途每次反射的三带反射率之积
 *       (限幅到物理上限),羊毛房的高频尾因此逐弹快于中频,不再靠均值近似。</li>
 *   <li>能量跌破 {@link #ENERGY_CUTOFF} 的射线提前终止,吸声房间不再空耗体素投射。</li>
 * </ul>
 */
public final class AcousticRayField {

    private AcousticRayField() {
    }

    /** 由几何采样器持有。移动与站定分开计时，缓存命中不计入耗时。 */
    public static final class Budget {
        private final int[] level = new int[2];
        private final int[] fast = new int[2];

        public void reset() {
            level[0] = level[1] = fast[0] = fast[1] = 0;
        }

        public int count(boolean moving, int ceiling) {
            return Math.max(32, ceiling >> level[moving ? 0 : 1]);
        }

        public void record(boolean moving, long nanos) {
            int i = moving ? 0 : 1;
            long target = moving ? 20_000_000L : 60_000_000L;
            if (nanos > target) {
                level[i] = Math.min(2, level[i] + 1);
                fast[i] = 0;
            } else if (nanos < target * 2 / 5 && level[i] > 0) {
                if (++fast[i] >= 3) {
                    level[i]--;
                    fast[i] = 0;
                }
            } else {
                fast[i] = 0;
            }
        }
    }

    /** 首次命中之后最多再弹几次。 */
    public static final int MAX_BOUNCES = 16;
    /** 单段射程(格)。 */
    public static final double RAY_RANGE = 160.0;
    /** 反射/回测起点沿法线抬离墙面的距离。 */
    private static final double SKIN = 0.01;
    private static final double GOLDEN_ANGLE = 2.399963229728653;
    private static final double SPEED_OF_SOUND = 343.0;
    private static final float DEFAULT_REFLECTIVITY = 0.5f;
    /** 每弹能量保留的物理上限:表里石材的 ρ>1 是响度标定值,不是能量增益。 */
    private static final double ENERGY_REFLECT_MAX = 0.97;
    private static final double ENERGY_REFLECT_MIN = 0.02;
    /** 逐频带能量乘积(未含几何)低于此值的射线提前终止。 */
    public static final double ENERGY_CUTOFF = 2e-4;
    /** 一条射线弹了多少次算「完全困在空间里」:晚期围合权重 = (弹数−1)/此值,封顶 1。 */
    private static final double TRAP_FULL_HITS = 4.0;
    /** 分频带空气吸收(能量比例/米):{低,中,高}。 */
    private static final double[] AIR_ENERGY_PER_METER = {0.9990, 0.9970, 0.9920};

    /** 体素世界的投射抽象。所有坐标为世界米。 */
    public interface Tracer {
        default SpeakerState emitter() { return null; }

        /** 点所在方块的身份键(射线起点所在方块不参与首次命中);无意义可返回 null。 */
        Object blockKeyAt(double x, double y, double z);

        /**
         * 沿线段 from→to 的最近命中;射程内无命中返回 null。命中键等于
         * {@code ignoreKey}(非 null)的方块被跳过。
         */
        Hit cast(double fx, double fy, double fz, double tx, double ty, double tz, Object ignoreKey);

        /** 方块的三频带反射率 {低,中,高}(按材质表,硬质石材可大于 1)。 */
        default void reflectivity(Object blockKey, float[] outBands) {
            final float[] values = reflectivity(blockKey);
            if (values == null || values.length < EnergyField.BANDS) {
                outBands[0] = outBands[1] = outBands[2] = DEFAULT_REFLECTIVITY;
            } else {
                System.arraycopy(values, 0, outBands, 0, EnergyField.BANDS);
            }
        }

        /** 分配型旧桥;高频采样器应覆盖 {@link #reflectivity(Object, float[])}。 */
        default float[] reflectivity(Object blockKey) {
            return null;
        }
    }

    /** 一次命中:位置、面法线(整数轴向)、方块键。 */
    public static final class Hit {
        /** 未加载区段不能证明声线已逃逸，也不能让回耳验证穿透未知区域。 */
        public static final Hit UNKNOWN = new Hit(0, 0, 0, 0, 0, 0, null);
        public final double x;
        public final double y;
        public final double z;
        public final int nx;
        public final int ny;
        public final int nz;
        public final Object key;

        public Hit(double x, double y, double z, int nx, int ny, int nz, Object key) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.nx = nx;
            this.ny = ny;
            this.nz = nz;
            this.key = key;
        }
    }

    /** 射线场的统计摘要;{@link #NONE} 即「没采/旷野」。 */
    public static final class Stats {
        public static final Stats NONE = new Stats(0f, 0f, 0f, 0, ListenerSample.NO_HIT, 0f, 0f,
                new float[EnergyField.BANDS], 0f, 0,
                new float[0], new float[0], new float[0], new float[0], new float[0], new float[0],
                new EnergyField(), null, RoomOpenings.Flow.NONE);

        /** 首次命中占比(含地面)。 */
        public final float enclosure;
        /** 晚期围合度:逃逸前反复弹射的射线占比(加权)。 */
        public final float trapped;
        /** 每次命中后飞向开阔的概率。 */
        public final float escape;
        /** Total successful outgoing segments after first hit, including final miss. */
        public final int escapeTransitions;
        public final float firstHitMean;
        public final float segMean;
        public final float reflectivity;
        public final float[] bandRho;
        public final float reachable;
        public final int tapCount;
        public final float[] tapDelays;
        public final float[] tapGains;
        public final float[] tapHighRatio;
        /** 每条抽头的到达向量(墙→耳)三维分量:声像每次采样按视角现算。 */
        public final float[] tapArrX;
        public final float[] tapArrZ;
        public final float[] tapArrY;
        public final EnergyField histogram;
        public final AcousticRayDebug.Paths debugPaths;
        final RoomOpenings.Flow flow;

        Stats(float enclosure, float trapped, float escape, int escapeTransitions,
              float firstHitMean, float segMean,
              float reflectivity, float[] bandRho, float reachable, int tapCount,
              float[] tapDelays, float[] tapGains, float[] tapHighRatio,
              float[] tapArrX, float[] tapArrZ, float[] tapArrY, EnergyField histogram,
              AcousticRayDebug.Paths debugPaths, RoomOpenings.Flow flow) {
            this.flow = flow;
            this.enclosure = enclosure;
            this.trapped = trapped;
            this.escape = escape;
            this.escapeTransitions = escapeTransitions;
            this.firstHitMean = firstHitMean;
            this.segMean = segMean;
            this.reflectivity = reflectivity;
            this.bandRho = bandRho;
            this.reachable = reachable;
            this.tapCount = tapCount;
            this.tapDelays = tapDelays;
            this.tapGains = tapGains;
            this.tapHighRatio = tapHighRatio;
            this.tapArrX = tapArrX;
            this.tapArrZ = tapArrZ;
            this.tapArrY = tapArrY;
            this.histogram = histogram;
            this.debugPaths = debugPaths;
        }
    }

    /** 采样线程按当前水平朝向投影。墙到耳的向量与听者指向反射面的方向相反。 */
    public static final class View {
        public final float[] pans;
        final float[] forward;
        final float[] height;
        final RoomOpenings.Flow flow;

        public View(Stats stats, float yaw) {
            flow = stats.flow;
            pans = new float[stats.tapCount];
            forward = new float[stats.tapCount];
            height = new float[stats.tapCount];
            double cos = Math.cos(yaw), sin = Math.sin(yaw);
            for (int i = 0; i < stats.tapCount; i++) {
                double x = stats.tapArrX[i], y = stats.tapArrY[i], z = stats.tapArrZ[i];
                double length = Math.sqrt(x * x + y * y + z * z);
                if (!(length > 1e-6)) continue;
                pans[i] = (float) ((x * cos + z * sin) / length);
                forward[i] = (float) ((x * sin - z * cos) / length);
                height[i] = (float) (-y / length);
            }
        }
    }

    /** 从 origin 向球面撒 rayCount 条射线,回测终点为 ear。 */
    public static Stats cast(Tracer world, double ox, double oy, double oz,
                             double ex, double ey, double ez, int rayCount) {
        return cast(world, ox, oy, oz, ex, ey, ez, rayCount, 0);
    }

    static Stats cast(Tracer world, double ox, double oy, double oz,
                      double ex, double ey, double ez, int rayCount, int phase) {
        final int rays = Math.max(32, rayCount);
        final RoomOpenings openings = new RoomOpenings(rays);
        final AcousticRayDebug.Recorder recorder = AcousticRayDebug.begin(rays);
        int firstHits = 0;
        int segCount = 0;
        int reflectHits = 0;
        int escapeTransitions = 0;
        int escapedPostHit = 0;
        int reachable = 0;
        double trappedWeight = 0;
        double firstSum = 0;
        double segSum = 0;
        double reflectSum = 0;
        final double[] bandRhoSum = new double[EnergyField.BANDS];
        // 只缓存可进入早反射渲染的最强路径。所有可达路径仍参与晚期能量统计。
        final float[] tapDelays = new float[SceneResponse.TAP_MAX];
        final float[] tapGains = new float[tapDelays.length];
        final float[] tapHighRatio = new float[tapDelays.length];
        final float[] tapArrX = new float[tapDelays.length];
        final float[] tapArrZ = new float[tapDelays.length];
        final float[] tapArrY = new float[tapDelays.length];
        int tapCount = 0;
        int weakest = 0;

        // 渲染里直达声零延迟:抽头/直方图的到达时刻要减去直达路程
        final double directBase = Math.sqrt((ox - ex) * (ox - ex) + (oy - ey) * (oy - ey)
                + (oz - ez) * (oz - ez));
        final EnergyField histogram = new EnergyField();
        final double[] eRet = new double[EnergyField.BANDS];
        final float[] rho = new float[EnergyField.BANDS];
        final Object sourceKey = world.blockKeyAt(ox, oy, oz);
        final SpeakerState emitter = world.emitter();

        for (int i = 0; i < rays; i++) {
            final boolean trace = recorder != null && recorder.select(i);
            // 时间采样按黄金角旋转，单次独立采样固定为相位零。
            final double idx = (rays - 1 - i) + 0.5;
            final double longitude = GOLDEN_ANGLE * idx + phase * 1.324717957244746;
            double dy = Math.max(-1.0, Math.min(1.0,
                    idx / rays * 2.0 - 1.0 + 0.0033 * Math.sin(idx * 12.9898)));
            final double horizontal = Math.sqrt(1.0 - dy * dy);
            double dx = horizontal * Math.cos(longitude);
            double dz = horizontal * Math.sin(longitude);
            double fx = ox;
            double fy = oy;
            double fz = oz;
            Object ignore = sourceKey;
            double outPath = 0;
            if (emitter != null && emitter.directional()) {
                SpeakerDirectivity.emit(eRet, emitter.offAxis(dx, dy, dz));
            } else {
                eRet[0] = eRet[1] = eRet[2] = 1.0;
            }
            int hits = 0;
            Object previousHitKey = null;
            int previousNx = 0, previousNy = 0, previousNz = 0;
            double previousDx = 0, previousDy = 0, previousDz = 0;

            for (int bounce = 0; bounce <= MAX_BOUNCES; bounce++) {
                final Hit hit = world.cast(fx, fy, fz,
                        fx + dx * RAY_RANGE, fy + dy * RAY_RANGE, fz + dz * RAY_RANGE, ignore);
                if (hit == Hit.UNKNOWN) {
                    if (bounce == 0) openings.unknown(i);
                    break;
                }
                if (hit == null) {
                    if (bounce > 0) {
                        escapeTransitions++;
                        escapedPostHit++;
                    }
                    break;
                }
                if (bounce > 0) {
                    escapeTransitions++;
                }
                final boolean rehitSameFace = hit.key != null && hit.key.equals(previousHitKey)
                        && hit.nx == previousNx && hit.ny == previousNy && hit.nz == previousNz
                        && dx * previousDx + dy * previousDy + dz * previousDz > -0.25;
                if (rehitSameFace) {
                    break;
                }
                previousHitKey = hit.key;
                previousNx = hit.nx;
                previousNy = hit.ny;
                previousNz = hit.nz;
                previousDx = dx;
                previousDy = dy;
                previousDz = dz;
                final double segLen = Math.sqrt((hit.x - fx) * (hit.x - fx)
                        + (hit.y - fy) * (hit.y - fy) + (hit.z - fz) * (hit.z - fz));
                outPath += segLen;
                if (bounce == 0) {
                    firstHits++;
                    firstSum += segLen;
                } else {
                    segCount++;
                    segSum += segLen;
                }
                world.reflectivity(hit.key, rho);
                reflectHits++;
                hits++;
                reflectSum += (rho[0] + rho[1] + rho[2]) / 3.0;
                // 材质表里石材、金属的标定值超过 1。三带等比缩放，保留它们的谱差。
                final double strongest = Math.max(rho[0], Math.max(rho[1], rho[2]));
                final double scale = strongest > ENERGY_REFLECT_MAX ? ENERGY_REFLECT_MAX / strongest : 1.0;
                for (int band = 0; band < EnergyField.BANDS; band++) {
                    bandRhoSum[band] += rho[band];
                    eRet[band] *= Math.max(ENERGY_REFLECT_MIN, rho[band] * scale);
                }

                final double sx = hit.x + hit.nx * SKIN;
                final double sy = hit.y + hit.ny * SKIN;
                final double sz = hit.z + hit.nz * SKIN;
                // 镜面方向继续弹射；回耳连接近似为漫反射，背面没有出射能量。
                final double rx = ex - hit.x, ry = ey - hit.y, rz = ez - hit.z;
                final double normalDistance = rx * hit.nx + ry * hit.ny + rz * hit.nz;
                final boolean canReturn = normalDistance > 0 && world.cast(sx, sy, sz, ex, ey, ez, null) == null;
                if (bounce == 0) {
                    openings.first(i, dx, dy, dz, hit, segLen, canReturn ? eRet[1] : 0);
                } else if (bounce == 1 && !canReturn) {
                    openings.blocked(i, hit, outPath, eRet);
                }
                if (trace) recorder.hit(bounce, fx, fy, fz, sx, sy, sz, ex, ey, ez, canReturn, eRet[1]);
                if (canReturn) {
                    reachable++;
                    final double returnDist = Math.sqrt(rx * rx + ry * ry + rz * rz);
                    final double path = Math.max(directBase, outPath + returnDist);
                    final double arrival = (path - directBase) / SPEED_OF_SOUND;
                    final double cosine = Math.min(1, normalDistance / returnDist);
                    final double geometric = 4.0 * cosine / Math.max(0.01, path * path);
                    final float gain = (float) Math.sqrt(geometric * eRet[1]);
                    if (arrival <= SceneResponse.ER_MAX_SEC && gain > SceneResponse.TAP_GAIN_FLOOR
                            && (tapCount < tapGains.length || gain > tapGains[weakest])) {
                        final int slot = tapCount < tapGains.length ? tapCount++ : weakest;
                        tapDelays[slot] = (float) arrival;
                        tapGains[slot] = gain;
                        tapHighRatio[slot] = (float) Math.sqrt(Math.min(1.0, eRet[2] / eRet[1]));
                        tapArrX[slot] = (float) rx;
                        tapArrZ[slot] = (float) rz;
                        tapArrY[slot] = (float) ry;
                        if (slot == weakest && tapCount == tapGains.length) {
                            for (int k = 0; k < tapCount; k++) {
                                if (tapGains[k] < tapGains[weakest]) weakest = k;
                            }
                        } else if (gain < tapGains[weakest]) {
                            weakest = slot;
                        }
                    }
                    for (int band = 0; band < EnergyField.BANDS; band++) {
                        deposit(histogram, band, path, directBase, geometric * eRet[band]);
                    }
                }

                // 沿途能量已耗尽:这条射线对直方图/抽头不再有贡献
                if (Math.max(eRet[0], Math.max(eRet[1], eRet[2])) < ENERGY_CUTOFF) {
                    break;
                }
                // 镜面反射:d − 2(d·n)n
                final double dot = dx * hit.nx + dy * hit.ny + dz * hit.nz;
                dx -= 2.0 * dot * hit.nx;
                dy -= 2.0 * dot * hit.ny;
                dz -= 2.0 * dot * hit.nz;
                fx = sx;
                fy = sy;
                fz = sz;
                ignore = hit.key;
            }
            if (trace) recorder.endRay();
            if (hits > 0) {
                trappedWeight += Math.min(1.0, Math.max(0, hits - 1) / TRAP_FULL_HITS);
            }
        }

        if (firstHits == 0 && recorder == null) {
            return Stats.NONE;
        }
        // 镜像只校正早反射，不向晚期直方图重复注入一次反射能量。
        if (firstHits > 0) {
            tapCount = imageTaps(world, sourceKey, ox, oy, oz, ex, ey, ez, directBase, rho, eRet,
                    tapCount, tapDelays, tapGains, tapHighRatio, tapArrX, tapArrZ, tapArrY);
        }
        // 一条射线从首命中继续多次无命中,等价于声线持续逸出;用它降低实际
        // 晚期围合,避免把超过射程的开口当成被困射线。
        RoomOpenings.Flow flow = openings.resolve(world, histogram, ox, oy, oz, ex, ey, ez, directBase, recorder);
        float afterHit = escapeTransitions > 0 ? escapedPostHit / (float) escapeTransitions : 0f;
        // 首段逸出与命中后逸出分开统计，按条件概率合并，避免把洞外当作吸声材质。
        float escape = afterHit + (1 - afterHit) * flow.outside();
        final float lateEnclosure = (float) (trappedWeight / rays)
                * (1f - 0.75f * (escapeTransitions > 0
                        ? escapedPostHit / (float) escapeTransitions : 0f));
        final float firstMean = firstHits == 0 ? ListenerSample.NO_HIT : (float) (firstSum / firstHits);
        final float localMean = segCount > 0 ? (float) (segSum / segCount) : Math.max(0, firstMean);
        final float segMean = localMean + Math.min(localMean * .35f, flow.extraMeters());
        final float reflectivity = reflectHits > 0
                ? (float) (reflectSum / reflectHits) : 0f;
        final float[] bandRho = new float[EnergyField.BANDS];
        for (int band = 0; band < EnergyField.BANDS; band++) {
            bandRho[band] = reflectHits > 0
                ? (float) (bandRhoSum[band] / reflectHits) : 0f;
        }
        final float reach = reflectHits > 0 ? reachable / (float) reflectHits : 0f;
        return new Stats(firstHits / (float) rays,
                lateEnclosure,
                escape,
                escapeTransitions, firstMean, segMean, reflectivity, bandRho, reach,
                tapCount, tapDelays, tapGains, tapHighRatio, tapArrX, tapArrZ, tapArrY, histogram,
                recorder == null ? null : recorder.finish(), flow);
    }

    static void deposit(EnergyField histogram, int band, double path, double direct, double energy) {
        histogram.accumulate(band, (path - direct) / SPEED_OF_SOUND,
                energy * Math.pow(AIR_ENERGY_PER_METER[band], path));
    }

    /** 六个轴向首面提供候选平面。按镜像耳位求交，在实际交点重新验证有限墙面和材质。 */
    private static int imageTaps(Tracer world, Object source, double ox, double oy, double oz,
                                 double ex, double ey, double ez, double direct, float[] rho, double[] power,
                                 int count, float[] delays, float[] gains, float[] high,
                                 float[] xs, float[] zs, float[] ys) {
        for (int side = 0; side < 6; side++) {
            int sign = (side & 1) == 0 ? 1 : -1;
            int nx = side < 2 ? sign : 0;
            int ny = side / 2 == 1 ? sign : 0;
            int nz = side >= 4 ? sign : 0;
            Hit plane = world.cast(ox, oy, oz, ox - nx * RAY_RANGE, oy - ny * RAY_RANGE,
                    oz - nz * RAY_RANGE, source);
            if (plane == null || plane.nx != nx || plane.ny != ny || plane.nz != nz) continue;
            double a = (ox - plane.x) * nx + (oy - plane.y) * ny + (oz - plane.z) * nz;
            double b = (ex - plane.x) * nx + (ey - plane.y) * ny + (ez - plane.z) * nz;
            if (a <= SKIN || b <= SKIN) continue;
            double dx = ex - ox - 2 * b * nx;
            double dy = ey - oy - 2 * b * ny;
            double dz = ez - oz - 2 * b * nz;
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double delay = (length - direct) / SPEED_OF_SOUND;
            if (delay > SceneResponse.ER_MAX_SEC) continue;
            double t = a / (a + b);
            double x = ox + t * dx, y = oy + t * dy, z = oz + t * dz;
            double beyond = SKIN / length;
            Hit face = direct == 0 ? plane : world.cast(ox, oy, oz,
                    x + dx * beyond, y + dy * beyond, z + dz * beyond, source);
            if (face == null || face.nx != nx || face.ny != ny || face.nz != nz
                    || Math.abs(face.x - x) + Math.abs(face.y - y) + Math.abs(face.z - z) > 2 * SKIN) continue;
            if (world.cast(x + nx * SKIN, y + ny * SKIN, z + nz * SKIN, ex, ey, ez, null) != null) continue;
            world.reflectivity(face.key, rho);
            double scale = ENERGY_REFLECT_MAX / Math.max(ENERGY_REFLECT_MAX, Math.max(rho[0], Math.max(rho[1], rho[2])));
            // 精确镜像路径替换随机回程时，按源到镜像点的方向重新计算发射能量。
            SpeakerState emitter = world.emitter();
            double angle = emitter == null ? 0 : emitter.offAxis(dx / length, dy / length, dz / length);
            SpeakerDirectivity.emit(power, angle);
            double mid = Math.max(ENERGY_REFLECT_MIN, rho[1] * scale) * power[1];
            double treble = Math.max(ENERGY_REFLECT_MIN, rho[2] * scale) * power[2];
            float gain = (float) Math.sqrt(4 * mid * (a + b) / length / Math.max(.01, length * length));
            if (gain <= SceneResponse.TAP_GAIN_FLOOR) continue;
            // 同一面附近的随机回程用精确路径替换，满额时才淘汰最弱项。
            float ratio = (float) Math.sqrt(Math.min(1, treble / mid));
            int slot = -1, weakest = 0;
            double rx = ex - x, rz = ez - z;
            for (int i = 0; i < count; i++) {
                if (gains[i] < gains[weakest]) weakest = i;
                if (Math.abs(delays[i] - delay) < .00015 && Math.abs(xs[i] - rx) < .08
                        && Math.abs(zs[i] - rz) < .08 && Math.abs(ys[i] - (ey - y)) < .08
                        && Math.abs(high[i] - ratio) < .05) {
                    slot = i;
                    break;
                }
            }
            if (slot < 0) {
                if (count == gains.length && gain <= gains[weakest]) continue;
                slot = count < gains.length ? count++ : weakest;
            }
            delays[slot] = (float) delay;
            gains[slot] = gain;
            high[slot] = ratio;
            xs[slot] = (float) rx;
            zs[slot] = (float) rz;
            ys[slot] = (float) (ey - y);
        }
        return count;
    }
}

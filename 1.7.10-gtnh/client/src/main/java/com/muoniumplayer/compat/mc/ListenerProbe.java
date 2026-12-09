package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayField;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsRuntime;
import com.muoniumplayer.core.ncm.music.acoustics.DirectPath;
import com.muoniumplayer.core.ncm.music.acoustics.EnergyField;
import com.muoniumplayer.core.ncm.music.acoustics.ListenerSample;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;

/**
 * 1.7.10 场景声学听者环境采样器：
 * 后台线程执行斐波那契球面射线反射、直达遮挡与一阶绕射采样，输出共享层 {@link ListenerSample}。
 */
public final class ListenerProbe implements AcousticsRuntime.ListenerSampler {

    private static final int RAY_COUNT_SETTLED = 1024;
    private static final int RAY_COUNT_MOVING = 384;
    private static final double GOLDEN_ANGLE = 2.399963229728653;
    private static final double STATIONARY_SQ = 0.25;
    private static final int STALE_EVERY = 12;

    private static final int DIFFRACTION_DIRS = 24;
    private static final double DIFFRACTION_SKIN = 0.08;
    private static final double DIFFRACTION_MIN_OFFSET = 0.35;
    private static final double DIFFRACTION_MAX_EXCESS = 8.0;
    private static final double DIFFRACTION_BEND_WEIGHT = 1.5;

    private static GeomStats cachedStats;
    private static double cachedOrigX, cachedOrigY, cachedOrigZ;
    private static double cachedEarX, cachedEarY, cachedEarZ;
    private static boolean hasCachedPos;
    private static World cachedWorld;
    private static int capturesSinceCast;

    private static final double[] ORIGIN = new double[5];

    private final World expectedWorld;

    private ListenerProbe(World world) {
        this.expectedWorld = world;
    }

    @Override
    public Object contextKey() {
        return expectedWorld;
    }

    public static ListenerProbe of(Minecraft client) {
        if (client == null || client.thePlayer == null || client.theWorld == null) {
            return null;
        }
        return new ListenerProbe(client.theWorld);
    }

    static double eyeYOf(EntityPlayer player) {
        if (player.boundingBox != null) {
            return player.boundingBox.minY + player.getEyeHeight();
        }
        return player.posY;
    }

    @Override
    public ListenerSample capture() {
        Minecraft client = Minecraft.getMinecraft();
        World world = client == null ? null : client.theWorld;
        EntityPlayer player = client == null ? null : client.thePlayer;
        if (world == null || world != expectedWorld || player == null) {
            clearCache();
            return null;
        }

        double earX = player.posX;
        double earY = eyeYOf(player);
        double earZ = player.posZ;
        int bx = MathHelper.floor_double(earX);
        int by = Math.max(0, Math.min(255, MathHelper.floor_double(earY)));
        int bz = MathHelper.floor_double(earZ);

        boolean submerged = AcousticsRuntime.wantsSubmersion()
                && player.isInsideOfMaterial(Material.water);
        boolean openSky;
        try {
            openSky = world.canBlockSeeTheSky(bx, by, bz);
        } catch (Throwable ignored) {
            openSky = true;
        }

        float precipitation = 0f;
        try {
            if (AcousticsRuntime.wantsRainfall() && world.isRaining() && openSky
                    && world.getBiomeGenForCoords(bx, bz).canSpawnLightningBolt()) {
                precipitation = world.isThundering() ? 1f : 0.5f;
            }
        } catch (Throwable ignored) {
        }

        SpeakerState speaker = SpeakerManager.samplingOrigin(world);
        double origX = speaker != null ? speaker.x() : earX;
        double origY = speaker != null ? speaker.y() : earY;
        double origZ = speaker != null ? speaker.z() : earZ;

        GeomStats stats;
        if (!AcousticsRuntime.wantsEnclosure()) {
            stats = GeomStats.NONE;
            clearCache();
        } else {
            boolean moved = !hasCachedPos
                    || cachedWorld != world
                    || distSq(cachedOrigX, cachedOrigY, cachedOrigZ, origX, origY, origZ) > STATIONARY_SQ
                    || distSq(cachedEarX, cachedEarY, cachedEarZ, earX, earY, earZ) > STATIONARY_SQ;
            capturesSinceCast++;
            if (moved || cachedStats == null || capturesSinceCast >= STALE_EVERY) {
                stats = castField(world, origX, origY, origZ, earX, earY, earZ,
                        moved ? RAY_COUNT_MOVING : RAY_COUNT_SETTLED);
                cachedStats = stats;
                cachedOrigX = origX;
                cachedOrigY = origY;
                cachedOrigZ = origZ;
                cachedEarX = earX;
                cachedEarY = earY;
                cachedEarZ = earZ;
                hasCachedPos = true;
                cachedWorld = world;
                capturesSinceCast = 0;
            } else {
                stats = cachedStats;
            }
        }

        float yawRad = player.rotationYaw * ((float) Math.PI / 180f);
        float[] pans = computePans(stats, yawRad);

        boolean hasSource = speaker != null;
        float directDist = 0f;
        float directOccl = 0f;
        float directPan = 0f;
        DiffractionPath diffraction = null;
        float diffractionPan = 0f;
        if (hasSource) {
            directDist = (float) Math.sqrt(distSq(origX, origY, origZ, earX, earY, earZ));
            directOccl = directOcclusion(world, origX, origY, origZ, earX, earY, earZ);
            directPan = DirectPath.arrivalPan(earX - origX, earZ - origZ, yawRad);
            if (directOccl >= 1.0f) {
                diffraction = findDiffraction(world, origX, origY, origZ, earX, earY, earZ);
                if (diffraction != null) {
                    diffractionPan = DirectPath.arrivalPan(earX - diffraction.edgeX, earZ - diffraction.edgeZ, yawRad);
                }
            }
        }

        final boolean fSubmerged = submerged;
        final boolean fOpenSky = openSky;
        final float fPrecip = precipitation;
        final GeomStats fStats = stats;
        final float[] fPans = pans;
        final boolean fHasSource = hasSource;
        final float fDirectDist = directDist;
        final float fDirectOccl = directOccl;
        final float fDirectPan = directPan;
        final DiffractionPath fDiff = diffraction;
        final float fDiffPan = diffractionPan;
        final SpeakerState fSpeaker = speaker;

        return new ListenerSample() {
            @Override public boolean submerged() { return fSubmerged; }
            @Override public boolean openSky() { return fOpenSky; }
            @Override public float enclosure() { return fStats.enclosure; }
            @Override public float lateEnclosure() { return fStats.lateEnclosure; }
            @Override public float escapeFraction() { return fStats.escapeFraction; }
            @Override public float precipitation() { return fPrecip; }
            @Override public float firstHitMeanMeters() { return fStats.firstHitMean; }
            @Override public float bounceSegmentMeanMeters() { return fStats.segMean; }
            @Override public float meanReflectivity() { return fStats.reflectivity; }
            @Override public float[] bandReflectivities() { return fStats.bandRho; }
            @Override public float reachableFraction() { return fStats.reachable; }
            @Override public int tapCount() { return fStats.tapCount; }
            @Override public float[] tapDelaysSec() { return fStats.tapDelays; }
            @Override public float[] tapGains() { return fStats.tapGains; }
            @Override public float[] tapHighRatios() { return fStats.tapHighRatio; }
            @Override public float[] tapPans() { return fPans; }
            @Override public EnergyField bandHistogram() { return fStats.histogram; }
            @Override public boolean hasDirectSource() { return fHasSource; }
            @Override public float directDistanceMeters() { return fDirectDist; }
            @Override public float directOcclusion() { return fDirectOccl; }
            @Override public float directPan() { return fDirectPan; }
            @Override public boolean hasDiffraction() { return fDiff != null; }
            @Override public float diffractionPathMeters() { return fDiff == null ? 0f : (float) fDiff.pathMeters; }
            @Override public float diffractionExcessMeters() { return fDiff == null ? 0f : (float) fDiff.excessMeters; }
            @Override public float diffractionBendDegrees() { return fDiff == null ? 0f : (float) fDiff.bendDegrees; }
            @Override public double diffractionEdgeX() { return fDiff == null ? 0 : fDiff.edgeX; }
            @Override public double diffractionEdgeY() { return fDiff == null ? 0 : fDiff.edgeY; }
            @Override public double diffractionEdgeZ() { return fDiff == null ? 0 : fDiff.edgeZ; }
            @Override public float diffractionPan() { return fDiffPan; }
            @Override public double speakerX() { return fHasSource ? fSpeaker.x() : 0; }
            @Override public double speakerY() { return fHasSource ? fSpeaker.y() : 0; }
            @Override public double speakerZ() { return fHasSource ? fSpeaker.z() : 0; }
        };
    }

    @Override
    public double[] originMeters() {
        try {
            Minecraft client = Minecraft.getMinecraft();
            if (client == null || client.thePlayer == null) {
                return null;
            }
            EntityPlayer p = client.thePlayer;
            ORIGIN[0] = p.posX;
            ORIGIN[1] = eyeYOf(p);
            ORIGIN[2] = p.posZ;
            ORIGIN[3] = Math.toRadians(p.rotationYaw);
            ORIGIN[4] = Math.toRadians(p.rotationPitch);
            return ORIGIN;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void clearCache() {
        cachedStats = null;
        hasCachedPos = false;
        cachedWorld = null;
        capturesSinceCast = 0;
    }

    private static double distSq(double ax, double ay, double az, double bx, double by, double bz) {
        double dx = ax - bx;
        double dy = ay - by;
        double dz = az - bz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static final class BlockKey {
        final int x, y, z;

        BlockKey(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        boolean matches(int bx, int by, int bz) {
            return x == bx && y == by && z == bz;
        }
    }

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
        final EnergyField histogram;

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
            this.histogram = stats.histogram;
        }
    }

    private static GeomStats castField(World world, double ox, double oy, double oz,
                                       double ex, double ey, double ez, int rayCount) {
        AcousticRayField.Tracer tracer = new AcousticRayField.Tracer() {
            @Override
            public Object blockKeyAt(double x, double y, double z) {
                return new BlockKey(MathHelper.floor_double(x), MathHelper.floor_double(y), MathHelper.floor_double(z));
            }

            @Override
            public AcousticRayField.Hit cast(double fx, double fy, double fz,
                                             double tx, double ty, double tz, Object ignoreKey) {
                return voxelRayCast(world, fx, fy, fz, tx, ty, tz,
                        ignoreKey instanceof BlockKey ? (BlockKey) ignoreKey : null);
            }

            @Override
            public void reflectivity(Object blockKey, float[] outBands) {
                if (blockKey instanceof BlockKey) {
                    BlockKey k = (BlockKey) blockKey;
                    ListenerProbe.reflectivity(world, k.x, k.y, k.z, outBands);
                } else {
                    outBands[0] = 0.65f;
                    outBands[1] = 0.65f;
                    outBands[2] = 0.60f;
                }
            }
        };
        return new GeomStats(AcousticRayField.cast(tracer, ox, oy, oz, ex, ey, ez, rayCount));
    }

    private static float[] computePans(GeomStats stats, float yawRad) {
        float[] pans = new float[stats.tapCount];
        for (int i = 0; i < stats.tapCount; i++) {
            pans[i] = DirectPath.arrivalPan(stats.tapArrX[i], stats.tapArrZ[i], yawRad);
        }
        return pans;
    }

    /**
     * 快速体素 DDA（Amanatides & Woo）：后台线程零 MC Vec3 池污染，支持 ignore 起点方块。
     */
    private static AcousticRayField.Hit voxelRayCast(World world,
                                                     double fx, double fy, double fz,
                                                     double tx, double ty, double tz,
                                                     BlockKey ignore) {
        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) {
            return null;
        }
        int x = MathHelper.floor_double(fx);
        int y = MathHelper.floor_double(fy);
        int z = MathHelper.floor_double(fz);
        int endX = MathHelper.floor_double(tx);
        int endY = MathHelper.floor_double(ty);
        int endZ = MathHelper.floor_double(tz);

        int stepX = dx > 0 ? 1 : (dx < 0 ? -1 : 0);
        int stepY = dy > 0 ? 1 : (dy < 0 ? -1 : 0);
        int stepZ = dz > 0 ? 1 : (dz < 0 ? -1 : 0);

        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);

        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY
                : ((stepX > 0 ? (x + 1.0 - fx) : (fx - x)) / Math.abs(dx));
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY
                : ((stepY > 0 ? (y + 1.0 - fy) : (fy - y)) / Math.abs(dy));
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : ((stepZ > 0 ? (z + 1.0 - fz) : (fz - z)) / Math.abs(dz));

        int nx = 0, ny = 0, nz = 0;
        double t = 0.0;
        int maxIter = (int) Math.min(512, Math.ceil(len * 3.0) + 4);
        for (int i = 0; i < maxIter; i++) {
            if (y >= 0 && y <= 255 && (ignore == null || !ignore.matches(x, y, z))) {
                Block b = safeGetBlock(world, x, y, z);
                if (b != null && isAcousticBlocker(world, x, y, z, b)) {
                    double hx = fx + dx * t;
                    double hy = fy + dy * t;
                    double hz = fz + dz * t;
                    if (nx == 0 && ny == 0 && nz == 0) {
                        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
                        if (ax >= ay && ax >= az) nx = dx > 0 ? -1 : 1;
                        else if (ay >= az) ny = dy > 0 ? -1 : 1;
                        else nz = dz > 0 ? -1 : 1;
                    }
                    return new AcousticRayField.Hit(hx, hy, hz, nx, ny, nz, new BlockKey(x, y, z));
                }
            }
            if (x == endX && y == endY && z == endZ) {
                break;
            }
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                t = tMaxX;
                if (t > 1.0) break;
                tMaxX += tDeltaX;
                x += stepX;
                nx = -stepX; ny = 0; nz = 0;
            } else if (tMaxY <= tMaxZ) {
                t = tMaxY;
                if (t > 1.0) break;
                tMaxY += tDeltaY;
                y += stepY;
                nx = 0; ny = -stepY; nz = 0;
            } else {
                t = tMaxZ;
                if (t > 1.0) break;
                tMaxZ += tDeltaZ;
                z += stepZ;
                nx = 0; ny = 0; nz = -stepZ;
            }
        }
        return null;
    }

    private static Block safeGetBlock(World world, int x, int y, int z) {
        try {
            return world.getBlock(x, y, z);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isAcousticBlocker(World world, int x, int y, int z, Block b) {
        if (b.isAir(world, x, y, z)) {
            return false;
        }
        Material m = b.getMaterial();
        if (m == null || m == Material.air) {
            return false;
        }
        if (m.isLiquid()) {
            return true;
        }
        return m.blocksMovement() || b.isOpaqueCube();
    }

    private static float directOcclusion(World world, double fx, double fy, double fz,
                                         double tx, double ty, double tz) {
        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) return 0f;

        int x = MathHelper.floor_double(fx);
        int y = MathHelper.floor_double(fy);
        int z = MathHelper.floor_double(fz);
        int endX = MathHelper.floor_double(tx);
        int endY = MathHelper.floor_double(ty);
        int endZ = MathHelper.floor_double(tz);

        int stepX = dx > 0 ? 1 : (dx < 0 ? -1 : 0);
        int stepY = dy > 0 ? 1 : (dy < 0 ? -1 : 0);
        int stepZ = dz > 0 ? 1 : (dz < 0 ? -1 : 0);

        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);

        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY
                : ((stepX > 0 ? (x + 1.0 - fx) : (fx - x)) / Math.abs(dx));
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY
                : ((stepY > 0 ? (y + 1.0 - fy) : (fy - y)) / Math.abs(dy));
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : ((stepZ > 0 ? (z + 1.0 - fz) : (fz - z)) / Math.abs(dz));

        double occlusion = 0.0;
        int maxIter = (int) Math.min(256, Math.ceil(len * 3.0) + 4);
        for (int i = 0; i < maxIter; i++) {
            if (y >= 0 && y <= 255) {
                Block b = safeGetBlock(world, x, y, z);
                if (b != null && !b.isAir(world, x, y, z)) {
                    Material m = b.getMaterial();
                    if (m != null && m.blocksMovement()) {
                        occlusion += b.isOpaqueCube() ? 1.0 : 0.15;
                        if (occlusion >= 6.0) return 6.0f;
                    }
                }
            }
            if (x == endX && y == endY && z == endZ) break;
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                if (tMaxX > 1.0) break;
                tMaxX += tDeltaX; x += stepX;
            } else if (tMaxY <= tMaxZ) {
                if (tMaxY > 1.0) break;
                tMaxY += tDeltaY; y += stepY;
            } else {
                if (tMaxZ > 1.0) break;
                tMaxZ += tDeltaZ; z += stepZ;
            }
        }
        return (float) Math.min(6.0, occlusion);
    }

    private static final class DiffractionPath {
        final double edgeX, edgeY, edgeZ;
        final double pathMeters;
        final double excessMeters;
        final double bendDegrees;

        DiffractionPath(double ex, double ey, double ez,
                        double pathMeters, double excessMeters, double bendDegrees) {
            this.edgeX = ex;
            this.edgeY = ey;
            this.edgeZ = ez;
            this.pathMeters = pathMeters;
            this.excessMeters = excessMeters;
            this.bendDegrees = bendDegrees;
        }
    }

    private static DiffractionPath findDiffraction(World world,
                                                   double sx, double sy, double sz,
                                                   double ex, double ey, double ez) {
        double straightLen = Math.sqrt(distSq(sx, sy, sz, ex, ey, ez));
        if (straightLen < 1e-3) return null;

        BlockKey blocker = firstSolidBlocker(world, sx, sy, sz, ex, ey, ez);
        if (blocker == null) return null;

        double cx = blocker.x + 0.5;
        double cy = blocker.y + 0.5;
        double cz = blocker.z + 0.5;
        double radius = 0.5 * Math.sqrt(3.0) + DIFFRACTION_SKIN;

        DiffractionPath best = null;
        double bestCost = Double.MAX_VALUE;
        for (int i = 0; i < DIFFRACTION_DIRS; i++) {
            double idx = i + 0.5;
            double lon = GOLDEN_ANGLE * i;
            double lat = Math.asin(idx / DIFFRACTION_DIRS * 2.0 - 1.0);
            double edgeX = cx + Math.cos(lat) * Math.cos(lon) * radius;
            double edgeY = cy + Math.sin(lat) * radius;
            double edgeZ = cz + Math.cos(lat) * Math.sin(lon) * radius;

            if (distanceToSegment(edgeX, edgeY, edgeZ, sx, sy, sz, ex, ey, ez) < DIFFRACTION_MIN_OFFSET) {
                continue;
            }
            if (firstSolidBlocker(world, sx, sy, sz, edgeX, edgeY, edgeZ) != null
                    || firstSolidBlocker(world, edgeX, edgeY, edgeZ, ex, ey, ez) != null) {
                continue;
            }
            double seg1 = Math.sqrt(distSq(sx, sy, sz, edgeX, edgeY, edgeZ));
            double seg2 = Math.sqrt(distSq(edgeX, edgeY, edgeZ, ex, ey, ez));
            double pathLen = seg1 + seg2;
            double excess = Math.max(0.0, pathLen - straightLen);
            if (excess > DIFFRACTION_MAX_EXCESS) continue;

            double bend = bendDegrees(sx, sy, sz, edgeX, edgeY, edgeZ, ex, ey, ez);
            double cost = excess + DIFFRACTION_BEND_WEIGHT * (bend / 180.0);
            if (cost < bestCost) {
                bestCost = cost;
                best = new DiffractionPath(edgeX, edgeY, edgeZ, pathLen, excess, bend);
            }
        }
        return best;
    }

    private static BlockKey firstSolidBlocker(World world, double fx, double fy, double fz,
                                              double tx, double ty, double tz) {
        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) return null;

        int x = MathHelper.floor_double(fx);
        int y = MathHelper.floor_double(fy);
        int z = MathHelper.floor_double(fz);
        int endX = MathHelper.floor_double(tx);
        int endY = MathHelper.floor_double(ty);
        int endZ = MathHelper.floor_double(tz);

        int stepX = dx > 0 ? 1 : (dx < 0 ? -1 : 0);
        int stepY = dy > 0 ? 1 : (dy < 0 ? -1 : 0);
        int stepZ = dz > 0 ? 1 : (dz < 0 ? -1 : 0);

        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);

        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY
                : ((stepX > 0 ? (x + 1.0 - fx) : (fx - x)) / Math.abs(dx));
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY
                : ((stepY > 0 ? (y + 1.0 - fy) : (fy - y)) / Math.abs(dy));
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : ((stepZ > 0 ? (z + 1.0 - fz) : (fz - z)) / Math.abs(dz));

        int maxIter = (int) Math.min(256, Math.ceil(len * 3.0) + 4);
        for (int i = 0; i < maxIter; i++) {
            if (y >= 0 && y <= 255) {
                Block b = safeGetBlock(world, x, y, z);
                if (b != null && !b.isAir(world, x, y, z) && b.isOpaqueCube()) {
                    return new BlockKey(x, y, z);
                }
            }
            if (x == endX && y == endY && z == endZ) break;
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                if (tMaxX > 1.0) break;
                tMaxX += tDeltaX; x += stepX;
            } else if (tMaxY <= tMaxZ) {
                if (tMaxY > 1.0) break;
                tMaxY += tDeltaY; y += stepY;
            } else {
                if (tMaxZ > 1.0) break;
                tMaxZ += tDeltaZ; z += stepZ;
            }
        }
        return null;
    }

    private static double distanceToSegment(double px, double py, double pz,
                                            double ax, double ay, double az,
                                            double bx, double by, double bz) {
        double abx = bx - ax, aby = by - ay, abz = bz - az;
        double len2 = abx * abx + aby * aby + abz * abz;
        if (len2 < 1e-9) {
            return Math.sqrt(distSq(px, py, pz, ax, ay, az));
        }
        double t = ((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / len2;
        t = Math.max(0.0, Math.min(1.0, t));
        return Math.sqrt(distSq(px, py, pz, ax + abx * t, ay + aby * t, az + abz * t));
    }

    private static double bendDegrees(double sx, double sy, double sz,
                                      double ex, double ey, double ez,
                                      double rx, double ry, double rz) {
        double ax = ex - sx, ay = ey - sy, az = ez - sz;
        double bx = rx - ex, by = ry - ey, bz = rz - ez;
        double la = Math.sqrt(ax * ax + ay * ay + az * az);
        double lb = Math.sqrt(bx * bx + by * by + bz * bz);
        if (la < 1e-6 || lb < 1e-6) return 0.0;
        double cos = Math.max(-1.0, Math.min(1.0, (ax * bx + ay * by + az * bz) / (la * lb)));
        return Math.toDegrees(Math.acos(cos));
    }

    private static void reflectivity(World world, int x, int y, int z, float[] outBands) {
        Block b = safeGetBlock(world, x, y, z);
        if (b == null) {
            outBands[0] = 0.65f; outBands[1] = 0.65f; outBands[2] = 0.60f;
            return;
        }
        Material mat = b.getMaterial();
        if (mat != null && mat.isLiquid()) {
            outBands[0] = 0.7f; outBands[1] = 0.6f; outBands[2] = 0.5f;
            return;
        }
        Block.SoundType sound = b.stepSound;
        if (sound == Block.soundTypeStone || sound == Block.soundTypePiston) {
            outBands[0] = 1.5f; outBands[1] = 1.5f; outBands[2] = 1.45f;
            return;
        }
        if (sound == Block.soundTypeMetal || sound == Block.soundTypeAnvil) {
            outBands[0] = 1.25f; outBands[1] = 1.25f; outBands[2] = 1.3f;
            return;
        }
        if (sound == Block.soundTypeGlass) {
            outBands[0] = 0.8f; outBands[1] = 0.75f; outBands[2] = 0.75f;
            return;
        }
        if (sound == Block.soundTypeWood || sound == Block.soundTypeLadder) {
            outBands[0] = 0.65f; outBands[1] = 0.6f; outBands[2] = 0.5f;
            return;
        }
        if (sound == Block.soundTypeGravel || sound == Block.soundTypeGrass) {
            outBands[0] = 0.35f; outBands[1] = 0.3f; outBands[2] = 0.2f;
            return;
        }
        if (sound == Block.soundTypeSand) {
            outBands[0] = 0.25f; outBands[1] = 0.2f; outBands[2] = 0.12f;
            return;
        }
        if (sound == Block.soundTypeSnow) {
            outBands[0] = 0.18f; outBands[1] = 0.15f; outBands[2] = 0.08f;
            return;
        }
        if (sound == Block.soundTypeCloth) {
            outBands[0] = 0.2f; outBands[1] = 0.1f; outBands[2] = 0.03f;
            return;
        }
        outBands[0] = 0.65f; outBands[1] = 0.65f; outBands[2] = 0.60f;
    }
}

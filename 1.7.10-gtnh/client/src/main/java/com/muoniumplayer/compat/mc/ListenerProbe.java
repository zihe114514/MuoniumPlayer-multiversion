package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticGeometry;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticPassage;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayDebug;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayField;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticSampling;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsRuntime;
import com.muoniumplayer.core.ncm.music.acoustics.DirectPath;
import com.muoniumplayer.core.ncm.music.acoustics.EnergyField;
import com.muoniumplayer.core.ncm.music.acoustics.ListenerSample;
import com.muoniumplayer.core.ncm.music.acoustics.SceneRayBudget;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;

/**
 * 1.7.10 场景声学听者环境采样器：
 * 主线程 {@link #prepareCapture()} 冻结局部方块快照，后台线程在快照上完成射线反射、直达透射与绕射计算。
 */
public final class ListenerProbe implements AcousticsRuntime.ListenerSampler {

    private static final int RAY_COUNT_SETTLED = 1024;
    private static final int RAY_COUNT_MOVING = 384;

    private static final AcousticSampling<BlockKey, Block> LEFT = new AcousticSampling<>();
    private static final AcousticSampling<BlockKey, Block> RIGHT = new AcousticSampling<>();
    private static final double[] ORIGIN = new double[5];

    private final AcousticSampling<BlockKey, Block> field;
    private final ListenerProbe partner;
    private final Object token = SpeakerManager.samplingKey();
    private final boolean worldOutput = SpeakerManager.worldOutput();
    private final SpeakerState speaker;

    private World expectedWorld;
    private AcousticGeometry snapshot;
    private double eyeX, eyeY, eyeZ;
    private boolean submerged, openSky, enclosure;
    private float precipitation, yawRad;

    private ListenerProbe(World world, int channel) {
        this.expectedWorld = world;
        boolean paired = worldOutput && SpeakerManager.layout().paired();
        this.speaker = SpeakerManager.samplingOrigin(world, channel);
        this.field = channel == 0 ? LEFT : RIGHT;
        this.partner = channel == 0 && paired ? new ListenerProbe(world, 1) : null;
    }

    public static ListenerProbe of(Minecraft client) {
        if (client == null || client.thePlayer == null || client.theWorld == null) {
            return null;
        }
        return new ListenerProbe(client.theWorld, 0);
    }

    static double eyeYOf(EntityPlayer player) {
        if (player.boundingBox != null) {
            return player.boundingBox.minY + player.getEyeHeight();
        }
        return player.posY;
    }

    @Override public ListenerProbe partner() { return partner; }
    @Override public SpeakerState emitter() { return speaker; }
    @Override public Object contextKey() { return token; }
    @Override public boolean worldOutput() { return worldOutput; }
    @Override public boolean available() { return !worldOutput || speaker != null; }

    @Override
    public void prepareCapture() {
        Minecraft client = Minecraft.getMinecraft();
        World world = client == null ? null : client.theWorld;
        EntityPlayer player = client == null ? null : client.thePlayer;
        if (world == null || world != expectedWorld || player == null
                || token != SpeakerManager.samplingKey()) {
            throw new IllegalStateException("声学快照所属世界已改变");
        }
        expectedWorld = null;
        eyeX = player.posX;
        eyeY = eyeYOf(player);
        eyeZ = player.posZ;
        int bx = MathHelper.floor_double(eyeX);
        int by = Math.max(0, Math.min(255, MathHelper.floor_double(eyeY)));
        int bz = MathHelper.floor_double(eyeZ);

        yawRad = player.rotationYaw * ((float) Math.PI / 180f);
        submerged = AcousticsRuntime.wantsSubmersion() && player.isInsideOfMaterial(Material.water);
        try {
            openSky = world.canBlockSeeTheSky(bx, by, bz);
        } catch (Throwable ignored) {
            openSky = true;
        }
        precipitation = 0f;
        try {
            if (AcousticsRuntime.wantsRainfall() && world.isRaining() && openSky
                    && world.getBiomeGenForCoords(bx, bz).canSpawnLightningBolt()) {
                precipitation = world.isThundering() ? 1f : 0.5f;
            }
        } catch (Throwable ignored) {
        }
        enclosure = AcousticsRuntime.wantsEnclosure();
        if (available() && (enclosure || speaker != null)) {
            snapshot = new AcousticGeometry(world, bx, by, bz, speaker, enclosure, null);
        }
        if (partner != null) {
            partner.expectedWorld = null;
            partner.eyeX = eyeX;
            partner.eyeY = eyeY;
            partner.eyeZ = eyeZ;
            partner.yawRad = yawRad;
            partner.submerged = submerged;
            partner.openSky = openSky;
            partner.precipitation = precipitation;
            partner.enclosure = enclosure;
            if (partner.available()) {
                partner.snapshot = new AcousticGeometry(world, bx, by, bz, partner.speaker, enclosure, snapshot);
            }
        }
    }

    @Override
    public ListenerSample capture() {
        return capture(null);
    }

    @Override
    public AcousticPassage stagePath(SpeakerState source) {
        return snapshot == null || source == null ? null
                : snapshot.directOcclusion(source.x(), source.y(), source.z(), eyeX, eyeY, eyeZ);
    }

    @Override
    public ListenerSample capture(SceneRayBudget.Share share) {
        final AcousticGeometry world = snapshot;
        final boolean hasSource = speaker != null;
        final double origX = hasSource ? speaker.x() : eyeX;
        final double origY = hasSource ? speaker.y() : eyeY;
        final double origZ = hasSource ? speaker.z() : eyeZ;

        final float directDist;
        final float directPan;
        final AcousticPassage.Transmission transmission;
        final AcousticPassage.Route diff;
        if (hasSource && world != null) {
            double dx = eyeX - origX, dy = eyeY - origY, dz = eyeZ - origZ;
            directDist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            AcousticPassage barrier = world.directOcclusion(origX, origY, origZ, eyeX, eyeY, eyeZ);
            if (barrier == null) {
                field.clear();
                return null;
            }
            transmission = barrier.transmission();
            directPan = DirectPath.arrivalPan(eyeX - origX, eyeZ - origZ, yawRad);
            diff = transmission.needsSearch() ? world.findDiffraction(barrier) : null;
        } else {
            directDist = 0f;
            directPan = 0f;
            transmission = null;
            diff = null;
        }
        final float diffPan = diff == null ? 0f : DirectPath.arrivalPan(
                eyeX - diff.arrival().x(), eyeZ - diff.arrival().z(), yawRad);

        field.observePath(transmission, diff);
        final AcousticRayField.Stats stats;
        if (!enclosure || world == null) {
            stats = AcousticRayField.Stats.NONE;
            field.clear();
        } else {
            stats = castField(world, origX, origY, origZ, eyeX, eyeY, eyeZ, share);
        }

        final AcousticRayField.View view = new AcousticRayField.View(stats, yawRad);

        return new ListenerSample() {
            @Override public boolean submerged() { return submerged; }
            @Override public boolean openSky() { return openSky; }
            @Override public float enclosure() { return stats.enclosure; }
            @Override public float lateEnclosure() { return stats.trapped; }
            @Override public float escapeFraction() { return stats.escape; }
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
            @Override public float[] tapPans() { return view.pans; }
            @Override public AcousticRayField.View reflectionView() { return view; }
            @Override public EnergyField bandHistogram() { return stats.histogram; }
            @Override public AcousticRayDebug.Paths debugPaths() { return stats.debugPaths; }
            @Override public boolean hasDirectSource() { return hasSource; }
            @Override public float directDistanceMeters() { return directDist; }
            @Override public AcousticPassage.Transmission transmission() { return transmission; }
            @Override public AcousticPassage.Route passage() { return diff; }
            @Override public float directPan() { return directPan; }
            @Override public boolean hasDiffraction() { return diff != null; }
            @Override public float diffractionPathMeters() { return diff == null ? 0f : (float) diff.meters(); }
            @Override public float diffractionExcessMeters() { return diff == null ? 0f : (float) diff.excess(); }
            @Override public float diffractionBendDegrees() { return diff == null ? 0f : (float) diff.bend(); }
            @Override public double diffractionEdgeX() { return diff == null ? 0 : diff.arrival().x(); }
            @Override public double diffractionEdgeY() { return diff == null ? 0 : diff.arrival().y(); }
            @Override public double diffractionEdgeZ() { return diff == null ? 0 : diff.arrival().z(); }
            @Override public float diffractionPan() { return diffPan; }
            @Override public double speakerX() { return hasSource ? speaker.x() : 0; }
            @Override public double speakerY() { return hasSource ? speaker.y() : 0; }
            @Override public double speakerZ() { return hasSource ? speaker.z() : 0; }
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

    private record BlockKey(int x, int y, int z) {
    }

    private AcousticRayField.Stats castField(AcousticGeometry world,
                                             double ox, double oy, double oz,
                                             double ex, double ey, double ez,
                                             SceneRayBudget.Share share) {
        final AcousticRayField.Tracer tracer = new AcousticRayField.Tracer() {
            @Override public SpeakerState emitter() { return speaker; }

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
                if (blockKey instanceof BlockKey k) {
                    ListenerProbe.reflectivity(world.blockAt(k.x, k.y, k.z), outBands);
                } else {
                    outBands[0] = 0.65f;
                    outBands[1] = 0.65f;
                    outBands[2] = 0.60f;
                }
            }
        };
        return field.sample(speaker == null ? token : speaker, AcousticsRuntime.geometryEpoch(), tracer,
                (pos, cachedBlock) -> world.known(pos.x, pos.y, pos.z) && world.blockAt(pos.x, pos.y, pos.z) == cachedBlock,
                ox, oy, oz, ex, ey, ez, RAY_COUNT_MOVING, RAY_COUNT_SETTLED, share);
    }

    private AcousticRayField.Hit voxelRayCast(AcousticGeometry world,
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
            boolean skipped = ignore != null && ignore.x == x && ignore.y == y && ignore.z == z;
            if (!skipped) {
                if (!world.known(x, y, z)) {
                    if (world.unloaded(x, y, z) || ignore == null) {
                        return AcousticRayField.Hit.UNKNOWN;
                    }
                    return null;
                }
                BlockKey key = new BlockKey(x, y, z);
                Block b = field.cell(key);
                if (b == null) {
                    b = world.blockAt(x, y, z);
                    if (field.hasSpace()) {
                        field.remember(key, b);
                    }
                }
                if (AcousticGeometry.isAcousticBlocker(b)) {
                    double hx = fx + dx * t;
                    double hy = fy + dy * t;
                    double hz = fz + dz * t;
                    if (nx == 0 && ny == 0 && nz == 0) {
                        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
                        if (ax >= ay && ax >= az) nx = dx > 0 ? -1 : 1;
                        else if (ay >= az) ny = dy > 0 ? -1 : 1;
                        else nz = dz > 0 ? -1 : 1;
                    }
                    return new AcousticRayField.Hit(hx, hy, hz, nx, ny, nz, key);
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

    private static void reflectivity(Block b, float[] outBands) {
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

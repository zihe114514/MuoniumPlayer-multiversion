package com.muoniumplayer.core.ncm.music.acoustics;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * 1.7.10 GTNH 局部声学方块快照：
 * 在客户端线程截取听者与声源附近的区块段（使用 {@link ExtendedBlockStorage#getBlockByExtId} 以兼容 GTNH EndlessIDs），
 * 供后台线程无锁、只读地执行射线反射、直达透射与绕射搜索。
 */
public final class AcousticGeometry {

    private static final int RADIUS = 3;
    private static final int WORLD_SECTIONS = 16;

    private final int minX, minY, minZ, width, depth, layers;
    private final boolean[] known;
    private final boolean[] unloaded;
    private final Block[][] cells;

    public AcousticGeometry(World world, int eyeX, int eyeY, int eyeZ,
                            SpeakerState speaker, boolean reflections, AcousticGeometry sibling) {
        int x = eyeX >> 4;
        int y = eyeY >> 4;
        int z = eyeZ >> 4;
        int sx = speaker == null ? x : MathHelper.floor_double(speaker.x()) >> 4;
        int sy = speaker == null ? y : MathHelper.floor_double(speaker.y()) >> 4;
        int sz = speaker == null ? z : MathHelper.floor_double(speaker.z()) >> 4;
        int radius = reflections ? RADIUS : 1;
        this.minX = Math.min(x, sx) - radius;
        this.minY = Math.min(y, sy) - radius;
        this.minZ = Math.min(z, sz) - radius;
        this.width = Math.abs(x - sx) + 2 * radius + 1;
        this.depth = Math.abs(z - sz) + 2 * radius + 1;
        this.layers = Math.abs(y - sy) + 2 * radius + 1;
        if (width > 18 || depth > 18 || layers > 18) {
            throw new IllegalArgumentException("音响超出快照范围");
        }
        int total = width * depth * layers;
        this.known = new boolean[total];
        this.unloaded = new boolean[total];
        this.cells = new Block[total][];

        copy(world, sx, sy, sz, radius, sibling);
        if (speaker != null) {
            int steps = Math.max(Math.abs(x - sx), Math.max(Math.abs(y - sy), Math.abs(z - sz)));
            for (int i = 1; i <= steps; i++) {
                double t = (double) i / steps;
                copy(world,
                        sx + (int) Math.round((x - sx) * t),
                        sy + (int) Math.round((y - sy) * t),
                        sz + (int) Math.round((z - sz) * t),
                        1, sibling);
            }
        }
    }

    private void copy(World world, int cx, int cy, int cz, int radius, AcousticGeometry sibling) {
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                boolean loaded = world.getChunkProvider() != null && world.getChunkProvider().chunkExists(x, z);
                ExtendedBlockStorage[] sections = null;
                if (loaded) {
                    try {
                        Chunk chunk = world.getChunkFromChunkCoords(x, z);
                        if (chunk != null) {
                            sections = chunk.getBlockStorageArray();
                        }
                    } catch (Throwable ignored) {
                        sections = null;
                    }
                }
                for (int y = cy - radius; y <= cy + radius; y++) {
                    int idx = index(x, y, z);
                    if (idx < 0) continue;
                    if (sections == null) {
                        unloaded[idx] = true;
                        continue;
                    }
                    if (known[idx]) continue;
                    known[idx] = true;
                    if (sibling != null) {
                        int other = sibling.index(x, y, z);
                        if (other >= 0 && sibling.known[other]) {
                            cells[idx] = sibling.cells[other];
                            continue;
                        }
                    }
                    if (y < 0 || y >= WORLD_SECTIONS || y >= sections.length) continue;
                    ExtendedBlockStorage ebs = sections[y];
                    if (ebs == null || ebs.isEmpty()) continue;
                    Block[] copy = new Block[4096];
                    boolean anyNonAir = false;
                    for (int ly = 0; ly < 16; ly++) {
                        int yOff = ly << 8;
                        for (int lz = 0; lz < 16; lz++) {
                            int zOff = yOff | (lz << 4);
                            for (int lx = 0; lx < 16; lx++) {
                                Block b = ebs.getBlockByExtId(lx, ly, lz);
                                if (b != null && b != Blocks.air) {
                                    copy[zOff | lx] = b;
                                    anyNonAir = true;
                                }
                            }
                        }
                    }
                    if (anyNonAir) {
                        cells[idx] = copy;
                    }
                }
            }
        }
    }

    private int index(int cx, int cy, int cz) {
        int dx = cx - minX, dy = cy - minY, dz = cz - minZ;
        if (dx < 0 || dx >= width || dy < 0 || dy >= layers || dz < 0 || dz >= depth) return -1;
        return (dy * depth + dz) * width + dx;
    }

    public boolean known(int x, int y, int z) {
        int i = index(x >> 4, y >> 4, z >> 4);
        return i >= 0 && known[i];
    }

    public boolean unloaded(int x, int y, int z) {
        int i = index(x >> 4, y >> 4, z >> 4);
        return i >= 0 && unloaded[i];
    }

    public Block blockAt(int x, int y, int z) {
        int i = index(x >> 4, y >> 4, z >> 4);
        if (i < 0 || cells[i] == null) {
            return Blocks.air;
        }
        Block b = cells[i][((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
        return b == null ? Blocks.air : b;
    }

    public AcousticPassage directOcclusion(double fx, double fy, double fz,
                                           double tx, double ty, double tz) {
        AcousticPassage passage = new AcousticPassage(
                new AcousticPassage.Point(fx, fy, fz),
                new AcousticPassage.Point(tx, ty, tz));
        return trace(fx, fy, fz, tx, ty, tz, passage) ? passage : null;
    }

    public AcousticPassage.Route findDiffraction(AcousticPassage passage) {
        return passage.search((a, b) -> trace(a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), null));
    }

    private boolean trace(double fx, double fy, double fz,
                          double tx, double ty, double tz,
                          AcousticPassage measurement) {
        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) {
            return true;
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

        int maxIter = (int) Math.min(256, Math.ceil(len * 3.0) + 4);
        for (int i = 0; i < maxIter; i++) {
            if (!known(x, y, z)) {
                return false;
            }
            Block b = blockAt(x, y, z);
            if (isSolidCollider(b)) {
                if (measurement == null) {
                    return false;
                }
                measurement.cell(x, y, z, classifyMaterial(b));
                measurement.box(
                        b.getBlockBoundsMinX(), b.getBlockBoundsMinY(), b.getBlockBoundsMinZ(),
                        b.getBlockBoundsMaxX(), b.getBlockBoundsMaxY(), b.getBlockBoundsMaxZ());
            }
            if (x == endX && y == endY && z == endZ) {
                break;
            }
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                if (tMaxX > 1.0) break;
                tMaxX += tDeltaX;
                x += stepX;
            } else if (tMaxY <= tMaxZ) {
                if (tMaxY > 1.0) break;
                tMaxY += tDeltaY;
                y += stepY;
            } else {
                if (tMaxZ > 1.0) break;
                tMaxZ += tDeltaZ;
                z += stepZ;
            }
        }
        return true;
    }

    public static boolean isSolidCollider(Block b) {
        if (b == null || b == Blocks.air) return false;
        Material m = b.getMaterial();
        if (m == null || m == Material.air || m.isLiquid()) return false;
        return m.blocksMovement() || b.isOpaqueCube();
    }

    public static boolean isAcousticBlocker(Block b) {
        if (b == null || b == Blocks.air) return false;
        Material m = b.getMaterial();
        if (m == null || m == Material.air) return false;
        if (m.isLiquid()) return true;
        return m.blocksMovement() || b.isOpaqueCube();
    }

    private static AcousticPassage.Material classifyMaterial(Block b) {
        Block.SoundType sound = b.stepSound;
        if (sound == Block.soundTypeWood || sound == Block.soundTypeLadder) {
            return AcousticPassage.Material.WOOD;
        }
        if (sound == Block.soundTypeGlass) {
            return AcousticPassage.Material.GLASS;
        }
        if (sound == Block.soundTypeMetal || sound == Block.soundTypeAnvil) {
            return AcousticPassage.Material.METAL;
        }
        if (sound == Block.soundTypeCloth || sound == Block.soundTypeSnow) {
            return AcousticPassage.Material.FIBER;
        }
        if (sound == Block.soundTypeGrass) {
            return AcousticPassage.Material.FOLIAGE;
        }
        return AcousticPassage.Material.MASONRY;
    }
}

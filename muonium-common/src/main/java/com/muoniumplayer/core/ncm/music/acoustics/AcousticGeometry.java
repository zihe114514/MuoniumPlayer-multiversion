package com.muoniumplayer.core.ncm.music.acoustics;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import java.util.function.Function;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.material.FluidState;

/**
 * 由客户端线程截取，只读交给一次后台投射。保留调色板压缩，不展开 4096 格，
 * 不携带世界、区块、方块实体或回调。最低高度访问器由对应版本实现。
 */
public abstract class AcousticGeometry implements BlockGetter {
    private static final int RADIUS = 3;
    private final int height;
    protected final int bottom;
    private final int minX, minY, minZ, width, depth, layers;
    private final boolean[] known;
    private final boolean[] unloaded;
    private final PalettedContainer<BlockState>[] cells;

    @SuppressWarnings("unchecked")
    protected AcousticGeometry(Level level, int bottom, BlockPos eye, SpeakerState speaker, boolean reflections,
                               AcousticGeometry sibling) {
        this.bottom = bottom;
        height = level.getHeight();
        int x = eye.getX() >> 4, y = eye.getY() >> 4, z = eye.getZ() >> 4;
        int sx = speaker == null ? x : (int) Math.floor(speaker.x()) >> 4;
        int sy = speaker == null ? y : (int) Math.floor(speaker.y()) >> 4;
        int sz = speaker == null ? z : (int) Math.floor(speaker.z()) >> 4;
        int radius = reflections ? RADIUS : 1;
        minX = Math.min(x, sx) - radius;
        minY = Math.min(y, sy) - radius;
        minZ = Math.min(z, sz) - radius;
        width = Math.abs(x - sx) + 2 * radius + 1;
        depth = Math.abs(z - sz) + 2 * radius + 1;
        layers = Math.abs(y - sy) + 2 * radius + 1;
        // 采样前已过射程检查；传送或损坏坐标不能导致无界数组。
        if (width > 18 || depth > 18 || layers > 18) throw new IllegalArgumentException("音响超出快照范围");
        known = new boolean[width * depth * layers];
        unloaded = new boolean[known.length];
        cells = (PalettedContainer<BlockState>[]) new PalettedContainer<?>[known.length];
        copy(level, sx, sy, sz, radius, sibling);
        if (speaker != null) {
            // 远距离音箱仅沿源耳连线补一格区段的邻域，避免复制整块长方体。
            int steps = Math.max(Math.abs(x - sx), Math.max(Math.abs(y - sy), Math.abs(z - sz)));
            for (int i = 1; i <= steps; i++) {
                double t = (double) i / steps;
                copy(level, sx + (int) Math.round((x - sx) * t), sy + (int) Math.round((y - sy) * t),
                        sz + (int) Math.round((z - sz) * t), 1, sibling);
            }
        }
    }

    private void copy(Level level, int cx, int cy, int cz, int radius, AcousticGeometry sibling) {
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                LevelChunkSection[] sections = chunk == null ? null : chunk.getSections();
                for (int y = cy - radius; y <= cy + radius; y++) {
                    int index = index(x, y, z);
                    if (sections == null) {
                        unloaded[index] = true;
                        continue;
                    }
                    if (known[index]) continue;
                    known[index] = true;
                    // 同一次客户端采样的左右音箱复用重合区段的只读调色板。
                    if (sibling != null) {
                        int other = sibling.index(x, y, z);
                        if (other >= 0 && sibling.known[other]) {
                            cells[index] = sibling.cells[other];
                            continue;
                        }
                    }
                    int section = y - (bottom >> 4);
                    if (section < 0 || section >= sections.length) continue;
                    LevelChunkSection source = sections[section];
                    if (!source.hasOnlyAir()) cells[index] = source.getStates().copy();
                }
            }
        }
    }

    private int index(int x, int y, int z) {
        int dx = x - minX, dy = y - minY, dz = z - minZ;
        if (dx < 0 || dx >= width || dy < 0 || dy >= layers || dz < 0 || dz >= depth) return -1;
        return (dy * depth + dz) * width + dx;
    }

    /** 只测当前快照。未知区段既不允许透射，也不能作为绕射捷径。 */
    public final AcousticPassage directOcclusion(Vec3 from, Vec3 to) {
        AcousticPassage passage = new AcousticPassage(new AcousticPassage.Point(from.x, from.y, from.z),
                new AcousticPassage.Point(to.x, to.y, to.z));
        return trace(from, to, passage) ? passage : null;
    }

    public final AcousticPassage.Route findDiffraction(AcousticPassage passage) {
        return passage.search((a, b) -> trace(new Vec3(a.x(), a.y(), a.z()), new Vec3(b.x(), b.y(), b.z()), null));
    }

    private boolean trace(Vec3 from, Vec3 to, AcousticPassage measurement) {
        return BlockGetter.traverseBlocks(from, to, this, (world, pos) -> {
            if (!world.known(pos)) return Boolean.FALSE;
            BlockState state = world.getBlockState(pos);
            if (state.isAir()) return null;
            VoxelShape shape = ClipContext.Block.COLLIDER.get(state, world, pos, CollisionContext.empty());
            if (measurement == null) {
                return shape.clip(from, to, pos) == null ? null : Boolean.FALSE;
            }
            measurement.cell(pos.getX(), pos.getY(), pos.getZ(), world.sounds().material(state));
            shape.forAllBoxes(measurement::box);
            return null;
        }, world -> Boolean.TRUE);
    }

    /** A snapshot reads only block state, never the active level or its registries. */
    protected abstract Sounds<?> sounds();

    protected record Sounds<T>(Function<BlockState, T> key, T wood, T stem, T glass, T metal,
                               T copper, T wool, T snow, T moss, T grass) {
        public Sounds {}

        AcousticPassage.Material material(BlockState state) {
            T sound = key.apply(state);
            if (sound == wood || sound == stem) return AcousticPassage.Material.WOOD;
            if (sound == glass) return AcousticPassage.Material.GLASS;
            if (sound == metal || sound == copper) return AcousticPassage.Material.METAL;
            if (sound == wool || sound == snow || sound == moss) return AcousticPassage.Material.FIBER;
            if (sound == grass) return AcousticPassage.Material.FOLIAGE;
            return AcousticPassage.Material.MASONRY;
        }
    }

    public final boolean known(BlockPos pos) {
        int i = index(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        return i >= 0 && known[i];
    }

    public final boolean unloaded(BlockPos pos) {
        int i = index(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        return i >= 0 && unloaded[i];
    }

    @Override public final int getHeight() { return height; }

    @Override public final BlockState getBlockState(BlockPos pos) {
        int i = index(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        if (i < 0 || cells[i] == null) return Blocks.AIR.defaultBlockState();
        return cells[i].get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
    }

    @Override public final FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    /** 方块实体不跨线程，依赖实体的动态形状只能使用方块状态的默认几何。 */
    @Override public final BlockEntity getBlockEntity(BlockPos pos) { return null; }
}

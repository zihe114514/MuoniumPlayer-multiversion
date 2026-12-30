package com.muoniumplayer.compat.mc;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.renderer.DynamicGpuData.ChunkSectionInfo;
import net.minecraft.client.renderer.DynamicGpuData.IndexedDraw;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSectionBufferSlice;

/**
 * In 26.4 a visible layer has its own section record. Both offsets refer to this
 * pass's vertex data, including the baked face range. Never share by position alone.
 * A compiled mesh owns its own layer mask and weak views of its stationary allocations.
 * Visibility, ordering, transparency sorting and uploads belong to the current pass.
 */
public final class SectionDrawCache {
    private static final int LIMIT = 16384;
    private ChunkSectionInfo[] sections = new ChunkSectionInfo[256];
    private IndexedDraw[] draws = new IndexedDraw[512];
    private int sectionCount, drawCount;
    private final List<ArrayList<IndexedDraw>> pendingGroups = new ArrayList<>(8);
    private final int[] previousSizes = new int[32];
    private WeakReference<SectionRenderDispatcher> owner;
    private static final boolean VERIFY = Boolean.getBoolean("muonium.performance.verifySections");
    private long verified;

    /**
     * Late sessions cannot add a field to a compiled mesh or a LevelRenderer.
     * Both have identity equality. The side entries are invalidated on the
     * original upload/close boundaries and never own a live GPU buffer.
     */
    public static final class Session {
        private static final java.util.Map<net.minecraft.client.renderer.LevelRenderer, SectionDrawCache> owners =
                new java.util.WeakHashMap<>();
        private static final java.util.Map<CompiledSectionMesh, MeshData> metadata =
                java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
        private static final java.util.ArrayDeque<SectionDrawCache> passes = new java.util.ArrayDeque<>();
        private Session() {}

        public static void begin(net.minecraft.client.renderer.LevelRenderer owner, List<ChunkSectionInfo> sections) {
            if (!com.muoniumplayer.live.TerrainEvents.active()) return;
            var cache = owners.computeIfAbsent(owner, ignored -> new SectionDrawCache());
            cache.begin(sections);
            passes.push(cache);
        }
        public static void end() {
            if (!passes.isEmpty()) passes.pop().end();
        }
        public static ChunkSectionLayer[] layers(SectionMesh mesh) {
            return passes.isEmpty() ? ChunkSectionLayer.values() : SectionDrawCache.layers(mesh);
        }
        public static RenderSectionBufferSlice slice(SectionRenderDispatcher dispatcher, SectionMesh mesh,
                                                      ChunkSectionLayer layer, SectionMesh.SectionDraw draw) {
            var cache = passes.peek();
            return cache == null ? dispatcher.getRenderSectionSlice(mesh, layer) : cache.slice(dispatcher, mesh, layer, draw);
        }
        public static ArrayList<IndexedDraw> group() {
            return passes.isEmpty() ? new ArrayList<>() : passes.peek().newGroup();
        }
        public static ChunkSectionInfo section(int x, int y, int z, float visibility, int first, int baked) {
            return passes.isEmpty() ? new ChunkSectionInfo(x, y, z, visibility, first, baked)
                    : passes.peek().section(x, y, z, visibility, first, baked);
        }
        public static IndexedDraw draw(int count, int instances, int first, int vertex, int base) {
            return passes.isEmpty() ? new IndexedDraw(count, instances, first, vertex, base)
                    : passes.peek().draw(count, instances, first, vertex, base);
        }
        public static void changed(CompiledSectionMesh mesh) { metadata.remove(mesh); }
        public static void release() {
            passes.clear();
            owners.clear();
            metadata.clear();
        }
    }

    private static MeshData stationary(SectionMesh mesh) {
        if (mesh instanceof MeshAccess access) return access.muonium$stationaryLayers();
        if (Session.passes.isEmpty() || mesh.getClass() != CompiledSectionMesh.class) return null;
        return Session.metadata.computeIfAbsent((CompiledSectionMesh) mesh, ignored -> new MeshData());
    }

    public interface MeshAccess {
        MeshData muonium$stationaryLayers();
    }

    public static final class MeshData {
        private ChunkSectionLayer[] layers;
        private WeakReference<SectionRenderDispatcher> owner;
        private WeakReference<RenderSectionBufferSlice> solid, cutout;
    }

    public void begin(List<ChunkSectionInfo> dest) {
        if (dest.isEmpty() && dest instanceof ArrayList<?> list) list.ensureCapacity(sectionCount);
        pendingGroups.clear();
        sectionCount = drawCount = 0;
    }

    /** Reserve last pass's sizes without recycling lists that another renderer could still read. */
    public ArrayList<IndexedDraw> newGroup() {
        if (pendingGroups.size() >= previousSizes.length) return new ArrayList<>();
        int expected = previousSizes[pendingGroups.size()];
        ArrayList<IndexedDraw> fresh = expected == 0 ? new ArrayList<>() : new ArrayList<>(expected);
        pendingGroups.add(fresh);
        return fresh;
    }

    public void end() {
        int n = pendingGroups.size();
        for (int i = 0; i < n; i++) {
            int count = pendingGroups.get(i).size();
            previousSizes[i] = count <= LIMIT ? count : 0;
        }
        Arrays.fill(previousSizes, n, previousSizes.length, 0);
        pendingGroups.clear();
    }

    public ChunkSectionInfo section(int x, int y, int z, float visibility, int first, int baked) {
        if (sectionCount == LIMIT) return new ChunkSectionInfo(x, y, z, visibility, first, baked);
        int slot = sectionCount++;
        if (slot == sections.length) sections = Arrays.copyOf(sections, slot * 2);
        var previous = sections[slot];
        if (previous != null && previous.x() == x && previous.y() == y && previous.z() == z
                && previous.bufferStartOffset() == first && previous.bakedBufferOffset() == baked
                && Float.floatToRawIntBits(previous.visibility()) == Float.floatToRawIntBits(visibility)) return previous;
        return sections[slot] = new ChunkSectionInfo(x, y, z, visibility, first, baked);
    }

    public IndexedDraw draw(int count, int instances, int first, int vertex, int base) {
        if (drawCount == LIMIT) return new IndexedDraw(count, instances, first, vertex, base);
        int slot = drawCount++;
        if (slot == draws.length) draws = Arrays.copyOf(draws, slot * 2);
        var previous = draws[slot];
        if (previous != null && previous.indexCount() == count && previous.instanceCount() == instances
                && previous.firstIndex() == first && previous.baseVertex() == vertex && previous.baseInstance() == base)
            return previous;
        return draws[slot] = new IndexedDraw(count, instances, first, vertex, base);
    }

    // The vanilla loop calls values() per visible section, then resolves buffer slices even
    // for absent draws. Only the unmodified mesh contract permits skipping those lookups.
    private static final class Layers {
        static final ChunkSectionLayer[] ALL = ChunkSectionLayer.values();
        static final ChunkSectionLayer[][] MASKS = masks();

        private static ChunkSectionLayer[][] masks() {
            if (ALL.length != 3) return null;
            var result = new ChunkSectionLayer[8][];
            for (int mask = 0; mask < result.length; mask++) {
                var entries = new ChunkSectionLayer[Integer.bitCount(mask)];
                int n = 0;
                for (int i = 0; i < ALL.length; i++) if ((mask & (1 << i)) != 0) entries[n++] = ALL[i];
                result[mask] = entries;
            }
            return result;
        }
    }

    /** Borrowed read-only for the duration of the enhanced for loop. */
    public static ChunkSectionLayer[] layers(SectionMesh mesh) {
        if (Layers.MASKS == null) return Layers.ALL;
        if (mesh == CompiledSectionMesh.EMPTY || mesh == CompiledSectionMesh.UNCOMPILED) return Layers.MASKS[0];
        if (mesh.getClass() != CompiledSectionMesh.class) return Layers.ALL;
        MeshData state = stationary(mesh);
        if (state != null && state.layers != null && !VERIFY) return state.layers;
        int mask = (mesh.getSectionDraw(Layers.ALL[0]) == null ? 0 : 1)
                | (mesh.getSectionDraw(Layers.ALL[1]) == null ? 0 : 2)
                | (mesh.getSectionDraw(Layers.ALL[2]) == null ? 0 : 4);
        var layers = Layers.MASKS[mask];
        if (state != null) {
            if (VERIFY && state.layers != null && state.layers != layers)
                throw new IllegalStateException("Changed layer mask without a mesh update");
            state.layers = layers;
        }
        return layers;
    }

    /**
     * Called under the dispatcher's copy lock. A compile publishes a fresh mesh. Only
     * TRANSLUCENT is re-sorted on an existing mesh. Never cache a pending or custom index
     * buffer. Upload callbacks and close discard both weak views before any reuse.
     */
    public RenderSectionBufferSlice slice(SectionRenderDispatcher dispatcher, SectionMesh mesh,
                                          ChunkSectionLayer layer, SectionMesh.SectionDraw draw) {
        if (draw == null || draw.hasCustomIndexBuffer()
                || (layer != ChunkSectionLayer.SOLID && layer != ChunkSectionLayer.CUTOUT)
                || mesh.getClass() != CompiledSectionMesh.class
                || dispatcher.getClass() != SectionRenderDispatcher.class)
            return dispatcher.getRenderSectionSlice(mesh, layer);
        MeshData state = stationary(mesh);
        if (state == null) return dispatcher.getRenderSectionSlice(mesh, layer);
        if (owner == null || !owner.refersTo(dispatcher)) owner = new WeakReference<>(dispatcher);
        if (state.owner != owner) {
            state.solid = state.cutout = null;
            state.owner = owner;
        }
        boolean solid = layer == ChunkSectionLayer.SOLID;
        var ref = solid ? state.solid : state.cutout;
        var found = ref == null ? null : ref.get();
        if (found != null && !found.vertexBuffer().isClosed()) {
            if (VERIFY) {
                var exact = dispatcher.getRenderSectionSlice(mesh, layer);
                if (exact == null || exact.vertexBuffer() != found.vertexBuffer()
                        || exact.vertexBufferOffset() != found.vertexBufferOffset() || exact.indexBuffer() != null
                        || exact.indexBufferOffset() != found.indexBufferOffset())
                    throw new IllegalStateException("Stale chunk slice for " + layer);
                if (++verified == 1 || verified % 1_000_000 == 0)
                    System.out.println("[Muonium/Sections] verified=" + verified);
            }
            return found;
        }
        var slice = dispatcher.getRenderSectionSlice(mesh, layer);
        if (slice != null && slice.indexBuffer() == null) {
            if (solid) state.solid = new WeakReference<>(slice);
            else state.cutout = new WeakReference<>(slice);
        }
        return slice;
    }
}

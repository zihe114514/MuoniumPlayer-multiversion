package com.muoniumplayer.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.muoniumplayer.compat.mc.SectionDrawCache;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.DynamicGpuData.ChunkSectionInfo;
import net.minecraft.client.renderer.DynamicGpuData.IndexedDraw;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional vanilla terrain fast path. A replacement renderer can own any or all of these sites. */
@Mixin(value = LevelRenderer.class, priority = 800)
abstract class SectionDrawMixin {
    @Unique private static final String muonium$extract =
            "@muonium:vanillasection(extractSectionDrawGroups(ZLjava/util/List;Ljava/util/Map;)I)";
    @Unique private static final boolean muonium$reuse =
            Boolean.parseBoolean(System.getProperty("muonium.performance.sectionCache", "true"));
    @Unique private SectionDrawCache muonium$draws;

    @Inject(method = muonium$extract, at = @At("HEAD"), require = 0)
    private void muonium$begin(boolean ordered, List<ChunkSectionInfo> sections, Map<?, ?> groups,
                               CallbackInfoReturnable<Integer> ci) {
        if (!muonium$reuse) return;
        if (muonium$draws == null) muonium$draws = new SectionDrawCache();
        muonium$draws.begin(sections);
    }

    @Inject(method = muonium$extract, at = @At("RETURN"), require = 0)
    private void muonium$end(boolean ordered, List<ChunkSectionInfo> sections, Map<?, ?> groups,
                             CallbackInfoReturnable<Integer> ci) {
        if (muonium$draws != null) muonium$draws.end();
    }

    @Redirect(method = muonium$extract, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;values()[Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"))
    private ChunkSectionLayer[] muonium$presentLayers(@Local(ordinal = 0) SectionMesh mesh) {
        return muonium$reuse ? SectionDrawCache.layers(mesh) : ChunkSectionLayer.values();
    }

    @Redirect(method = muonium$extract, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;getRenderSectionSlice("
                    + "Lnet/minecraft/client/renderer/chunk/SectionMesh;Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)"
                    + "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSectionBufferSlice;"))
    private SectionRenderDispatcher.RenderSectionBufferSlice muonium$slice(SectionRenderDispatcher dispatcher,
            SectionMesh mesh, ChunkSectionLayer layer, @Local(ordinal = 0) SectionMesh.SectionDraw draw) {
        return muonium$draws == null ? dispatcher.getRenderSectionSlice(mesh, layer)
                : muonium$draws.slice(dispatcher, mesh, layer, draw);
    }

    @Redirect(method = muonium$extract, require = 0,
            at = @At(value = "NEW", target = "()Ljava/util/ArrayList;"))
    private ArrayList<IndexedDraw> muonium$drawGroup() {
        return muonium$draws == null ? new ArrayList<>() : muonium$draws.newGroup();
    }

    @Redirect(method = muonium$extract, require = 0, at = @At(value = "NEW",
            target = "(IIIFII)Lnet/minecraft/client/renderer/DynamicGpuData$ChunkSectionInfo;"))
    private ChunkSectionInfo muonium$section(int x, int y, int z, float visibility, int first, int baked) {
        return muonium$draws == null ? new ChunkSectionInfo(x, y, z, visibility, first, baked)
                : muonium$draws.section(x, y, z, visibility, first, baked);
    }

    @Redirect(method = muonium$extract, require = 0, at = @At(value = "NEW",
            target = "(IIIII)Lnet/minecraft/client/renderer/DynamicGpuData$IndexedDraw;"))
    private IndexedDraw muonium$indexed(int count, int instances, int first, int vertex, int base) {
        return muonium$draws == null ? new IndexedDraw(count, instances, first, vertex, base)
                : muonium$draws.draw(count, instances, first, vertex, base);
    }
}

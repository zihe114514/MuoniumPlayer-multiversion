package com.muoniumplayer.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 26.1.2 writes DynamicUniformStorage through the command encoder mapped buffer.
 * Each invocation writes the same read-only model view into every section's std140 block.
 * Camera and shadow passes must never share a mutable matrix across invocations.
 */
@Mixin(value = LevelRenderer.class, priority = 800)
abstract class SectionDrawMixin {
    @Unique private static final String muonium$prepare = "@muonium:vanillasection(prepareChunkRenders(Lorg/joml/Matrix4fc;)"
            + "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;)";
    @Unique private static final boolean muonium$reuse =
            Boolean.parseBoolean(System.getProperty("muonium.performance.sectionCache", "true"));
    @Unique private static final boolean muonium$verify = Boolean.getBoolean("muonium.performance.verifySections");
    @Unique private ChunkSectionLayer[] muonium$layers;
    @Unique private long muonium$checked;

    @Redirect(method = muonium$prepare, require = 0, at = @At(value = "NEW",
            target = "(Lorg/joml/Matrix4fc;)Lorg/joml/Matrix4f;"))
    private Matrix4f muonium$sectionView(Matrix4fc view, @Share("view") LocalRef<Matrix4f> local) {
        if (!muonium$reuse) return new Matrix4f(view);
        Matrix4f snapshot = local.get();
        if (snapshot == null) {
            snapshot = new Matrix4f(view);
            local.set(snapshot);
        } else if (muonium$verify) {
            if (!snapshot.equals(new Matrix4f(view)))
                throw new IllegalStateException("View matrix changed during terrain extraction");
            if (++muonium$checked == 1 || muonium$checked % 1_000_000 == 0)
                System.out.println("[Muonium/Sections] verified=" + muonium$checked);
        }
        return snapshot;
    }

    // Only the enhanced-for enumeration inside the visible section loop. The first
    // values() sets up the per-layer map outside that loop.
    @Redirect(method = muonium$prepare, require = 0, at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;values()"
                    + "[Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"))
    private ChunkSectionLayer[] muonium$drawLayers() {
        if (!muonium$reuse) return ChunkSectionLayer.values();
        if (muonium$layers == null) muonium$layers = ChunkSectionLayer.values();
        return muonium$layers;
    }

    // Both null checks branch to the same loop increment. Skip the allocator lookup
    // only when a vanilla dispatcher would have returned a slice that cannot be used.
    @Redirect(method = muonium$prepare, require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;getRenderSectionSlice("
                    + "Lnet/minecraft/client/renderer/chunk/SectionMesh;Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)"
                    + "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSectionBufferSlice;"))
    private SectionRenderDispatcher.RenderSectionBufferSlice muonium$drawSlice(SectionRenderDispatcher dispatcher,
            SectionMesh mesh, ChunkSectionLayer layer, @Local(ordinal = 0) SectionMesh.SectionDraw draw) {
        if (muonium$reuse && draw == null && dispatcher.getClass() == SectionRenderDispatcher.class) return null;
        return dispatcher.getRenderSectionSlice(mesh, layer);
    }
}

package com.muoniumplayer.mixin;

import com.muoniumplayer.compat.mc.SectionDrawCache;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Both geometry uploads and translucent re-sorts in 26.4 invalidate borrowed slice views. */
@Mixin(CompiledSectionMesh.class)
abstract class SectionMeshMixin implements SectionDrawCache.MeshAccess {
    @Unique private volatile SectionDrawCache.MeshData muonium$mesh;

    @Override public SectionDrawCache.MeshData muonium$stationaryLayers() {
        var data = muonium$mesh;
        if (data == null) muonium$mesh = data = new SectionDrawCache.MeshData();
        return data;
    }

    @Inject(method = {
            "setVertexBufferUploaded(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)V",
            "setIndexBufferUploaded(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)V"
    }, at = @At("HEAD"), require = 2)
    private void muonium$uploaded(ChunkSectionLayer layer, CallbackInfo ci) {
        muonium$mesh = null;
    }

    @Inject(method = "close()V", at = @At("HEAD"))
    private void muonium$release(CallbackInfo ci) {
        muonium$mesh = null;
    }
}

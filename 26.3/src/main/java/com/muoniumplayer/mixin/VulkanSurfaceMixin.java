package com.muoniumplayer.mixin;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import com.muoniumplayer.compat.vulkan.VulkanProbe;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.muoniumplayer.render.skija.GgtuFrame;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The window owns exactly one production or diagnostic layer. MC retains its swapchain. */
@Mixin(VulkanGpuSurface.class)
public abstract class VulkanSurfaceMixin {
    @Shadow @Final private VulkanDevice device;
    @Unique private VulkanProbe muonium$probe;
    @Unique private SkijaVulkanLayer muonium$ui;
    @Unique private static final boolean muonium$enabled = Boolean.getBoolean("muonium.vulkan.probe");

    @Inject(method = "blitFromTexture(Lcom/mojang/renderpearl/backend/api/CommandEncoderBackend;Lcom/mojang/renderpearl/api/textures/GpuTextureView;)V",
            at = @At("HEAD"))
    private void muonium$beforeBlit(CommandEncoderBackend encoder, GpuTextureView color, CallbackInfo ci) {
        if (!muonium$enabled) {
            if (GgtuFrame.handled()) return;
            if (muonium$ui == null) muonium$ui = new SkijaVulkanLayer(device);
            muonium$ui.renderUi((VulkanCommandEncoder) encoder, color);
            return;
        }
        if (muonium$probe == null) muonium$probe = new VulkanProbe(device);
        muonium$probe.frame((VulkanCommandEncoder) encoder, color);
    }

    @Inject(method = "present()V", at = @At("RETURN"))
    private void muonium$afterPresent(CallbackInfo ci) {
        if (muonium$ui != null && !GgtuFrame.handled()) muonium$ui.afterPresent();
        if (muonium$probe != null) muonium$probe.afterPresent();
    }

    @Inject(method = "close()V", at = @At("HEAD"))
    private void muonium$release(CallbackInfo ci) {
        if (muonium$probe != null) muonium$probe.close();
        GgtuFrame.useWindow();
        if (muonium$ui != null) muonium$ui.close();
    }
}

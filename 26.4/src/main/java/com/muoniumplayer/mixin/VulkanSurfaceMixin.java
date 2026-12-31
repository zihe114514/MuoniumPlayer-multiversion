package com.muoniumplayer.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.backend.vulkan.D3D12GpuSurface;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import com.muoniumplayer.compat.vulkan.VulkanProbe;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.muoniumplayer.render.skija.GgtuFrame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** DXGI also blits a Vulkan texture. Composite before its copy to the imported swapchain image. */
@Mixin({VulkanGpuSurface.class, D3D12GpuSurface.class})
public abstract class VulkanSurfaceMixin {
    @Unique private VulkanProbe muonium$probe;
    @Unique private SkijaVulkanLayer muonium$ui;
    @Unique private static final boolean muonium$enabled = Boolean.getBoolean("muonium.vulkan.probe");

    // The two surface classes name their device fields differently. Both are created
    // by the same frontend backend, already exposed by FrontendDeviceAccessor.
    @Unique
    private static VulkanDevice muonium$device() {
        return (VulkanDevice) ((FrontendDeviceAccessor) RenderSystem.getDevice()).muonium$backend();
    }

    @Inject(method = "blitFromTexture(Lcom/mojang/renderpearl/backend/api/CommandEncoderBackend;Lcom/mojang/renderpearl/api/textures/GpuTextureView;)V",
            at = @At("HEAD"))
    private void muonium$beforeBlit(CommandEncoderBackend encoder, GpuTextureView color, CallbackInfo ci) {
        if (!muonium$enabled) {
            if (GgtuFrame.handled()) return;
            if (muonium$ui == null) {
                if (Boolean.getBoolean("muonium.dx12.composition.stats"))
                    System.out.println("[Muonium/DComp] game surface=" + getClass().getName());
                muonium$ui = new SkijaVulkanLayer(muonium$device());
            }
            muonium$ui.renderUi((VulkanCommandEncoder) encoder, color);
            return;
        }
        if (muonium$probe == null) {
            System.out.println("[Muonium/VulkanProbe] surface=" + getClass().getName());
            muonium$probe = new VulkanProbe(muonium$device());
        }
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

package com.muoniumplayer.mixin;

import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.mojang.blaze3d.vulkan.VulkanGpuSurface;
import com.muoniumplayer.compat.vulkan.VulkanProbe;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.muoniumplayer.render.skija.GgtuFrame;
import net.minecraft.client.Minecraft;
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

    @Inject(method = "blitFromTexture(Lcom/mojang/blaze3d/systems/CommandEncoderBackend;Lcom/mojang/blaze3d/textures/GpuTextureView;)V",
            at = @At("HEAD"))
    private void muonium$beforeBlit(CommandEncoderBackend encoder, GpuTextureView color, CallbackInfo ci) {
        // The loading screen blits before ShaderManager can resolve core/screenquad and core/blit_screen.
        if (!Minecraft.getInstance().isGameLoadFinished()) return;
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

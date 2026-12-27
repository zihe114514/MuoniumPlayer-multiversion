package com.muoniumplayer.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.muoniumplayer.render.skija.GgtuFrame;
import com.muoniumplayer.render.skija.SkijaHost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** GGTU sends only the real main target here, before UI detection and frame generation. */
@Pseudo
@Mixin(targets = "com.maxim.resolutionscaler.render.FramePresentHook", remap = false)
abstract class GgtuPresentMixin {
    @Inject(method = "present(Lcom/mojang/blaze3d/pipeline/RenderTarget;)V",
            at = @At("HEAD"), require = 0)
    private static void muonium$beforeGeneration(RenderTarget target, CallbackInfo ci) {
        GgtuFrame.useWindow();
        var window = net.minecraft.client.Minecraft.getInstance().getWindow();
        if (target.width != window.getWidth() || target.height != window.getHeight()
                || target.width <= 0 || target.height <= 0) return;
        if (target.getColorTexture() instanceof GlTexture color) {
            GgtuFrame.compositeGl(color.glId(), SkijaHost::compositeFrame);
        } else if (target.getColorTextureView() != null) {
            SkijaVulkanLayer.beforeGeneration(target.getColorTextureView());
        }
    }

    @Inject(method = "presentForeign(Ljava/lang/Runnable;)V", at = @At("HEAD"), require = 0)
    private static void muonium$foreignTarget(CallbackInfo ci) {
        GgtuFrame.useWindow();
    }
}

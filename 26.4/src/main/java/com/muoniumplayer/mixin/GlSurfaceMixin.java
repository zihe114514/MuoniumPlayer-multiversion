package com.muoniumplayer.mixin;

import com.mojang.renderpearl.backend.opengl.GlSurface;
import com.muoniumplayer.render.skija.GgtuFrame;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.DxSession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * GUI 提取阶段只收集绘制状态。GlSurface.present() 入口位于窗口 blit 之后、
 * SDL_GL_SwapWindow 之前，在这里把 Skija 离屏图合成到默认帧缓冲。
 * 交换后通知 DX 会话，关闭窗口前释放仍依赖当前设备的资源。
 * Vulkan 走独立的 VulkanSurfaceMixin。
 */
@Mixin(GlSurface.class)
public class GlSurfaceMixin {

    @Inject(method = "present()V", at = @At("HEAD"))
    private void muonium$compositeSkijaFrame(CallbackInfo ci) {
        if (!GgtuFrame.handled()) SkijaHost.compositeFrame();
    }

    @Inject(method = "present()V", at = @At("RETURN"))
    private void muonium$afterSwap(CallbackInfo ci) {
        DxSession.afterSwap();
    }

    @Inject(method = "close()V", at = @At("HEAD"))
    private void muonium$closeOverlay(CallbackInfo ci) {
        SkijaHost.shutdown();
    }
}

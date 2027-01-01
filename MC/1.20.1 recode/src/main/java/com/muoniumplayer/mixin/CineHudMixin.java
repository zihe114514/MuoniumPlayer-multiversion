package com.muoniumplayer.mixin;

import com.muoniumplayer.core.cine.CineDirector;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 「卡点运镜」转场遮罩/电影黑边的绘制入口。
 *
 * <p>1.20.1 的 {@code GameRenderer#render(FJZ)V} 在调用 {@code gui.render(...)} 前会检查
 * {@code if (!options.hideGui || screen != null)}（已由字节码核对），因此运镜开启
 * {@code hideHud} 且未打开界面时，{@code Gui#render} 根本不会被执行。这里改为注入
 * {@code GameRenderer#render(FJZ)V} 的 TAIL：每帧必跑（在 {@code hideGui} 闸门之外），
 * 且紧邻 {@code mainRenderTarget.unbindWrite()} → {@code blitToScreen(II)V} 之前。</p>
 *
 * <p><b>为什么只登记、不在这里画</b>：1.20.1 的 {@code GuiGraphics} 是延迟提交
 * （{@code GameRenderer.render} 末尾才 {@code flush}），这里登记给
 * {@link com.muoniumplayer.render.skija.SkijaHost#deferPostCompositeCineOverlay}，
 * 由树内 {@code FramebufferMixin} 在 {@code RenderTarget#blitToScreen(II)V} 的出口
 * （已 blit、未 swap）画在最终画面之上。</p>
 */
@Mixin(GameRenderer.class)
abstract class CineHudMixin {

    @Inject(method = "render(FJZ)V", at = @At("TAIL"))
    private void muonium$cineOverlay(float partialTick, long nanoTime, boolean renderLevel,
                                     CallbackInfo ci) {
        if (!CineDirector.isActive()) return;
        Runnable overlay = CineDirector.cineOverlayRunnable();
        if (overlay != null) {
            // 渲染层不可用时整段跳过（返回 false）：不要回退到就地开帧，理由见类注释。
            com.muoniumplayer.render.skija.SkijaHost.deferPostCompositeCineOverlay(overlay);
        }
    }
}

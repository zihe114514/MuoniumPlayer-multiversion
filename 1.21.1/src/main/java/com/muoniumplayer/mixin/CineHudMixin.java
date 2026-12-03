package com.muoniumplayer.mixin;

import com.muoniumplayer.core.cine.CineBars;
import com.muoniumplayer.core.cine.CineDirector;
import com.muoniumplayer.core.cine.CineTransition;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 「卡点运镜」转场遮罩/电影黑边的绘制入口。
 *
 * <p>旧世代的 Gui 没有 Hud 子对象与 isHidden;隐藏走 {@code options.hideGui},
 * 闸门在 {@code Gui.render} 方法<b>中部</b>——TAIL 注入点在闸门之后,运镜开
 * hideGui 时这里照跑(遮罩比 HUD 更该在)。26.x 的 extractRenderState 形态见
 * 26.3 树同名文件。</p>
 *
 * <p><b>为什么只登记、不在这里画</b>：1.21.1 的 {@code GuiGraphics} 是延迟提交
 * （{@code GameRenderer.render} 末尾才 {@code flush}），在 Gui TAIL 就地开一帧画上去，
 * 会被随后那次 flush 的 HUD 几何盖掉一部分。所以交给
 * {@link com.muoniumplayer.render.skija.SkijaHost#deferPostCompositeCineOverlay}：
 * 由树内 {@code FramebufferMixin} 在 {@code RenderTarget#blitToScreen(II)V} 的出口
 * （已 blit、未 swap）画在最终画面之上。</p>
 */
@Mixin(Gui.class)
abstract class CineHudMixin {

    @Inject(method = "render", at = @At("TAIL"))
    private void muonium$cineOverlay(GuiGraphics graphics, DeltaTracker deltaTracker,
                                     CallbackInfo ci) {
        if (!CineDirector.isActive()) return;
        Runnable overlay = CineDirector.cineOverlayRunnable();
        if (overlay != null) {
            // 渲染层不可用时整段跳过（返回 false）：不要回退到就地开帧，理由见类注释。
            com.muoniumplayer.render.skija.SkijaHost.deferPostCompositeCineOverlay(overlay);
        }
    }
}

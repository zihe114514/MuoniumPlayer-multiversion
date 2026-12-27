package com.muoniumplayer.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.muoniumplayer.render.skija.GgtuFrame;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.DxSession;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在这一帧的最终画面已经进入窗口默认帧缓冲、但还没 {@code swapBuffers} 的那一刻，
 * 把「卡点运镜」的转场遮罩与电影黑边盖上去。
 *
 * <h2>为什么必须挂在这里（1.20.1 实测过的覆盖顺序）</h2>
 * <p>{@code Minecraft#runTick} 里这一帧的顺序是：
 * {@code GameRenderer.render}（内含 {@code Gui.render} → {@code Overlay.render} →
 * {@code Screen.renderWithTooltip}，GUI 几何攒到末尾统一 {@code GuiGraphics.flush()}）→
 * 可选的 FPS 饼图 → {@code mainRenderTarget.unbindWrite()}（绑定还原成窗口默认帧缓冲）→
 * <b>{@code mainRenderTarget.blitToScreen(width, height)}</b> → 计时 →
 * {@code Window.updateDisplay()}（内部 {@code RenderSystem.flipFrame} →
 * {@code replayQueue} → {@code glfwSwapBuffers}）。</p>
 *
 * <p>所以只有 {@code blitToScreen} 的出口是「整屏已上默认帧缓冲、且本帧再没有任何
 * 绘制会覆盖它」的时点。挂在 {@code Gui.render} 的 TAIL 不行：那时
 * {@code GuiGraphics} 还没 flush，画上去会被随后的 GUI 提交盖掉一部分 ——
 * 这正是运镜黑边在 1.20.1/1.21.1 一直不显示的原因之一（另一处是这两棵树的
 * {@code SkijaHost.deferPostCompositeOverlay} 恒返回 false）。</p>
 *
 * <h2>为什么要判等主帧缓冲</h2>
 * <p>{@code blitToScreen} 定义在抽象类 {@code RenderTarget} 上，任何实例都可以被调用。
 * 原版每帧只对主帧缓冲调一次，但别的 mod 未必；判等保证一帧只画一次 ——
 * 多画一次就是多叠一层半透明遮罩。</p>
 *
 * <p>本类与 1.21.10/1.21.11 的 {@code FramebufferMixin} 职责不同：那两棵树的
 * {@code blitToScreen()} 无参且承载整条 Skija 合成；本树是<b>即时合成</b>端口，
 * 这里只消费运镜那一个独立的帧末槽（见 {@code SkijaHost#drawPostCompositeCineOverlay}），
 * 灵动岛与玻璃底图链路一概不碰。</p>
 */
@Mixin(RenderTarget.class)
public class FramebufferMixin {

    @Inject(method = "blitToScreen(II)V", at = @At("TAIL"))
    private void muonium$cineOverlayAfterBlit(int width, int height, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.getMainRenderTarget() != (Object) this) {
            return;
        }
        // 没有登记任务时是一次空判断；渲染层停用/未就绪时内部直接返回。
        if (GgtuFrame.handled()) return;
        SkijaHost.drawPostCompositeCineOverlay();
        if (!SkijaHost.presentsDxBeforeBlit() && DxSession.active()) {
            DxSession.before(width, height, false);
            DxSession.end(0);
            DxSession.afterSwap();
        }
    }
}

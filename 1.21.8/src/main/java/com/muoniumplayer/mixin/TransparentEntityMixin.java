package com.muoniumplayer.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.muoniumplayer.core.ncm.music.TransparentMode;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 「通透模式」的实体压缩：把果冻矩阵包住原版的实体落笔括号。
 *
 * <p>1.21.8 的 {@link EntityRenderDispatcher} 是两段式：{@code render(Entity, ...)} 先 extract 出
 * {@link EntityRenderState}，再交给私有的
 * {@code render(S, x, y, z, pose, buffers, light, renderer)} 落笔（javap 核对 1.21.8：状态版是 8 参、
 * 没有 1.21.9 才引入的 {@code CameraRenderState} 与 {@code SubmitNodeCollector}）。
 *
 * <p>注入点在落笔段的起点：原版第一次 {@code translate(x, y, z)} 之后压矩阵、在读取
 * {@code EntityRenderState.displayFireAnimation} 之前还原——火焰、阴影、碰撞箱调试框都在括号外，
 * 与 1.21.10 版的行为一致。缩放只影响本机画面，不碰碰撞箱与服务端状态。
 */
@Mixin(EntityRenderDispatcher.class)
abstract class TransparentEntityMixin {

    /** 落笔段（私有 8 参状态版）的描述符，两处注入共用。 */
    private static final String RENDER_STATE_DESC =
            "Lnet/minecraft/client/renderer/entity/state/EntityRenderState;DDD"
                    + "Lcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/MultiBufferSource;I"
                    + "Lnet/minecraft/client/renderer/entity/EntityRenderer;)V";

    @Inject(method = "render(" + RENDER_STATE_DESC,
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V",
                    ordinal = 0, shift = At.Shift.AFTER),
            require = 1)
    private void transmode$begin(EntityRenderState state, double x, double y, double z,
                                 PoseStack pose, MultiBufferSource buffers, int light,
                                 EntityRenderer<?, ?> renderer, CallbackInfo ci) {
        // push/pop 的条件必须逐字对称：begin 早退、end 照 pop 会把原版矩阵弹空，帧尾 checkPoseStack 直接崩。
        if (!(state instanceof LivingEntityRenderState) || !TransparentMode.isEnabled()) return;
        pose.pushPose();
        pose.scale(TransparentMode.widthScale(), TransparentMode.heightScale(), 1.0F);
    }

    @Inject(method = "render(" + RENDER_STATE_DESC,
            at = @At(value = "FIELD",
                    target = "Lnet/minecraft/client/renderer/entity/state/EntityRenderState;displayFireAnimation:Z",
                    ordinal = 0),
            require = 1)
    private void transmode$end(EntityRenderState state, double x, double y, double z,
                               PoseStack pose, MultiBufferSource buffers, int light,
                               EntityRenderer<?, ?> renderer, CallbackInfo ci) {
        if (state instanceof LivingEntityRenderState && TransparentMode.isEnabled()) pose.popPose();
    }
}

package com.muoniumplayer.mixin;

import com.muoniumplayer.core.ncm.music.MusicSpin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 「陀螺模式」的实体旋转：extract 阶段把节拍步进角加进渲染朝向字段。
 *
 * <p>1.21.2 起渲染快照与落笔分成两步。1.21.8 的形状是：
 * {@code EntityRenderDispatcher.render(Entity, ...)} 先调
 * {@link EntityRenderer#createRenderState(Entity, float)}（final：取本渲染器缓存的
 * {@code reusedState} 再走 {@code extractRenderState} 填满），然后才落笔。
 * <b>1.21.8 没有 {@code EntityRenderDispatcher#extractEntity}</b>（那是 1.21.9/1.21.10 才拆出来的
 * 方法，1.21.8 里 dispatcher 的字节码只调 {@code createRenderState}），所以注入点挂在
 * {@code EntityRenderer#createRenderState(Entity, float)} 的 RETURN：此刻 vanilla 已把字段填满，
 * 我们的差值加在其上，不会被覆盖；每帧每实体一次，光影重放落笔也不会重复累计。
 *
 * <p>模型朝向完全由 {@link LivingEntityRenderState} 的 {@code bodyRot}/{@code yRot}/{@code xRot}
 * 驱动：给 {@code bodyRot} 加一个差值，身体和头一起转、头身相对关系不变，而名牌挂点是纯 Y 偏移，
 * 火焰（相机四元数另算）、阴影（extract 期定位）、牵引绳（state 列表）同样不吃这个字段。
 *
 * <p>头乱晃走同一钩子：{@code yRot}/{@code xRot} 就是渲染态里头部的规范角度，叠加差值即头部独立动作；
 * 纯本机视觉，与发包档位正交。只改渲染快照，不碰实体本体与服务端状态。
 * 发包两档的朝向替换见 {@link SpinPacketMixin} 与 {@code MuoniumPlayerClient} 的 tick 接线。
 */
@Mixin(EntityRenderer.class)
abstract class SpinEntityMixin {

    @Inject(method = "createRenderState(Lnet/minecraft/world/entity/Entity;F)"
            + "Lnet/minecraft/client/renderer/entity/state/EntityRenderState;",
            at = @At("RETURN"), require = 1)
    private void spin$extract(Entity entity, float tick, CallbackInfoReturnable<EntityRenderState> cir) {
        if (!(cir.getReturnValue() instanceof LivingEntityRenderState state)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean isSelf = entity == mc.player;
        boolean isPlayer = entity instanceof Player;
        if (MusicSpin.headShakeActiveFor(isSelf, isPlayer)) {
            float[] head = MusicSpin.headDeltas();
            state.yRot += head[0];
            state.xRot += head[1];
        }
        float angle = MusicSpin.entityAngleDegrees(isSelf, isPlayer, true,
                entity.getYRot());
        if (angle == 0f) {
            return;
        }
        // yRot 存的是「头相对身体的差」，加在 bodyRot 上头会跟着身体一起转；
        // 差值不变，头身关系保持原样。
        state.bodyRot += angle;
    }
}

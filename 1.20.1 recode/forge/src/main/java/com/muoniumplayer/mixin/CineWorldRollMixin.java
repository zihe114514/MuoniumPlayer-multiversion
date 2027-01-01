package com.muoniumplayer.mixin;

import com.muoniumplayer.core.cine.CineCameraRotation;
import com.muoniumplayer.core.cine.CinePose;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.client.event.ViewportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 把同次已应用位姿交给 Forge 的后置欧拉/roll 世界视图，非运镜事件保持原样。 */
@Mixin(GameRenderer.class)
abstract class CineWorldRollMixin {

    // 保留 onCameraSetup 调用供其他模组定位，在事件存入局部变量后、读取角度前处理。
    @ModifyVariable(method = "renderLevel(FJLcom/mojang/blaze3d/vertex/PoseStack;)V",
            at = @At("STORE"), ordinal = 0,
            require = 1, allow = 1)
    private ViewportEvent.ComputeCameraAngles muonium$cineWorldAngles(ViewportEvent.ComputeCameraAngles event) {
        CinePose pose = ((CineCameraRotation) event.getCamera()).cineAppliedPose();
        if (pose != null) {
            // 事件仍按原路径完整派发；运镜独占期间用已应用的绝对姿态统一后置欧拉与世界 roll。
            event.setYaw(pose.yawDeg());
            event.setPitch(pose.pitchDeg());
            // 1.20.1 相机坐标约定要求世界 Z 旋转取 -roll，与 Q 和基向量一致。
            event.setRoll(-pose.rollDeg());
        }
        return event;
    }
}

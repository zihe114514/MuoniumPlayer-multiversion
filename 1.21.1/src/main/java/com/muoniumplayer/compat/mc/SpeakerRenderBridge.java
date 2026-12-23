package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayDebug;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * 世界声源的可见性(旧世代树):在锚点画一个小型「音箱」线框(立方体 + 底座
 * 十字),颜色随降级状态变化 —— 绿 = 单箱、蓝 = 左、红 = 右、黄 = 暂不可听。没声源时第一行就返回。
 *
 * <p>绘制通路与 {@link AcousticsRayDebugRenderer} 同款:bufferSource 批
 * {@code RenderType.lines()},相机相对顶点 + 帧尾调用。由各树的帧尾挂点
 * (WorldLyricsRenderTailMixin / WorldRenderEvents.LAST)调用 {@link #render()}。
 * 所有异常静默 —— debug 性质的渲染绝不能带崩帧。</p>
 */
public final class SpeakerRenderBridge {

    /** 渲染失败即停。 */
    private static boolean broken;

    private SpeakerRenderBridge() {
    }

    /** 帧尾调用(各树的帧尾挂点);debug 关闭态零成本。 */
    public static void render() {
        render(false);
    }

    /** Fabric LAST 仍有视图旋转，NeoForge AFTER_LEVEL 已经弹栈。 */
    public static void render(boolean applyCameraRotation) {
        final AcousticRayDebug.Paths rays = AcousticRayDebug.current();
        final var session = SpeakerManager.controls();
        final var markers = session == null ? null : session.markers();
        if (broken || (rays == null && markers == null)) {
            return;
        }
        try {
            final Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null || mc.gameRenderer == null) {
                return;
            }
            final Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
            final PoseStack poseStack = new PoseStack();
            final var camera = mc.gameRenderer.getMainCamera();
            if (applyCameraRotation) {
                poseStack.mulPose(com.mojang.math.Axis.XP.rotationDegrees(camera.getXRot()));
                poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(camera.getYRot() + 180f));
            }

            final MultiBufferSource.BufferSource buffers =
                    mc.renderBuffers().bufferSource();
            final VertexConsumer consumer = buffers.getBuffer(RenderType.lines());
            final PoseStack.Pose pose = poseStack.last();
            AcousticRayDebug.LineSink lines = (ax, ay, az, bx, by, bz, color, alpha) ->
                    line(consumer, pose, ax, ay, az, bx, by, bz, color, alpha);
            if (rays != null) rays.draw(cam.x, cam.y, cam.z, lines);
            if (markers != null) markers.draw(cam.x, cam.y, cam.z, lines);
            buffers.endBatch();
        } catch (Throwable ignored) {
            broken = true;
        }
    }

    private static void line(VertexConsumer c, PoseStack.Pose pose,
                             float ax, float ay, float az, float bx, float by, float bz,
                             int rgb, int a) {
        final float dx = bx - ax, dy = by - ay, dz = bz - az;
        final float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4f) {
            return;
        }
        final float nx = dx / len, ny = dy / len, nz = dz / len;
        final int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        c.addVertex(pose.pose(), ax, ay, az).setColor(r, g, b, a)
                .setNormal(pose, nx, ny, nz);
        c.addVertex(pose.pose(), bx, by, bz).setColor(r, g, b, a)
                .setNormal(pose, nx, ny, nz);
    }
}

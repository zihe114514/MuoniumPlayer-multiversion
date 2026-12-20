package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.core.lyrics3d.WorldLyricsState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.EntityLivingBase;

/**
 * 1.7.10 3D 世界歌词的相机视图适配器。
 */
public final class CameraAccess implements WorldLyricsState.CameraView {

    private final double eyeX, eyeY, eyeZ;
    private final double lookX, lookY, lookZ;
    private final double yawDeg, pitchDeg;
    private final double fovDeg;
    private final int winWidth, winHeight;
    private final float partialTick;

    private CameraAccess(double eyeX, double eyeY, double eyeZ,
                         double yawDeg, double pitchDeg,
                         double fovDeg, int winWidth, int winHeight, float partialTick) {
        this.eyeX = eyeX;
        this.eyeY = eyeY;
        this.eyeZ = eyeZ;
        this.yawDeg = yawDeg;
        this.pitchDeg = pitchDeg;
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        this.lookX = -Math.sin(yawRad) * Math.cos(pitchRad);
        this.lookY = -Math.sin(pitchRad);
        this.lookZ = Math.cos(yawRad) * Math.cos(pitchRad);
        this.fovDeg = fovDeg;
        this.winWidth = winWidth;
        this.winHeight = winHeight;
        this.partialTick = partialTick;
    }

    public static CameraAccess capture(float partialTick) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
            return null;
        }
        EntityLivingBase view = mc.renderViewEntity != null ? mc.renderViewEntity : mc.thePlayer;
        double ex = RenderManager.renderPosX;
        double ey = RenderManager.renderPosY;
        double ez = RenderManager.renderPosZ;
        if (ex == 0.0 && ey == 0.0 && ez == 0.0) {
            ex = view.lastTickPosX + (view.posX - view.lastTickPosX) * partialTick;
            ey = view.lastTickPosY + (view.posY - view.lastTickPosY) * partialTick;
            ez = view.lastTickPosZ + (view.posZ - view.lastTickPosZ) * partialTick;
        }
        double yaw = view.prevRotationYaw + (view.rotationYaw - view.prevRotationYaw) * partialTick;
        double pitch = view.prevRotationPitch + (view.rotationPitch - view.prevRotationPitch) * partialTick;
        double fov = mc.gameSettings != null && mc.gameSettings.fovSetting > 0f
                ? mc.gameSettings.fovSetting : 70.0;
        return new CameraAccess(ex, ey, ez, yaw, pitch, fov, Display.getWidth(), Display.getHeight(), partialTick);
    }

    @Override
    public double eyeX() {
        return eyeX;
    }

    @Override
    public double eyeY() {
        return eyeY;
    }

    @Override
    public double eyeZ() {
        return eyeZ;
    }

    @Override
    public double lookX() {
        return lookX;
    }

    @Override
    public double lookY() {
        return lookY;
    }

    @Override
    public double lookZ() {
        return lookZ;
    }

    @Override
    public double yawDeg() {
        return yawDeg;
    }

    @Override
    public double pitchDeg() {
        return pitchDeg;
    }

    @Override
    public double fovDeg() {
        return fovDeg;
    }

    @Override
    public int windowWidth() {
        return winWidth;
    }

    @Override
    public int windowHeight() {
        return winHeight;
    }

    public float partialTick() {
        return partialTick;
    }
}

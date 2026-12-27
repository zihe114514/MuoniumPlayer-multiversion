package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.cine.CineDirector;
import com.muoniumplayer.core.ncm.music.MusicSpin;
import com.muoniumplayer.core.ncm.music.TransparentMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import org.lwjgl.opengl.GL11;

/** Called from the vanilla render and motion paths, never from the audio thread. */
public final class PlayerEffects {
    private PlayerEffects() {}

    /** Executed on the game thread while Display and its native context still exist. */
    public static void releaseUi() {
        try {
            com.muoniumplayer.render.skija.SkijaHost.shutdown();
        } catch (RuntimeException | LinkageError failure) {
            System.err.println("[MuoniumPlayer] UI shutdown failed: " + failure);
            failure.printStackTrace();
        }
    }
    static boolean ready;

    public static boolean camera(float t) {
        if (!ready || !CineDirector.isActive()) return false;
        var mc = Minecraft.getMinecraft();
        var p = mc.thePlayer;
        if (p == null || p != mc.renderViewEntity) return false;
        var pose = CineDirector.currentPose(t);
        if (pose == null || !pose.isFinite()) return false;
        GL11.glRotatef(pose.rollDeg(),0,0,1);
        GL11.glRotatef(pose.pitchDeg(),1,0,0);
        GL11.glRotatef(pose.yawDeg()+180,0,1,0);
        GL11.glTranslated(p.lastTickPosX+(p.posX-p.lastTickPosX)*t-pose.x(),
                p.lastTickPosY+(p.posY-p.lastTickPosY)*t-pose.y(),
                p.lastTickPosZ+(p.posZ-p.lastTickPosZ)*t-pose.z());
        return true;
    }

    public static void cameraHeight() {
        if (!ready || !TransparentMode.isEnabled() || !TransparentMode.cameraFollows()) return;
        var mc = Minecraft.getMinecraft();
        var p = mc.thePlayer;
        if (p == null || p != mc.renderViewEntity || p.isPlayerSleeping()) return;
        float scale = TransparentMode.heightScale();
        if (scale < 1) GL11.glTranslated(0,(p.posY-p.boundingBox.minY)*(1-scale),0);
    }

    public static float fov(float base, float t, boolean world) {
        return ready && world && CineDirector.isActive()
                ? Math.max(1,Math.min(179,base+CineDirector.fovOffsetDeg(t))) : base;
    }

    public static float packetYaw(float yaw) { return ready ? MusicSpin.packetYaw(yaw) : yaw; }
    public static float packetPitch(float pitch) { return ready ? MusicSpin.packetPitch(pitch) : pitch; }

    private static boolean shake(EntityLivingBase e) {
        return ready && MusicSpin.headShakeActiveFor(e == Minecraft.getMinecraft().thePlayer,e instanceof EntityPlayer);
    }
    public static float headYaw(float yaw, EntityLivingBase e) {
        return shake(e) ? yaw + MusicSpin.headDeltas()[0] : yaw;
    }
    public static float headPitch(float pitch, EntityLivingBase e) {
        return shake(e) ? pitch + MusicSpin.headDeltas()[1] : pitch;
    }

    public static void render(Render renderer, Entity e, double x, double y, double z, float yaw, float t) {
        float angle = ready ? MusicSpin.entityAngleDegrees(e == Minecraft.getMinecraft().thePlayer,
                e instanceof EntityPlayer, e instanceof EntityLivingBase, e.rotationYaw) : 0;
        boolean scale = ready && TransparentMode.isEnabled();
        if (!scale && angle == 0) {
            renderer.doRender(e,x,y,z,yaw,t);
            return;
        }
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(x,y,z);
            if (scale) {
                float w = TransparentMode.widthScale();
                GL11.glScalef(w,TransparentMode.heightScale(),w);
            }
            if (angle != 0) GL11.glRotatef(-angle,0,1,0);
            GL11.glTranslated(-x,-y,-z);
            renderer.doRender(e,x,y,z,yaw,t);
        } finally {
            GL11.glPopMatrix();
        }
    }
}
